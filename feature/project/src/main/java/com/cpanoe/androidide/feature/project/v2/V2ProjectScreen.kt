package com.cpanoe.androidide.feature.project.v2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectEntry
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.feature.code.CodeEditorPane
import com.cpanoe.androidide.feature.code.triggerCompletion
import com.cpanoe.androidide.feature.debug.DebugPanelV2
import com.cpanoe.androidide.feature.debug.DebugViewModel
import com.cpanoe.androidide.feature.run.ConsolePanelV2
import com.cpanoe.androidide.feature.run.RunController
import com.cpanoe.androidide.feature.run.SourcePaths
import com.cpanoe.androidide.services.lsp.LspLocation
import com.cpanoe.androidide.uikit.V2Colors
import com.cpanoe.androidide.feature.project.OpenFile
import com.cpanoe.androidide.feature.project.ProjectFilesViewModel
import com.cpanoe.androidide.feature.project.ProjectSearchHit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 项目工作区：IDEA 的三段式布局。
 *
 * ┌──────────────────────────────────────────┐
 * │ 工具栏：返回 / 项目名 / 保存 / 运行 / 控制台 │
 * ├──────────┬───────────────────────────────┤
 * │ 文件树    │ 标签页：Main.java ×            │
 * │          ├───────────────────────────────┤
 * │          │ 编辑器                         │
 * ├──────────┴───────────────────────────────┤
 * │ 控制台（可折叠）                           │
 * ├──────────────────────────────────────────┤
 * │ 状态栏：Java · Main.java · 已保存          │
 * └──────────────────────────────────────────┘
 */
