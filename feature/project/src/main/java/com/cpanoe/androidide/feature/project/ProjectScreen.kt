package com.cpanoe.androidide.feature.project

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectEntry
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.feature.code.CodeEditorPane
import com.cpanoe.androidide.feature.run.ConsolePanel
import com.cpanoe.androidide.feature.run.RunController
import com.cpanoe.androidide.uikit.IdeaColors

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
fun ProjectScreen(
    viewModel: ProjectFilesViewModel,
    runController: RunController,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val runState by runController.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val toolchain = remember(runState.exitCode, runState.running) { runController.status() }

    LaunchedEffect(state.errorMessage) {
        val message = state.errorMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeError()
        }
    }

    Scaffold(
        containerColor = IdeaColors.Background,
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
                    viewModel.saveNow()
                    runController.run(project)
                    viewModel.showConsole()
                },
                onToggleConsole = viewModel::toggleConsole,
            )

            HorizontalDivider(color = IdeaColors.Border)

            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                FileTreePane(
                    entries = state.entries,
                    activePath = state.activePath,
                    modifier = Modifier.width(168.dp).fillMaxHeight(),
                    onOpenFile = viewModel::openFile,
                )
                VerticalDivider(color = IdeaColors.Border)

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    TabStrip(
                        openFiles = state.openFiles,
                        activePath = state.activePath,
                        onSelect = viewModel::activate,
                        onClose = viewModel::closeFile,
                    )
                    HorizontalDivider(color = IdeaColors.Border)

                    val activeFile = state.activeFile
                    if (activeFile == null) {
                        EmptyEditorHint()
                    } else {
                        CodeEditorPane(
                            filePath = activeFile.path,
                            text = activeFile.content,
                            onTextChange = viewModel::onContentChanged,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            if (state.consoleVisible) {
                HorizontalDivider(color = IdeaColors.Border)
                ConsolePanel(
                    state = runState,
                    toolchain = toolchain,
                    onRun = {
                        val project = state.project ?: return@ConsolePanel
                        viewModel.saveNow()
                        runController.run(project)
                        viewModel.refreshEntries()
                    },
                    onStop = runController::stop,
                    onClear = runController::clear,
                    onSendStdin = runController::sendStdin,
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }

            StatusBar(project = state.project, activeFile = state.activeFile)
        }
    }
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
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(IdeaColors.Panel),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.width(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = IdeaColors.Text)
        }
        Text(
            text = project?.name ?: "项目",
            color = IdeaColors.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 8.dp),
        )
        project?.language?.let { LanguageBadge(it) }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onSave, enabled = dirty) {
            Text(if (dirty) "保存 *" else "已保存", fontSize = 12.sp)
        }
        IconButton(onClick = onRun, enabled = !running) {
            Icon(
                Icons.Default.PlayArrow,
                contentDescription = "运行",
                tint = if (running) IdeaColors.TextDim else IdeaColors.Success,
            )
        }
        IconButton(onClick = onToggleConsole) {
            Icon(
                if (consoleVisible) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = "控制台",
                tint = IdeaColors.TextDim,
            )
        }
    }
}

@Composable
private fun LanguageBadge(language: ProjectLanguage) {
    Box(
        modifier = Modifier
            .background(Color(0xFF464A4D))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = language.displayName,
            color = IdeaColors.TextDim,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun FileTreePane(
    entries: List<ProjectEntry>,
    activePath: String?,
    modifier: Modifier = Modifier,
    onOpenFile: (String) -> Unit,
) {
    Column(modifier = modifier.background(IdeaColors.Panel)) {
        Text(
            text = "项目",
            color = IdeaColors.TextDim,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        )
        LazyColumn {
            items(entries, key = { it.path }) { entry ->
                val depth = entry.path.count { it == '/' }
                val selected = entry.path == activePath
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (selected) IdeaColors.Selection else Color.Transparent)
                        .clickable(enabled = !entry.isDirectory) { onOpenFile(entry.path) }
                        .padding(start = (8 + depth * 10).dp, top = 5.dp, bottom = 5.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (entry.isDirectory) "▸ " else "  ",
                        color = IdeaColors.TextDim,
                        fontSize = 11.sp,
                    )
                    Text(
                        text = entry.name,
                        color = if (entry.isDirectory) IdeaColors.Warning else IdeaColors.Text,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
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
            .background(IdeaColors.PanelDark)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        openFiles.forEach { file ->
            val selected = file.path == activePath
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .background(if (selected) IdeaColors.Background else IdeaColors.Panel)
                    .clickable { onSelect(file.path) }
                    .padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (file.dirty) file.name + " *" else file.name,
                    color = if (selected) IdeaColors.Text else IdeaColors.TextDim,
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
                        tint = IdeaColors.TextDim,
                        modifier = Modifier.width(13.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(IdeaColors.Border),
            )
        }
    }
}

@Composable
private fun EmptyEditorHint() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("选择左侧文件开始编辑", color = IdeaColors.TextDim, fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "自动保存 · 语法高亮 · 断点调试（开发中）",
                color = IdeaColors.TextDim,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun StatusBar(project: Project?, activeFile: OpenFile?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .background(IdeaColors.Panel)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = project?.language?.displayName ?: "",
            color = IdeaColors.TextDim,
            fontSize = 10.sp,
        )
        Text(
            text = activeFile?.path ?: "",
            color = IdeaColors.TextDim,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = when {
                activeFile == null -> ""
                activeFile.dirty -> "未保存"
                else -> "已保存"
            },
            color = if (activeFile?.dirty == true) IdeaColors.Warning else IdeaColors.TextDim,
            fontSize = 10.sp,
        )
    }
}
