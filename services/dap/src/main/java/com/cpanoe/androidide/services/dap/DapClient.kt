package com.cpanoe.androidide.services.dap

import android.util.Log
import com.cpanoe.androidide.services.protocol.JsonRpcConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * 最小可用的 DAP（Debug Adapter Protocol）客户端。
 *
 * 报文分帧和序号管理与 LSP 完全一致（`Content-Length` 头 + JSON body），
 * 差别只在字段名：请求参数叫 `arguments`，响应和事件体叫 `body`。
 * 这些差异通过 [JsonRpcConnection] 的构造参数处理，不重复实现传输层。
 */
class DapClient(
    initialState: DapState = DapState.Stopped,
) : DebugBackend {
    override var onState: ((DapState) -> Unit)? = null
    override var onOutput: ((category: String, text: String) -> Unit)? = null
    var onStopped: ((reason: String, threadId: Int?) -> Unit)? = null
    var onContinued: ((threadId: Int?) -> Unit)? = null
    override var onLog: ((String) -> Unit)? = null

    private var connection: JsonRpcConnection? = null
    private var state: DapState = initialState
    private val initialized = CompletableDeferred<Unit>()

    private fun setState(next: DapState) {
        state = next
        onState?.invoke(next)
    }

    fun currentState(): DapState = state

    /** 接上一个已经准备好的双向流（stdio 或 socket 均可）。 */
    fun attach(input: InputStream, output: OutputStream, name: String = "dap") {
        val conn = JsonRpcConnection(
            input = input,
            output = output,
            name = name,
            paramsKey = "arguments",
            resultKey = "body",
            eventKey = "body",
            // DAP 的响应没有 id 字段，用它自己提供的 request_seq 回指请求。
            responseIdKey = "request_seq",
            // DAP 的请求用 seq 标识自己，Adapter 会把它回填到 request_seq。
            requestIdKey = "seq",
            // DAP 的消息必须带外层 type，否则 Adapter 直接不理。
            requestType = "request",
            // DAP 用 command 字段表示要执行什么（LSP 是 method）。
            commandKey = "command",
        )
        connection = conn
        conn.onNotification = ::handleNotification
        conn.onClosed = {
            if (state !is DapState.Terminated && state !is DapState.Failed) {
                setState(DapState.Terminated(null))
            }
        }
        conn.onLog = { line -> onLog?.invoke(line) }
        conn.start()
        setState(DapState.Starting("调试连接已建立"))
    }

    fun close() {
        connection?.close()
        connection = null
    }

    suspend fun request(command: String, arguments: JSONObject?, timeoutMs: Long = 15_000L): JSONObject? {
        val conn = connection ?: run {
            onLog?.invoke("调试尚未连接，忽略命令 $command")
            return null
        }
        // DAP 的响应体（body）永远是对象，所以这里收窄成 JSONObject
        return conn.request(command, arguments, timeoutMs) as? JSONObject
    }

    /**
     * 握手：initialize → 等 initialized 事件 → attach → setBreakpoints → configurationDone。
     *
     * 注意 attach：debugpy（以及多数 DAP 适配器）规定 configurationDone 只能在
     * launch / attach 请求的处理过程中发出，否则会回
     * “"configurationDone" is only allowed during handling of a "launch" or an "attach" request”。
     * 我们是用 `--listen --wait-for-client` 起进程再连上去的，所以在客户端侧对应的是 attach。
     */
    suspend fun initialize(
        clientName: String,
        breakpoints: Map<String, Set<Int>>,
        conditions: Map<String, Map<Int, String>> = emptyMap(),
        adapterId: String = "debugpy",
        launch: JSONObject? = null,
    ): Boolean {
        val args = JSONObject().apply {
            put("clientID", "android-ide")
            put("clientName", clientName)
            put("adapterID", adapterId)
            put("pathFormat", "path")
            put("linesStartAt1", true)
            put("columnsStartAt1", true)
            put("supportsVariableType", true)
            put("supportsRunInTerminalRequest", false)
        }
        val result = request("initialize", args, timeoutMs = 20_000L)
            ?: return fail("initialize 没有响应")
        val capabilities = result.optJSONObject("capabilities")
        onLog?.invoke("调试适配器能力：${capabilities?.keys()?.asSequence()?.joinToString(",") ?: "未知"}")
        withTimeoutOrNull(5_000L) { initialized.await() }
        if (launch == null) {
            // debugpy 的 attach：给出 connect 段（本地 socket 已连上，端口无关紧要）
            val attachArgs = JSONObject().apply {
                put("connect", JSONObject())
                put("justMyCode", false)
            }
            val attached = request("attach", attachArgs, timeoutMs = 20_000L)
            if (attached == null) {
                onLog?.invoke("attach 没有响应，仍继续尝试配置断点")
            }
            applyBreakpoints(breakpoints, conditions)
            configurationDone()
        } else {
            // lldb-dap 的 launch 请求要等 configurationDone 之后才会返回，
            // 所以这里并发发出 launch、紧接着下断点并 configurationDone，最后再收 launch 的结果。
            var launched = false
            coroutineScope {
                val launchResult = async { request("launch", launch, timeoutMs = 30_000L) }
                applyBreakpoints(breakpoints, conditions)
                configurationDone()
                launched = launchResult.await() != null
            }
            if (!launched) {
                fail("launch 请求失败（详见上方日志）")
                return false
            }
        }
        setState(DapState.Running("已开始调试"))
        return true
    }

    override suspend fun applyBreakpoints(
        breakpoints: Map<String, Set<Int>>,
        conditions: Map<String, Map<Int, String>>,
    ) {
        breakpoints.forEach { (path, lines) ->
            val args = JSONObject().apply {
                put(
                    "source",
                    JSONObject().apply {
                        put("name", path.substringAfterLast('/'))
                        put("path", path)
                    },
                )
                put(
                    "breakpoints",
                    JSONArray().apply {
                        lines.sorted().forEach { line ->
                            val item = JSONObject().put("line", line)
                            // 条件断点：只有表达式为 true 时才停（debugpy 支持）
                            conditions[path]?.get(line)?.let { condition -> item.put("condition", condition) }
                            put(item)
                        }
                    },
                )
                put("sourceModified", false)
            }
            val response = request("setBreakpoints", args, 10_000L)
            val verified = response?.optJSONArray("breakpoints")
            if (verified != null) {
                onLog?.invoke("${path.substringAfterLast('/')}：${verified.length()} 个断点已提交")
            }
        }
    }

    suspend fun configurationDone() {
        request("configurationDone", JSONObject(), 10_000L)
    }

    override suspend fun threads(): List<DapThread> {
        val response = request("threads", JSONObject(), 10_000L) ?: return emptyList()
        val array = response.optJSONArray("threads") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(DapThread(item.optInt("id"), item.optString("name", "线程 ${item.optInt("id")}")))
            }
        }
    }

    override suspend fun stackTrace(threadId: Int): List<DapStackFrame> {
        val args = JSONObject().put("threadId", threadId).put("startFrame", 0).put("levels", 50)
        val response = request("stackTrace", args, 10_000L) ?: return emptyList()
        val array = response.optJSONArray("stackFrames") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    DapStackFrame(
                        id = item.optInt("id"),
                        name = item.optString("name", "<unknown>"),
                        sourcePath = item.optJSONObject("source")?.optString("path"),
                        line = item.optInt("line", 1),
                        column = item.optInt("column", 1),
                    ),
                )
            }
        }
    }

    suspend fun scopes(frameId: Int): List<DapScope> {
        val response = request("scopes", JSONObject().put("frameId", frameId), 10_000L) ?: return emptyList()
        val array = response.optJSONArray("scopes") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    DapScope(
                        name = item.optString("name", "scope"),
                        variablesReference = item.optInt("variablesReference"),
                        expensive = item.optBoolean("expensive", false),
                    ),
                )
            }
        }
    }

    suspend fun variables(reference: Int): List<DapVariable> {
        val response = request("variables", JSONObject().put("variablesReference", reference), 10_000L)
            ?: return emptyList()
        val array = response.optJSONArray("variables") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    DapVariable(
                        name = item.optString("name", ""),
                        value = item.optString("value", ""),
                        type = item.optString("type").ifBlank { null },
                        variablesReference = item.optInt("variablesReference"),
                    ),
                )
            }
        }
    }

    override suspend fun evaluate(expression: String, frameId: Int?): String? {
        val args = JSONObject().apply {
            put("expression", expression)
            put("context", "repl")
            if (frameId != null) put("frameId", frameId)
        }
        val response = request("evaluate", args, 10_000L) ?: return null
        return response.optString("result").ifBlank { null }
    }

    override suspend fun locals(frameId: Int): List<DapVariable> {
        val scopes = scopes(frameId)
        val collected = mutableListOf<DapVariable>()
        scopes.filterNot { it.expensive }.forEach { scope ->
            collected += variables(scope.variablesReference)
        }
        return collected
    }

    override suspend fun continueExecution(threadId: Int?) = runCommand("continue", threadId)

    override suspend fun pause(threadId: Int?) = runCommand("pause", threadId)

    override suspend fun stepOver(threadId: Int?) = runCommand("next", threadId)

    override suspend fun stepInto(threadId: Int?) = runCommand("stepIn", threadId)

    override suspend fun stepOut(threadId: Int?) = runCommand("stepOut", threadId)

    private suspend fun runCommand(command: String, threadId: Int?) {
        val args = JSONObject()
        if (threadId != null) args.put("threadId", threadId)
        request(command, args, 10_000L)
    }

    override suspend fun disconnect(terminate: Boolean) {
        request("disconnect", JSONObject().put("terminateDebuggee", terminate), 5_000L)
        close()
        setState(DapState.Terminated(null))
    }

    private fun fail(message: String): Boolean {
        setState(DapState.Failed(message))
        return false
    }

    private fun handleNotification(method: String, params: JSONObject?) {
        if (params == null) {
            onLog?.invoke("调试事件（无参数）：$method")
            if (method == "initialized") initialized.complete(Unit)
            return
        }
        when (method) {
            "initialized" -> initialized.complete(Unit)
            "stopped" -> {
                val reason = params.optString("reason", "暂停")
                val threadId = params.optInt("threadId").takeIf { it > 0 }
                setState(DapState.Paused(reason, threadId))
                onStopped?.invoke(reason, threadId)
            }
            "continued" -> {
                setState(DapState.Running("继续运行中"))
                onContinued?.invoke(params.optInt("threadId").takeIf { it > 0 })
            }
            "output" -> {
                val category = params.optString("category", "stdout")
                // telemetry 是 debugpy 自己的版本信息，不属于程序输出
                if (category != "telemetry") {
                    onOutput?.invoke(category, params.optString("output"))
                }
            }
            "terminated" -> setState(DapState.Terminated(null))
            "exited" -> setState(DapState.Terminated(params.optInt("exitCode").takeIf { params.has("exitCode") }))
            "thread" -> Log.d(TAG, "thread event: ${params.optString("reason")}")
            else -> onLog?.invoke("调试事件：$method")
        }
    }

    companion object {
        private const val TAG = "DapClient"
    }
}