@Composable
fun ProjectScreenBody(
    viewModel: ProjectFilesViewModel,
    runController: RunController,
    debugViewModel: DebugViewModel,
    preferences: EditorPreferences = EditorPreferences(),
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val runState by runController.state.collectAsStateWithLifecycle()
    val debugState by debugViewModel.ui.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val toolchain = remember(runState.exitCode, runState.running) { runController.status() }
    var treeDialog by remember { mutableStateOf<TreeDialog?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var findVisible by remember { mutableStateOf(false) }
    var settingsVisible by remember { mutableStateOf(false) }
    var debugVisible by remember { mutableStateOf(false) }
    // 项目树可收起，像 IDEA 一样把空间让给编辑器。
    // 项目树可收起，像 IDEA 一样把空间让给编辑器；默认收起，运行时先看到代码。
    var treeVisible by remember { mutableStateOf(false) }
    var editorRef by remember { mutableStateOf<io.github.rosemoe.sora.widget.CodeEditor?>(null) }
    var pendingSeek by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var references by remember { mutableStateOf<List<LspLocation>?>(null) }
    var goToLineVisible by remember { mutableStateOf(false) }
    var goToLineInput by remember { mutableStateOf("") }
    // 条件断点：行号用 1 基（与编辑器一致），条件为空表示普通断点。
    var conditionVisible by remember { mutableStateOf(false) }
    var conditionInput by remember { mutableStateOf("") }
    var conditionLine by remember { mutableStateOf(1) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf<List<ProjectSearchHit>?>(null) }
    var searchRunning by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // 当前暂停帧：用于自动打开暂停所在文件、滚动到执行行并高亮（模仿 IDEA 当前执行点）。
    val pausedActive = debugState.isPaused
    val pausedPath = if (pausedActive) debugState.currentSourcePath else null
    val pausedLine = if (pausedActive) debugState.currentLine else null
    val pausedFrameId = if (pausedActive) debugState.currentFrameId else null

    LaunchedEffect(pausedPath, pausedActive) {
        val source = pausedPath ?: return@LaunchedEffect
        val relative = withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { viewModel.relativePathOf(source) }.getOrNull()
        } ?: return@LaunchedEffect
        if (state.activeFile?.path != relative) viewModel.openFile(relative)
    }

    LaunchedEffect(pausedFrameId, pausedPath, pausedLine, state.activeFile?.path, editorRef) {
        val source = pausedPath ?: return@LaunchedEffect
        val line = pausedLine ?: return@LaunchedEffect
        val editor = editorRef ?: return@LaunchedEffect
        val activePath = state.activeFile?.let { viewModel.absolutePath(it.path) } ?: return@LaunchedEffect
        if (!sameFilePath(source, activePath)) return@LaunchedEffect
        val line0 = (line - 1).coerceAtLeast(0)
        if (line0 >= editor.text.lineCount) return@LaunchedEffect
        runCatching {
            editor.setSelection(line0, 0)
            editor.ensurePositionVisible(line0, 0)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        viewModel.exportProject(
            openOut = { resolver.openOutputStream(uri) ?: throw IllegalStateException("无法写入所选位置") },
        ) { ok ->
            if (ok) {
                scope.launch { snackbarHostState.showSnackbar("已导出项目 zip") }
            }
        }
    }

    LaunchedEffect(state.errorMessage) {
        val message = state.errorMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeError()
        }
    }

    Scaffold(
        containerColor = V2Colors.Bg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            ProjectToolbar(
                project = state.project,
                dirty = state.openFiles.any { it.dirty },
                running = runState.running,
                consoleVisible = state.consoleVisible,
                onBack = onBack,
                onSave = viewModel::saveNow,
                onRun = {
                    val project = state.project ?: return@ProjectToolbar
                    scope.launch {
                        viewModel.saveAll()
                        runController.run(project)
                        viewModel.showConsole()
                    }
                },
                onToggleConsole = viewModel::toggleConsole,
                onToggleFind = {
                    showMenu = false
                    findVisible = !findVisible
                },
                breakpointHere = state.activeFile?.let {
                    debugViewModel.isBreakpointAt(it.path, state.cursorLine + 1)
                } == true,
                showMenu = showMenu,
                onMenuClick = { showMenu = !showMenu },
                onDismissMenu = { showMenu = false },
                onExport = {
                    showMenu = false
                    exportLauncher.launch("${viewModel.projectName()}.zip")
                },
                onOpenSettings = {
                    showMenu = false
                    settingsVisible = true
                },
                onComplete = { editorRef?.triggerCompletion() },
                debugVisible = debugVisible,
                onToggleDebug = {
                    debugVisible = !debugVisible
                    if (debugVisible) {
                        viewModel.saveNow()
                        viewModel.showConsole()
                    }
                },
                onToggleBreakpoint = {
                    val active = state.activeFile
                    if (active == null) {
                        scope.launch { snackbarHostState.showSnackbar("先在左侧打开一个文件") }
                    } else {
                        debugViewModel.toggleBreakpoint(active.path, state.cursorLine + 1)
                        val nowSet = debugViewModel.isBreakpointAt(active.path, state.cursorLine + 1)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (nowSet) "已在第 ${state.cursorLine + 1} 行设置断点"
                                else "已取消第 ${state.cursorLine + 1} 行的断点",
                            )
                        }
                    }
                },
                onToggleConditionBreakpoint = {
                    val active = state.activeFile
                    if (active == null) {
                        scope.launch { snackbarHostState.showSnackbar("先在左侧打开一个文件") }
                    } else {
                        conditionLine = state.cursorLine + 1
                        conditionInput = debugViewModel.conditionOf(active.path, state.cursorLine + 1).orEmpty()
                        conditionVisible = true
                    }
                },
                onGotoDefinition = {
                    showMenu = false
                    val active = state.activeFile
                    if (active == null) {
                        scope.launch { snackbarHostState.showSnackbar("先在左侧打开一个文件") }
                    } else {
                        scope.launch {
                            val hit = viewModel.gotoDefinition(active.path, state.cursorLine, state.cursorColumn)
                            if (hit == null) {
                                snackbarHostState.showSnackbar("没有找到定义：语言服务器可能未就绪，或定义不在本项目内")
                            } else {
                                viewModel.openFile(hit.path)
                                pendingSeek = hit.line to hit.character
                            }
                        }
                    }
                },
                onFindReferences = {
                    showMenu = false
                    val active = state.activeFile
                    if (active == null) {
                        scope.launch { snackbarHostState.showSnackbar("先在左侧打开一个文件") }
                    } else {
                        scope.launch {
                            val hits = viewModel.findReferences(active.path, state.cursorLine, state.cursorColumn)
                            if (hits.isEmpty()) {
                                snackbarHostState.showSnackbar("没有找到引用：语言服务器可能未就绪")
                            } else {
                                references = hits
                            }
                        }
                    }
                },
                onSearchInProject = {
                    showMenu = false
                    searchVisible = true
                },
                onGoToLine = {
                    showMenu = false
                    goToLineInput = ""
                    goToLineVisible = true
                },
                treeVisible = treeVisible,
                onToggleTree = { treeVisible = !treeVisible },
            )

            // 跳转定义：同一个文件时不会重建编辑器（key 没变），所以用这个 effect 统一处理光标定位。
            LaunchedEffect(pendingSeek, editorRef) {
                val seek = pendingSeek ?: return@LaunchedEffect
                val editor = editorRef ?: return@LaunchedEffect
                editor.setSelection(seek.first, seek.second)
                editor.ensurePositionVisible(seek.first, seek.second)
                pendingSeek = null
            }

            HorizontalDivider(color = V2Colors.Stroke)

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (treeVisible) {
                    FileTreePane(
                        entries = state.entries,
                        activePath = state.activePath,
                        modifier = Modifier.width(168.dp).fillMaxHeight(),
                        onOpenFile = viewModel::openFile,
                        onNewEntry = { parentDir, directory ->
                            treeDialog = TreeDialog.NewEntry(parentDir, directory)
                        },
                        onRename = { entry -> treeDialog = TreeDialog.Rename(entry) },
                        onDelete = { entry -> treeDialog = TreeDialog.Delete(entry) },
                    )
                    VerticalDivider(color = V2Colors.Stroke)
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    TabStrip(
                        openFiles = state.openFiles,
                        activePath = state.activePath,
                        onSelect = viewModel::activate,
                        onClose = viewModel::closeFile,
                    )
                    HorizontalDivider(color = V2Colors.Stroke)

                    val activeFile = state.activeFile
                    if (activeFile == null) {
                        EmptyEditorHint()
                    } else {
                        CodeEditorPane(
                            filePath = activeFile.path,
                            text = activeFile.content,
                            onTextChange = viewModel::onContentChanged,
                            onCursorChange = viewModel::onCursorChanged,
                            showFind = findVisible,
                            onCloseFind = { findVisible = false },
                            diagnostics = state.diagnostics[viewModel.absolutePath(activeFile.path)].orEmpty(),
                            completionSource = { line, column ->
                                val path = viewModel.absolutePath(activeFile.path)
                                kotlinx.coroutines.runBlocking { viewModel.requestCompletion(path, line, column) }
                            },
                            onEditorReady = { editor ->
                                editorRef = editor
                                val seek = pendingSeek
                                if (editor != null && seek != null) {
                                    editor.setSelection(seek.first, seek.second)
                                    editor.ensurePositionVisible(seek.first, seek.second)
                                    pendingSeek = null
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            preferences = preferences,
                            executionLine = pausedLine
                                ?.takeIf { pausedPath?.let { p -> sameFilePath(p, viewModel.absolutePath(activeFile.path)) } == true }
                                ?.let { (it - 1).coerceAtLeast(0) },
                            // 断点表存的是 1 基行号；Sora 的行是 0 基。
                            breakpoints = debugViewModel.breakpointLines(activeFile.path)
                                .map { it - 1 }
                                .toSet(),
                        )
                    }
                }
            }

            if (debugVisible) {
                HorizontalDivider(color = V2Colors.Stroke)
                DebugPanelV2(
                    state = debugState,
                    onStart = {
                        // 调试读的也是磁盘上的脚本，先把没落盘的改动写完再启动。
                        scope.launch {
                            viewModel.saveAll()
                            debugViewModel.startDebug()
                        }
                    },
                    onStop = debugViewModel::stopDebug,
                    onResume = debugViewModel::resume,
                    onPause = debugViewModel::pause,
                    onStepOver = debugViewModel::stepOver,
                    onStepInto = debugViewModel::stepInto,
                    onStepOut = debugViewModel::stepOut,
                    onSelectFrame = debugViewModel::selectFrame,
                    onSelectThread = debugViewModel::selectThread,
                    onEvaluate = debugViewModel::evaluate,
                    onToggleBreakpoint = debugViewModel::toggleAbsoluteBreakpoint,
                    onClear = debugViewModel::clearOutput,
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                )
            } else if (state.consoleVisible) {
                HorizontalDivider(color = V2Colors.Stroke)
                ConsolePanelV2(
                    state = runState,
                    toolchain = toolchain,
                    onRun = {
                        val project = state.project ?: return@ConsolePanelV2
                        scope.launch {
                            viewModel.saveAll()
                            runController.run(project)
                            viewModel.refreshEntries()
                        }
                    },
                    onStop = runController::stop,
                    onClear = runController::clear,
                    onSendStdin = runController::sendStdin,
                    onOpenLocation = { path, line ->
                        // 编译器报错行点击 → 打开对应文件并跳到该行（line 是 1 基）。
                        // javac 可能只给 "Main.java"，clang 给绝对路径 —— 统一换算成项目内相对路径。
                        val projectDir = viewModel.projectDirOrNull()
                        val relative = if (projectDir != null) {
                            SourcePaths.toProjectRelative(java.io.File(projectDir), path)
                        } else {
                            viewModel.relativePathOf(path)
                        }
                        if (relative != null && state.project != null) {
                            scope.launch {
                                viewModel.openFile(relative)
                                pendingSeek = (line - 1).coerceAtLeast(0) to 0
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }

            StatusBar(
                project = state.project,
                activeFile = state.activeFile,
                cursorLine = state.cursorLine,
                cursorColumn = state.cursorColumn,
                lspStatus = state.lspStatus,
            )
        }
    }

    when (val dialog = treeDialog) {
        is TreeDialog.NewEntry -> NameDialog(
            title = if (dialog.directory) "新建目录" else "新建文件",
            initial = "",
            confirmLabel = "创建",
            description = if (dialog.parentDir.isNullOrEmpty()) "位置：项目根目录" else "位置：${dialog.parentDir}",
            onDismiss = { treeDialog = null },
            onConfirm = { name ->
                if (dialog.directory) {
                    viewModel.createDirectory(dialog.parentDir, name)
                } else {
                    viewModel.createFile(dialog.parentDir, name)
                }
                treeDialog = null
            },
        )

        is TreeDialog.Rename -> NameDialog(
            title = "重命名",
            initial = dialog.entry.name,
            confirmLabel = "确定",
            description = "当前路径：${dialog.entry.path}",
            onDismiss = { treeDialog = null },
            onConfirm = { name ->
                viewModel.rename(dialog.entry.path, name)
                treeDialog = null
            },
        )

        is TreeDialog.Delete -> AlertDialog(
            onDismissRequest = { treeDialog = null },
            containerColor = V2Colors.Panel,
            title = { Text("删除", color = V2Colors.Ink, fontSize = 15.sp) },
            text = {
                Text(
                    text = "确定删除 ${dialog.entry.path}" +
                        if (dialog.entry.isDirectory) " 及其全部内容？" else " ？",
                    color = V2Colors.Muted,
                    fontSize = 12.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(dialog.entry.path)
                    treeDialog = null
                }) { Text("删除", color = V2Colors.DangerSoft) }
            },
            dismissButton = { TextButton(onClick = { treeDialog = null }) { Text("取消") } },
        )

        null -> Unit
    }

    if (settingsVisible) {
        RunSettingsDialog(
            project = state.project,
            onDismiss = { settingsVisible = false },
            onConfirm = { entryFile, runArgs ->
                viewModel.updateSettings(entryFile, runArgs)
                settingsVisible = false
            },
        )
    }

    references?.let { hits ->
        ReferencesDialog(
            hits = hits,
            onDismiss = { references = null },
            onPick = { hit ->
                references = null
                viewModel.openFile(hit.path)
                pendingSeek = hit.line to hit.character
            },
        )
    }

    if (searchVisible) {
        SearchInProjectDialog(
            query = searchQuery,
            running = searchRunning,
            hits = searchHits,
            onQueryChange = { searchQuery = it },
            onSearch = {
                val query = searchQuery
                if (query.isBlank()) return@SearchInProjectDialog
                searchRunning = true
                scope.launch {
                    searchHits = viewModel.searchInProject(query)
                    searchRunning = false
                }
            },
            onDismiss = { searchVisible = false },
            onPick = { hit ->
                searchVisible = false
                viewModel.openFile(hit.path)
                pendingSeek = hit.line to 0
            },
        )
    }

    if (goToLineVisible) {
        GoToLineDialog(
            input = goToLineInput,
            maxLine = state.activeFile?.content?.lines()?.size ?: 1,
            onInputChange = { goToLineInput = it },
            onDismiss = { goToLineVisible = false },
            onGo = { line ->
                goToLineVisible = false
                pendingSeek = (line - 1).coerceAtLeast(0) to 0
            },
        )
    }

    if (conditionVisible) {
        val active = state.activeFile
        if (active != null) {
            ConditionBreakpointDialog(
                line = conditionLine,
                input = conditionInput,
                onInputChange = { conditionInput = it },
                onDismiss = { conditionVisible = false },
                onConfirm = { condition ->
                    conditionVisible = false
                    debugViewModel.setCondition(active.path, conditionLine, condition)
                },
            )
        }
    }
}

/** 条件断点：只有表达式为真时才停在该行（debugpy 把 condition 原样交给 Python 求值）。 */
@Composable
private fun ConditionBreakpointDialog(
    line: Int,
    input: String,
    onInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = {
            Text("条件断点（第 $line 行）", color = V2Colors.Ink, fontSize = 15.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "留空表示普通断点（每次命中都停）。",
                    color = V2Colors.Muted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text("例如：name == \"Bob\"", color = V2Colors.Muted, fontSize = 12.sp)
                    },
                    textStyle = TextStyle(
                        color = V2Colors.Ink,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(input.trim()) }) {
                Text("确定", color = V2Colors.Green, fontSize = 13.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = V2Colors.Muted, fontSize = 13.sp)
            }
        },
    )
}
/** 跳到行：IDEA 的 Ctrl+G 简化版，行号从 1 开始，越界会夹到最后一行的行首。 */
@Composable
private fun GoToLineDialog(
    input: String,
    maxLine: Int,
    onInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onGo: (Int) -> Unit,
) {
    val line = input.trim().toIntOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = {
            Text("跳到行", color = V2Colors.Ink, fontSize = 15.sp)
        },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = V2Colors.Ink,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text("1 - $maxLine", color = V2Colors.Muted, fontSize = 13.sp)
                    },
                )
                Text(
                    text = if (line != null && line in 1..maxLine) "第 $line 行" else "输入 1 到 $maxLine 之间的行号",
                    color = if (line != null && line in 1..maxLine) V2Colors.Green else V2Colors.Muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (line != null && line in 1..maxLine) onGo(line) },
                enabled = line != null && line in 1..maxLine,
            ) {
                Text("跳转", color = V2Colors.Green)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = V2Colors.Muted)
            }
        },
    )
}

