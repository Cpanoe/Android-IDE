package com.cpanoe.androidide.feature.run

import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.process.ProcessSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 「运行窗口」的控制器：编译 → 运行 → 输出，全过程一条流水线。
 *
 * 一个项目可能需要多条命令（Java = javac + java，C/C++ = clang + 可执行文件），
 * 这里按顺序执行，前一条非 0 退出就停下来并把错误留在控制台里。
 *
 * 控制台状态放在单例里（AppContainer），这样从项目页切走再回来，输出还在。
 */
class RunController(
    private val repository: ProjectRepository,
    private val toolchainPaths: ToolchainPaths,
) {

    enum class Kind { SYSTEM, INFO, STDOUT, STDERR }

    data class Line(val id: Long, val text: String, val kind: Kind, val location: SourceLocation? = null)

    /**
     * 编译器的报错行里带的位置信息，例如 `main.c:6:12: error: ...`。
     * 有它就说明这一行可以点击跳转（[FeatureRun] 的 ConsolePanel 会用）。
     */
    data class SourceLocation(val path: String, val line: Int, val column: Int)


    data class State(
        val title: String = "运行",
        val running: Boolean = false,
        val lines: List<Line> = emptyList(),
        val exitCode: Int? = null,
        val elapsedMs: Long? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val stdoutBuffer = StringBuilder()
    private val stderrBuffer = StringBuilder()

    @Volatile
    private var session: ProcessSession? = null

    @Volatile
    private var lineSeq = 0L

    @Volatile
    private var queue: List<RunPlan.Command> = emptyList()

    @Volatile
    private var queueIndex = 0

    @Volatile
    private var startedAtNanos = 0L

    fun status(): ToolchainStatus = ToolchainStatus.detect(toolchainPaths)

    fun clear() {
        _state.update { it.copy(lines = emptyList(), exitCode = null, elapsedMs = null) }
    }

    fun run(project: Project) {
        if (_state.value.running) return

        // 工具链目录可能因为重装/清理而缺 tmp，编译器会在创建临时文件时失败，
        // 这里每次运行前兜底创建一次（成本极低）。
        toolchainPaths.ensureDirectories()

        val status = status()
        val plan = RunPlan.build(project, repository.projectDir(project.id), toolchainPaths, status)
        if (plan.error != null) {
            _state.update {
                it.copy(
                    title = "运行 ${project.name}",
                    running = false,
                    exitCode = null,
                    elapsedMs = null,
                    lines = listOf(Line(nextId(), plan.error, Kind.SYSTEM)),
                )
            }
            return
        }

        lineSeq = 0
        stdoutBuffer.setLength(0)
        stderrBuffer.setLength(0)
        queue = plan.commands
        queueIndex = 0
        startedAtNanos = System.nanoTime()
        _state.value = State(title = "运行 ${project.name}", running = true)
        startNext()
    }

    fun stop() {
        session?.stop()
    }

    /** 往运行中的程序写标准输入；没在运行时忽略。 */
    fun sendStdin(text: String) {
        if (!_state.value.running) return
        val payload = if (text.endsWith("\n")) text else text + "\n"
        session?.writeStdin(payload)
    }

    private fun startNext() {
        val index = queueIndex
        if (index >= queue.size) {
            finish(0)
            return
        }
        val command = queue[index]
        stdoutBuffer.setLength(0)
        stderrBuffer.setLength(0)
        emit(Kind.INFO, "▶ " + command.label)
        emit(Kind.INFO, "$ " + command.spec.command.joinToString(" "))

        val newSession = ProcessSession(command.spec, listener)
        session = newSession
        newSession.start()
    }

    private val listener = object : ProcessSession.Listener {

        override fun onStdout(text: String) = appendChunk(Kind.STDOUT, text)

        override fun onStderr(text: String) = appendChunk(Kind.STDERR, text)

        override fun onExit(exitCode: Int, durationMs: Long, stopped: Boolean) {
            flushBuffers()
            session = null
            when {
                stopped -> {
                    emit(Kind.SYSTEM, "已停止（用时 $durationMs ms）")
                    _state.update { it.copy(running = false, exitCode = null, elapsedMs = durationMs) }
                }

                exitCode != 0 -> finish(exitCode)

                else -> {
                    queueIndex += 1
                    if (queueIndex < queue.size) startNext() else finish(0)
                }
            }
        }

        override fun onFailure(message: String) {
            flushBuffers()
            session = null
            emit(Kind.SYSTEM, message)
            _state.update { it.copy(running = false) }
        }
    }

    private fun finish(exitCode: Int) {
        flushBuffers()
        val elapsed = (System.nanoTime() - startedAtNanos) / 1_000_000
        emit(
            Kind.SYSTEM,
            if (exitCode == 0) "程序结束：退出码 0，用时 $elapsed ms"
            else "程序结束：退出码 $exitCode，用时 $elapsed ms",
        )
        _state.update { it.copy(running = false, exitCode = exitCode, elapsedMs = elapsed) }
    }

    private fun appendChunk(kind: Kind, chunk: String) {
        val buffer = if (kind == Kind.STDOUT) stdoutBuffer else stderrBuffer
        synchronized(buffer) {
            buffer.append(chunk)
            var newline = buffer.indexOf("\n")
            while (newline >= 0) {
                val line = buffer.substring(0, newline).trimEnd('\r')
                buffer.delete(0, newline + 1)
                emit(kind, line)
                newline = buffer.indexOf("\n")
            }
        }
    }

    private fun flushBuffers() {
        synchronized(stdoutBuffer) {
            if (stdoutBuffer.isNotEmpty()) {
                emit(Kind.STDOUT, stdoutBuffer.toString().trimEnd('\r'))
                stdoutBuffer.setLength(0)
            }
        }
        synchronized(stderrBuffer) {
            if (stderrBuffer.isNotEmpty()) {
                emit(Kind.STDERR, stderrBuffer.toString().trimEnd('\r'))
                stderrBuffer.setLength(0)
            }
        }
    }

    private fun emit(kind: Kind, text: String) {
        if (text.isEmpty()) return
        val line = Line(nextId(), text, kind, parseLocation(text))
        _state.update { it.copy(lines = it.lines + line) }
    }

    /**
     * 从编译器/解释器输出里认出「文件:行:列:」。
     *
     * clang / gcc 的格式是 `/path/main.c:6:12: error: ...`，javac 是 `Main.java:5: error: ...`，
     * CPython 的 traceback 是 `File "/path/main.py", line 3`。三种都尽量认出来，
     * 认不出就返回 null（这一行就只是普通文本，不可点击）。
     */
    private fun parseLocation(text: String): SourceLocation? {
        val trimmed = text.trimStart()
        val colon = LOCATION_REGEX.find(trimmed)
        if (colon != null) {
            val path = colon.groupValues[1]
            val line = colon.groupValues[2].toIntOrNull() ?: return null
            val column = colon.groupValues[3].toIntOrNull() ?: 1
            return SourceLocation(path, line, column)
        }
        val traceback = TRACEBACK_REGEX.find(trimmed) ?: return null
        val path = traceback.groupValues[1]
        val line = traceback.groupValues[2].toIntOrNull() ?: return null
        return SourceLocation(path, line, 1)
    }

    private fun nextId(): Long = ++lineSeq

    private companion object {
        /** `main.c:6:12: error: ...` / `Main.java:5: error: ...`（列号可省略）。 */
        val LOCATION_REGEX = Regex("^([^\\s:][^:]*?\\.(?:c|cc|cpp|cxx|h|hpp|java|py)):(\\d+)(?::(\\d+))?:")

        /** `File "/data/.../main.py", line 3` */
        val TRACEBACK_REGEX = Regex("^File \"([^\"]+\\.py)\", line (\\d+)")
    }
}
