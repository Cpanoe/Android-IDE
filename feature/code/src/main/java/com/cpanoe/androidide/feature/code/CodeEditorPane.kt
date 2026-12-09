package com.cpanoe.androidide.feature.code

import android.graphics.Typeface
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula

private const val TAG = "CodeEditorPane"

/**
 * Compose 里的代码编辑器。
 *
 * 设计要点：
 * - Sora Editor 是 View，需要用 AndroidView 承载；
 * - 换文件时用 [key] 重建整个编辑器，避免把上一个文件的撤销栈、光标带过去；
 * - 编辑器内部文本是"正在编辑"的唯一真相，[text] 只用于外部（例如重新载入）刷新；
 * - 文本变化通过 [ContentChangeEvent] 往上传，交给 ViewModel 做防抖自动保存。
 */
@Composable
fun CodeEditorPane(
    filePath: String,
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    key(filePath) {
        AndroidView(
            modifier = modifier,
            factory = { ctx -> createEditor(ctx, filePath, text, onTextChange) },
            update = { editor ->
                // 只在内容真的不同时才回写，否则每次按键都会把光标重置到开头。
                if (editor.text.toString() != text) {
                    editor.setText(text)
                }
            },
            onRelease = { editor -> editor.release() },
        )
    }
}

private fun createEditor(
    context: android.content.Context,
    filePath: String,
    text: String,
    onTextChange: (String) -> Unit,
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
    return editor
}
