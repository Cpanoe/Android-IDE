package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 调试会话的管理者：负责任务生命周期、状态广播、以及「暂停后拉线程/栈/变量」。
 *
 * 三种语言共用同一个入口 [start]，底下根据 [DebugTarget] 选后端：
 * - Python → debugpy + [DapClient]（DAP over socket）
 * - Java   → [JavaDebugSession]（JDWP，自己实现协议）
 * - C/C++  → lldb-dap + [DapClient]（DAP over stdio）
 *
 * UI 只跟这个类打交道，不直接碰任何协议客户端。
 */
class DapManager(
    private val paths: ToolchainPaths,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val debugpyLauncher = DebugpyLauncher(paths)
    private val javaLauncher = JavaDebugLauncher(paths)
    private val lldbDapLauncher = LldbDapLauncher(paths)

    private var backend: DebugBackend? = null
    private var sessionCloser: (() -> Unit)? = null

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

    /** 当前选中的栈帧 id（默认是栈顶），给编辑器/调用栈高亮用。 */
    private val _selectedFrameId = MutableStateFlow<Int?>(null)
    val selectedFrameId: StateFlow<Int?> = _selectedFrameId.asStateFlow()

    private val _variables = MutableStateFlow<List<DapVariable>>(emptyList())
    val variables: StateFlow<List<DapVariable>> = _variables.asStateFlow()

    var breakpoints: BreakpointTable = BreakpointTable(emptyMap())
        private set

    /** 当前暂停的线程与栈帧，供「单步 / 求值」使用。 */
    var activeThreadId: Int? = null
        private set
    var activeFrameId: Int? = null
        private set

    fun setBreakpoints(table: BreakpointTable) {
        breakpoints = table
        if (_state.value is DapState.Running || _state.value is DapState.Paused) {
            val target = backend
            scope.launch { target?.applyBreakpoints(table.lines, table.conditions) }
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

    /** 启动调试：根据 [target] 选择 debugpy / JDWP / lldb-dap。 */
    fun start(target: DebugTarget) {
        val current = _state.value
        if (current is DapState.Running || current is DapState.Paused || current is DapState.Starting) {
            appendLog("已经有一个调试会话在运行")
            return
        }
        _output.value = emptyList()
        _threads.value = emptyList()
        _frames.value = emptyList()
        _selectedFrameId.value = null
        _variables.value = emptyList()
        activeThreadId = null
        activeFrameId = null
        // debugpy / JDWP 都需要 usr/tmp 与可写的 home，重装工具链后这些目录可能缺失。
        paths.ensureDirectories()
        _state.value = DapState.Starting(
            when (target) {
                is DebugTarget.Python -> "正在启动 debugpy…"
                is DebugTarget.Java -> "正在启动 JVM（JDWP）…"
                is DebugTarget.Native -> "正在启动 lldb-dap…"
            },
        )
        scope.launch {
            when (target) {
                is DebugTarget.Python -> startDebugpy(target)
                is DebugTarget.Java -> startJava(target)
                is DebugTarget.Native -> startNative(target)
            }
        }
    }

    private fun wire(newBackend: DebugBackend) {
        backend = newBackend
        newBackend.onState = { next ->
            _state.value = next
            if (next is DapState.Paused) {
                scope.launch { refreshAfterStop(next.threadId) }
            }
        }
        newBackend.onOutput = { category, text -> appendOutput(category, text) }
        newBackend.onLog = { line -> appendLog(line) }
    }

    private suspend fun startDebugpy(target: DebugTarget.Python) {
        val started = debugpyLauncher.start(
            scriptPath = target.scriptPath,
            projectDir = target.projectDir,
            args = target.args,
            env = System.getenv(),
        )
        val session = started.getOrElse { error ->
            fail(error.message ?: "启动调试失败")
            return
        }
        sessionCloser = { session.close() }
        val client = DapClient()
        wire(client)
        client.attach(session.input, session.output, name = "debugpy")
        scope.launch { watchExit(session.process, "debugpy") }
        val ok = client.initialize(
            clientName = "Android IDE",
            breakpoints = breakpoints.lines,
            conditions = breakpoints.conditions,
        )
        if (!ok) {
            appendLog("初始化失败，见上方状态")
        } else {
            appendLog("调试已就绪：${session.scriptPath}")
        }
    }

    private suspend fun startJava(target: DebugTarget.Java) {
        if (target.attachPort != null) {
            startJavaAttach(target)
            return
        }
        val started = javaLauncher.start(
            javaPath = target.javaPath,
            jvmFlags = target.jvmFlags,
            classpath = target.classpath,
            mainClass = target.mainClass,
            args = target.args,
            workDir = target.projectDir,
            onOutput = { category, text -> appendOutput(category, text) },
            onExit = { code -> scope.launch { onProcessExit("JVM", code) } },
            onLog = { line -> appendLog(line) },
        )
        val session = started.getOrElse { error ->
            fail(error.message ?: "启动 JVM 失败")
            return
        }
        sessionCloser = { session.close() }
        val jdwp = JavaDebugSession(session, target.projectDir)
        wire(jdwp)
        try {
            jdwp.start()
            jdwp.applyBreakpoints(breakpoints.lines, breakpoints.conditions)
            jdwp.resume()
        } catch (e: Exception) {
            val message = "连接 JDWP 失败：${e.message ?: "未知错误"}"
            runCatching { jdwp.disconnect(terminate = true) }
            sessionCloser?.invoke()
            sessionCloser = null
            fail(message)
        }
    }

    /**
     * 附加到已在监听的本机 JDWP 端口（不启动本地 JVM）。
     * 主要用于在电脑上验证调试器本身：由电脑端启动目标 JVM，再用 `adb reverse` 把端口映射进设备。
     */
    private suspend fun startJavaAttach(target: DebugTarget.Java) {
        val port = target.attachPort ?: return
        val socket = try {
            withContext(Dispatchers.IO) {
                Socket().apply { connect(InetSocketAddress("127.0.0.1", port), 10_000) }
            }
        } catch (e: Exception) {
            fail("连接 JDWP 端口 $port 失败：${e.message}")
            return
        }
        appendLog("已附加到 JDWP 端口 $port")
        val placeholder = ProcessStreams(
            ProcessRunner.Spec(command = listOf("/system/bin/true"), workDir = target.projectDir),
        )
        val session = JavaDebugLauncher.Session(
            process = placeholder,
            socket = socket,
            port = port,
            mainClass = target.mainClass.ifBlank { "attach" },
        )
        sessionCloser = { session.close() }
        val jdwp = JavaDebugSession(session, target.projectDir, attach = true)
        wire(jdwp)
        try {
            jdwp.start()
            jdwp.applyBreakpoints(breakpoints.lines, breakpoints.conditions)
            jdwp.resume()
        } catch (e: Exception) {
            val message = "附加 JDWP 失败：${e.message ?: "未知错误"}"
            runCatching { jdwp.disconnect(terminate = true) }
            sessionCloser?.invoke()
            sessionCloser = null
            fail(message)
        }
    }

    private suspend fun startNative(target: DebugTarget.Native) {
        val started = lldbDapLauncher.start(
            lldbDapPath = target.lldbDapPath,
            workDir = target.projectDir,
            onLog = { line -> appendLog(line) },
            onExit = { code -> scope.launch { onProcessExit("lldb-dap", code) } },
        )
        val session = started.getOrElse { error ->
            fail(error.message ?: "启动 lldb-dap 失败")
            return
        }
        sessionCloser = { session.close() }
        val client = DapClient()
        wire(client)
        client.attach(session.input, session.output, name = "lldb-dap")
        val launch = JSONObject().apply {
            put("program", target.program)
            put("args", JSONArray(target.args))
            put("cwd", target.projectDir.absolutePath)
            put("stopOnEntry", false)
            // Android 的 seccomp 不允许 personality(ADDR_NO_RANDOMIZE)，
            // lldb-dap 默认 disableASLR=true 会在启动前调它，报 "personality set failed: Invalid argument"。
            put("disableASLR", false)
            if (target.env.isNotEmpty()) {
                put("env", JSONArray(target.env.map { "${it.key}=${it.value}" }))
            }
        }
        val ok = client.initialize(
            clientName = "Android IDE",
            breakpoints = breakpoints.lines,
            conditions = breakpoints.conditions,
            adapterId = "lldb-dap",
            launch = launch,
        )
        if (!ok) {
            appendLog("初始化失败，见上方状态")
        } else {
            appendLog("调试已就绪：${target.program}")
        }
    }

    private suspend fun watchExit(process: ProcessStreams, name: String) {
        val exit = process.awaitExit(Long.MAX_VALUE / 2)
        onProcessExit(name, exit)
    }

    private suspend fun onProcessExit(name: String, exitCode: Int?) {
        if (_state.value !is DapState.Terminated && _state.value !is DapState.Failed) {
            _state.value = DapState.Terminated(exitCode)
            _frames.value = emptyList()
            _selectedFrameId.value = null
            appendLog("$name 进程已退出（exit=$exitCode）")
        }
    }

    private fun fail(message: String) {
        _state.value = DapState.Failed(message)
        appendLog(message)
    }

    fun stop() {
        scope.launch {
            val current = backend
            backend = null
            runCatching { current?.disconnect(terminate = true) }
            runCatching { sessionCloser?.invoke() }
            sessionCloser = null
            _state.value = DapState.Terminated(null)
            _frames.value = emptyList()
            _selectedFrameId.value = null
        }
    }

    fun resumeAll() = scope.launch { backend?.continueExecution(activeThreadId) }

    fun pause() = scope.launch { backend?.pause(activeThreadId) }

    fun stepOver() = scope.launch { backend?.stepOver(activeThreadId) }

    fun stepInto() = scope.launch { backend?.stepInto(activeThreadId) }

    fun stepOut() = scope.launch { backend?.stepOut(activeThreadId) }

    fun selectThread(threadId: Int) {
        activeThreadId = threadId
        scope.launch { loadFrames(threadId) }
    }

    fun selectFrame(frameId: Int) {
        activeFrameId = frameId
        _selectedFrameId.value = frameId
        scope.launch { loadVariables(frameId) }
    }

    fun evaluate(expression: String, onResult: (String?) -> Unit) {
        scope.launch { onResult(backend?.evaluate(expression, activeFrameId)) }
    }

    private suspend fun refreshAfterStop(threadId: Int?) {
        val target = backend ?: return
        val threads = target.threads()
        _threads.value = threads
        val selected = threadId ?: threads.firstOrNull()?.id
        activeThreadId = selected
        if (selected != null) loadFrames(selected)
    }

    private suspend fun loadFrames(threadId: Int) {
        val frames = backend?.stackTrace(threadId).orEmpty()
        _frames.value = frames
        val first = frames.firstOrNull()?.id
        activeFrameId = first
        _selectedFrameId.value = first
        if (first != null) loadVariables(first)
    }

    private suspend fun loadVariables(frameId: Int) {
        _variables.value = backend?.locals(frameId).orEmpty()
    }

    private fun appendOutput(category: String, text: String) {
        val prefix = when (category) {
            "stderr" -> "[stderr] "
            "console" -> "[console] "
            else -> ""
        }
        _output.value = (_output.value + (prefix + text).trimEnd()).takeLast(400)
    }

    /** 供调试前编译步骤输出（例如 javac 的报错）直接写入运行/调试输出区。 */
    fun appendOutputLine(line: String) {
        _output.value = (_output.value + line).takeLast(400)
    }

    private fun appendLog(line: String) {
        _log.value = (_log.value + line).takeLast(200)
    }

    fun clearLog() {
        _log.value = emptyList()
        _output.value = emptyList()
    }
}
