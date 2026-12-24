package com.cpanoe.androidide.feature.project.v2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.data.model.ProjectEntry
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.feature.code.CodeEditorPane
import com.cpanoe.androidide.feature.code.triggerCompletion
import com.cpanoe.androidide.feature.debug.DebugPanelV2
import com.cpanoe.androidide.feature.debug.DebugViewModel
import com.cpanoe.androidide.feature.project.ProjectFilesViewModel
import com.cpanoe.androidide.feature.project.ProjectSearchHit
import com.cpanoe.androidide.feature.run.RunController
import com.cpanoe.androidide.feature.run.SourcePaths
import com.cpanoe.androidide.feature.run.ToolchainStatus
import com.cpanoe.androidide.services.lsp.LspLocation
import com.cpanoe.androidide.uikit.V2Colors
import com.cpanoe.androidide.uikit.V2Icons
import kotlinx.coroutines.launch
import java.io.File

/**
 * 新版工作区（编辑器页）。
 *
 * 结构（从上到下）：
 * ┌ 顶栏：返回 / 项目名 + 当前文件 / 保存状态 / ⋮ 菜单
 * ├ 标签栏：多文件标签 + 新建
 * ├ 编辑器（占满剩余空间）
 * ├ 语言服务不可用提示条（只在缺少工具链时出现）
 * ├ 状态栏：语言 · 行列 / 空格宽度 · utf-8 · 断点开关
 * └ 底部操作栏：运行 / 停止 / 调试 / 输出
 *
 * 输出面板和调试面板是从底部盖住编辑区的半屏面板（再点一次按钮或点收起箭头回到编辑区）。
 * 所有真正的功能（文件、保存、编译运行、LSP、调试）都由旧版同一批 ViewModel 提供，
 * 这里只负责显示与交互。
 */
