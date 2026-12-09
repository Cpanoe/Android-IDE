package com.cpanoe.androidide.feature.project

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProjectListUiState(
    val isLoading: Boolean = true,
    val projects: List<Project> = emptyList(),
    val errorMessage: String? = null,
)

class ProjectListViewModel(private val repository: ProjectRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectListUiState())
    val uiState: StateFlow<ProjectListUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val projects = withContext(Dispatchers.IO) { repository.listProjects() }
            _uiState.update { it.copy(isLoading = false, projects = projects) }
        }
    }

    fun createProject(name: String, language: ProjectLanguage, onCreated: (Project) -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repository.createProject(name, language) } }
                .onSuccess { project ->
                    _uiState.update { state -> state.copy(projects = state.projects + project) }
                    onCreated(project)
                }
                .onFailure { error ->
                    _uiState.update { it.copy(errorMessage = error.message ?: "创建项目失败") }
                }
        }
    }

    fun deleteProject(project: Project) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.deleteProject(project.id) }
            _uiState.update { state -> state.copy(projects = state.projects.filterNot { it.id == project.id }) }
        }
    }

    /**
     * 导入 zip。[openStream] 在 IO 线程里调用，调用方负责从 SAF / 文件系统拿流。
     */
    fun importProject(displayName: String, openStream: () -> java.io.InputStream, onImported: (Project) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            runCatching { withContext(Dispatchers.IO) { repository.importProject(displayName, openStream) } }
                .onSuccess { project ->
                    _uiState.update { state ->
                        state.copy(isLoading = false, projects = state.projects + project)
                    }
                    onImported(project)
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = error.message ?: "导入失败")
                    }
                }
        }
    }

    fun consumeError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    companion object {
        fun factory(repository: ProjectRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ProjectListViewModel(repository) }
        }
    }
}
