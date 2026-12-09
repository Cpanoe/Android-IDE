package com.cpanoe.androidide.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.cpanoe.androidide.uikit.IdeaColors

/**
 * 全局主题：固定使用 IDEA 暗色（Darcula），不跟随系统深浅色。
 *
 * 颜色定义在 `:core:ui` 的 [IdeaColors]（feature 模块也要用，不能依赖 `:app`）。
 */
@Composable
fun AndroidIdeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = IdeaColors.Accent,
            onPrimary = Color.White,
            secondary = IdeaColors.Accent,
            onSecondary = Color.White,
            background = IdeaColors.Background,
            onBackground = IdeaColors.Text,
            surface = IdeaColors.Panel,
            onSurface = IdeaColors.Text,
            surfaceVariant = Color(0xFF464A4D),
            onSurfaceVariant = IdeaColors.Text,
            outline = IdeaColors.Border,
            outlineVariant = IdeaColors.Border,
            error = IdeaColors.Error,
            onError = Color.White,
        ),
        content = content,
    )
}
