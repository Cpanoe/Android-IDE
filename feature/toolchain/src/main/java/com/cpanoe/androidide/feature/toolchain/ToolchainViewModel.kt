package com.cpanoe.androidide.feature.toolchain

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.cpanoe.androidide.data.ToolchainPaths
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class ComponentState(
    val component: ToolchainComponent,
    val installed: Boolean,
    val busy: Boolean = false,
    val message: String = "",
    val fraction: Float = -1f,
)

data class ToolchainUiState(
    val components: List<ComponentState> = emptyList(),
    val log: List<String> = emptyList(),
    val prefixPath: String = "",
    val localArchives: List<File> = emptyList(),
    val errorMessage: String? = null,
)

class ToolchainViewModel(
    private val installer: ToolchainInstaller,
    private val paths: ToolchainPaths,
) : ViewModel() {

    private val _state = MutableStateFlow(ToolchainUiState())
    val state: StateFlow<ToolchainUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val components = ToolchainComponent.entries.map { component ->
            val existing = _state.value.components.firstOrNull { it.component == component }
            ComponentState(
                component = component,
                installed = component.isInstalled(paths),
                busy = existing?.busy ?: false,
                message = existing?.message.orEmpty(),
                fraction = -1f,
            )
        }
        _state.update {
            it.copy(
                components = components,
                prefixPath = paths.prefix.path,
                localArchives = installer.localArchives(),
            )
        }
    }

    fun install(component: ToolchainComponent) {
        if (_state.value.components.any { it.busy }) return
        updateComponent(component) { it.copy(busy = true, message = "准备中…", fraction = -1f) }
        viewModelScope.launch {
            installer.downloadAndInstall(component) { progress ->
                updateComponent(component) {
                    it.copy(message = progress.message, fraction = progress.fraction)
                }
            }.onSuccess {
                appendLog("${component.displayName} 安装完成")
                updateComponent(component) {
                    it.copy(busy = false, installed = component.isInstalled(paths), message = "已安装", fraction = 1f)
                }
            }.onFailure { throwable ->
                appendLog("${component.displayName} 安装失败：${throwable.message}")
                updateComponent(component) {
                    it.copy(busy = false, message = throwable.message ?: "安装失败", fraction = -1f)
                }
                _state.update { it.copy(errorMessage = throwable.message ?: "安装失败") }
            }
            refresh()
        }
    }

    fun installLocal(file: File) {
        if (_state.value.components.any { it.busy }) return
        viewModelScope.launch {
            appendLog("开始导入本地文件 ${file.name}")
            installer.installFromFile(file) { progress ->
                appendLog(progress.message)
            }.onSuccess {
                appendLog("本地导入完成：${file.name}")
                refresh()
            }.onFailure { throwable ->
                appendLog("本地导入失败：${throwable.message}")
                _state.update { it.copy(errorMessage = throwable.message ?: "导入失败") }
            }
        }
    }

    fun addLog(text: String) = appendLog(text)

    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun updateComponent(component: ToolchainComponent, transform: (ComponentState) -> ComponentState) {
        _state.update { state ->
            state.copy(
                components = state.components.map {
                    if (it.component == component) transform(it) else it
                },
            )
        }
    }

    private fun appendLog(text: String) {
        _state.update { state ->
            state.copy(log = (state.log + text).takeLast(200))
        }
    }

    companion object {
        fun factory(installer: ToolchainInstaller, paths: ToolchainPaths): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ToolchainViewModel(installer, paths) }
            }
    }
}
