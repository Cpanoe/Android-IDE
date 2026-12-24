package com.cpanoe.androidide.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.uikit.IdeaColors

/** 设置页：编辑器外观。改动即时生效并持久化。 */
@Composable
fun SettingsScreen(
    preferences: EditorPreferences,
    onChange: (EditorPreferences) -> Unit,
    onBack: () -> Unit,
    /** 当前是不是旧版界面：决定切换按钮显示「切换新版 UI」还是「切换旧版 UI」。 */
    legacyUi: Boolean = true,
    /** 点击切换界面风格（新版 / 旧版）。为 null 时不显示这一项。 */
    onToggleUi: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxSize().background(IdeaColors.Background)) {
        Row(
            Modifier.fillMaxWidth().height(44.dp).background(IdeaColors.Panel),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = IdeaColors.Text, modifier = Modifier.height(20.dp))
            }
            Text("设置", color = IdeaColors.Text, fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            SectionTitle("编辑器")

            SettingRow("字号", "${preferences.fontSize.toInt()} sp") {
                Slider(
                    value = preferences.fontSize,
                    onValueChange = { onChange(preferences.copy(fontSize = it)) },
                    valueRange = EditorPreferences.FONT_SIZE_RANGE,
                    steps = 13,
                    colors = SliderDefaults.colors(
                        thumbColor = IdeaColors.Accent,
                        activeTrackColor = IdeaColors.Accent,
                        inactiveTrackColor = IdeaColors.Border,
                    ),
                )
            }

            SettingRow("Tab 宽度", "${preferences.tabWidth} 空格") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorPreferences.TAB_WIDTH_OPTIONS.forEach { width ->
                        FilterChip(
                            selected = preferences.tabWidth == width,
                            onClick = { onChange(preferences.copy(tabWidth = width)) },
                            label = { Text("$width") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = IdeaColors.Selection,
                                selectedLabelColor = IdeaColors.Text,
                                labelColor = IdeaColors.TextDim,
                            ),
                        )
                    }
                }
            }

            SettingRow("自动换行", if (preferences.wordWrap) "开" else "关") {
                Switch(
                    checked = preferences.wordWrap,
                    onCheckedChange = { onChange(preferences.copy(wordWrap = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = IdeaColors.Accent, checkedTrackColor = IdeaColors.Selection),
                )
            }

            SettingRow("显示行号", if (preferences.showLineNumbers) "开" else "关") {
                Switch(
                    checked = preferences.showLineNumbers,
                    onCheckedChange = { onChange(preferences.copy(showLineNumbers = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = IdeaColors.Accent, checkedTrackColor = IdeaColors.Selection),
                )
            }

            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = IdeaColors.Border)
            Spacer(Modifier.height(16.dp))

            SectionTitle("关于")
            Text(
                "Android IDE · 本地多语言开发环境\n" +
                    "Java / C / C++ / Python 全部在你的设备上编译运行，不依赖云端服务器。\n" +
                    "工具链按需安装（工具链页面可下载或离线导入）。",
                color = IdeaColors.TextDim,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 18.sp,
            )

            if (onToggleUi != null) {
                Spacer(Modifier.height(20.dp))
                SectionTitle("界面")
                Text(
                    if (legacyUi) "当前是旧版界面（IDEA 配色）。" else "当前是新版界面。",
                    color = IdeaColors.TextDim,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onToggleUi,
                    border = BorderStroke(1.dp, IdeaColors.Border),
                ) {
                    Text(
                        if (legacyUi) "切换新版 UI" else "切换旧版 UI",
                        color = IdeaColors.Text,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = IdeaColors.Accent,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}

@Composable
private fun SettingRow(title: String, value: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = IdeaColors.Text, fontSize = 14.sp)
            Spacer(Modifier.width(12.dp))
            Text(value, color = IdeaColors.TextDim, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(4.dp))
        content()
    }
}
