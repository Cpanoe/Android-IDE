package com.cpanoe.androidide.feature.project.v2

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
import com.cpanoe.androidide.feature.project.ProjectListViewModel
import com.cpanoe.androidide.uikit.V2Colors
import kotlinx.coroutines.launch

/**
 * 新版项目首页（对应设计稿 index.html 的「项目首页」）。
 *
 * 顶栏只有「新建」和「更多」两个按钮：工具链、设置、GitHub 都收进「更多」菜单；
 * 新建项目改为底部弹层（语言 2×2 卡片 + 项目名）。
 */
@Composable
fun V2ProjectListScreen(
    viewModel: ProjectListViewModel,
    onOpenProject: (Project) -> Unit,
    onOpenToolchain: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showCreateSheet by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val displayName = v2QueryDisplayName(context, uri) ?: "导入的项目.zip"
        viewModel.importProject(
            displayName = displayName,
            openStream = { resolver.openInputStream(uri) ?: throw IllegalStateException("无法读取所选文件") },
        ) { project ->
            scope.launch { snackbarHostState.showSnackbar("已导入：${project.name}") }
        }
    }

    LaunchedEffect(state.errorMessage) {
        val message = state.errorMessage
        if (message != null && !showCreateSheet) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeError()
        }
    }

    Scaffold(
        containerColor = V2Colors.Bg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.navigationBars),
        ) {
            // 顶栏：标题 + 新建 + 更多
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Android IDE",
                        color = V2Colors.Ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "本地多语言开发环境",
                        color = V2Colors.Muted,
                        fontSize = 11.sp,
                    )
                }
                IconButton(onClick = { showCreateSheet = true }) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = "新建项目",
                        tint = V2Colors.Ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "更多",
                            tint = V2Colors.Ink,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = V2Colors.Raised,
                    ) {
                        V2MenuItem("新建项目") { showMenu = false; showCreateSheet = true }
                        V2MenuItem("从 zip 导入项目") {
                            showMenu = false
                            runCatching {
                                importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                            }
                        }
                        HorizontalDivider(color = V2Colors.Stroke)
                        V2MenuItem("工具链管理") { showMenu = false; onOpenToolchain() }
                        V2MenuItem("设置") { showMenu = false; onOpenSettings() }
                        HorizontalDivider(color = V2Colors.Stroke)
                        V2MenuItem("GitHub 仓库") {
                            showMenu = false
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://github.com/Cpanoe/Android-IDE"),
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            // 列表表头：项目 + 数量
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text("项目", color = V2Colors.Ink2, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(6.dp))
                Text("${state.projects.size}", color = V2Colors.Faint, fontSize = 12.sp)
            }
            HorizontalDivider(color = V2Colors.Stroke)

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    state.isLoading -> CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = V2Colors.Green,
                    )

                    state.projects.isEmpty() -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("还没有项目", color = V2Colors.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "点击右上角 + 新建一个项目\n支持 Java / C / C++ / Python",
                            color = V2Colors.Muted,
                            fontSize = 12.sp,
                        )
                    }

                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.projects, key = { it.id }) { project ->
                            V2ProjectRow(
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
                            HorizontalDivider(color = V2Colors.Stroke)
                        }
                    }
                }
            }
        }
    }

    if (showCreateSheet) {
        V2CreateProjectSheet(
            errorMessage = state.errorMessage,
            onDismiss = {
                showCreateSheet = false
                viewModel.consumeError()
            },
            onConfirm = { name, language ->
                showCreateSheet = false
                viewModel.createProject(name, language) { project -> onOpenProject(project) }
            },
        )
    }
}

@Composable
private fun V2MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = V2Colors.Ink, fontSize = 14.sp) },
        onClick = onClick,
    )
}

@Composable
private fun V2ProjectRow(project: Project, onOpen: () -> Unit, onDelete: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        V2LanguageBadge(project.language, size = 40)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                project.name,
                color = V2Colors.Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "${project.language.sourceFileName} · ${project.language.displayName} · ${v2RelativeTime(project.createdAt)}",
                color = V2Colors.Muted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menuOpen = true }) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = "项目菜单",
                    tint = V2Colors.Muted,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = V2Colors.Raised,
            ) {
                V2MenuItem("打开") { menuOpen = false; onOpen() }
                V2MenuItem("删除项目") { menuOpen = false; onDelete() }
            }
        }
    }
}

