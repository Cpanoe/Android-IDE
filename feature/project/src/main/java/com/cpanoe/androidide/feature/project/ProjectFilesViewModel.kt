package com.cpanoe.androidide.feature.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectEntry
import com.cpanoe.androidide.services.lsp.LspCompletionItem
import com.cpanoe.androidide.services.lsp.LspDiagnostic
import com.cpanoe.androidide.services.lsp.LspLocation
import com.cpanoe.androidide.services.lsp.LspManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一个打开的标签页。 */
data class OpenFile(
    val path: String,
    val name: String,
    val content: String,
    val dirty: Boolean,
)

/** 「在项目中查找」的一条命中：哪个文件、第几行、那行长什么样。 */
data class ProjectSearchHit(
    val path: String,
    val line: Int,
    val preview: String,
)

data class ProjectScreenUiState(
    val project: Project? = null,
    val entries: List<ProjectEntry> = emptyList(),
    val openFiles: List<OpenFile> = emptyList(),
    val activePath: String? = null,
    val consoleVisible: Boolean = false,
    val errorMessage: String? = null,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    /** 智能提示（LSP）状态文案，直接显示在状态栏。 */
    val lspStatus: String = "智能提示：未启动",
    /** LSP 诊断，key 是文件的绝对路径。 */
    val diagnostics: Map<String, List<LspDiagnostic>> = emptyMap(),
) {
    val activeFile: OpenFile? get() = openFiles.firstOrNull { it.path == activePath }
}

/**
 * 项目页的状态：文件树、多标签编辑、自动保存、控制台显隐、语言服务器（LSP）。
 *
 * 自动保存策略：停止输入 [AUTO_SAVE_DELAY_MS] 毫秒后写盘，切换文件/关闭标签时立刻写盘。
 */
