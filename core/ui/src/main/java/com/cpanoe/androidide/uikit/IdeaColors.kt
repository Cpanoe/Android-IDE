package com.cpanoe.androidide.uikit

import androidx.compose.ui.graphics.Color

/**
 * IDEA（Dark / Darcula）配色。
 *
 * 放在独立模块里，是因为 :app 和各个 feature 模块都要用同一套颜色，
 * 而 feature 模块不能反过来依赖 :app（否则循环依赖）。
 *
 * 编辑器内部的 token 颜色由 TextMate 主题（assets/textmate/themes/ayu-dark.json）负责，
 * 这里只管窗口、面板、列表、按钮这些「框架」颜色。
 */
object IdeaColors {
    /** 主窗口背景（编辑器空白区同色） */
    val Background = Color(0xFF2B2B2B)

    /** 工具窗口标题栏 / 侧栏 / 对话框 */
    val Panel = Color(0xFF3C3F41)

    /** 比 Panel 更暗一档（标签栏、输入框背景） */
    val PanelDark = Color(0xFF313335)

    /** 编辑器背景 */
    val EditorBackground = Color(0xFF2B2B2B)

    /** 分隔线 */
    val Border = Color(0xFF323232)

    /** 正文 */
    val Text = Color(0xFFA9B7C6)

    /** 次要文字 */
    val TextDim = Color(0xFF808080)

    /** 选中 / 高亮 */
    val Accent = Color(0xFF4A88C7)

    /** 列表选中背景 */
    val Selection = Color(0xFF214283)

    val Success = Color(0xFF6A8759)
    val Error = Color(0xFFFF6B68)
    val Warning = Color(0xFFCC7832)

    /** 提示信息 */
    val Info = Color(0xFF808080)

    /** 控制台里的命令回显 */
    val Command = Color(0xFF6897BB)
}
