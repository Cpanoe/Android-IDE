package com.cpanoe.androidide.feature.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.feature.run.RunPlan
import com.cpanoe.androidide.feature.run.ToolchainStatus
import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.services.dap.BreakpointTable
import com.cpanoe.androidide.services.dap.DapManager
import com.cpanoe.androidide.services.dap.DapStackFrame
import com.cpanoe.androidide.services.dap.DapState
import com.cpanoe.androidide.services.dap.DapThread
import com.cpanoe.androidide.services.dap.DapVariable
import com.cpanoe.androidide.services.dap.DebugTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val selectedFrameId: Int? = null,
    ) {
        val isPaused: Boolean get() = state is DapState.Paused
        val isActive: Boolean get() = state is DapState.Running || state is DapState.Paused

        /** 当前选中的栈帧（默认栈顶）：编辑器用它高亮「正在执行的那一行」。 */
        val currentFrame: DapStackFrame?
            get() = frames.firstOrNull { it.id == selectedFrameId } ?: frames.firstOrNull()

        /** 供其他模块（不直接依赖 services:dap）读取当前执行位置。 */
        val currentSourcePath: String? get() = currentFrame?.sourcePath
        val currentLine: Int? get() = currentFrame?.line
        val currentFrameId: Int? get() = currentFrame?.id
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
            manager.selectedFrameId.collect { id -> _ui.value = _ui.value.copy(selectedFrameId = id) }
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

    /** 当前文件里的所有断点行（1 基）。给编辑器画红点用，不暴露 BreakpointTable 类型。 */
    fun breakpointLines(relativePath: String): Set<Int> =
        manager.breakpoints.linesOf(absolutePath(relativePath))

    private var startingJob: Job? = null

    /**
     * 启动调试：按语言先做「带调试信息的编译」（Python 不需要编译），
     * 再把目标交给 [DapManager] 选择后端：
     * Python → debugpy，Java → JDWP，C/C++ → lldb-dap。
     */
    fun startDebug() {
        val loaded = project ?: return
        if (startingJob?.isActive == true) return
        startingJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(state = DapState.Starting("正在准备调试…"), evaluationResult = null)
            val dir = repository.projectDir(projectId)
            // 可选：项目根目录放 .jdwp-attach（内容为端口号）时，不编译也不启本地 JVM，
            // 直接附加到该本机端口上已在监听的 JDWP 服务（配合电脑端 adb reverse 验证调试器）。
            val attachPort = if (loaded.language == ProjectLanguage.JAVA) {
                withContext(Dispatchers.IO) {
                    File(dir, ".jdwp-attach").takeIf { it.isFile }
                        ?.readText()?.trim()?.toIntOrNull()
                        ?.takeIf { it in 1..65535 }
                }
            } else {
                null
            }
            if (attachPort != null) {
                _ui.value = _ui.value.copy(state = DapState.Starting("正在附加到 JVM（JDWP 端口 $attachPort）…"))
                manager.start(
                    DebugTarget.Java(
                        javaPath = "",
                        jvmFlags = emptyList(),
                        classpath = "",
                        mainClass = "attach",
                        args = emptyList(),
                        projectDir = dir,
                        attachPort = attachPort,
                    ),
                )
                return@launch
            }
            val status = withContext(Dispatchers.IO) { ToolchainStatus.detect(toolchainPaths) }
            val plan = withContext(Dispatchers.IO) {
                RunPlan.debugPlan(loaded, dir, toolchainPaths, status)
            }
            plan.error?.let { error ->
                _ui.value = _ui.value.copy(state = DapState.Failed(error))
                return@launch
            }
            val runner = ProcessRunner()
            for (command in plan.compile) {
                _ui.value = _ui.value.copy(state = DapState.Starting("正在编译（${command.label}）…"))
                val result = runner.run(command.spec)
                if (!result.isSuccess) {
                    val message = buildString {
                        append("编译失败（").append(command.label).append("）")
                        if (result.timedOut) append("：编译超时")
                        val output = listOf(result.stdout, result.stderr)
                            .filter { it.isNotBlank() }
                            .joinToString("\n")
                            .trim()
                        if (output.isNotEmpty()) append("：\n").append(output)
                    }
                    _ui.value = _ui.value.copy(state = DapState.Failed(message))
                    return@launch
                }
            }
            val target = when (loaded.language) {
                ProjectLanguage.JAVA -> DebugTarget.Java(
                    javaPath = File(toolchainPaths.javaHomeDir, "bin/java").absolutePath,
                    jvmFlags = plan.jvmFlags,
                    classpath = plan.javaClasspath.orEmpty(),
                    mainClass = plan.javaMainClass.orEmpty(),
                    args = plan.args,
                    projectDir = dir,
                )
                ProjectLanguage.C, ProjectLanguage.CPP -> {
                    val lldbDap = File(toolchainPaths.binDir, "lldb-dap")
                    if (!lldbDap.canExecute()) {
                        _ui.value = _ui.value.copy(
                            state = DapState.Failed(
                                "工具链未就绪：缺少 lldb-dap（C/C++ 调试需要它）。\n" +
                                    "当前 prefix/bin 下没有可执行的 lldb-dap，请重新安装 Clang/LLDB 工具链。",
                            ),
                        )
                        return@launch
                    }
                    DebugTarget.Native(
                        lldbDapPath = lldbDap.absolutePath,
                        program = plan.program.orEmpty(),
                        args = plan.args,
                        projectDir = dir,
                    )
                }
                ProjectLanguage.PYTHON -> DebugTarget.Python(
                    scriptPath = plan.entry.orEmpty(),
                    projectDir = dir,
                    args = plan.args,
                )
            }
            manager.start(target)
        }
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
