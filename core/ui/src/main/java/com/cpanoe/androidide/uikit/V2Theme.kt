package com.cpanoe.androidide.uikit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * 新版界面（v2）配色：安静的黑底 + 细分隔线 + 一种绿色强调色（"运行"按钮）。
 *
 * 和旧版 IDEA（Darcula）配色 [IdeaColors] 分开存放：两套界面各用各的，互不影响。
 * 设置里可以随时在「新版 / 旧版」之间切换。
 */
object V2Colors {
    val Bg = Color(0xFF0C0D0F)
    val Panel = Color(0xFF131518)
    val Raised = Color(0xFF1A1D21)
    val Control = Color(0xFF22262B)
    val Stroke = Color(0xFF262A30)
    val StrokeStrong = Color(0xFF333941)
    val Ink = Color(0xFFECEEF1)
    val Ink2 = Color(0xFFC2C8D0)
    val Muted = Color(0xFF8E97A3)
    val Faint = Color(0xFF7D8691)
    val Green = Color(0xFF3FB950)
    val GreenSoft = Color(0xFF7ED492)
    val OnGreen = Color(0xFF07160C)
    val GreenDim = Color(0xFF1E3D27)
    val Amber = Color(0xFFD29922)
    val AmberSoft = Color(0xFFE8BE6B)
    val Danger = Color(0xFFDA3633)
    val DangerSoft = Color(0xFFF4766F)
    val BannerBg = Color(0xFF15130C)
    val BannerStroke = Color(0xFF3A2F12)
    val SelectBg = Color(0xFF14241A)
    val Java = Color(0xFFE0A249)
    val Python = Color(0xFF5BA8E8)
}

/** 新版界面用到的 Material 图标（icons-core 里没有的用 Path 自己画）。 */
object V2Icons {
    /** Material "bug_report" 图标。 */
    val BugReport: ImageVector by lazy {
        ImageVector.Builder(
            name = "BugReport",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(
                "M20,8h-2.81c-0.45,-0.78 -1.07,-1.45 -1.82,-1.96L17,4.41 15.59,3l-2.17,2.17" +
                    "C12.96,5.06 12.49,5 12,5c-0.49,0 -0.96,0.06 -1.41,0.17L8.41,3 7,4.41l1.62,1.63" +
                    "C7.88,6.55 7.26,7.22 6.81,8H4v2h2.09c-0.05,0.33 -0.09,0.66 -0.09,1v1H4v2h2v1" +
                    "c0,0.34 0.04,0.67 0.09,1H4v2h2.81c1.04,1.79 2.97,3 5.19,3s4.15,-1.21 5.19,-3H20v-2" +
                    "h-2.09c0.05,-0.33 0.09,-0.66 0.09,-1v-1h2v-2h-2v-1c0,-0.34 -0.04,-0.67 -0.09,-1H20V8z" +
                    "M14,16h-4v-2h4v2zM14,12h-4v-2h4v2z",
            ).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
    }
}
