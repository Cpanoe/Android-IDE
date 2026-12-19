package com.cpanoe.androidide.feature.code

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.uikit.IdeaColors
import com.cpanoe.androidide.services.lsp.LspCompletionItem
import com.cpanoe.androidide.services.lsp.LspDiagnostic
import com.cpanoe.androidide.services.lsp.LspSeverity
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.EditorKeyEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula
import kotlinx.coroutines.delay

private const val TAG = "CodeEditorPane"

/**
 * Compose 里的代码编辑器。
 *
 * 设计要点：
 * - Sora Editor 是 View，需要用 AndroidView 承载；
 * - 换文件时用 [key] 重建整个编辑器，避免把上一个文件的撤销栈、光标带过去；
 * - 编辑器内部文本是"正在编辑"的唯一真相，[text] 只用于外部（例如重新载入）刷新；
 * - 文本变化通过 [ContentChangeEvent] 往上传，交给 ViewModel 做防抖自动保存；
 * - 查找/替换交给 Sora 自带的 [EditorSearcher]，不自己实现文本匹配。
 */
@Composable
fun CodeEditorPane(
    filePath: String,
    text: String,
    onTextChange: (String) -> Unit,
    onCursorChange: (line: Int, column: Int) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    showFind: Boolean = false,
    onCloseFind: () -> Unit = {},
    diagnostics: List<LspDiagnostic> = emptyList(),
    completionSource: ((line: Int, column: Int) -> List<LspCompletionItem>)? = null,
    onEditorReady: (CodeEditor?) -> Unit = {},
    preferences: EditorPreferences = EditorPreferences(),
    /** 当前文件的断点行（0 基，与 Sora 的行号一致）；行号槽里画红点。 */
    breakpoints: Set<Int> = emptySet(),
    /** 调试暂停时「正在执行」的行（0 基）；整行高亮 + 行号槽箭头，类似 IDEA 的执行点。 */
    executionLine: Int? = null,
) {
    val context = LocalContext.current
    var editor by remember { mutableStateOf<CodeEditor?>(null) }

    Column(modifier = modifier) {
        if (showFind) {
            FindReplaceBar(
                editor = editor,
                onClose = onCloseFind,
            )
        }
        key(filePath) {
            AndroidView(
                // weight 只约束高度；宽度必须显式 fillMaxWidth，否则 CodeEditor 会按内容宽度测量，
                // 文件很短时编辑器会缩成窄窄一条（真机上遇到过）。
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    createEditor(ctx, filePath, text, onTextChange, onCursorChange, completionSource, preferences)
                        .also {
                            editor = it
                            onEditorReady(it)
                        }
                },
                update = { view ->
                    // 只在内容真的不同时才回写，否则每次按键都会把光标重置到开头。
                    if (view.text.toString() != text) {
                        view.setText(text)
                    }
                    applyDiagnostics(view, diagnostics)
                    applyPreferences(view, preferences)
                    if (view is BreakpointCodeEditor) {
                        view.breakpointLines = breakpoints
                        view.executionLine = executionLine
                    }
                },
                onRelease = { view ->
                    if (editor === view) editor = null
                    onEditorReady(null)
                    view.release()
                },
            )
        }
    }
}

