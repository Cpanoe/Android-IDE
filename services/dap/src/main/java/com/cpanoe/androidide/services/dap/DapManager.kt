package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.data.ToolchainPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 调试会话的管理者：负责任务生命周期、状态广播、以及「暂停后拉线程/栈/变量」。
 *
 * UI 只跟这个类打交道，不直接碰 [DapClient]。
 */
class DapManager(
    private val paths: ToolchainPaths,
    private val launcher: DebugpyLauncher = DebugpyLauncher(paths),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = DapClient()
    private var session: DebugpyLauncher.Session? = null

    private val _state = MutableStateFlow<DapState>(DapState.Stopped)
    val state: StateFlow<DapState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val _output = MutableStateFlow<List<String>>(emptyList())
    val output: StateFlow<List<String>> = _output.asStateFlow()

    private val _threads = MutableStateFlow<List<DapThread>>(emptyList())
    val threads: StateFlow<List<DapThread>> = _threads.asStateFlow()

    private val _frames = MutableStateFlow<List<DapStackFrame>>(emptyList())
    val frames: StateFlow<List<DapStackFrame>> = _frames.asStateFlow()

    private val _variables = MutableStateFlow<List<DapVariable>>(emptyList())
    val variables: StateFlow<List<DapVariable>> = _variables.asStateFlow()

    var breakpoints: BreakpointTable = BreakpointTable(emptyMap())
        private set

    /** 当前暂停的线程与栈帧，供「单步 / 求值」使用。 */
    var activeThreadId: Int? = null
        private set
    var activeFrameId: Int? = null
        private set

    init {
        client.onState = { next ->
            _state.value = next
            if (next is DapState.Paused) {
                scope.launch { refreshAfterStop(next.threadId) }
            }
        }
        client.onOutput = { category, text ->
            val prefix = when (category) {
                "stderr" -> "[stderr] "
                "console" -> "[console] "
                else -> ""
            }
            _output.value = (_output.value + (prefix + text).trimEnd()).takeLast(400)
        }
        client.onLog = { line -> appendLog(line) }
    }

    fun setBreakpoints(table: BreakpointTable) {
        breakpoints = table
        if (_state.value is DapState.Running || _state.value is DapState.Paused) {
            scope.launch { client.applyBreakpoints(table.lines, table.conditions) }
        }
    }

    /** 给已有断点设置命中条件；[condition] 为空表示恢复成无条件断点。 */
    fun setCondition(path: String, line: Int, condition: String?): BreakpointTable {
        val next = breakpoints.setCondition(path, line, condition)
        setBreakpoints(next)
        return next
    }

    fun toggleBreakpoint(path: String, line: Int): BreakpointTable {
        val next = breakpoints.toggle(path, line)
        setBreakpoints(next)
        return next
    }

    /** 启动调试；[scriptPath] 是要调试的 py 文件绝对路径。 */
    fun start(scriptPath: String, projectDir: File) {
        if (_state.value is DapState.Running || _state.value is DapState.Paused) {
            appendLog("已经有一个调试会话在运行")
            return
        }
        _output.value = emptyList()
        _threads.value = emptyList()
        _frames.value = emptyList()
        _variables.value = emptyList()
        // debugpy 需要 usr/tmp 与可写的 home，重装工具链后这些目录可能缺失。
        paths.ensureDirectories()
        _state.value = DapState.Starting("正在启动 debugpy…")
        scope.launch {
            val started = launcher.start(scriptPath, projectDir, System.getenv())
            started.onFailure { error ->
                _state.value = DapState.Failed(error.message ?: "启动调试失败")
                appendLog(error.message ?: "启动调试失败")
            }
            started.onSuccess { newSession ->
                session = newSession
                attach(newSession)
            }
        }
    }

    private fun attach(newSession: DebugpyLauncher.Session) {
        client.attach(newSession.input, newSession.output, name = "debugpy")
        scope.launch {
            val ok = client.initialize(
                clientName = "Android IDE",
                breakpoints = breakpoints.lines,
                conditions = breakpoints.conditions,
            )
            if (!ok) {
                appendLog("初始化失败，见上方状态")
            } else {
                appendLog("调试已就绪：${newSession.scriptPath}")
            }
        }
        // 适配器退出时同步状态，避免 UI 卡在「运行中」。
        scope.launch {
            val exit = newSession.process.awaitExit(Long.MAX_VALUE / 2)
            if (_state.value !is DapState.Terminated && _state.value !is DapState.Failed) {
                _state.value = DapState.Terminated(exit)
                appendLog("调试进程已退出（exit=$exit）")
            }
        }
    }

    fun stop() {
        scope.launch {
            runCatching { client.disconnect(terminate = true) }
            session?.close()
            session = null
            _state.value = DapState.Terminated(null)
        }
    }

    fun resumeAll() = scope.launch { client.continueExecution(activeThreadId) }

    fun pause() = scope.launch { client.pause(activeThreadId) }

    fun stepOver() = scope.launch { client.stepOver(activeThreadId) }

    fun stepInto() = scope.launch { client.stepInto(activeThreadId) }

    fun stepOut() = scope.launch { client.stepOut(activeThreadId) }

    fun selectThread(threadId: Int) {
        activeThreadId = threadId
        scope.launch { loadFrames(threadId) }
    }

    fun selectFrame(frameId: Int) {
        activeFrameId = frameId
        scope.launch { loadVariables(frameId) }
    }

    fun evaluate(expression: String, onResult: (String?) -> Unit) {
        scope.launch { onResult(client.evaluate(expression, activeFrameId)) }
    }

    private suspend fun refreshAfterStop(threadId: Int?) {
        val threads = client.threads()
        _threads.value = threads
        val target = threadId ?: threads.firstOrNull()?.id
        activeThreadId = target
        if (target != null) loadFrames(target)
    }

    private suspend fun loadFrames(threadId: Int) {
        val frames = client.stackTrace(threadId)
        _frames.value = frames
        val first = frames.firstOrNull()?.id
        activeFrameId = first
        if (first != null) loadVariables(first)
    }

    private suspend fun loadVariables(frameId: Int) {
        val scopes = client.scopes(frameId)
        val collected = mutableListOf<DapVariable>()
        scopes.filterNot { it.expensive }.forEach { scope ->
            collected += client.variables(scope.variablesReference)
        }
        _variables.value = collected
    }

    private fun appendLog(line: String) {
        _log.value = (_log.value + line).takeLast(200)
    }

    fun clearLog() {
        _log.value = emptyList()
        _output.value = emptyList()
    }
}