@Composable
fun V2ProjectScreen(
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
    val context = LocalContext.current

    var showMenu by remember { mutableStateOf(false) }
    var findVisible by remember { mutableStateOf(false) }
    var settingsVisible by remember { mutableStateOf(false) }
    var debugVisible by remember { mutableStateOf(false) }
    var treeVisible by remember { mutableStateOf(false) }
    var treeDialog by remember { mutableStateOf<TreeDialog?>(null) }
    var editorRef by remember { mutableStateOf<io.github.rosemoe.sora.widget.CodeEditor?>(null) }
    var pendingSeek by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var references by remember { mutableStateOf<List<LspLocation>?>(null) }
    var goToLineVisible by remember { mutableStateOf(false) }
    var goToLineInput by remember { mutableStateOf("") }
    var conditionVisible by remember { mutableStateOf(false) }
    var conditionInput by remember { mutableStateOf("") }
    var conditionLine by remember { mutableStateOf(1) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf<List<ProjectSearchHit>?>(null) }
    var searchRunning by remember { mutableStateOf(false) }
    var bannerDismissed by remember { mutableStateOf(false) }

    val language = state.project?.language
    val activeFile = state.activeFile
    val lspIssue = state.lspStatus.takeIf { it.removePrefix("智能提示：").startsWith("缺少") }
    LaunchedEffect(language) { bannerDismissed = false }

    // 当前暂停帧：自动打开源码文件、滚动到执行行并高亮（和旧版相同，读同一个 DebugViewModel）。
    val pausedActive = debugState.isPaused
    val pausedPath = if (pausedActive) debugState.currentSourcePath else null
    val pausedLine = if (pausedActive) debugState.currentLine else null
    val pausedFrameId = if (pausedActive) debugState.currentFrameId else null

    LaunchedEffect(pausedPath, pausedActive) {
        val source = pausedPath ?: return@LaunchedEffect
        val relative = withContextIO { viewModel.relativePathOf(source) } ?: return@LaunchedEffect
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

    LaunchedEffect(pendingSeek, editorRef) {
        val seek = pendingSeek ?: return@LaunchedEffect
        val editor = editorRef ?: return@LaunchedEffect
        editor.setSelection(seek.first, seek.second)
        editor.ensurePositionVisible(seek.first, seek.second)
        pendingSeek = null
    }

    val runProject: () -> Unit = {
        val project = state.project
        if (project != null) {
            scope.launch {
                viewModel.saveAll()
                runController.run(project)
                viewModel.showConsole()
                viewModel.refreshEntries()
            }
        }
    }
    val toggleBreakpoint: () -> Unit = {
        val active = state.activeFile
        if (active == null) {
            scope.launch { snackbarHostState.showSnackbar("先打开一个文件") }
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
            // ---------- 顶栏 ----------
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = V2Colors.Ink)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.project?.name ?: "",
                        color = V2Colors.Ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (language != null) {
                        Text(
                            text = "${activeFile?.name ?: language.sourceFileName} · ${language.displayName}",
                            color = V2Colors.Muted,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val dirty = state.openFiles.any { it.dirty }
                Text(
                    text = if (dirty) "未保存" else "已保存",
                    color = if (dirty) V2Colors.AmberSoft else V2Colors.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 6.dp, end = 2.dp),
                )
                Box {
                    IconButton(onClick = { showMenu = !showMenu }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = V2Colors.Muted)
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = V2Colors.Raised,
                    ) {
                        fun close() { showMenu = false }
                        V2MenuItem("运行配置…") { close(); settingsVisible = true }
                        V2MenuItem("切换断点（当前行）") { close(); toggleBreakpoint() }
                        V2MenuItem("条件断点（当前行）…") {
                            close()
                            val active = state.activeFile
                            if (active == null) {
                                scope.launch { snackbarHostState.showSnackbar("先打开一个文件") }
                            } else {
                                conditionLine = state.cursorLine + 1
                                conditionInput = debugViewModel.conditionOf(active.path, state.cursorLine + 1).orEmpty()
                                conditionVisible = true
                            }
                        }
                        V2MenuItem("跳转到定义") {
                            close()
                            val active = state.activeFile
                            if (active == null) {
                                scope.launch { snackbarHostState.showSnackbar("先打开一个文件") }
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
                        }
                        V2MenuItem("查找引用") {
                            close()
                            val active = state.activeFile
                            if (active == null) {
                                scope.launch { snackbarHostState.showSnackbar("先打开一个文件") }
                            } else {
                                scope.launch {
                                    val hits = viewModel.findReferences(active.path, state.cursorLine, state.cursorColumn)
                                    if (hits.isEmpty()) snackbarHostState.showSnackbar("没有找到引用：语言服务器可能未就绪")
                                    else references = hits
                                }
                            }
                        }
                        V2MenuItem("手动触发补全") { close(); editorRef?.triggerCompletion() }
                        V2MenuItem(if (findVisible) "关闭查找替换" else "查找 / 替换（当前文件）") {
                            close()
                            findVisible = !findVisible
                        }
                        V2MenuItem("项目文件…") { close(); treeVisible = true }
                        V2MenuItem("跳转到行…") { close(); goToLineInput = ""; goToLineVisible = true }
                        V2MenuItem("在项目中查找…") { close(); searchVisible = true }
                        V2MenuItem("导出项目为 zip") {
                            close()
                            exportLauncher.launch("${viewModel.projectName()}.zip")
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // ---------- 标签栏 ----------
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .background(V2Colors.Bg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.openFiles.forEach { file ->
                                V2Tab(
                                    name = file.name,
                                    active = file.path == state.activePath,
                                    dirty = file.dirty,
                                    onClick = { viewModel.activate(file.path) },
                                    onClose = { viewModel.closeFile(file.path) },
                                )
                            }
                        }
                        IconButton(
                            onClick = { treeDialog = TreeDialog.NewEntry(null, false) },
                            modifier = Modifier.width(40.dp).fillMaxHeight(),
                        ) {
                            Text("＋", color = V2Colors.Muted, fontSize = 18.sp)
                        }
                    }
                    HorizontalDivider(color = V2Colors.Stroke)

                    // ---------- 编辑器 ----------
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (activeFile == null) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("还没有打开的文件", color = V2Colors.Ink2, fontSize = 15.sp)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "点右上角 ＋ 新建文件，或从 ⋮ → 项目文件里选一个。",
                                    color = V2Colors.Muted,
                                    fontSize = 12.sp,
                                )
                            }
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
                                breakpoints = debugViewModel.breakpointLines(activeFile.path).map { it - 1 }.toSet(),
                            )
                        }
                    }

                    // ---------- 语言服务不可用提示条 ----------
                    if (lspIssue != null && !bannerDismissed) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(V2Colors.BannerBg)
                                .border(0.5.dp, V2Colors.BannerStroke)
                                .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("⚠", color = V2Colors.AmberSoft, fontSize = 14.sp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${language?.displayName ?: ""} 智能提示不可用",
                                    color = V2Colors.AmberSoft,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val tool = lspIssue.removePrefix("智能提示：").removePrefix("缺少 ").substringBefore("：").trim()
                                Text(
                                    text = "缺少 $tool 语言服务 · 可在「工具链」里安装",
                                    color = V2Colors.Muted,
                                    fontSize = 11.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { bannerDismissed = true }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "忽略提示", tint = V2Colors.Muted, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // ---------- 状态栏 ----------
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(26.dp)
                            .background(V2Colors.Bg)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (language != null) {
                            Box(
                                modifier = Modifier.size(6.dp).clip(CircleShape)
                                    .background(if (language == ProjectLanguage.JAVA) V2Colors.Java else if (language == ProjectLanguage.PYTHON) V2Colors.Python else V2Colors.Green),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(language.displayName, color = V2Colors.Muted, fontSize = 10.5.sp)
                            Spacer(Modifier.width(12.dp))
                        }
                        if (activeFile != null) {
                            Text(
                                text = "Ln ${state.cursorLine + 1}, Col ${state.cursorColumn + 1}",
                                color = V2Colors.Muted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = "空格: ${preferences.tabWidth}",
                            color = V2Colors.Muted,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("utf-8", color = V2Colors.Muted, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                        if (activeFile != null) {
                            val here = debugViewModel.isBreakpointAt(activeFile.path, state.cursorLine + 1)
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier.size(22.dp).clickable(onClick = toggleBreakpoint),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(11.dp)
                                        .clip(CircleShape)
                                        .background(if (here) V2Colors.Danger else Color.Transparent)
                                        .border(1.dp, if (here) V2Colors.Danger else V2Colors.Muted, CircleShape),
                                )
                            }
                        }
                    }

                    // ---------- 底部操作栏（输出/调试面板盖上来时不显示） ----------
                    if (!state.consoleVisible && !debugVisible) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(V2Colors.Bg)
                                .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // 运行
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (runState.running) V2Colors.GreenDim else V2Colors.Green)
                                    .clickable(enabled = !runState.running, onClick = runProject),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Text("▶", color = V2Colors.OnGreen, fontSize = 13.sp)
                                Spacer(Modifier.width(8.dp))
                                Text("运行", color = V2Colors.OnGreen, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                            // 停止
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(V2Colors.Raised)
                                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(12.dp))
                                    .clickable(enabled = runState.running) { runController.stop() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .size(11.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(if (runState.running) V2Colors.DangerSoft else V2Colors.Faint),
                                )
                            }
                            // 调试
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (debugVisible) V2Colors.SelectBg else V2Colors.Raised)
                                    .border(1.dp, if (debugVisible) V2Colors.Green.copy(alpha = 0.6f) else V2Colors.Stroke, RoundedCornerShape(12.dp))
                                    .clickable {
                                        debugVisible = !debugVisible
                                        if (debugVisible) {
                                            viewModel.saveNow()
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    V2Icons.BugReport,
                                    contentDescription = "调试",
                                    tint = if (debugVisible) V2Colors.GreenSoft else V2Colors.Ink2,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            // 输出
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(V2Colors.Raised)
                                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(12.dp))
                                    .clickable(enabled = true) {
                                        if (debugVisible) debugVisible = false
                                        viewModel.toggleConsole()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(">_", color = V2Colors.Ink2, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // ---------- 半屏面板（层级在编辑区上方，从底部盖住） ----------
                if (treeVisible) {
                    V2FileSheet(
                        entries = state.entries,
                        activePath = state.activePath,
                        onOpen = { path -> viewModel.openFile(path); treeVisible = false },
                        onNewEntry = { parent, dir -> treeDialog = TreeDialog.NewEntry(parent, dir) },
                        onRename = { entry -> treeDialog = TreeDialog.Rename(entry) },
                        onDelete = { entry -> treeDialog = TreeDialog.Delete(entry) },
                        onClose = { treeVisible = false },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.72f),
                    )
                } else if (debugVisible) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.72f)
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                            .background(V2Colors.Panel),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(V2Colors.StrokeStrong))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("调试", color = V2Colors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { debugVisible = false }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "收起调试面板", tint = V2Colors.Muted)
                            }
                        }
                        DebugPanelV2(
                            state = debugState,
                            onStart = {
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
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                } else if (state.consoleVisible) {
                    V2OutputSheet(
                        state = runState,
                        onRun = runProject,
                        onStop = runController::stop,
                        onClear = runController::clear,
                        onSendStdin = runController::sendStdin,
                        onOpenLocation = { path, line ->
                            val projectDir = viewModel.projectDirOrNull()
                            val relative = if (projectDir != null) {
                                SourcePaths.toProjectRelative(File(projectDir), path)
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
                        onCollapse = { viewModel.toggleConsole() },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.72f),
                    )
                }
            }
        }
    }

    // ---------- 对话框 ----------
    when (val dialog = treeDialog) {
        is TreeDialog.NewEntry -> V2NameDialog(
            title = if (dialog.directory) "新建目录" else "新建文件",
            initial = "",
            confirmLabel = "创建",
            description = if (dialog.parentDir.isNullOrEmpty()) "位置：项目根目录" else "位置：${dialog.parentDir}",
            onDismiss = { treeDialog = null },
            onConfirm = { name ->
                if (dialog.directory) viewModel.createDirectory(dialog.parentDir, name)
                else viewModel.createFile(dialog.parentDir, name)
                treeDialog = null
            },
        )

        is TreeDialog.Rename -> V2NameDialog(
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

        is TreeDialog.Delete -> V2ConfirmDialog(
            title = "删除",
            message = "确定删除 ${dialog.entry.path}" + if (dialog.entry.isDirectory) " 及其全部内容？" else " ？",
            confirmLabel = "删除",
            onDismiss = { treeDialog = null },
            onConfirm = {
                viewModel.delete(dialog.entry.path)
                treeDialog = null
            },
        )

        null -> Unit
    }

    if (settingsVisible) {
        V2RunSettingsDialog(
            entryFile = state.project?.entryFile.orEmpty(),
            runArgs = state.project?.runArgs.orEmpty(),
            onDismiss = { settingsVisible = false },
            onConfirm = { entryFile, runArgs ->
                viewModel.updateSettings(entryFile, runArgs)
                settingsVisible = false
            },
        )
    }

    references?.let { hits ->
        V2ReferencesDialog(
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
        V2SearchDialog(
            query = searchQuery,
            running = searchRunning,
            hits = searchHits,
            onQueryChange = { searchQuery = it },
            onSearch = {
                val query = searchQuery
                if (query.isNotBlank()) {
                    searchRunning = true
                    scope.launch {
                        searchHits = viewModel.searchInProject(query)
                        searchRunning = false
                    }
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
        V2GoToLineDialog(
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
            V2ConditionDialog(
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

// =====================================================================================
// 顶栏 / 标签 / 底部按钮
// =====================================================================================

@Composable
private fun ColumnScope.V2MenuItem(label: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label, color = V2Colors.Ink, fontSize = 13.sp) },
        onClick = onClick,
    )
}

@Composable
private fun V2Tab(name: String, active: Boolean, dirty: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    Box(
        modifier = Modifier
            .height(40.dp)
            .background(if (active) V2Colors.Panel else V2Colors.Bg)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = name + if (dirty) " ●" else "",
                color = if (active) V2Colors.Ink else V2Colors.Muted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            Box(
                modifier = Modifier.size(28.dp).clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.Close, contentDescription = "关闭 $name", tint = V2Colors.Muted, modifier = Modifier.size(13.dp))
            }
        }
        if (active) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp).background(V2Colors.Ink2))
        }
    }
}

