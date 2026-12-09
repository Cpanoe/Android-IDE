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

data class ProjectScreenUiState(
    val project: Project? = null,
    val entries: List<ProjectEntry> = emptyList(),
    val selectedPath: String? = null,
    val fileContent: String = "",
    val isDirty: Boolean = false,
    val savedAt: Long? = null,
    val errorMessage: String? = null,
)

/**
 * 项目详情页：文件树 + 编辑器内容。
 *
 * 编辑内容在这个 ViewModel 里是"唯一真相"：编辑器把每次变化抛上来，
 * 这里做 500ms 防抖后落盘，切换文件/离开页面前会立即冲刷一次，避免丢改动。
 */
class ProjectFilesViewModel(
    private val repository: ProjectRepository,
    private val projectId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectScreenUiState())
    val uiState: StateFlow<ProjectScreenUiState> = _uiState.asStateFlow()

    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            val project = withContext(Dispatchers.IO) { repository.findProject(projectId) }
            val entries = withContext(Dispatchers.IO) { repository.listEntries(projectId) }
            _uiState.update { it.copy(project = project, entries = entries) }
            entries.firstOrNull { !it.isDirectory }?.let { selectFile(it.path) }
        }
    }

    fun selectFile(path: String) {
        val current = _uiState.value
        if (current.isDirty) {
            current.selectedPath?.let { flushSave(it, current.fileContent) }
        }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { repository.readFile(projectId, path) }
            }.onSuccess { content ->
                _uiState.update {
                    it.copy(
                        selectedPath = path,
                        fileContent = content,
                        isDirty = false,
                        savedAt = null,
                    )
                }
            }.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message ?: "读取文件失败") }
            }
        }
    }

    /** 编辑器内容变化：先更新界面，再防抖保存。 */
    fun onContentChanged(text: String) {
        val path = _uiState.value.selectedPath ?: return
        if (text == _uiState.value.fileContent) return
        _uiState.update { it.copy(fileContent = text, isDirty = true) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(AUTO_SAVE_DELAY_MS)
            persist(path, text)
        }
    }

    /** 手动保存（顶部按钮）：取消待执行的防抖任务，立刻落盘。 */
    fun saveNow() {
        val state = _uiState.value
        val path = state.selectedPath ?: return
        saveJob?.cancel()
        flushSave(path, state.fileContent)
    }

    fun consumeError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun flushSave(path: String, text: String) {
        viewModelScope.launch { persist(path, text) }
    }

    private suspend fun persist(path: String, text: String) {
        runCatching {
            withContext(Dispatchers.IO) { repository.writeFile(projectId, path, text) }
        }.onSuccess {
            _uiState.update { state ->
                if (state.selectedPath == path) {
                    state.copy(isDirty = false, savedAt = System.currentTimeMillis())
                } else {
                    state
                }
            }
        }.onFailure { error ->
            _uiState.update { it.copy(errorMessage = error.message ?: "保存文件失败") }
        }
    }

    companion object {
        private const val AUTO_SAVE_DELAY_MS = 500L

        fun factory(repository: ProjectRepository, projectId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ProjectFilesViewModel(repository, projectId) }
            }
    }
}
