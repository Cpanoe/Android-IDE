package com.cpanoe.androidide.feature.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectEntry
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

data class ProjectScreenUiState(
    val project: Project? = null,
    val entries: List<ProjectEntry> = emptyList(),
    val openFiles: List<OpenFile> = emptyList(),
    val activePath: String? = null,
    val consoleVisible: Boolean = false,
    val errorMessage: String? = null,
) {
    val activeFile: OpenFile? get() = openFiles.firstOrNull { it.path == activePath }
}

/**
 * 项目页的状态：文件树、多标签编辑、自动保存、控制台显隐。
 *
 * 自动保存策略：停止输入 [AUTO_SAVE_DELAY_MS] 毫秒后写盘，切换文件/关闭标签时立刻写盘。
 */
class ProjectFilesViewModel(
    private val repository: ProjectRepository,
    private val projectId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(ProjectScreenUiState())
    val state: StateFlow<ProjectScreenUiState> = _state.asStateFlow()

    private val saveJobs = mutableMapOf<String, Job>()

    init {
        load()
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
    }

    fun saveNow() {
        val current = _state.value
        val path = current.activePath ?: return
        val file = current.openFiles.firstOrNull { it.path == path } ?: return
        saveJobs[path]?.cancel()
        viewModelScope.launch { persist(path, file.content) }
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

        fun factory(repository: ProjectRepository, projectId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ProjectFilesViewModel(repository, projectId) }
            }
    }
}