/** 查找引用结果：IDEA 里是一个底部列表，这里先用对话框，点一行就跳过去。 */
@Composable
private fun ReferencesDialog(
    hits: List<LspLocation>,
    onDismiss: () -> Unit,
    onPick: (LspLocation) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = {
            Text("引用（${hits.size} 处）", color = V2Colors.Ink, fontSize = 15.sp)
        },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                items(hits) { hit ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(hit) }
                            .padding(vertical = 6.dp),
                    ) {
                        Text(
                            text = "${hit.path}:${hit.line + 1}:${hit.character + 1}",
                            color = V2Colors.Ink,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

/**
 * 在项目中查找：纯文本、大小写不敏感，扫的是项目目录下的真实文件（见 ViewModel.searchInProject）。
 *
 * 和「查找引用」的区别：那个依赖语言服务器、只认符号；这个不依赖任何外部进程。
 */
@Composable
private fun SearchInProjectDialog(
    query: String,
    running: Boolean,
    hits: List<ProjectSearchHit>?,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onDismiss: () -> Unit,
    onPick: (ProjectSearchHit) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = {
            Text("在项目中查找", color = V2Colors.Ink, fontSize = 15.sp)
        },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    placeholder = { Text("要查找的文本", color = V2Colors.Muted, fontSize = 13.sp) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                when {
                    running -> Text("搜索中…", color = V2Colors.Muted, fontSize = 12.sp)
                    hits == null -> Text(
                        "输入内容后点「查找」。会跳过 build 目录与二进制文件。",
                        color = V2Colors.Muted,
                        fontSize = 12.sp,
                    )
                    hits.isEmpty() -> Text("没有匹配", color = V2Colors.AmberSoft, fontSize = 12.sp)
                    else -> Text("${hits.size} 处匹配", color = V2Colors.Green, fontSize = 12.sp)
                }
                if (hits != null && hits.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(hits) { hit ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(hit) }
                                    .padding(vertical = 6.dp),
                            ) {
                                Text(
                                    text = "${hit.path}:${hit.line + 1}",
                                    color = V2Colors.GreenSoft,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(
                                    text = hit.preview,
                                    color = V2Colors.Ink,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onSearch) { Text("查找") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

/** 运行配置：入口文件 + 命令行参数（IDEA 的 Run Configuration 简化版）。 */
@Composable
private fun RunSettingsDialog(
    project: Project?,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var entryFile by remember(project) { mutableStateOf(project?.entryFile.orEmpty()) }
    var runArgs by remember(project) { mutableStateOf(project?.runArgs.orEmpty()) }
    val defaultEntry = project?.language?.sourceFileName ?: "Main.java"

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = { Text("运行配置", color = V2Colors.Ink, fontSize = 15.sp) },
        text = {
            Column {
                Text(
                    "入口文件（留空使用 $defaultEntry）",
                    color = V2Colors.Muted,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = entryFile,
                    onValueChange = { entryFile = it },
                    singleLine = true,
                    placeholder = { Text(defaultEntry, fontSize = 12.sp, color = V2Colors.Muted) },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = V2Colors.Ink,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text("命令行参数（用空格分隔）", color = V2Colors.Muted, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = runArgs,
                    onValueChange = { runArgs = it },
                    singleLine = true,
                    placeholder = { Text("例如：--name demo -v", fontSize = 12.sp, color = V2Colors.Muted) },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = V2Colors.Ink,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(entryFile, runArgs) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ProjectToolbar(
    project: Project?,
    dirty: Boolean,
    running: Boolean,
    consoleVisible: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onRun: () -> Unit,
    onToggleConsole: () -> Unit,
    onToggleFind: () -> Unit,
    breakpointHere: Boolean,
    showMenu: Boolean,
    onMenuClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onExport: () -> Unit,
    onOpenSettings: () -> Unit,
    onComplete: () -> Unit,
    debugVisible: Boolean,
    onToggleDebug: () -> Unit,
    onToggleBreakpoint: () -> Unit,
    onToggleConditionBreakpoint: () -> Unit,
    onGotoDefinition: () -> Unit,
    onFindReferences: () -> Unit,
    onSearchInProject: () -> Unit,
    onGoToLine: () -> Unit,
    treeVisible: Boolean,
    onToggleTree: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(V2Colors.Panel),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.width(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = V2Colors.Ink)
        }
        Text(
            text = project?.name ?: "项目",
            color = V2Colors.Ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 8.dp),
        )
        project?.language?.let { LanguageBadge(it) }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onToggleTree, modifier = Modifier.width(36.dp)) {
            Icon(
                Icons.Default.Menu,
                contentDescription = if (treeVisible) "收起项目树" else "展开项目树",
                tint = if (treeVisible) V2Colors.Green else V2Colors.Muted,
            )
        }
        TextButton(onClick = onSave, enabled = dirty) {
            Text(if (dirty) "保存 *" else "已保存", fontSize = 12.sp)
        }
        IconButton(onClick = onRun, enabled = !running) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = "运行",
                tint = if (running) V2Colors.Muted else V2Colors.Green,
            )
        }
        // 断点按钮：点一下在当前行加/取消断点，编辑器行号旁边会出现红点。
        IconButton(onClick = onToggleBreakpoint, modifier = Modifier.width(36.dp)) {
            Box(
                modifier = Modifier
                    .size(13.dp)
                    .background(
                        if (breakpointHere) BreakpointRed else Color.Transparent,
                        CircleShape,
                    )
                    .border(1.5.dp, BreakpointRed, CircleShape),
            )
        }
        // 调试按钮（原搜索按钮位置）：开关调试面板。
        IconButton(onClick = onToggleDebug, modifier = Modifier.width(36.dp)) {
            Icon(
                BugReportIcon,
                contentDescription = "调试",
                tint = if (debugVisible) V2Colors.Green else V2Colors.Muted,
            )
        }
        IconButton(onClick = onToggleConsole) {
            Icon(
                if (consoleVisible) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = "控制台",
                tint = if (consoleVisible) V2Colors.Green else V2Colors.Muted,
            )
        }
        Box {
            IconButton(onClick = onMenuClick, modifier = Modifier.width(36.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = V2Colors.Muted)
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = onDismissMenu,
                containerColor = V2Colors.Panel,
            ) {
                DropdownMenuItem(
                    text = { Text("运行配置…", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onOpenSettings,
                )
                DropdownMenuItem(
                    text = { Text("查找 / 替换（当前文件）", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onToggleFind,
                )
                DropdownMenuItem(
                    text = { Text("切换断点（当前行）", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onToggleBreakpoint,
                )
                DropdownMenuItem(
                    text = { Text("条件断点（当前行）…", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onToggleConditionBreakpoint,
                )
                DropdownMenuItem(
                    text = { Text("跳转到定义", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onGotoDefinition,
                )
                DropdownMenuItem(
                    text = { Text("查找引用", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onFindReferences,
                )
                DropdownMenuItem(
                    text = { Text("手动触发补全", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onComplete,
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            if (debugVisible) "隐藏调试面板" else "显示调试面板",
                            color = V2Colors.Ink,
                            fontSize = 13.sp,
                        )
                    },
                    onClick = onToggleDebug,
                )
                DropdownMenuItem(
                    text = { Text("跳到行…", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onGoToLine,
                )
                DropdownMenuItem(
                    text = { Text("在项目中查找…", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onSearchInProject,
                )
                DropdownMenuItem(
                    text = { Text("导出项目为 zip", color = V2Colors.Ink, fontSize = 13.sp) },
                    onClick = onExport,
                )
            }
        }
    }
}

@Composable
private fun LanguageBadge(language: ProjectLanguage) {
    Box(
        modifier = Modifier
            .background(V2Colors.Raised)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = language.displayName,
            color = V2Colors.Muted,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileTreePane(
    entries: List<ProjectEntry>,
    activePath: String?,
    modifier: Modifier = Modifier,
    onOpenFile: (String) -> Unit,
    onNewEntry: (parentDir: String?, directory: Boolean) -> Unit,
    onRename: (ProjectEntry) -> Unit,
    onDelete: (ProjectEntry) -> Unit,
) {
    var headerMenu by remember { mutableStateOf(false) }
    var menuPath by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.background(V2Colors.Panel)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "项目",
                color = V2Colors.Muted,
                fontSize = 10.sp,
            )
            Spacer(Modifier.weight(1f))
            Box {
                IconButton(
                    onClick = { headerMenu = true },
                    modifier = Modifier.width(28.dp).height(28.dp),
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "新建",
                        tint = V2Colors.Muted,
                        modifier = Modifier.width(16.dp),
                    )
                }
                DropdownMenu(
                    expanded = headerMenu,
                    onDismissRequest = { headerMenu = false },
                    containerColor = V2Colors.Panel,
                ) {
                    DropdownMenuItem(
                        text = { Text("新建文件", fontSize = 12.sp) },
                        onClick = { headerMenu = false; onNewEntry(null, false) },
                    )
                    DropdownMenuItem(
                        text = { Text("新建目录", fontSize = 12.sp) },
                        onClick = { headerMenu = false; onNewEntry(null, true) },
                    )
                }
            }
        }
        val tree = remember(entries) { buildTree(entries) }
        val expanded = remember { mutableStateMapOf<String, Boolean>() }
        LaunchedEffect(entries) {
            tree.filter { it.entry.isDirectory }.forEach { node ->
                if (!expanded.containsKey(node.entry.path)) expanded[node.entry.path] = true
            }
        }
        val rows = visibleTreeRows(tree, expanded)
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            rows.forEach { row ->
                val entry = row.entry
                val selected = entry.path == activePath
                Box {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (selected) V2Colors.SelectBg else Color.Transparent)
                            .combinedClickable(
                                onClick = {
                                    if (entry.isDirectory) {
                                        expanded[entry.path] = !(expanded[entry.path] ?: false)
                                    } else {
                                        onOpenFile(entry.path)
                                    }
                                },
                                onLongClick = { menuPath = entry.path },
                            )
                            .padding(start = (6 + row.depth * 12).dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when {
                                !entry.isDirectory -> "  "
                                row.expanded -> "▾ "
                                else -> "▸ "
                            },
                            color = V2Colors.Muted,
                            fontSize = 11.sp,
                        )
                        Text(
                            text = entry.name,
                            color = if (entry.isDirectory) V2Colors.AmberSoft else V2Colors.Ink,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(
                        expanded = menuPath == entry.path,
                        onDismissRequest = { menuPath = null },
                        containerColor = V2Colors.Panel,
                    ) {
                        if (entry.isDirectory) {
                            DropdownMenuItem(
                                text = { Text("在此新建文件", fontSize = 12.sp) },
                                onClick = {
                                    menuPath = null
                                    onNewEntry(entry.path, false)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("在此新建目录", fontSize = 12.sp) },
                                onClick = {
                                    menuPath = null
                                    onNewEntry(entry.path, true)
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("重命名", fontSize = 12.sp) },
                            onClick = {
                                menuPath = null
                                onRename(entry)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("删除", fontSize = 12.sp, color = V2Colors.DangerSoft) },
                            onClick = {
                                menuPath = null
                                onDelete(entry)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** 文件树的节点（目录包含子节点）。 */
private data class TreeNode(val entry: ProjectEntry, val children: List<TreeNode>)

/** 树中的一行：带缩进层级与展开状态。 */
private data class TreeRowData(val entry: ProjectEntry, val depth: Int, val expanded: Boolean)

/** 把扁平的文件列表还原成树（父路径前缀匹配）。 */
private fun buildTree(entries: List<ProjectEntry>): List<TreeNode> {
    val byParent = entries.groupBy { it.path.substringBeforeLast('/', "") }
    fun build(parent: String): List<TreeNode> =
        byParent[parent].orEmpty().map { entry ->
            TreeNode(entry, if (entry.isDirectory) build(entry.path) else emptyList())
        }
    return build("")
}

/** 按展开状态把树压平，得到要显示的行。 */
private fun visibleTreeRows(
    nodes: List<TreeNode>,
    expanded: Map<String, Boolean>,
    depth: Int = 0,
    out: MutableList<TreeRowData> = mutableListOf(),
): List<TreeRowData> {
    nodes.forEach { node ->
        val isOpen = expanded[node.entry.path] == true
        out += TreeRowData(node.entry, depth, isOpen)
        if (node.entry.isDirectory && isOpen) visibleTreeRows(node.children, expanded, depth + 1, out)
    }
    return out
}

/** 文件树弹窗的四种形态。 */
private sealed interface TreeDialog {
    data class NewEntry(val parentDir: String?, val directory: Boolean) : TreeDialog
    data class Rename(val entry: ProjectEntry) : TreeDialog
    data class Delete(val entry: ProjectEntry) : TreeDialog
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    description: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    val focusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Panel,
        title = { Text(title, color = V2Colors.Ink, fontSize = 15.sp) },
        text = {
            Column {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = V2Colors.Ink,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
                Spacer(Modifier.height(8.dp))
                Text(description, color = V2Colors.Muted, fontSize = 11.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun TabStrip(
    openFiles: List<OpenFile>,
    activePath: String?,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .background(V2Colors.Bg)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        openFiles.forEach { file ->
            val selected = file.path == activePath
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .background(if (selected) V2Colors.Bg else V2Colors.Panel)
                    .clickable { onSelect(file.path) }
                    .padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (file.dirty) file.name + " *" else file.name,
                    color = if (selected) V2Colors.Ink else V2Colors.Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
                IconButton(
                    onClick = { onClose(file.path) },
                    modifier = Modifier.width(26.dp).height(26.dp),
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "关闭",
                        tint = V2Colors.Muted,
                        modifier = Modifier.width(13.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(V2Colors.Stroke),
            )
        }
    }
}

@Composable
private fun EmptyEditorHint() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("选择左侧文件开始编辑", color = V2Colors.Muted, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "自动保存 · 语法高亮 · 断点调试（开发中）",
                color = V2Colors.Muted,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun StatusBar(
    project: Project?,
    activeFile: OpenFile?,
    cursorLine: Int,
    cursorColumn: Int,
    lspStatus: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .background(V2Colors.Panel)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = project?.language?.displayName ?: "",
            color = V2Colors.Muted,
            fontSize = 10.sp,
        )
        Text(
            text = activeFile?.path ?: "",
            color = V2Colors.Muted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = lspStatus,
            color = if (lspStatus.contains("：") && lspStatus.substringAfter("：").startsWith("缺少")) {
                V2Colors.AmberSoft
            } else {
                V2Colors.Muted
            },
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (activeFile != null) {
            Text(
                text = "行 ${cursorLine + 1}, 列 ${cursorColumn + 1}",
                color = V2Colors.Muted,
                fontSize = 10.sp,
            )
        }
        Text(
            text = when {
                activeFile == null -> ""
                activeFile.dirty -> "未保存"
                else -> "已保存"
            },
            color = if (activeFile?.dirty == true) V2Colors.AmberSoft else V2Colors.Muted,
            fontSize = 10.sp,
        )
    }
}

private val BreakpointRed = Color(0xFFF04C4C)

/** Material "bug_report" 图标（material-icons-core 里没有，这里用 Path 自己建一个）。 */
private val BugReportIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BugReport",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString(
            "M20,8h-2.81c-0.45,-0.78 -1.07,-1.45 -1.82,-1.96L17,4.41 15.59,3l-2.17,2.17" +
                "C12.96,5.06 12.49,5 12,5c-0.49,0 -0.96,0.06 -1.41,0.17L8.41,3 7,4.41l1.62,1.63" +
                "C7.88,6.55 7.26,7.22 6.81,8H4v2h2.09c-0.05,0.33 -0.09,0.66 -0.09,1v1H4v2h2v1" +
                "c0,0.34 0.04,0.67 0.09,1H4v2h2.81c1.04,1.79 2.97,3 5.19,3s4.15,-1.21 5.19,-3H20v-2" +
                "h-2.09c0.05,-0.33 0.09,-0.66 0.09,-1v-1h2v-2h-2v-1c0,-0.34 -0.04,-0.67 -0.09,-1H20V8z" +
                "M14,16h-4v-2h4v2zM14,12h-4v-2h4v2z",
        ).toNodes(),
        fill = SolidColor(Color.Black),
    ).build()
}

private fun sameFilePath(a: String, b: String): Boolean =
    java.io.File(a).normalize().absolutePath == java.io.File(b).normalize().absolutePath

/**
 * 新版界面（V2 配色）的项目工作区。
 *
 * 布局与旧版 ProjectScreen 完全一致（位置、按钮、面板、菜单都不变），
 * 只是把颜色换成 V2 配色，并把底部面板换成 V2 配色的 ConsolePanelV2 / DebugPanelV2。
 * 包一层 MaterialTheme，让 TextButton、OutlinedTextField 等默认主色也跟着 V2 走。
 */
@Composable
fun V2ProjectScreen(
    viewModel: ProjectFilesViewModel,
    runController: RunController,
    debugViewModel: DebugViewModel,
    preferences: EditorPreferences = EditorPreferences(),
    onBack: () -> Unit,
) {
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            primary = V2Colors.Green,
            onPrimary = V2Colors.OnGreen,
            secondary = V2Colors.Green,
            onSecondary = V2Colors.OnGreen,
            background = V2Colors.Bg,
            onBackground = V2Colors.Ink,
            surface = V2Colors.Panel,
            onSurface = V2Colors.Ink,
            surfaceVariant = V2Colors.Raised,
            onSurfaceVariant = V2Colors.Ink2,
            outline = V2Colors.Stroke,
            outlineVariant = V2Colors.Stroke,
            error = V2Colors.DangerSoft,
        ),
    ) {
        ProjectScreenBody(viewModel, runController, debugViewModel, preferences, onBack)
    }
}