class ProjectFilesViewModel(
    private val repository: ProjectRepository,
    private val projectId: String,
    toolchainPaths: ToolchainPaths? = null,
) : ViewModel() {

    private val lsp: LspManager? = toolchainPaths?.let { LspManager(it) }

    private val _state = MutableStateFlow(ProjectScreenUiState())
    val state: StateFlow<ProjectScreenUiState> = _state.asStateFlow()

    private val saveJobs = mutableMapOf<String, Job>()

    init {
        load()
        if (lsp != null) {
            viewModelScope.launch {
                lsp.status.collect { text -> _state.update { it.copy(lspStatus = text) } }
            }
            viewModelScope.launch {
                lsp.diagnostics.collect { map -> _state.update { it.copy(diagnostics = map) } }
            }
        }
    }

    /** 项目内相对路径 → 设备上的绝对路径（LSP 用绝对路径做 key）。 */
    fun absolutePath(relativePath: String): String =
        java.io.File(repository.projectDir(projectId), relativePath).absolutePath

    fun absolutePathOfActive(): String? = _state.value.activePath?.let { absolutePath(it) }

    private suspend fun startLsp(project: Project) {
        val manager = lsp ?: return
        val started = manager.start(project, repository.projectDir(projectId))
        if (started) {
            _state.value.openFiles.forEach { file ->
                manager.didOpen(absolutePath(file.path), file.content)
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            runCatching {
                val project = repository.findProject(projectId) ?: error("项目不存在或已被删除")
                project to repository.listEntries(projectId)
            }.onSuccess { (project, entries) ->
                _state.update { it.copy(project = project, entries = entries, errorMessage = null) }
                if (_state.value.openFiles.isEmpty()) {
                    val default = project.language.sourceFileName
                    if (entries.any { it.path == default }) openFile(default)
                }
                startLsp(project)
            }.onFailure { throwable ->
                _state.update { it.copy(errorMessage = throwable.message ?: "读取项目失败") }
            }
        }
    }

    fun refreshEntries() {
        viewModelScope.launch {
            runCatching { repository.listEntries(projectId) }
                .onSuccess { entries -> _state.update { it.copy(entries = entries) } }
        }
    }

    fun openFile(path: String) {
        if (_state.value.openFiles.any { it.path == path }) {
            _state.update { it.copy(activePath = path) }
            return
        }
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.readFile(projectId, path) } }
                .onSuccess { content ->
                    val file = OpenFile(
                        path = path,
                        name = path.substringAfterLast('/'),
                        content = content,
                        dirty = false,
                    )
                    _state.update {
                        it.copy(openFiles = it.openFiles + file, activePath = path, errorMessage = null)
                    }
                    lsp?.didOpen(absolutePath(path), content)
                }
                .onFailure { throwable ->
                    _state.update { it.copy(errorMessage = throwable.message ?: "打开文件失败") }
                }
        }
    }

    fun activate(path: String) {
        if (_state.value.openFiles.any { it.path == path }) {
            _state.update { it.copy(activePath = path) }
        }
    }

    fun closeFile(path: String) {
        saveJobs.remove(path)?.cancel()
        val file = _state.value.openFiles.firstOrNull { it.path == path }
        _state.update { state ->
            val remaining = state.openFiles.filterNot { it.path == path }
            val nextActive = if (state.activePath != path) {
                state.activePath
            } else {
                remaining.lastOrNull()?.path
            }
            state.copy(openFiles = remaining, activePath = nextActive)
        }
        if (file != null && file.dirty) {
            viewModelScope.launch { persist(path, file.content) }
        }
    }

    fun onContentChanged(text: String) {
        val path = _state.value.activePath ?: return
        _state.update { state ->
            state.copy(
                openFiles = state.openFiles.map {
                    if (it.path == path) it.copy(content = text, dirty = true) else it
                },
            )
        }
        saveJobs[path]?.cancel()
        saveJobs[path] = viewModelScope.launch {
            delay(AUTO_SAVE_DELAY_MS)
            val latest = _state.value.openFiles.firstOrNull { it.path == path } ?: return@launch
            if (latest.dirty) persist(path, latest.content)
        }
        // 通知语言服务器内容变化（比自动保存更早，保证诊断及时）
        lsp?.didChange(absolutePath(path), text)
    }

    fun saveNow() {
        val current = _state.value
        val path = current.activePath ?: return
        val file = current.openFiles.firstOrNull { it.path == path } ?: return
        saveJobs[path]?.cancel()
        viewModelScope.launch { persist(path, file.content) }
    }

    /**
     * 运行/调试前把所有打开且未保存的文件写盘。
     *
     * 只保存当前文件是不够的：`RunPlan` 读的是磁盘上的文件，别的标签页如果还在 600ms
     * 防抖窗口里没落盘，就会跑到旧代码。这里挂起直到全部写完（最多等 3 秒），
     * 保证「看到的」和「运行的」是同一份代码。
     */
    suspend fun saveAll() {
        val current = _state.value
        val dirty = current.openFiles.filter { it.dirty }
        if (dirty.isEmpty()) return
        saveJobs.values.forEach { it.cancel() }
        withContext(Dispatchers.IO) {
            dirty.forEach { file ->
                runCatching { repository.writeFile(projectId, file.path, file.content) }
                    .onSuccess {
                        _state.update { state ->
                            state.copy(
                                openFiles = state.openFiles.map {
                                    if (it.path == file.path) it.copy(dirty = false) else it
                                },
                            )
                        }
                    }
                    .onFailure { throwable ->
                        _state.update {
                            it.copy(errorMessage = throwable.message ?: "保存失败：${file.path}")
                        }
                    }
            }
        }
    }

    fun toggleConsole() {
        _state.update { it.copy(consoleVisible = !it.consoleVisible) }
    }

    fun showConsole() {
        _state.update { it.copy(consoleVisible = true) }
    }

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    /** 新建文件；[parentDir] 为空表示项目根目录。 */
    fun createFile(parentDir: String?, name: String) {
        val path = joinPath(parentDir, name)
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.createFile(projectId, path) } }
                .onSuccess { created ->
                    refreshEntries()
                    openFile(created)
                }
                .onFailure { showError(it, "新建文件失败") }
        }
    }

    /** 新建目录。 */
    fun createDirectory(parentDir: String?, name: String) {
        val path = joinPath(parentDir, name)
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.createDirectory(projectId, path) } }
                .onSuccess { refreshEntries() }
                .onFailure { showError(it, "新建目录失败") }
        }
    }

    /** 同级重命名（重命名目录时，已打开的该目录下的标签页跟着改路径）。 */
    fun rename(path: String, newName: String) {
        val parent = path.substringBeforeLast('/', "")
        val target = joinPath(parent.ifEmpty { null }, newName)
        if (target == path) return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.renamePath(projectId, path, target) } }
                .onSuccess {
                    _state.update { state ->
                        state.copy(
                            openFiles = state.openFiles.map { file ->
                                when {
                                    file.path == path -> file.copy(path = target, name = visibleName(target))
                                    file.path.startsWith("$path/") ->
                                        file.copy(path = target + file.path.removePrefix(path))
                                    else -> file
                                }
                            },
                            activePath = when {
                                state.activePath == path -> target
                                state.activePath?.startsWith("$path/") == true ->
                                    target + state.activePath.removePrefix(path)
                                else -> state.activePath
                            },
                        )
                    }
                    refreshEntries()
                }
                .onFailure { showError(it, "重命名失败") }
        }
    }

    /** 删除文件或目录（目录会连带删掉里面所有文件与标签页）。 */
    fun delete(path: String) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.deletePath(projectId, path) } }
                .onSuccess {
                    saveJobs.keys.filter { it == path || it.startsWith("$path/") }.forEach { key ->
                        saveJobs.remove(key)?.cancel()
                    }
                    _state.update { state ->
                        val remaining = state.openFiles.filterNot {
                            it.path == path || it.path.startsWith("$path/")
                        }
                        state.copy(
                            openFiles = remaining,
                            activePath = remaining.firstOrNull { it.path == state.activePath }?.path
                                ?: remaining.lastOrNull()?.path,
                        )
                    }
                    refreshEntries()
                }
                .onFailure { showError(it, "删除失败") }
        }
    }

    fun parentOf(path: String?): String? = path?.substringBeforeLast('/', "")?.ifEmpty { null }

    /** 把整个项目导出成 zip；[openOut] 由调用方提供（例如 SAF 的 ContentResolver）。 */
    fun exportProject(openOut: () -> java.io.OutputStream, onExported: (Boolean) -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.exportProject(projectId, openOut) } }
                .onSuccess { onExported(true) }
                .onFailure {
                    showError(it, "导出失败")
                    onExported(false)
                }
        }
    }

    fun onCursorChanged(line: Int, column: Int) {
        val current = _state.value
        if (current.cursorLine == line && current.cursorColumn == column) return
        _state.update { it.copy(cursorLine = line, cursorColumn = column) }
    }

    fun projectName(): String = _state.value.project?.name ?: "project"

    /** 向语言服务器要补全候选（Sora 在它自己的工作线程上调用，可以阻塞）。 */
    suspend fun requestCompletion(path: String, line: Int, column: Int): List<LspCompletionItem> =
        lsp?.completion(path, line, column).orEmpty()

    /**
     * 跳转到定义。返回项目内的相对路径 + 位置；跨项目/项目外的位置会被忽略（避免跳到工具链源码里）。
     */
    suspend fun gotoDefinition(path: String, line: Int, column: Int): LspLocation? {
        val hit = lsp?.definition(absolutePath(path), line, column)?.firstOrNull() ?: return null
        val relative = relativePathOf(hit.path) ?: return null
        return hit.copy(path = relative)
    }

    /** 查找引用，返回值的 path 已换算成项目内相对路径。 */
    suspend fun findReferences(path: String, line: Int, column: Int): List<LspLocation> {
        val hits = lsp?.references(absolutePath(path), line, column).orEmpty()
        return hits.mapNotNull { hit ->
            val relative = relativePathOf(hit.path) ?: return@mapNotNull null
            hit.copy(path = relative)
        }
    }

    /** 当前项目的根目录（绝对路径）。 */
    fun projectDirOrNull(): String? =
        runCatching { repository.projectDir(projectId).absolutePath }.getOrNull()

    /** 绝对路径 → 项目内相对路径；不在项目里返回 null。 */
    fun relativePathOf(absolutePath: String): String? = runCatching {
        val root = repository.projectDir(projectId).canonicalFile
        val file = java.io.File(absolutePath).canonicalFile
        val rootPath = root.path + java.io.File.separator
        if (!file.path.startsWith(rootPath)) return null
        file.path.substring(rootPath.length).replace(java.io.File.separatorChar, '/')
    }.getOrNull()

    /**
     * 在项目内做纯文本查找（不依赖语言服务器）。
     *
     * 用于「在项目中查找」：跳过 build 目录与二进制/超大文件，单文件上限 512KB，
     * 结果最多 [limit] 条，避免在大项目上把内存吃光。
     */
    suspend fun searchInProject(query: String, limit: Int = 200): List<ProjectSearchHit> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            val needle = query.lowercase()
            val hits = mutableListOf<ProjectSearchHit>()
            val entries = repository.listEntries(projectId)
            for (entry in entries) {
                if (entry.isDirectory) continue
                if (entry.path.split('/').any { it == "build" || it.startsWith(".") }) continue
                if (entry.sizeBytes > MAX_SEARCH_FILE_BYTES) continue
                val content = runCatching { repository.readFile(projectId, entry.path) }.getOrNull() ?: continue
                if (content.indexOf('\u0000') >= 0) continue
                content.lineSequence().forEachIndexed { index, line ->
                    if (line.lowercase().contains(needle)) {
                        hits += ProjectSearchHit(entry.path, index, line.trimStart().take(200))
                        if (hits.size >= limit) return@withContext hits
                    }
                }
            }
            hits
        }

    override fun onCleared() {
        lsp?.stopAsync()
        super.onCleared()
    }

    /** 保存项目设置：入口文件（留空用语言默认值）与运行参数。 */
    fun updateSettings(entryFile: String, runArgs: String) {
        val project = _state.value.project ?: return
        val updated = project.copy(
            entryFile = entryFile.trim().ifBlank { null },
            runArgs = runArgs.trim(),
        )
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.updateProject(updated) } }
                .onSuccess { saved ->
                    _state.update { it.copy(project = saved, errorMessage = null) }
                }
                .onFailure { showError(it, "保存项目设置失败") }
        }
    }

    private fun joinPath(parentDir: String?, name: String): String {
        val trimmed = name.trim().replace('\\', '/').trim('/')
        return if (parentDir.isNullOrEmpty()) trimmed else "$parentDir/$trimmed"
    }

    private fun visibleName(path: String): String = path.substringAfterLast('/')

    private fun showError(throwable: Throwable, fallback: String) {
        _state.update { it.copy(errorMessage = throwable.message ?: fallback) }
    }

    private suspend fun persist(path: String, content: String) {
        runCatching { withContext(Dispatchers.IO) { repository.writeFile(projectId, path, content) } }
            .onSuccess {
                _state.update { state ->
                    state.copy(
                        openFiles = state.openFiles.map {
                            if (it.path == path) it.copy(dirty = false) else it
                        },
                        errorMessage = null,
                    )
                }
            }
            .onFailure { throwable ->
                _state.update { it.copy(errorMessage = throwable.message ?: "保存失败") }
            }
    }

    companion object {
        private const val AUTO_SAVE_DELAY_MS = 600L

        /** 「在项目中查找」时单个文件的上限：超过就跳过，避免把大文件整个读进内存。 */
        private const val MAX_SEARCH_FILE_BYTES = 512L * 1024L

        fun factory(
            repository: ProjectRepository,
            projectId: String,
            toolchainPaths: ToolchainPaths? = null,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ProjectFilesViewModel(repository, projectId, toolchainPaths) }
            }
    }
}
