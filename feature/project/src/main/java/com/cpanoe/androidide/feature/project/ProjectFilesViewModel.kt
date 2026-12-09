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
    val errorMessage: String? = null,
)

/**
 * 项目详情页：目前提供文件列表与只读预览。
 * 下一阶段会用 Sora Editor 替换右侧预览区，并接入 LSP。
 */
class ProjectFilesViewModel(
    private val repository: ProjectRepository,
    private val projectId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectScreenUiState())
    val uiState: StateFlow<ProjectScreenUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val project = withContext(Dispatchers.IO) { repository.findProject(projectId) }
            val entries = withContext(Dispatchers.IO) { repository.listEntries(projectId) }
            _uiState.update { it.copy(project = project, entries = entries) }
            entries.firstOrNull { !it.isDirectory }?.let { selectFile(it.path) }
        }
    }

    fun selectFile(path: String) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    repository.readFile(projectId, path)
                }
            }.onSuccess { content ->
                _uiState.update { it.copy(selectedPath = path, fileContent = content) }
            }.onFailure { error ->
                _uiState.update { it.copy(errorMessage = error.message ?: "读取文件失败") }
            }
        }
    }

    fun consumeError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    companion object {
        fun factory(repository: ProjectRepository, projectId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ProjectFilesViewModel(repository, projectId) }
            }
    }
}
