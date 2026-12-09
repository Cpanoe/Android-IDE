package com.cpanoe.androidide.services.lsp

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 一个打开的项目的语言服务器状态。
 *
 * 目前界面只用它做三件事：状态栏显示「智能提示：clangd 未安装」这类真实状态、
 * 把诊断画到编辑器里、给补全提供数据源。
 */
class LspManager(private val paths: ToolchainPaths) {

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    private val mutableStatus = MutableStateFlow("智能提示：未启动")
    val status: StateFlow<String> = mutableStatus

    private val mutableDiagnostics = MutableStateFlow<Map<String, List<LspDiagnostic>>>(emptyMap())
    val diagnostics: StateFlow<Map<String, List<LspDiagnostic>>> = mutableDiagnostics

    private var client: LspClient? = null

    /** 启动（或复用）当前项目的语言服务器；失败时状态里写清原因。 */
    suspend fun start(project: Project, projectDir: File): Boolean {
        val current = client
        if (current != null && current.state.value is LspClient.State.Ready) return true

        // 语言服务器也依赖 usr/tmp（jdtls 还要写 workspace），重装工具链后目录可能缺失。
        paths.ensureDirectories()
        val specResult = LspServers.forLanguage(project.language, paths, projectDir)
        val spec = specResult.getOrElse { error ->
            mutableStatus.value = "智能提示：" + (error.message ?: "语言服务器不可用").lineSequence().first()
            return false
        }

        val newClient = LspClient(spec, projectDir, paths.buildEnvironment())
        newClient.onLog = { line -> android.util.Log.d("LspManager", line) }
        newClient.onDiagnostics = { path, list ->
            mutableDiagnostics.value = mutableDiagnostics.value + (path to list)
        }
        client = newClient
        mutableStatus.value = "智能提示：正在启动 ${spec.displayName}…"

        val ok = newClient.start()
        mutableStatus.value = when (val state = newClient.state.value) {
            is LspClient.State.Ready -> "智能提示：${spec.displayName}"
            is LspClient.State.Failed -> "智能提示：" + state.message.lineSequence().first()
            else -> "智能提示：未启动"
        }
        return ok
    }

    fun didOpen(path: String, text: String) {
        client?.didOpen(path, text)
    }

    fun didChange(path: String, text: String) {
        client?.didChange(path, text)
    }

    fun didClose(path: String) {
        client?.didClose(path)
    }

    suspend fun completion(path: String, line: Int, character: Int): List<LspCompletionItem> =
        client?.completion(path, line, character).orEmpty()

    suspend fun definition(path: String, line: Int, character: Int): List<LspLocation> =
        client?.definition(path, line, character).orEmpty()

    suspend fun references(path: String, line: Int, character: Int): List<LspLocation> =
        client?.references(path, line, character).orEmpty()

    suspend fun stop() {
        client?.stop()
        client = null
        mutableStatus.value = "智能提示：已停止"
        mutableDiagnostics.value = emptyMap()
    }

    /** ViewModel 被回收时用（那里不能挂起）。 */
    fun stopAsync() {
        scope.launch { stop() }
    }
}
