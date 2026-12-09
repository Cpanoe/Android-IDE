package com.cpanoe.androidide.services.lsp

/** LSP 里用到的几个简单数据结构（故意不引 lsp4j 之类的大库）。 */
data class LspDiagnostic(
    val line: Int,
    val startCharacter: Int,
    val endCharacter: Int,
    val severity: Int,
    val message: String,
    val source: String?,
)

data class LspCompletionItem(
    val label: String,
    val detail: String?,
    val insertText: String,
    val kind: String?,
)

data class LspPosition(val line: Int, val character: Int)

/** 一个可跳转的位置（定义 / 引用），path 是设备上的绝对路径。 */
data class LspLocation(val path: String, val line: Int, val character: Int)

/** LSP 规范里的 DiagnosticSeverity（1=Error 2=Warning 3=Information 4=Hint）。 */
object LspSeverity {
    const val ERROR = 1
    const val WARNING = 2
    const val INFORMATION = 3
    const val HINT = 4
}