/** 编辑器顶部的查找/替换条（IDEA 里是 Ctrl+F 弹出的那条）。 */
@Composable
private fun FindReplaceBar(editor: CodeEditor?, onClose: () -> Unit) {
    var pattern by remember { mutableStateOf("") }
    var replacement by remember { mutableStateOf("") }
    var matchInfo by remember { mutableStateOf("") }

    // 输入变化就重新搜索；空串表示取消搜索。
    LaunchedEffect(editor, pattern) {
        val searcher = editor?.searcher ?: return@LaunchedEffect
        if (pattern.isEmpty()) {
            searcher.stopSearch()
            matchInfo = ""
            return@LaunchedEffect
        }
        runCatching {
            searcher.search(
                pattern,
                EditorSearcher.SearchOptions(EditorSearcher.SearchOptions.TYPE_NORMAL, false),
            )
        }.onFailure { Log.w(TAG, "查找失败", it) }
    }

    // 搜索是后台线程跑的，轮询一下匹配数量，用于显示 "3/12"。
    LaunchedEffect(editor, pattern) {
        if (editor == null || pattern.isEmpty()) return@LaunchedEffect
        while (true) {
            val searcher = editor.searcher
            val total = runCatching { searcher.matchedPositionCount }.getOrDefault(0)
            val index = runCatching { searcher.currentMatchedPositionIndex }.getOrDefault(-1)
            matchInfo = when {
                total <= 0 -> "无匹配"
                index < 0 -> "$total 个匹配"
                else -> "${index + 1}/$total"
            }
            delay(200)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(IdeaColors.Panel)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(
                value = pattern,
                placeholder = "查找",
                onValueChange = { pattern = it },
                modifier = Modifier.weight(1f),
            )
            Text(
                text = matchInfo,
                color = IdeaColors.TextDim,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            IconButton(
                onClick = { runCatching { editor?.searcher?.gotoPrevious() } },
                modifier = Modifier.width(32.dp),
            ) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上一个", tint = IdeaColors.TextDim)
            }
            IconButton(
                onClick = { runCatching { editor?.searcher?.gotoNext() } },
                modifier = Modifier.width(32.dp),
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下一个", tint = IdeaColors.TextDim)
            }
            IconButton(onClick = onClose, modifier = Modifier.width(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭查找", tint = IdeaColors.TextDim)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            SearchField(
                value = replacement,
                placeholder = "替换为",
                onValueChange = { replacement = it },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    runCatching { editor?.searcher?.replaceThis(replacement) }
                    runCatching { editor?.searcher?.gotoNext() }
                },
            ) { Text("替换", fontSize = 12.sp) }
            TextButton(
                onClick = { runCatching { editor?.searcher?.replaceAll(replacement) } },
            ) { Text("全部替换", fontSize = 12.sp) }
        }
    }
}

@Composable
private fun SearchField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(
            color = IdeaColors.Text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
        ),
        cursorBrush = SolidColor(IdeaColors.Text),
        modifier = modifier
            .height(28.dp)
            .background(IdeaColors.EditorBackground)
            .padding(horizontal = 6.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) {
                Text(placeholder, color = IdeaColors.TextDim, fontSize = 12.sp)
            }
            inner()
        },
    )
}

/**
 * 带断点红点的 Sora 编辑器。
 *
 * Sora 0.23.6 没有「行号槽自定义绘制」的公开 API，所以这里在 onDraw 里自己画红点：
 * 纵向位置用 Sora 的行坐标（[getRowTopOfText] 等，自动适配折行），
 * 再减去滚动偏移 [getOffsetY] 得到屏幕坐标。滚动时 Sora 会自己重绘，红点跟着走。
 */
private class BreakpointCodeEditor(context: android.content.Context) : CodeEditor(context) {
    /** 断点所在行，0 基。 */
    var breakpointLines: Set<Int> = emptySet()
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 调试暂停时正在执行的行（0 基）。 */
    var executionLine: Int? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF04C4C.toInt()
        style = Paint.Style.FILL
    }

    private val executionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // IDEA 深色主题里的执行行高亮：淡蓝背景。
        color = 0x334A88C7
        style = Paint.Style.FILL
    }

    private val executionArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4A88C7.toInt()
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dp = getDpUnit()
        val offset = getOffsetY().toFloat()
        val lastLine = this.text.lineCount - 1

        val exec = executionLine
        if (exec != null && exec in 0..lastLine) {
            val top = getRowTopOfText(exec) - offset
            val bottom = getRowBottomOfText(exec) - offset
            if (bottom >= 0 && top <= height) {
                // 整行背景（覆盖折行的所有视觉行）。
                canvas.drawRect(0f, top, width.toFloat(), bottom, executionFillPaint)
                // 行号槽里的右向小箭头，表示当前执行点。
                val cy = top + getRowHeightOfText() / 2f
                val half = 3.5f * dp
                val path = android.graphics.Path().apply {
                    moveTo(3f * dp, cy - half)
                    lineTo(10f * dp, cy)
                    lineTo(3f * dp, cy + half)
                    close()
                }
                canvas.drawPath(path, executionArrowPaint)
            }
        }

        if (breakpointLines.isEmpty()) return
        val radius = 3.5f * dp
        val cx = 7f * dp
        for (line in breakpointLines) {
            if (line < 0 || line > lastLine) continue
            val top = getRowTopOfText(line) - offset
            val bottom = getRowBottomOfText(line) - offset
            if (bottom < 0 || top > height) continue
            val cy = top + getRowHeightOfText() / 2f
            canvas.drawCircle(cx, cy, radius, dotPaint)
        }
    }
}