// =====================================================================================
// 输出面板（半屏）
// =====================================================================================

@Composable
private fun V2OutputSheet(
    state: RunController.State,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onSendStdin: (String) -> Unit,
    onOpenLocation: (path: String, line: Int) -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    var tab by remember { mutableStateOf(0) } // 0 = 输出，1 = 问题
    val listState = rememberLazyListState()
    var stdin by remember { mutableStateOf("") }
    val problems = remember(state.lines) { state.lines.filter { it.location != null } }

    LaunchedEffect(state.lines.size, tab) {
        if (state.lines.isNotEmpty()) listState.scrollToItem(state.lines.size - 1)
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(V2Colors.Panel),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(V2Colors.StrokeStrong))
        }
        // 顶部标签：输出 / 问题 + 清空 + 复制 + 收起
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            V2SheetTab(">_", "输出", active = tab == 0) { tab = 0 }
            V2SheetTab("⚠", "问题", active = tab == 1) { tab = 1 }
            Spacer(Modifier.weight(1f))
            Text(
                "清空",
                color = V2Colors.Muted,
                fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClear).padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)).clickable {
                    val text = state.lines.joinToString("\n") { it.text }
                    clipboard.setText(AnnotatedString(text.ifEmpty { "（暂无输出）" }))
                },
                contentAlignment = Alignment.Center,
            ) {
                Text("⧉", color = V2Colors.Muted, fontSize = 15.sp)
            }
            Box(
                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(6.dp)).clickable(onClick = onCollapse),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "收起输出", tint = V2Colors.Muted)
            }
        }
        HorizontalDivider(color = V2Colors.Stroke)

        if (tab == 0) {
            if (state.lines.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有运行输出", color = V2Colors.Ink2, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("点下面的「再次运行」开始编译运行。", color = V2Colors.Muted, fontSize = 11.5.sp)
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    items(state.lines, key = { it.id }) { line ->
                        val location = line.location
                        val base = Modifier.fillMaxWidth().padding(vertical = 1.5.dp)
                        Text(
                            text = line.text,
                            color = when (line.kind) {
                                RunController.Kind.SYSTEM -> V2Colors.Faint
                                RunController.Kind.INFO -> V2Colors.GreenSoft
                                RunController.Kind.STDOUT -> V2Colors.Ink
                                RunController.Kind.STDERR -> V2Colors.DangerSoft
                            },
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp,
                            softWrap = true,
                            modifier = if (location != null) base.clickable { onOpenLocation(location.path, location.line) } else base,
                        )
                    }
                }
            }
        } else {
            if (problems.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("没有问题", color = V2Colors.Ink2, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("编译错误会列在这里，点一条可以跳到对应代码行。", color = V2Colors.Muted, fontSize = 11.5.sp)
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    items(problems, key = { it.id }) { line ->
                        val location = line.location ?: return@items
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenLocation(location.path, location.line) }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        ) {
                            Text("⚠", color = V2Colors.AmberSoft, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp))
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(line.text, color = V2Colors.DangerSoft, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp)
                                Text(
                                    text = "${location.path}:${location.line}",
                                    color = V2Colors.Muted,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 标准输入（程序运行中可用）
        if (state.running) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(V2Colors.Bg)
                        .border(1.dp, V2Colors.Stroke, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    if (stdin.isEmpty()) Text("发送到标准输入", color = V2Colors.Faint, fontSize = 11.5.sp)
                    BasicTextField(
                        value = stdin,
                        onValueChange = { stdin = it },
                        textStyle = TextStyle(color = V2Colors.Ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(V2Colors.Green),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            if (stdin.isNotEmpty()) {
                                onSendStdin(stdin)
                                stdin = ""
                            }
                        }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "发送",
                    color = if (stdin.isEmpty()) V2Colors.Faint else V2Colors.GreenSoft,
                    fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = stdin.isNotEmpty()) {
                        onSendStdin(stdin)
                        stdin = ""
                    }.padding(horizontal = 8.dp, vertical = 8.dp),
                )
            }
        }

        HorizontalDivider(color = V2Colors.Stroke)
        // 底部：运行状态 + 再次运行 / 停止
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        state.running -> "正在运行"
                        state.exitCode != null -> if (state.exitCode == 0) "运行完成" else "运行出错"
                        else -> "准备就绪"
                    },
                    color = when {
                        state.running -> V2Colors.AmberSoft
                        state.exitCode != null && state.exitCode != 0 -> V2Colors.DangerSoft
                        else -> V2Colors.Green
                    },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                val detail = when {
                    state.running -> "点「停止」可以中断程序"
                    state.exitCode != null -> "退出码 ${state.exitCode}" + (state.elapsedMs?.let { " · 用时 %.2fs".format(it / 1000.0) } ?: "")
                    else -> "还没有运行记录"
                }
                Text(detail, color = V2Colors.Muted, fontSize = 10.5.sp)
            }
            if (state.running) {
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(V2Colors.Raised)
                        .border(1.dp, V2Colors.Stroke, RoundedCornerShape(10.dp))
                        .clickable(onClick = onStop)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(V2Colors.DangerSoft))
                    Spacer(Modifier.width(8.dp))
                    Text("停止", color = V2Colors.DangerSoft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            } else {
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(V2Colors.Green)
                        .clickable(onClick = onRun)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("▶", color = V2Colors.OnGreen, fontSize = 11.sp)
                    Spacer(Modifier.width(6.dp))
                    Text("再次运行", color = V2Colors.OnGreen, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun V2SheetTab(icon: String, label: String, active: Boolean, onClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxHeight().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(icon, color = if (active) V2Colors.GreenSoft else V2Colors.Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Spacer(Modifier.width(6.dp))
            Text(label, color = if (active) V2Colors.Ink else V2Colors.Muted, fontSize = 12.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        }
        if (active) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(V2Colors.Green))
        }
    }
}

