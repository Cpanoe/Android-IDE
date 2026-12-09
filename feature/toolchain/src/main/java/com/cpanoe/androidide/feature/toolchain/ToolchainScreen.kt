package com.cpanoe.androidide.feature.toolchain

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cpanoe.androidide.uikit.IdeaColors
import java.io.File

/**
 * 工具链管理页：查看 / 下载安装 JDK、CPython 等运行时。
 *
 * 现在的流程是「下载 Release 里的 tar.gz → 校验 → 解压到 filesDir/usr」，
 * 等 CI 能直接产出带工具链的 APK 之后，这里会变成「内置组件全部已安装」。
 */
@Composable
fun ToolchainScreen(
    viewModel: ToolchainViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            snackbarHostState.showSnackbar(it)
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
                    .background(IdeaColors.Panel),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack, modifier = Modifier.width(40.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = IdeaColors.Text)
                }
                Text("工具链", color = IdeaColors.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = viewModel::refresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新", tint = IdeaColors.TextDim)
                }
            }
            HorizontalDivider(color = IdeaColors.Border)

            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Text(
                    text = "安装位置：${state.prefixPath}",
                    color = IdeaColors.TextDim,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp),
                )

                state.components.forEach { componentState ->
                    ComponentRow(
                        state = componentState,
                        onInstall = { viewModel.install(componentState.component) },
                    )
                    HorizontalDivider(color = IdeaColors.Border)
                }

                if (state.localArchives.isNotEmpty()) {
                    Text(
                        "离线安装（filesDir/toolchain-import/）",
                        color = IdeaColors.TextDim,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(12.dp),
                    )
                    state.localArchives.forEach { file ->
                        LocalArchiveRow(file = file, onImport = { viewModel.installLocal(file) })
                    }
                }

                Text(
                    "日志",
                    color = IdeaColors.TextDim,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(12.dp),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .background(IdeaColors.EditorBackground)
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    items(state.log) { line ->
                        Text(
                            text = line,
                            color = IdeaColors.Info,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    if (state.log.isEmpty()) {
                        item {
                            Text(
                                "（还没有操作）",
                                color = IdeaColors.TextDim,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun ComponentRow(state: ComponentState, onInstall: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                state.component.displayName,
                color = IdeaColors.Text,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (state.installed) "已安装" else "未安装",
                color = if (state.installed) IdeaColors.Success else IdeaColors.Warning,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onInstall, enabled = !state.busy) {
                Text(if (state.installed) "重新安装" else "下载安装", fontSize = 12.sp)
            }
        }
        Text(
            text = state.component.assetName,
            color = IdeaColors.TextDim,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        if (state.busy) {
            Spacer(Modifier.height(6.dp))
            if (state.fraction >= 0f) {
                LinearProgressIndicator(
                    progress = { state.fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = IdeaColors.Accent,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = IdeaColors.Accent,
                )
            }
        }
        if (state.message.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(state.message, color = IdeaColors.TextDim, fontSize = 11.sp)
        }
    }
}

@Composable
private fun LocalArchiveRow(file: File, onImport: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = file.name,
            color = IdeaColors.Text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onImport) { Text("导入", fontSize = 12.sp) }
    }
}

@Suppress("unused")
private val unusedColor = Color.Transparent
