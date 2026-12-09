package com.cpanoe.androidide.feature.run

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cpanoe.androidide.uikit.IdeaColors

/**
 * IDEA 风格的「运行」工具窗口：上面是标题栏按钮，中间是输出，下面是标准输入。
 *
 * 输出是流式的：编译错误、程序 stdout/stderr 都会实时出现；停止按钮会杀掉整棵进程树。
 */
@Composable
fun ConsolePanel(
    state: RunController.State,
    toolchain: ToolchainStatus,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onSendStdin: (String) -> Unit,
    onOpenLocation: (path: String, line: Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var stdin by remember { mutableStateOf("") }

    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) {
            listState.scrollToItem(state.lines.size - 1)
        }
    }

    Column(modifier = modifier.background(IdeaColors.EditorBackground)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(IdeaColors.Panel),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.title,
                color = IdeaColors.Text,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 12.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = when {
                    state.running -> "运行中…"
                    state.exitCode != null -> "退出码 ${state.exitCode}"
                    else -> ""
                },
                color = if (state.running) IdeaColors.Accent else IdeaColors.TextDim,
                fontSize = 11.sp,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRun, enabled = !state.running) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "运行",
                    tint = if (state.running) IdeaColors.TextDim else IdeaColors.Success,
                )
            }
            IconButton(onClick = onStop, enabled = state.running) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "停止",
                    tint = if (state.running) IdeaColors.Error else IdeaColors.TextDim,
                )
            }
            IconButton(onClick = onClear) {
                Icon(Icons.Default.Delete, contentDescription = "清空", tint = IdeaColors.TextDim)
            }
        }

        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(IdeaColors.Border))

        // 输出
        if (state.lines.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("点击顶部 ▶ 编译并运行当前项目", color = IdeaColors.TextDim, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "工具链：" + toolchain.summary(),
                        color = if (toolchain.javaReady || toolchain.cReady || toolchain.pythonReady) {
                            IdeaColors.Text
                        } else {
                            IdeaColors.Warning
                        },
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                items(state.lines, key = { it.id }) { line ->
                    val location = line.location
                    val base = Modifier.fillMaxWidth().padding(vertical = 1.dp)
                    val lineModifier = if (location != null) {
                        // 编译器报错行可以点：跳到对应文件的对应行（IDEA 里就是这样）。
                        base.clickable { onOpenLocation(location.path, location.line) }
                    } else {
                        base
                    }
                    Text(
                        text = line.text,
                        color = if (location != null) IdeaColors.Command else line.kind.color(),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        softWrap = true,
                        modifier = lineModifier,
                    )
                }
            }
        }

        // 标准输入
        if (state.running) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IdeaColors.Panel)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = stdin,
                    onValueChange = { stdin = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("发送到标准输入", fontSize = 12.sp, color = IdeaColors.TextDim) },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = IdeaColors.Text,
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (stdin.isNotEmpty()) {
                            onSendStdin(stdin)
                            stdin = ""
                        }
                    }),
                )
                TextButton(
                    onClick = {
                        if (stdin.isNotEmpty()) {
                            onSendStdin(stdin)
                            stdin = ""
                        }
                    },
                    enabled = stdin.isNotEmpty(),
                ) {
                    Text("发送", fontSize = 12.sp)
                }
            }
        }
    }
}

private fun RunController.Kind.color(): Color = when (this) {
    RunController.Kind.SYSTEM -> IdeaColors.Info
    RunController.Kind.INFO -> IdeaColors.Command
    RunController.Kind.STDOUT -> IdeaColors.Text
    RunController.Kind.STDERR -> IdeaColors.Error
}
