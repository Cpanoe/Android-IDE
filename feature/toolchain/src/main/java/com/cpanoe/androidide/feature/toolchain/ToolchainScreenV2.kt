package com.cpanoe.androidide.feature.toolchain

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.cpanoe.androidide.uikit.V2Colors
import java.io.File

/**
 * 新版工具链页（对应设计稿 index.html 的「工具链」）。
 *
 * 只展示真实存在的能力：查看三个组件（OpenJDK / LLVM / Python）是否就绪、
 * 在线或从内置归档安装、从 filesDir/toolchain-import 离线导入、看日志。
 * 设计稿里的「占用空间 / 剩余空间 / 单组件大小 / 卸载」目前没有对应实现，所以没有画。
 */
@Composable
fun ToolchainScreenV2(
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

    // 展示顺序跟设计稿一致：Java → C/C++ → Python
    val ordered = remember(state.components) {
        val order = listOf(ToolchainComponent.JAVA, ToolchainComponent.LLVM, ToolchainComponent.PYTHON)
        order.mapNotNull { c -> state.components.firstOrNull { it.component == c } }
    }
    val ready = state.components.count { it.installed }
    val total = state.components.size.coerceAtLeast(1)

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = V2Colors.Ink,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    "工具链",
                    color = V2Colors.Ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = viewModel::refresh) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "刷新",
                        tint = V2Colors.Muted,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 28.dp),
            ) {
                // ---------- 就绪概览 ----------
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$ready",
                        color = V2Colors.Ink,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "/$total",
                        color = V2Colors.Muted,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("已就绪", color = V2Colors.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "工具链全部安装在本机，不联网也能编译运行",
                            color = V2Colors.Muted,
                            fontSize = 11.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ordered.forEach { cs ->
                            Box(
                                modifier = Modifier
                                    .width(22.dp)
                                    .height(4.dp)
                                    .background(
                                        if (cs.installed) V2Colors.Green else V2Colors.Control,
                                        RoundedCornerShape(2.dp),
                                    ),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))

                // ---------- 三个组件卡片 ----------
                ordered.forEach { cs ->
                    V2ToolchainCard(state = cs, onInstall = { viewModel.install(cs.component) })
                    Spacer(Modifier.height(12.dp))
                }

                // ---------- 离线归档 ----------
                if (state.localArchives.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "离线安装（filesDir/toolchain-import/）",
                        color = V2Colors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(8.dp))
                    state.localArchives.forEach { file ->
                        V2LocalArchiveRow(file = file, onImport = { viewModel.installLocal(file) })
                    }
                    Spacer(Modifier.height(6.dp))
                }

                // ---------- 日志 ----------
                if (state.log.isNotEmpty()) {
                    Text(
                        "日志",
                        color = V2Colors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .background(V2Colors.Bg, RoundedCornerShape(10.dp))
                            .border(1.dp, V2Colors.Stroke, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        LazyColumn {
                            items(state.log.takeLast(80)) { line ->
                                Text(
                                    text = line,
                                    color = V2Colors.Muted,
                                    fontSize = 11.sp,
                                    lineHeight = 17.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }

                // ---------- 底部说明 ----------
                HorizontalDivider(color = V2Colors.Stroke, modifier = Modifier.padding(bottom = 14.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Text("ⓘ", color = V2Colors.Muted, fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "所有编译与运行都在本机完成，代码不会离开设备。\n" +
                            "离线包：把 prefix-*.tar.gz 放进 filesDir/toolchain-import/ 后回到这里导入。",
                        color = V2Colors.Muted,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun V2ToolchainCard(state: ComponentState, onInstall: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val component = state.component
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(V2Colors.Panel, shape)
            .border(1.dp, V2Colors.Stroke, shape)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 组件角标
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(V2Colors.Bg, RoundedCornerShape(10.dp))
                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = when (component) {
                        ToolchainComponent.JAVA -> "J"
                        ToolchainComponent.LLVM -> "C++"
                        ToolchainComponent.PYTHON -> "Py"
                    },
                    color = when (component) {
                        ToolchainComponent.JAVA -> V2Colors.Java
                        ToolchainComponent.LLVM -> V2Colors.GreenSoft
                        ToolchainComponent.PYTHON -> V2Colors.Python
                    },
                    fontSize = if (component == ToolchainComponent.LLVM) 12.sp else 15.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = when (component) {
                        ToolchainComponent.JAVA -> "Java"
                        ToolchainComponent.LLVM -> "C / C++"
                        ToolchainComponent.PYTHON -> "Python"
                    },
                    color = V2Colors.Ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when (component) {
                        ToolchainComponent.JAVA -> "OpenJDK 21 · javac · java"
                        ToolchainComponent.LLVM -> "Clang · clang++ · clangd · lldb"
                        ToolchainComponent.PYTHON -> "CPython 3 · pip · pylsp · debugpy"
                    },
                    color = V2Colors.Muted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    state.busy -> "安装中…"
                    state.installed -> "已就绪"
                    else -> "未安装"
                },
                color = when {
                    state.busy -> V2Colors.Amber
                    state.installed -> V2Colors.Green
                    else -> V2Colors.Muted
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = V2Colors.Stroke)
        Spacer(Modifier.height(10.dp))

        // 组件说明（真实包含的东西）
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (state.installed) "✓" else "○",
                color = if (state.installed) V2Colors.Green else V2Colors.Amber,
                fontSize = 13.sp,
                modifier = Modifier.width(20.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = when (component) {
                        ToolchainComponent.JAVA -> "OpenJDK 21"
                        ToolchainComponent.LLVM -> "Clang / LLDB 工具链"
                        ToolchainComponent.PYTHON -> "CPython 3"
                    },
                    color = V2Colors.Ink,
                    fontSize = 13.sp,
                )
                Text(
                    text = when (component) {
                        ToolchainComponent.JAVA -> "javac 编译器 + JVM 运行时"
                        ToolchainComponent.LLVM -> "C / C++ 编译、clangd 补全、LLDB 调试"
                        ToolchainComponent.PYTHON -> "解释器 + pip + pylsp + debugpy"
                    },
                    color = V2Colors.Muted,
                    fontSize = 11.sp,
                )
            }
        }

        if (state.busy) {
            Spacer(Modifier.height(10.dp))
            if (state.fraction >= 0f) {
                LinearProgressIndicator(
                    progress = { state.fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = V2Colors.Green,
                    trackColor = V2Colors.Control,
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = V2Colors.Green,
                    trackColor = V2Colors.Control,
                )
            }
        }
        if (state.message.isNotEmpty() && (state.busy || !state.installed)) {
            Spacer(Modifier.height(8.dp))
            Text(state.message, color = V2Colors.Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }

        Spacer(Modifier.height(12.dp))
        if (!state.installed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .background(
                        if (state.busy) V2Colors.Green.copy(alpha = 0.35f) else V2Colors.Green,
                        RoundedCornerShape(10.dp),
                    )
                    .clickable(enabled = !state.busy, onClick = onInstall),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (state.busy) "正在安装…" else "↓  安装 ${v2ShortName(component)}",
                    color = V2Colors.OnGreen,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text(
                    text = "重新安装",
                    color = if (state.busy) V2Colors.Faint else V2Colors.Muted,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(enabled = !state.busy, onClick = onInstall)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private fun v2ShortName(component: ToolchainComponent): String = when (component) {
    ToolchainComponent.JAVA -> "OpenJDK 21"
    ToolchainComponent.LLVM -> "Clang / LLDB"
    ToolchainComponent.PYTHON -> "CPython 3"
}

@Composable
private fun V2LocalArchiveRow(file: File, onImport: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = file.name,
            color = V2Colors.Ink2,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "导入",
            color = V2Colors.GreenSoft,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable(onClick = onImport)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}