private fun createEditor(
    context: android.content.Context,
    filePath: String,
    text: String,
    onTextChange: (String) -> Unit,
    onCursorChange: (line: Int, column: Int) -> Unit,
    completionSource: ((line: Int, column: Int) -> List<LspCompletionItem>)?,
    preferences: EditorPreferences,
): CodeEditor {
    TextMateSetup.ensureLoaded(context)

    val editor = BreakpointCodeEditor(context)
    editor.setTypefaceText(Typeface.MONOSPACE)
    applyPreferences(editor, preferences)
    // 行号左边留一点空间画断点红点，不与行号数字重叠。
    editor.setLineNumberMarginLeft(10f * context.resources.displayMetrics.density)
    editor.colorScheme = runCatching {
        io.github.rosemoe.sora.langs.textmate.TextMateColorScheme.create(
            io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry.getInstance()
        )
    }.getOrElse { SchemeDarcula() }
    editor.props.apply {
        autoIndent = true
        symbolPairAutoCompletion = true
        highlightMatchingDelimiters = true
    }
    // 补全弹窗最多占屏幕 1/3，避免在手机上把正在写的几行全挡住。
    runCatching {
        editor.getComponent(io.github.rosemoe.sora.widget.component.EditorAutoCompletion::class.java)
            .setMaxHeight((editor.resources.displayMetrics.heightPixels * 0.33f).toInt())
    }

    val scope = LanguageScope.ofPath(filePath)
    if (scope == null) {
        Log.i(TAG, "按纯文本显示：$filePath")
    } else {
        runCatching { TextMateLanguage.create(scope.scopeName, true) }
            .onSuccess { language ->
                val wrapped = if (completionSource == null) {
                    language
                } else {
                    LspLanguage(language, filePath, completionSource)
                }
                editor.setEditorLanguage(wrapped)
            }
            .onFailure { Log.e(TAG, "语法加载失败：${scope.scopeName}", it) }
    }

    editor.setText(text)
    val completionTrigger = Runnable {
        runCatching {
            editor.getComponent(EditorAutoCompletion::class.java)?.requireCompletion()
        }.onFailure { Log.w(TAG, "触发补全失败", it) }
    }
    editor.subscribeEvent(ContentChangeEvent::class.java) { event, _ ->
        onTextChange(editor.text.toString())
        if (completionSource != null && event.action == ContentChangeEvent.ACTION_INSERT) {
            val typed = event.changedText
            val lastChar = typed.lastOrNull()
            if (lastChar != null && (lastChar.isLetterOrDigit() || lastChar == '_' || lastChar == '.')) {
                // 打字后稍等一下再触发，避免每个字符都打断上一次补全。
                editor.removeCallbacks(completionTrigger)
                editor.postDelayed(completionTrigger, 180L)
            }
        }
    }
    editor.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
        onCursorChange(event.right.line, event.right.column)
    }

    // 手机上通常没有 Tab 键，用回车承担「确认补全 / 展开模板」。
    editor.subscribeEvent(EditorKeyEvent::class.java) { event, _ ->
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ENTER) {
            val handled = runCatching {
                val completion = editor.getComponent(EditorAutoCompletion::class.java)
                if (completion != null && completion.isShowing) {
                    completion.select(0)
                } else {
                    expandSnippetAtCaret(editor, filePath)
                }
            }.getOrDefault(false)
            if (handled) {
                event.result(true)
                event.intercept()
            }
        }
    }
    return editor
}

/**
 * 光标前是一个模板触发词（sout / psvm / main …）时，回车直接展开成整段代码。
 *
 * 只在「整行只有这个词」时展开，避免把普通变量名 main 误替换成函数定义。
 */
