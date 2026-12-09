package com.cpanoe.androidide.feature.code

import android.graphics.Typeface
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
import com.cpanoe.androidide.uikit.IdeaColors
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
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
                modifier = Modifier.weight(1f),
                factory = { ctx ->
                    createEditor(ctx, filePath, text, onTextChange, onCursorChange).also { editor = it }
                },
                update = { view ->
                    // 只在内容真的不同时才回写，否则每次按键都会把光标重置到开头。
                    if (view.text.toString() != text) {
                        view.setText(text)
                    }
                },
                onRelease = { view ->
                    if (editor === view) editor = null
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

private fun createEditor(
    context: android.content.Context,
    filePath: String,
    text: String,
    onTextChange: (String) -> Unit,
    onCursorChange: (line: Int, column: Int) -> Unit,
): CodeEditor {
    TextMateSetup.ensureLoaded(context)

    val editor = CodeEditor(context)
    editor.setLineNumberEnabled(true)
    editor.setTabWidth(4)
    editor.setTypefaceText(Typeface.MONOSPACE)
    editor.setTextSize(13f)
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

    val scope = LanguageScope.ofPath(filePath)
    if (scope == null) {
        Log.i(TAG, "按纯文本显示：$filePath")
    } else {
        runCatching { TextMateLanguage.create(scope.scopeName, true) }
            .onSuccess { editor.setEditorLanguage(it) }
            .onFailure { Log.e(TAG, "语法加载失败：${scope.scopeName}", it) }
    }

    editor.setText(text)
    editor.subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
        onTextChange(editor.text.toString())
    }
    editor.subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
        onCursorChange(event.right.line, event.right.column)
    }
    return editor
}
