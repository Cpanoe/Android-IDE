package com.cpanoe.androidide.feature.debug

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cpanoe.androidide.services.dap.DapState
import com.cpanoe.androidide.services.dap.DapVariable
import com.cpanoe.androidide.uikit.IdeaColors

/**
 * 调试面板：状态 + 线程/调用栈 + 变量 + 求值 + 程序输出。
 *
 * 所有交互都通过回调交给 [DebugViewModel]，这个 Composable 只负责显示。
 */
@Composable
fun DebugPanel(
    state: DebugViewModel.UiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onPause: () -> Unit,
    onStepOver: () -> Unit,
    onStepInto: () -> Unit,
    onStepOut: () -> Unit,
    onSelectFrame: (Int) -> Unit,
    onSelectThread: (Int) -> Unit = {},
    onEvaluate: (String) -> Unit,
    onToggleBreakpoint: (String, Int) -> Unit = { _, _ -> },
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().background(IdeaColors.Panel)) {
        DebugToolbar(
            state = state,
            onStart = onStart,
            onStop = onStop,
            onResume = onResume,
            onPause = onPause,
            onStepOver = onStepOver,
            onStepInto = onStepInto,
            onStepOut = onStepOut,
            onClear = onClear,
        )
        HorizontalDivider(color = IdeaColors.Border)

        Column(Modifier.height(220.dp).verticalScroll(rememberScrollState())) {
            SectionTitle("线程")
            if (state.threads.isEmpty()) {
                Hint("暂停后显示线程列表")
            } else {
                state.threads.forEach { thread ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectThread(thread.id) }
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "#${thread.id}  ${thread.name}",
                            color = if (state.threads.size == 1) IdeaColors.Text else IdeaColors.TextDim,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            SectionTitle("调用栈")
            if (state.frames.isEmpty()) {
                Hint(stateHint(state))
            } else {
                state.frames.forEach { frame ->
                    val location = frame.sourcePath?.substringAfterLast('/') ?: "?"
                    val selected = frame.id == state.currentFrame?.id
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (selected) IdeaColors.Selection.copy(alpha = 0.6f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onSelectFrame(frame.id) }
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            // DAP/JDWP 的行号都是 1 基，直接显示，不能再 +1。
                            text = "${frame.name}  ($location:${frame.line})",
                            color = IdeaColors.Text,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            SectionTitle("变量")
            if (state.variables.isEmpty()) {
                Hint("暂停后显示当前栈帧的变量")
            } else {
                state.variables.forEach { variable -> VariableRow(variable) }
            }

            SectionTitle("求值")
            EvaluateRow(
                enabled = state.isPaused,
                lastResult = state.evaluationResult,
                onEvaluate = onEvaluate,
            )

            SectionTitle("断点")
            val breakpointLines = state.breakpoints.lines
            if (breakpointLines.isEmpty()) {
                Hint("还没有断点：在 ⋮ 菜单点「切换断点（当前行）」")
            } else {
                breakpointLines.entries
                    .sortedBy { it.key }
                    .forEach { (path, lines) ->
                        val shortPath = path.substringAfterLast('/')
                        lines.sorted().forEach { line ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "● $shortPath:$line",
                                    color = IdeaColors.Error,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                                state.breakpoints.conditionOf(path, line)?.let { condition ->
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "当 $condition",
                                        color = IdeaColors.TextDim,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { onToggleBreakpoint(path, line) }) {
                                    Text("移除", fontSize = 10.sp, color = IdeaColors.TextDim)
                                }
                            }
                        }
                    }
            }

            SectionTitle("程序输出")
            if (state.output.isEmpty() && state.log.isEmpty()) {
                Hint("（暂无输出）")
            } else {
                state.output.forEach { line ->
                    Text(
                        text = line,
                        color = IdeaColors.Text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 1.dp),
                    )
                }
                state.log.forEach { line ->
                    Text(
                        text = line,
                        color = IdeaColors.Info,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 1.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun DebugToolbar(
    state: DebugViewModel.UiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onPause: () -> Unit,
    onStepOver: () -> Unit,
    onStepInto: () -> Unit,
    onStepOut: () -> Unit,
    onClear: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().background(IdeaColors.Panel)) {
        // 状态单独占一行：按钮多的时候挤在一行会把状态文字压成「调…」
        Text(
            text = statusWithLocation(state),
            color = statusColor(state.state),
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            if (state.isActive) {
                ToolButton("继续", onResume, enabled = state.isPaused)
                ToolButton("暂停", onPause, enabled = state.state is DapState.Running)
                ToolButton("步入", onStepInto, enabled = state.isPaused)
                ToolButton("步过", onStepOver, enabled = state.isPaused)
                ToolButton("步出", onStepOut, enabled = state.isPaused)
                ToolButton("停止", onStop, enabled = true, danger = true)
            } else {
                ToolButton("开始调试", onStart, enabled = true)
            }
            ToolButton("清空", onClear, enabled = true)
        }
    }
}

@Composable
private fun ToolButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    danger: Boolean = false,
) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = when {
                !enabled -> IdeaColors.TextDim.copy(alpha = 0.5f)
                danger -> IdeaColors.Error
                else -> IdeaColors.Accent
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = IdeaColors.TextDim,
        fontSize = 10.sp,
        modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = IdeaColors.TextDim,
        fontSize = 11.sp,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
    )
}

@Composable
private fun VariableRow(variable: DapVariable) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
        Text(
            text = variable.name,
            color = IdeaColors.Warning,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = " = ",
            color = IdeaColors.TextDim,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = variable.value,
            color = IdeaColors.Text,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(280.dp),
        )
        val type = variable.type
        if (!type.isNullOrBlank()) {
            Text(
                text = type,
                color = IdeaColors.Info,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun EvaluateRow(
    enabled: Boolean,
    lastResult: String?,
    onEvaluate: (String) -> Unit,
) {
    var expression by remember { mutableStateOf("") }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.weight(1f)
                .background(IdeaColors.PanelDark)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            if (expression.isEmpty()) {
                Text("输入表达式，例如 len(name)", color = IdeaColors.TextDim, fontSize = 11.sp)
            }
            BasicTextField(
                value = expression,
                onValueChange = { expression = it },
                enabled = enabled,
                textStyle = TextStyle(
                    color = IdeaColors.Text,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(IdeaColors.Text),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (enabled) onEvaluate(expression) }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(onClick = { if (enabled) onEvaluate(expression) }, enabled = enabled) {
            Text("求值", fontSize = 12.sp, color = if (enabled) IdeaColors.Accent else IdeaColors.TextDim)
        }
    }
    if (!lastResult.isNullOrBlank()) {
        Text(
            text = "= $lastResult",
            color = IdeaColors.Success,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
}

private fun statusWithLocation(state: DebugViewModel.UiState): String {
    val base = statusText(state.state)
    if (state.state !is DapState.Paused) return base
    val frame = state.currentFrame ?: return base
    val file = frame.sourcePath?.substringAfterLast('/') ?: return base
    // 行号 1 基，直接显示。
    return "$base  ·  $file:${frame.line}"
}

private fun statusText(state: DapState): String = when (state) {
    is DapState.Stopped -> "调试：未启动"
    is DapState.Starting -> "调试：${state.message}"
    is DapState.Running -> "调试：运行中"
    is DapState.Paused -> "调试：已暂停（${state.reason}）"
    is DapState.Terminated -> "调试：已结束（exit=${state.exitCode ?: "?"}）"
    is DapState.Failed -> "调试失败：${state.message}"
}

private fun statusColor(state: DapState): androidx.compose.ui.graphics.Color = when (state) {
    is DapState.Failed -> IdeaColors.Error
    is DapState.Paused -> IdeaColors.Warning
    is DapState.Running -> IdeaColors.Success
    else -> IdeaColors.TextDim
}

private fun stateHint(state: DebugViewModel.UiState): String = when (val current = state.state) {
    is DapState.Failed -> current.message
    is DapState.Stopped -> "点「开始调试」启动调试会话"
    else -> "程序尚未在断点处暂停"
}