private fun expandSnippetAtCaret(editor: CodeEditor, filePath: String): Boolean {
    val text = runCatching { editor.text }.getOrNull() ?: return false
    val cursor = editor.cursor
    val line = cursor.leftLine
    val column = cursor.leftColumn
    val lineText = runCatching { text.getLineString(line) }.getOrNull() ?: return false
    if (column > lineText.length) return false
    val beforeCaret = lineText.substring(0, column)
    val word = beforeCaret.trimStart()
    if (word.isEmpty() || word.any { !it.isLetterOrDigit() && it != '_' }) return false
    val snippet = Snippets.matchTrigger(filePath, word) ?: return false
    return runCatching {
        val start = column - word.length
        text.replace(line, start, line, column, snippet.insertText)
        val base = text.getCharIndex(line, start)
        val caret = (base + snippet.caretOffset).coerceIn(0, text.length)
        editor.setSelection(caret, caret)
        true
    }.getOrDefault(false)
}

/** 编辑器工具栏「补全」按钮用：手动触发一次补全。 */
fun CodeEditor.triggerCompletion() {
    runCatching { getComponent(EditorAutoCompletion::class.java)?.requireCompletion() }
        .onFailure { Log.w("CodeEditorPane", "手动触发补全失败", it) }
}

/**
 * 应用编辑器外观偏好（字号 / Tab 宽度 / 自动换行 / 行号）。
 *
 * Sora 的 CodeEditor 只有 setter 没有配套的 getter（`textSize` 之类拿不到），
 * 所以用 View.tag 记住"上一次应用到实例上的偏好"，相同就直接跳过，避免每次重组都触发重绘。
 */
private fun applyPreferences(editor: CodeEditor, preferences: EditorPreferences) {
    if (editor.tag == preferences) return
    editor.tag = preferences
    editor.setTextSize(preferences.fontSize)
    editor.setTabWidth(preferences.tabWidth)
    editor.setWordwrap(preferences.wordWrap)
    editor.setLineNumberEnabled(preferences.showLineNumbers)
}

/**
 * 把 LSP 诊断画到编辑器里（波浪线 + 点按看提示）。
 *
 * LSP 的行列是 UTF-16 的，Sora 的 [Content.getCharIndex] 也是按 char 索引，直接对上。
 */
private fun applyDiagnostics(editor: CodeEditor, diagnostics: List<LspDiagnostic>) {
    val current = editor.diagnostics
    if (diagnostics.isEmpty()) {
        if (current != null) editor.setDiagnostics(null)
        return
    }
    val container = DiagnosticsContainer(true)
    val content = editor.text
    diagnostics.forEachIndexed { index, diagnostic ->
        val line = diagnostic.line.coerceIn(0, (content.lineCount - 1).coerceAtLeast(0))
        val lineLength = content.getLine(line)?.length ?: 0
        val startChar = diagnostic.startCharacter.coerceIn(0, lineLength)
        val endChar = diagnostic.endCharacter.coerceIn(startChar, lineLength)
        val start = content.getCharIndex(line, startChar)
        val end = if (endChar > startChar) content.getCharIndex(line, endChar) else start + 1
        val severity = when (diagnostic.severity) {
            LspSeverity.ERROR -> DiagnosticRegion.SEVERITY_ERROR
            LspSeverity.WARNING -> DiagnosticRegion.SEVERITY_WARNING
            else -> DiagnosticRegion.SEVERITY_TYPO
        }
        val detail = DiagnosticDetail(
            diagnostic.message,
            "来源：${diagnostic.source ?: "语言服务器"}",
            java.util.Collections.emptyList(),
            null,
        )
        container.addDiagnostic(
            DiagnosticRegion(start, end.coerceAtMost(content.length), severity, index.toLong(), detail)
        )
    }
    runCatching {
        editor.setDiagnostics(container)
        editor.setDiagnosticIndicatorStyle(io.github.rosemoe.sora.widget.style.DiagnosticIndicatorStyle.WAVY_LINE)
    }.onFailure { Log.w(TAG, "应用诊断失败", it) }
}
