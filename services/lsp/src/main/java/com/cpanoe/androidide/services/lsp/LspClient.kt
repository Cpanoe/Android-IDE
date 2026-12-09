package com.cpanoe.androidide.services.lsp

import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
import com.cpanoe.androidide.services.protocol.JsonRpcConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * 一个语言服务器的客户端：负责启动进程、发 `initialize`、同步文档、收诊断、要补全。
 *
 * 状态机：Stopped → Starting → Ready；任何一步失败 → Failed(消息)，失败原因会原样展示给用户。
 */
class LspClient(
    private val spec: LspServerSpec,
    private val projectDir: File,
    private val env: Map<String, String>,
) {

    sealed interface State {
        data object Stopped : State
        data object Starting : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = mutableState

    /** 诊断回调用「绝对路径」做 key，UI 层不用关心 file:// URI。 */
    @Volatile
    var onDiagnostics: ((path: String, diagnostics: List<LspDiagnostic>) -> Unit)? = null

    @Volatile
    var onLog: ((String) -> Unit)? = null

    private var streams: ProcessStreams? = null
    private var connection: JsonRpcConnection? = null

    /** 文档版本号：LSP 要求每次 didChange 递增。 */
    private val versions = ConcurrentHashMap<String, Int>()
    private val openedPaths = ConcurrentHashMap.newKeySet<String>()

    suspend fun start(): Boolean {
        if (mutableState.value is State.Ready) return true
        mutableState.value = State.Starting

        val processStreams = ProcessStreams(
            ProcessRunner.Spec(
                command = spec.command,
                env = env,
                workDir = projectDir,
            )
        )
        val started = runCatching { processStreams.start() }
        if (started.isFailure) {
            val message = "启动 ${spec.displayName} 失败：${started.exceptionOrNull()?.message}"
            mutableState.value = State.Failed(message)
            onLog?.invoke(message)
            return false
        }
        streams = processStreams

        val stdin = processStreams.stdin
        val stdout = processStreams.stdout
        if (stdin == null || stdout == null) {
            mutableState.value = State.Failed("${spec.displayName} 没有可用的标准输入输出")
            return false
        }

        val conn = JsonRpcConnection(stdout, stdin, name = spec.id)
        conn.onLog = { onLog?.invoke("[${spec.id}] $it") }
        conn.onNotification = ::handleNotification
        conn.onClosed = { message ->
            if (mutableState.value !is State.Failed) mutableState.value = State.Failed(message)
        }
        conn.start()
        connection = conn

        // stderr 里是语言服务器自己的日志，单独读掉，避免管道写满卡死进程
        processStreams.stderr?.let { startStderrPump(it) }

        val initResult = conn.request("initialize", buildInitializeParams(), timeoutMs = 30_000L)
        if (initResult == null) {
            mutableState.value = State.Failed("${spec.displayName} 初始化超时（30s）或退出")
            stop()
            return false
        }
        conn.notify("initialized", JSONObject())
        mutableState.value = State.Ready
        onLog?.invoke("${spec.displayName} 已就绪")
        return true
    }

    fun didOpen(path: String, text: String) {
        val conn = connection ?: return
        if (!openedPaths.add(path)) {
            didChange(path, text)
            return
        }
        versions[path] = 1
        conn.notify(
            "textDocument/didOpen",
            JSONObject().put(
                "textDocument",
                JSONObject()
                    .put("uri", uriOf(path))
                    .put("languageId", spec.languageId)
                    .put("version", 1)
                    .put("text", text)
            )
        )
    }

    fun didChange(path: String, text: String) {
        val conn = connection ?: return
        val version = (versions[path] ?: 0) + 1
        versions[path] = version
        val params = JSONObject()
            .put("textDocument", JSONObject().put("uri", uriOf(path)).put("version", version))
            .put("contentChanges", JSONArray().put(JSONObject().put("text", text)))
        conn.notify("textDocument/didChange", params)
    }

    fun didClose(path: String) {
        val conn = connection ?: return
        if (openedPaths.remove(path)) {
            versions.remove(path)
            conn.notify("textDocument/didClose", JSONObject().put("textDocument", JSONObject().put("uri", uriOf(path))))
        }
    }

    suspend fun completion(path: String, line: Int, character: Int): List<LspCompletionItem> {
        val conn = connection ?: return emptyList()
        val result = conn.request(
            "textDocument/completion",
            JSONObject()
                .put("textDocument", JSONObject().put("uri", uriOf(path)))
                .put("position", JSONObject().put("line", line).put("character", character)),
            timeoutMs = 5_000L,
        ) ?: return emptyList()

        val items = when (result) {
            is JSONObject -> result.optJSONArray("items") ?: return emptyList()
            is JSONArray -> result
            else -> return emptyList()
        }
        val array = items
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val label = item.optString("label").ifEmpty { continue }
                add(
                    LspCompletionItem(
                        label = label,
                        detail = item.optString("detail").ifEmpty { null },
                        insertText = item.optString("insertText").ifEmpty { label },
                        kind = item.optString("kind").ifEmpty { null },
                    )
                )
            }
        }
    }

    /**
     * `textDocument/definition`：跳转到定义。
     *
     * 不同服务器返回的形状不一样：Location、Location[]、LocationLink[]，所以这里统一归一化成 [LspLocation]。
     */
    suspend fun definition(path: String, line: Int, character: Int): List<LspLocation> {
        val conn = connection ?: return emptyList()
        val result = conn.request(
            "textDocument/definition",
            positionParams(path, line, character),
            timeoutMs = 5_000L,
        ) ?: return emptyList()
        return parseLocations(result)
    }

    /** `textDocument/references`：查找引用。 */
    suspend fun references(path: String, line: Int, character: Int): List<LspLocation> {
        val conn = connection ?: return emptyList()
        val params = positionParams(path, line, character)
            .put("context", JSONObject().put("includeDeclaration", true))
        val result = conn.request("textDocument/references", params, timeoutMs = 8_000L)
            ?: return emptyList()
        return parseLocations(result)
    }

    private fun positionParams(path: String, line: Int, character: Int): JSONObject = JSONObject()
        .put("textDocument", JSONObject().put("uri", uriOf(path)))
        .put("position", JSONObject().put("line", line).put("character", character))

    private fun parseLocations(result: Any): List<LspLocation> {
        val array = when (result) {
            is JSONObject -> JSONArray().put(result)
            is JSONArray -> result
            else -> JSONArray(result.toString())
        }
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                // LocationLink 用 targetUri/targetRange，Location 用 uri/range
                val uri = item.optString("uri").ifEmpty { item.optString("targetUri") }
                val path = pathOf(uri) ?: continue
                val range = item.optJSONObject("range") ?: item.optJSONObject("targetRange") ?: continue
                val start = range.optJSONObject("start") ?: continue
                add(
                    LspLocation(
                        path = path,
                        line = start.optInt("line"),
                        character = start.optInt("character"),
                    )
                )
            }
        }
    }

    /** 优雅退出：先 shutdown，再 exit，最后杀进程。 */
    suspend fun stop() {
        val conn = connection
        connection = null
        runCatching {
            conn?.request("shutdown", null, timeoutMs = 2_000L)
            conn?.notify("exit", null)
        }
        conn?.close()
        streams?.destroy()
        streams = null
        openedPaths.clear()
        versions.clear()
        if (mutableState.value !is State.Failed) mutableState.value = State.Stopped
    }

    private fun handleNotification(method: String, params: JSONObject?) {
        when (method) {
            "textDocument/publishDiagnostics" -> {
                if (params == null) return
                val uri = params.optString("uri")
                val path = pathOf(uri) ?: return
                val array = params.optJSONArray("diagnostics") ?: JSONArray()
                val list = mutableListOf<LspDiagnostic>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val range = item.optJSONObject("range") ?: continue
                    val start = range.optJSONObject("start") ?: continue
                    val end = range.optJSONObject("end") ?: continue
                    list += LspDiagnostic(
                        line = start.optInt("line"),
                        startCharacter = start.optInt("character"),
                        endCharacter = end.optInt("character"),
                        severity = item.optInt("severity", LspSeverity.ERROR),
                        message = item.optString("message"),
                        source = item.optString("source").ifEmpty { null },
                    )
                }
                android.util.Log.d("LspClient", "诊断 $path: ${list.size} 条")
                onDiagnostics?.invoke(path, list)
            }
            "window/logMessage", "window/showMessage" -> {
                val message = params?.optString("message").orEmpty()
                if (message.isNotEmpty()) onLog?.invoke("[${spec.id}] $message")
            }
            else -> Unit
        }
    }

    private fun startStderrPump(errorStream: InputStream) {
        Thread({
            runCatching {
                errorStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    if (line.isNotBlank()) onLog?.invoke("[${spec.id}] $line")
                }
            }
        }, "${spec.id}-stderr").apply {
            isDaemon = true
            start()
        }
    }

    private fun buildInitializeParams(): JSONObject {
        val rootUri = uriOf(projectDir.absolutePath)
        return JSONObject()
            .put("processId", android.os.Process.myPid())
            .put("clientInfo", JSONObject().put("name", "Android-IDE").put("version", "0.1.0"))
            .put("rootUri", rootUri)
            .put("rootPath", projectDir.absolutePath)
            .put(
                "workspaceFolders",
                JSONArray().put(JSONObject().put("uri", rootUri).put("name", projectDir.name))
            )
            .put(
                "capabilities",
                JSONObject()
                    .put(
                        "textDocument",
                        JSONObject()
                            .put(
                                "synchronization",
                                JSONObject().put("didSave", false).put("dynamicRegistration", false)
                            )
                            .put(
                                "completion",
                                JSONObject()
                                    .put("dynamicRegistration", false)
                                    .put(
                                        "completionItem",
                                        JSONObject().put("snippetSupport", false).put("documentationFormat", JSONArray().put("plaintext"))
                                    )
                                    .put(
                                        "completionItemKind",
                                        JSONObject().put("valueSet", JSONArray().apply { for (i in 1..25) put(i) })
                                    )
                            )
                            .put("publishDiagnostics", JSONObject().put("relatedInformation", false))
                    )
                    .put(
                        "workspace",
                        JSONObject().put(
                            "workspaceFolders",
                            true
                        ).put("configuration", true)
                    )
            )
            .apply { spec.initializationOptions?.let { put("initializationOptions", it) } }
    }

    private companion object {
        fun uriOf(path: String): String = File(path).toURI().toString()

        fun pathOf(uri: String): String? = runCatching { File(URI(uri)).absolutePath }.getOrNull()
    }
}