// =====================================================================================
// 项目文件面板
// =====================================================================================

private data class V2TreeNode(val entry: ProjectEntry, val children: List<V2TreeNode>)
private data class V2TreeRow(val entry: ProjectEntry, val depth: Int, val expanded: Boolean)
private sealed interface TreeDialog {
    data class NewEntry(val parentDir: String?, val directory: Boolean) : TreeDialog
    data class Rename(val entry: ProjectEntry) : TreeDialog
    data class Delete(val entry: ProjectEntry) : TreeDialog
}

private fun v2BuildTree(entries: List<ProjectEntry>): List<V2TreeNode> {
    val byParent = entries.groupBy { it.path.substringBeforeLast('/', "") }
    fun build(parent: String): List<V2TreeNode> =
        byParent[parent].orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name })).map { entry ->
            V2TreeNode(entry, if (entry.isDirectory) build(entry.path) else emptyList())
        }
    return build("")
}

private fun v2VisibleRows(nodes: List<V2TreeNode>, expanded: Map<String, Boolean>, depth: Int = 0, out: MutableList<V2TreeRow> = mutableListOf()): List<V2TreeRow> {
    nodes.forEach { node ->
        val isOpen = expanded[node.entry.path] ?: true
        out += V2TreeRow(node.entry, depth, isOpen)
        if (node.entry.isDirectory && isOpen) v2VisibleRows(node.children, expanded, depth + 1, out)
    }
    return out
}

