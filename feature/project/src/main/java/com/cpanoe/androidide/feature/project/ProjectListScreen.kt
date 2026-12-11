package com.cpanoe.androidide.feature.project

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.uikit.IdeaColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 启动页：IDEA 风格的欢迎界面 —— 顶部工具栏 + 项目列表（无卡片阴影，纯平铺行）。
 */
@Composable
fun ProjectListScreen(
    viewModel: ProjectListViewModel,
    onOpenProject: (Project) -> Unit,
    onOpenProbe: () -> Unit = {},
    onOpenToolchain: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    // 系统文件选择器：选一个 zip 当作新项目导入。
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val displayName = queryDisplayName(context, uri) ?: "导入的项目.zip"
        viewModel.importProject(
            displayName = displayName,
            openStream = { resolver.openInputStream(uri) ?: throw IllegalStateException("无法读取所选文件") },
        ) { project ->
            scope.launch { snackbarHostState.showSnackbar("已导入：${project.name}") }
        }
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeError()
        }
    }

    Scaffold(
        containerColor = IdeaColors.Background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(IdeaColors.Panel)
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        "Android IDE",
                        color = IdeaColors.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "本地多语言开发环境",
                        color = IdeaColors.TextDim,
                        fontSize = 10.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showCreateDialog = true }) {
                    Icon(Icons.Default.Add, contentDescription = "新建项目", tint = IdeaColors.Accent)
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = IdeaColors.TextDim)
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = IdeaColors.Panel,
                    ) {
                        DropdownMenuItem(
                            text = { MenuLabel("新建项目") },
                            onClick = { showMenu = false; showCreateDialog = true },
                        )
                        DropdownMenuItem(
                            text = { MenuLabel("从 zip 导入项目") },
                            onClick = {
                                showMenu = false
                                runCatching {
                                    importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                }
                            },
                        )
                        HorizontalDivider(color = IdeaColors.Border)
                        DropdownMenuItem(
                            text = { MenuLabel("工具链管理") },
                            onClick = { showMenu = false; onOpenToolchain() },
                        )
                        DropdownMenuItem(
                            text = { MenuLabel("设置") },
                            onClick = { showMenu = false; onOpenSettings() },
                        )
                        DropdownMenuItem(
                            text = { MenuLabel("运行环境自检") },
                            onClick = { showMenu = false; onOpenProbe() },
                        )
                        HorizontalDivider(color = IdeaColors.Border)
                        DropdownMenuItem(
                            text = { MenuLabel("GitHub 仓库") },
                            onClick = {
                                showMenu = false
                                runCatching {
                                    context.startActivity(
                                        Intent(
                                            Intent.ACTION_VIEW,
                                            Uri.parse("https://github.com/Cpanoe/Android-IDE"),
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
            }
            HorizontalDivider(color = IdeaColors.Border)

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    state.isLoading -> CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = IdeaColors.Accent,
                    )

                    state.projects.isEmpty() -> EmptyProjectsHint(modifier = Modifier.align(Alignment.Center))

                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.projects, key = { it.id }) { project ->
                            ProjectRow(
                                project = project,
                                onOpen = { onOpenProject(project) },
                                onDelete = {
                                    scope.launch {
                                        val result = snackbarHostState.showSnackbar(
                                            message = "删除项目 ${project.name} ？",
                                            actionLabel = "删除",
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            viewModel.deleteProject(project)
                                        }
                                    }
                                },
                            )
                            HorizontalDivider(color = IdeaColors.Border)
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, language ->
                showCreateDialog = false
                viewModel.createProject(name, language) { project -> onOpenProject(project) }
            },
        )
    }
}

@Composable
private fun EmptyProjectsHint(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("还没有项目", color = IdeaColors.Text, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "点击右上角 + 新建一个项目。\n支持 Java / C / C++ / Python。",
            color = IdeaColors.TextDim,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun ProjectRow(project: Project, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LanguageTag(project.language)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                project.name,
                color = IdeaColors.Text,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "${project.language.sourceFileName} · ${formatTime(project.createdAt)}",
                color = IdeaColors.TextDim,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.width(36.dp)) {
            Icon(Icons.Default.Delete, contentDescription = "删除项目", tint = IdeaColors.TextDim)
        }
    }
}

/** 语言标签：模仿 IDEA 文件类型图标（用一个带色方块 + 缩写代替）。 */
@Composable
private fun LanguageTag(language: ProjectLanguage) {
    val color = when (language) {
        ProjectLanguage.JAVA -> Color(0xFFCC7832)
        ProjectLanguage.C -> Color(0xFF9876AA)
        ProjectLanguage.CPP -> Color(0xFF6A8759)
        ProjectLanguage.PYTHON -> Color(0xFF6897BB)
    }
    Box(
        modifier = Modifier
            .width(34.dp)
            .height(34.dp)
            .background(Color(0xFF464A4D)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = language.tag,
            color = color,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, ProjectLanguage) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(ProjectLanguage.PYTHON) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = IdeaColors.Panel,
        title = { Text("新建项目", color = IdeaColors.Text, fontSize = 15.sp) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("项目名", fontSize = 12.sp) },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = IdeaColors.Text,
                        fontSize = 14.sp,
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                Spacer(Modifier.height(16.dp))
                Text("语言", color = IdeaColors.TextDim, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                ProjectLanguage.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { item ->
                            LanguageOption(item, language == item) { language = item }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, language) }, enabled = name.isNotBlank()) {
                Text("创建")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun LanguageOption(language: ProjectLanguage, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .background(if (selected) IdeaColors.Selection else Color(0xFF464A4D))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = language.displayName,
            color = if (selected) Color.White else IdeaColors.Text,
            fontSize = 12.sp,
        )
    }
}

private fun formatTime(millis: Long): String {
    if (millis <= 0L) return "未知时间"
    val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
    return formatter.format(Date(millis))
}

@Composable
private fun MenuLabel(text: String) {
    Text(text, color = IdeaColors.Text, fontSize = 13.sp)
}

/** 从 SAF 的 Uri 里查出用户看到的文件名，用来给导入的项目命名。 */
private fun queryDisplayName(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
