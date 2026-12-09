package com.cpanoe.androidide.feature.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.services.dap.BreakpointTable
import com.cpanoe.androidide.services.dap.DapManager
import com.cpanoe.androidide.services.dap.DapStackFrame
import com.cpanoe.androidide.services.dap.DapState
import com.cpanoe.androidide.services.dap.DapThread
import com.cpanoe.androidide.services.dap.DapVariable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 调试面板的状态持有者。
 *
 * 真正的协议交互都在 [DapManager] 里；这里只负责把它的 StateFlow 汇总成
 * 一个 UI 好用的不可变状态，并处理「入口脚本是哪个」这类与项目相关的判断。
 */
class DebugViewModel(
    private val repository: ProjectRepository,
    private val toolchainPaths: ToolchainPaths,
    private val projectId: String,
) : ViewModel() {

    data class UiState(
        val state: DapState = DapState.Stopped,
        val threads: List<DapThread> = emptyList(),
        val frames: List<DapStackFrame> = emptyList(),
        val variables: List<DapVariable> = emptyList(),
        val output: List<String> = emptyList(),
        val log: List<String> = emptyList(),
        val breakpoints: BreakpointTable = BreakpointTable(emptyMap()),
        val evaluationResult: String? = null,
    ) {
        val isPaused: Boolean get() = state is DapState.Paused
        val isActive: Boolean get() = state is DapState.Running || state is DapState.Paused
    }

    private val manager = DapManager(toolchainPaths)
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var project: Project? = null

    init {
        viewModelScope.launch {
            manager.state.collect { state -> _ui.value = _ui.value.copy(state = state) }
        }
        viewModelScope.launch {
            manager.threads.collect { threads -> _ui.value = _ui.value.copy(threads = threads) }
        }
        viewModelScope.launch {
            manager.frames.collect { frames -> _ui.value = _ui.value.copy(frames = frames) }
        }
        viewModelScope.launch {
            manager.variables.collect { variables -> _ui.value = _ui.value.copy(variables = variables) }
        }
        viewModelScope.launch {
            manager.output.collect { output -> _ui.value = _ui.value.copy(output = output) }
        }
        viewModelScope.launch {
            manager.log.collect { log -> _ui.value = _ui.value.copy(log = log) }
        }
        viewModelScope.launch { loadProject() }
    }

    private suspend fun loadProject() {
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            repository.findProject(projectId)
        }
        project = loaded
        loaded?.let { manager.setBreakpoints(manager.breakpoints) }
    }

    fun absolutePath(relativePath: String): String =
        File(repository.projectDir(projectId), relativePath).absolutePath

    fun toggleBreakpoint(relativePath: String, line: Int) {
        val table = manager.toggleBreakpoint(absolutePath(relativePath), line)
        _ui.value = _ui.value.copy(breakpoints = table)
    }

    /** 断点列表里点「移除」时用：调用方已经拿到绝对路径（断点表里存的就是绝对路径）。 */
    fun toggleAbsoluteBreakpoint(absolutePath: String, line: Int) {
        val table = manager.toggleBreakpoint(absolutePath, line)
        _ui.value = _ui.value.copy(breakpoints = table)
    }

    fun clearBreakpoints() {
        manager.setBreakpoints(BreakpointTable(emptyMap()))
        _ui.value = _ui.value.copy(breakpoints = BreakpointTable(emptyMap()))
    }

    /** 这行现在有没有断点（避免把 BreakpointTable 类型暴露给 :feature:project）。 */
    /** 条件断点：给当前行设置命中条件（空字符串表示清除条件）。 */
    fun setCondition(relativePath: String, line: Int, condition: String) {
        val table = manager.setCondition(absolutePath(relativePath), line, condition.ifBlank { null })
        _ui.value = _ui.value.copy(breakpoints = table)
    }

    fun conditionOf(relativePath: String, line: Int): String? =
        manager.breakpoints.conditionOf(absolutePath(relativePath), line)
    fun isBreakpointAt(relativePath: String, line: Int): Boolean =
        line in manager.breakpoints.linesOf(absolutePath(relativePath))

    /** 启动调试：Python 项目才有可用的 debugpy 流程。 */
    fun startDebug() {
        val loaded = project ?: return
        if (loaded.language.id != "python") {
            _ui.value = _ui.value.copy(
                state = DapState.Failed("当前只有 Python 项目接入 debugpy；Java/C/C++ 的调试适配器还没构建。"),
            )
            return
        }
        val entry = loaded.entryFile?.takeIf { it.isNotBlank() }
            ?: repository.listEntries(projectId).firstOrNull { it.path.endsWith(".py") }?.path
            ?: "main.py"
        val script = File(repository.projectDir(projectId), entry).absolutePath
        manager.start(script, repository.projectDir(projectId))
    }

    fun stopDebug() = manager.stop()

    fun resume() = manager.resumeAll()

    fun pause() = manager.pause()

    fun stepOver() = manager.stepOver()

    fun stepInto() = manager.stepInto()

    fun stepOut() = manager.stepOut()

    fun selectThread(threadId: Int) = manager.selectThread(threadId)

    fun selectFrame(frameId: Int) = manager.selectFrame(frameId)

    fun evaluate(expression: String) {
        manager.evaluate(expression) { result ->
            _ui.value = _ui.value.copy(evaluationResult = result ?: "（无结果）")
        }
    }

    fun clearOutput() = manager.clearLog()

    override fun onCleared() {
        manager.stop()
        super.onCleared()
    }

    companion object {
        fun factory(
            repository: ProjectRepository,
            toolchainPaths: ToolchainPaths,
            projectId: String,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DebugViewModel(repository, toolchainPaths, projectId) as T
        }
    }
}