/** 语言角标：圆角方块 + 单色字母（新版首页里 J 橙、Py 蓝、C/C++ 绿）。 */
@Composable
fun V2LanguageBadge(language: ProjectLanguage, size: Int = 36) {
    val color = when (language) {
        ProjectLanguage.JAVA -> V2Colors.Java
        ProjectLanguage.PYTHON -> V2Colors.Python
        ProjectLanguage.C, ProjectLanguage.CPP -> V2Colors.GreenSoft
    }
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(V2Colors.Panel, RoundedCornerShape((size / 4).dp))
            .border(1.dp, V2Colors.Stroke, RoundedCornerShape((size / 4).dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = language.tag,
            color = color,
            fontSize = if (language.tag.length > 2) 11.sp else 13.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** 新建项目底部弹层：选语言（2×2 卡片）→ 填名字 → 创建并打开。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun V2CreateProjectSheet(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, ProjectLanguage) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(ProjectLanguage.JAVA) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = V2Colors.Panel,
        contentColor = V2Colors.Ink,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            BottomSheetDefaults.DragHandle(
                color = V2Colors.StrokeStrong,
                width = 36.dp,
                height = 4.dp,
            )
        },
        scrimColor = Color(0xB3000000),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "新建项目",
                    color = V2Colors.Ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = V2Colors.Muted, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text("选择语言", color = V2Colors.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))

            // 2×2 语言卡片
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectLanguage.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { item ->
                            V2LanguageCard(
                                language = item,
                                selected = language == item,
                                onClick = { language = item },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("项目名称", color = V2Colors.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = TextStyle(color = V2Colors.Ink, fontSize = 15.sp),
                cursorBrush = SolidColor(V2Colors.Green),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (name.isNotBlank()) onConfirm(name, language) },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(V2Colors.Bg, RoundedCornerShape(12.dp))
                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 15.dp),
                decorationBox = { inner ->
                    Box {
                        if (name.isEmpty()) {
                            Text("例如：my-app", color = V2Colors.Faint, fontSize = 15.sp)
                        }
                        inner()
                    }
                },
            )

            if (errorMessage != null) {
                Spacer(Modifier.height(8.dp))
                Text(errorMessage, color = V2Colors.DangerSoft, fontSize = 12.sp)
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.Top) {
                Text("ⓘ", color = V2Colors.Muted, fontSize = 12.sp)
                Spacer(Modifier.width(6.dp))
                Text(
                    "将生成模板文件 ${language.sourceFileName}，创建后可直接编译运行。",
                    color = V2Colors.Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            Spacer(Modifier.height(16.dp))
            val enabled = name.isNotBlank()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .background(
                        if (enabled) V2Colors.Green else V2Colors.Green.copy(alpha = 0.35f),
                        RoundedCornerShape(12.dp),
                    )
                    .clickable(enabled = enabled) { onConfirm(name, language) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text("＋", color = V2Colors.OnGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    "创建并打开",
                    color = V2Colors.OnGreen,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun V2LanguageCard(
    language: ProjectLanguage,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .height(64.dp)
            .background(if (selected) V2Colors.SelectBg else V2Colors.Bg, shape)
            .border(1.dp, if (selected) V2Colors.Green else V2Colors.Stroke, shape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(V2Colors.Control, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = language.tag,
                color = when (language) {
                    ProjectLanguage.JAVA -> V2Colors.Java
                    ProjectLanguage.PYTHON -> V2Colors.Python
                    ProjectLanguage.C, ProjectLanguage.CPP -> V2Colors.GreenSoft
                },
                fontSize = if (language.tag.length > 2) 10.sp else 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                language.displayName,
                color = V2Colors.Ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                language.sourceFileName,
                color = V2Colors.Muted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .background(V2Colors.Green, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = "已选择",
                    tint = V2Colors.OnGreen,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

/** 首页列表用的相对时间：刚刚 / N 分钟前 / N 小时前 / 昨天 / N 天前 / M-d。 */
private fun v2RelativeTime(millis: Long, now: Long = System.currentTimeMillis()): String {
    if (millis <= 0L) return "未知时间"
    val delta = now - millis
    if (delta < 60_000L) return "刚刚"
    val minutes = delta / 60_000L
    if (minutes < 60) return "$minutes 分钟前"
    val hours = minutes / 60
    if (hours < 24) return "$hours 小时前"
    val days = hours / 24
    if (days < 2) return "昨天"
    if (days < 30) return "${days - 1} 天前"
    val date = java.util.Calendar.getInstance().apply { timeInMillis = millis }
    return "%02d-%02d".format(
        date.get(java.util.Calendar.MONTH) + 1,
        date.get(java.util.Calendar.DAY_OF_MONTH),
    )
}

private fun v2QueryDisplayName(context: android.content.Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()
