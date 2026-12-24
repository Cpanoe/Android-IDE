package com.cpanoe.androidide.feature.settings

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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.uikit.V2Colors

/**
 * 新版设置页（对应设计稿 index.html 的「设置」）：分组更疏朗，字号带实时预览，
 * 最下面有「界面风格」——当前是新版时按钮写「切换旧版 UI」，点一下立刻换回旧版。
 */
@Composable
fun V2SettingsScreen(
    preferences: EditorPreferences,
    onChange: (EditorPreferences) -> Unit,
    onBack: () -> Unit,
    onToggleUi: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(V2Colors.Bg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 4.dp, end = 16.dp),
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
            Text("设置", color = V2Colors.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 28.dp),
        ) {
            // ---------- 编辑器 ----------
            V2SectionLabel("编辑器")

            // 字号 + 实时预览
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("字号", color = V2Colors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("代码文字大小，改动实时生效", color = V2Colors.Muted, fontSize = 11.5.sp)
                }
                Text(
                    "${preferences.fontSize.toInt()} sp",
                    color = V2Colors.Ink2,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(4.dp))
            Slider(
                value = preferences.fontSize,
                onValueChange = { onChange(preferences.copy(fontSize = it)) },
                valueRange = EditorPreferences.FONT_SIZE_RANGE,
                steps = 13,
                colors = SliderDefaults.colors(
                    thumbColor = V2Colors.Green,
                    activeTrackColor = V2Colors.Green,
                    inactiveTrackColor = V2Colors.Control,
                ),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                Text("10", color = V2Colors.Faint, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                Text("24", color = V2Colors.Faint, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(8.dp))

            // 实时预览
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(126.dp)
                    .background(V2Colors.Panel, RoundedCornerShape(12.dp))
                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(12.dp))
                    .padding(14.dp),
            ) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(0xFFC586C0))) { append("public class ") }
                        withStyle(SpanStyle(color = Color(0xFF9CDCFE))) { append("Main {\n") }
                        append("    ")
                        withStyle(SpanStyle(color = Color(0xFFC586C0))) { append("int ") }
                        append("sum = ")
                        withStyle(SpanStyle(color = Color(0xFFE0A249))) { append("42") }
                        append(";\n")
                        withStyle(SpanStyle(color = Color(0xFFC586C0))) { append("}") }
                    },
                    color = V2Colors.Ink2,
                    fontSize = preferences.fontSize.sp,
                    lineHeight = (preferences.fontSize * 1.45f).sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    "实时预览",
                    color = V2Colors.Faint,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }

            V2Divider()

            // Tab 宽度
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tab 宽度", color = V2Colors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("每级缩进占用的空格数", color = V2Colors.Muted, fontSize = 11.5.sp)
                }
                Text(
                    "${preferences.tabWidth} 空格",
                    color = V2Colors.Ink2,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(V2Colors.Panel, RoundedCornerShape(10.dp))
                    .border(1.dp, V2Colors.Stroke, RoundedCornerShape(10.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EditorPreferences.TAB_WIDTH_OPTIONS.forEach { width ->
                    val selected = preferences.tabWidth == width
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .background(if (selected) V2Colors.Control else Color.Transparent, RoundedCornerShape(8.dp))
                            .clickable { onChange(preferences.copy(tabWidth = width)) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "$width 空格",
                            color = if (selected) V2Colors.Ink else V2Colors.Muted,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }

            V2Divider()

            // 自动换行
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("自动换行", color = V2Colors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("长行折行显示，无需横向滚动", color = V2Colors.Muted, fontSize = 11.5.sp)
                }
                V2Switch(
                    checked = preferences.wordWrap,
                    onCheckedChange = { onChange(preferences.copy(wordWrap = it)) },
                )
            }

            V2Divider()

            // 显示行号
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("显示行号", color = V2Colors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("在代码左侧显示行号", color = V2Colors.Muted, fontSize = 11.5.sp)
                }
                V2Switch(
                    checked = preferences.showLineNumbers,
                    onCheckedChange = { onChange(preferences.copy(showLineNumbers = it)) },
                )
            }

            V2Divider()

            // ---------- 关于 ----------
            V2SectionLabel("关于")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .background(V2Colors.Panel, RoundedCornerShape(10.dp))
                        .border(1.dp, V2Colors.Stroke, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("IDE", color = V2Colors.Ink2, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Android IDE", color = V2Colors.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("版本 1.0.0 · 本地多语言开发环境", color = V2Colors.Muted, fontSize = 11.5.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Java / C / C++ / Python 全部在你的设备上编译运行，不依赖云端服务器。\n" +
                    "工具链按需安装：工具链页面可从 GitHub Release 下载，或离线导入 .tar.gz。",
                color = V2Colors.Muted,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
            )

            V2Divider()

            // ---------- 界面风格：新版 / 旧版 ----------
            V2SectionLabel("界面")
            Text("界面风格", color = V2Colors.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "当前是新版界面。点下面的按钮可以切回旧版（IDEA 配色）；切回去之后，设置里会变成「切换新版 UI」，随时能再换回来。",
                color = V2Colors.Muted,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .background(V2Colors.SelectBg, RoundedCornerShape(10.dp))
                    .border(1.dp, V2Colors.Green.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleUi),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "切换旧版 UI",
                    color = V2Colors.GreenSoft,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun V2SectionLabel(text: String) {
    Text(
        text,
        color = V2Colors.Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
    )
}

@Composable
private fun V2Divider() {
    HorizontalDivider(
        color = V2Colors.Stroke,
        modifier = Modifier.padding(vertical = 18.dp),
    )
}

@Composable
private fun V2Switch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = V2Colors.Green,
            checkedBorderColor = V2Colors.Green,
            uncheckedThumbColor = V2Colors.Ink2,
            uncheckedTrackColor = V2Colors.Control,
            uncheckedBorderColor = V2Colors.StrokeStrong,
        ),
    )
}