@Composable
private fun V2FileSheet(
    entries: List<ProjectEntry>,
    activePath: String?,
    onOpen: (String) -> Unit,
    onNewEntry: (String?, Boolean) -> Unit,
    onRename: (ProjectEntry) -> Unit,
    onDelete: (ProjectEntry) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var menuPath by remember { mutableStateOf<String?>(null) }
    val rows = remember(entries, expanded) { v2VisibleRows(v2BuildTree(entries), expanded) }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .background(V2Colors.Panel),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(V2Colors.StrokeStrong))
        }
        Row(
            modifier = Modifier.fillMaxWidth().height(44.dp).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("项目文件", color = V2Colors.Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Text(
                "＋ 新建文件",
                color = V2Colors.GreenSoft,
                fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onNewEntry(null, false) }.padding(horizontal = 6.dp, vertical = 6.dp),
            )
            Text(
                "＋ 新建目录",
                color = V2Colors.GreenSoft,
                fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onNewEntry(null, true) }.padding(horizontal = 6.dp, vertical = 6.dp),
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭项目文件", tint = V2Colors.Muted, modifier = Modifier.size(18.dp))
            }
        }
        HorizontalDivider(color = V2Colors.Stroke)
        if (rows.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("项目里还没有文件，点上面的「新建文件」开始。", color = V2Colors.Muted, fontSize = 12.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp)) {
                items(rows, key = { it.entry.path }) { row ->
                    val entry = row.entry
                    val active = entry.path == activePath
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (active) V2Colors.SelectBg else Color.Transparent)
                            .clickable {
                                if (entry.isDirectory) {
                                    expanded = expanded + (entry.path to !(row.expanded))
                                } else {
                                    onOpen(entry.path)
                                }
                            }
                            .padding(start = (10 + row.depth * 14).dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (entry.isDirectory) {
                            Icon(
                                if (row.expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                                contentDescription = null,
                                tint = V2Colors.Muted,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Spacer(Modifier.width(16.dp))
                        }
                        Text(
                            text = entry.name,
                            color = if (active) V2Colors.GreenSoft else if (entry.isDirectory) V2Colors.Ink2 else V2Colors.Ink,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            Box(
                                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).clickable { menuPath = entry.path },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.MoreVert, contentDescription = "文件操作", tint = V2Colors.Muted, modifier = Modifier.size(16.dp))
                            }
                            DropdownMenu(
                                expanded = menuPath == entry.path,
                                onDismissRequest = { menuPath = null },
                                containerColor = V2Colors.Raised,
                            ) {
                                if (entry.isDirectory) {
                                    DropdownMenuItem(text = { Text("在此新建文件", fontSize = 12.sp, color = V2Colors.Ink) }, onClick = { menuPath = null; onNewEntry(entry.path, false) })
                                    DropdownMenuItem(text = { Text("在此新建目录", fontSize = 12.sp, color = V2Colors.Ink) }, onClick = { menuPath = null; onNewEntry(entry.path, true) })
                                }
                                DropdownMenuItem(text = { Text("重命名", fontSize = 12.sp, color = V2Colors.Ink) }, onClick = { menuPath = null; onRename(entry) })
                                DropdownMenuItem(text = { Text("删除", fontSize = 12.sp, color = V2Colors.DangerSoft) }, onClick = { menuPath = null; onDelete(entry) })
                            }
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================================
// 对话框
// =====================================================================================

@Composable
private fun v2TextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = V2Colors.Ink,
    unfocusedTextColor = V2Colors.Ink,
    focusedBorderColor = V2Colors.Green,
    unfocusedBorderColor = V2Colors.StrokeStrong,
    cursorColor = V2Colors.Green,
    focusedContainerColor = V2Colors.Bg,
    unfocusedContainerColor = V2Colors.Bg,
)

@Composable
private fun V2DialogShell(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    confirmEnabled: Boolean = true,
    onConfirm: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = V2Colors.Raised,
        title = { Text(title, color = V2Colors.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
        text = { Column(modifier = Modifier.verticalScroll(rememberScrollState())) { content() } },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmEnabled) {
                Text(confirmLabel, color = if (confirmEnabled) V2Colors.GreenSoft else V2Colors.Faint)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = V2Colors.Muted) } },
    )
}

@Composable
private fun V2NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    description: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial) { mutableStateOf(initial) }
    V2DialogShell(title, onDismiss, confirmLabel, confirmEnabled = value.isNotBlank(), onConfirm = { onConfirm(value) }) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            colors = v2TextFieldColors(),
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(description, color = V2Colors.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun V2ConfirmDialog(title: String, message: String, confirmLabel: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    V2DialogShell(title, onDismiss, confirmLabel, onConfirm = onConfirm) {
        Text(message, color = V2Colors.Ink2, fontSize = 12.sp)
    }
}

@Composable
private fun V2RunSettingsDialog(
    entryFile: String,
    runArgs: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var entry by remember { mutableStateOf(entryFile) }
    var args by remember { mutableStateOf(runArgs) }
    V2DialogShell("运行配置", onDismiss, "保存", onConfirm = { onConfirm(entry.trim(), args) }) {
        Text("入口文件（留空使用默认）", color = V2Colors.Muted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = entry,
            onValueChange = { entry = it },
            singleLine = true,
            colors = v2TextFieldColors(),
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Text("命令行参数（用空格分隔）", color = V2Colors.Muted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = args,
            onValueChange = { args = it },
            singleLine = true,
            colors = v2TextFieldColors(),
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun V2GoToLineDialog(input: String, maxLine: Int, onInputChange: (String) -> Unit, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    val line = input.toIntOrNull()
    val valid = line != null && line in 1..maxLine.coerceAtLeast(1)
    V2DialogShell("跳转到行", onDismiss, "跳转", confirmEnabled = valid, onConfirm = { line?.let(onGo) }) {
        OutlinedTextField(
            value = input,
            onValueChange = { text -> onInputChange(text.filter { it.isDigit() }.take(6)) },
            singleLine = true,
            colors = v2TextFieldColors(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (valid) line?.let(onGo) }),
            placeholder = { Text("1 - $maxLine", color = V2Colors.Faint, fontSize = 13.sp) },
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text("输入 1 到 $maxLine 之间的行号", color = V2Colors.Muted, fontSize = 11.sp)
    }
}

@Composable
private fun V2ConditionDialog(line: Int, input: String, onInputChange: (String) -> Unit, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    V2DialogShell("条件断点（第 $line 行）", onDismiss, "确定", onConfirm = { onConfirm(input.trim()) }) {
        Text("留空表示普通断点（每次命中都停）。", color = V2Colors.Muted, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            singleLine = true,
            colors = v2TextFieldColors(),
            placeholder = { Text("例如：sum > 10", color = V2Colors.Faint, fontSize = 12.sp) },
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun V2ReferencesDialog(hits: List<LspLocation>, onDismiss: () -> Unit, onPick: (LspLocation) -> Unit) {
    V2DialogShell("引用（${hits.size} 处）", onDismiss, "关闭", onConfirm = onDismiss) {
        hits.take(200).forEach { hit ->
            Text(
                text = "${hit.path.substringAfterLast('/')}:${hit.line + 1}:${hit.character + 1}",
                color = V2Colors.Ink,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { onPick(hit) }.padding(vertical = 6.dp),
            )
        }
        if (hits.size > 200) {
            Text("只显示前 200 处，共 ${hits.size} 处。", color = V2Colors.Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun V2SearchDialog(
    query: String,
    running: Boolean,
    hits: List<ProjectSearchHit>?,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onDismiss: () -> Unit,
    onPick: (ProjectSearchHit) -> Unit,
) {
    V2DialogShell("在项目中查找", onDismiss, "查找", confirmEnabled = query.isNotBlank() && !running, onConfirm = onSearch) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            colors = v2TextFieldColors(),
            textStyle = TextStyle(color = V2Colors.Ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank() && !running) onSearch() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (running) {
            Text("查找中…", color = V2Colors.Muted, fontSize = 11.sp)
        } else if (hits != null) {
            Text("${hits.size} 处匹配", color = if (hits.isEmpty()) V2Colors.Muted else V2Colors.GreenSoft, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            hits.take(100).forEach { hit ->
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { onPick(hit) }.padding(vertical = 5.dp),
                ) {
                    Text("${hit.path}:${hit.line + 1}", color = V2Colors.GreenSoft, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Text(hit.preview.trim(), color = V2Colors.Ink2, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (hits.size > 100) Text("只显示前 100 处，共 ${hits.size} 处。", color = V2Colors.Muted, fontSize = 11.sp)
        }
    }
}

// =====================================================================================
// 小工具
// =====================================================================================

private suspend fun <T> withContextIO(block: () -> T): T? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching(block).getOrNull() }

private fun sameFilePath(a: String, b: String): Boolean =
    runCatching { File(a).canonicalPath == File(b).canonicalPath }.getOrDefault(a == b)
