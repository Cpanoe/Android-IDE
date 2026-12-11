package com.cpanoe.androidide.feature.code

import android.os.Bundle
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.format.Formatter
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.SymbolPairMatch
import com.cpanoe.androidide.services.lsp.LspCompletionItem

/**
 * 在 TextMate 语言外面包一层，用语言服务器（LSP）的结果做自动补全。
 *
 * 高亮、缩进、括号配对仍然全部交给 [delegate]（TextMate），这里只接管补全。
 * [completionSource] 会在 Sora 的补全线程上被调用，允许阻塞等待 LSP 响应。
 */
class LspLanguage(
    private val delegate: Language,
    private val filePath: String,
    private val completionSource: (line: Int, column: Int) -> List<LspCompletionItem>,
) : Language {

    override fun getAnalyzeManager(): AnalyzeManager = delegate.analyzeManager

    override fun getInterruptionLevel(): Int = delegate.interruptionLevel

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle,
    ) {
        val items = runCatching {
            completionSource(position.line, position.column)
        }.getOrElse { emptyList() }

        var prefixLength = 0
        var index = position.column - 1
        while (index >= 0) {
            val ch = runCatching { content.charAt(position.line, index) }.getOrNull() ?: break
            if (ch.isLetterOrDigit() || ch == '_') {
                prefixLength++
                index--
            } else {
                break
            }
        }
        val prefix = buildString {
            for (i in position.column - prefixLength until position.column) {
                runCatching { content.charAt(position.line, i) }.getOrNull()?.let { append(it) }
            }
        }

        var added = 0

        // 1) 模板：sout / psvm / main 这类，手机上没有 Tab，靠回车展开。
        Snippets.snippetCandidates(filePath, prefix)
            .sortedByDescending { it.trigger.length }
            .forEach { snippet ->
                publisher.addItem(SnippetCompletionItem(snippet, prefixLength))
                added++
            }

        // 2) 语言服务器给的候选。
        items.forEach { item ->
            publisher.addItem(LspCompletionItemWrapper(item, prefixLength))
            added++
        }

        // 3) 没连上语言服务器时也有基础关键字提示。
        if (items.isEmpty()) {
            Snippets.wordCandidates(filePath, prefix).forEach { word ->
                publisher.addItem(KeywordCompletionItem(word, prefixLength))
                added++
            }
        }

        if (added > 0) publisher.updateList()
    }

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int): Int =
        delegate.getIndentAdvance(content, line, column)

    override fun useTab(): Boolean = delegate.useTab()

    override fun getFormatter(): Formatter = delegate.formatter

    override fun getSymbolPairs(): SymbolPairMatch = delegate.symbolPairs

    override fun getNewlineHandlers(): Array<NewlineHandler> =
        delegate.newlineHandlers ?: emptyArray()

    override fun destroy() {
        delegate.destroy()
    }

    /** 把一条 LSP 候选包装成 Sora 能插入的补全项。 */
    private class LspCompletionItemWrapper(
        private val item: LspCompletionItem,
        prefixLength: Int,
    ) : CompletionItem(item.label, item.detail) {

        init {
            this.prefixLength = prefixLength
        }

        override fun performCompletion(
            editor: CodeEditor,
            content: Content,
            line: Int,
            column: Int,
        ) {
            val start = (column - prefixLength).coerceAtLeast(0)
            runCatching { content.replace(line, start, line, column, item.insertText) }
        }
    }

    /** 代码模板：回车后整段插入，并把光标放到 `|` 标记处。 */
    private class SnippetCompletionItem(
        private val snippet: Snippets.Snippet,
        prefixLength: Int,
    ) : CompletionItem(snippet.label, snippet.detail) {

        init {
            this.prefixLength = prefixLength
        }

        override fun performCompletion(
            editor: CodeEditor,
            content: Content,
            line: Int,
            column: Int,
        ) {
            val start = (column - prefixLength).coerceAtLeast(0)
            runCatching {
                val base = content.getCharIndex(line, start)
                content.replace(line, start, line, column, snippet.insertText)
                val caret = (base + snippet.caretOffset).coerceIn(0, content.length)
                editor.setSelection(caret, caret)
            }
        }
    }

    /** 没有语言服务器时的关键字候选。 */
    private class KeywordCompletionItem(
        private val word: String,
        prefixLength: Int,
    ) : CompletionItem(word, "关键字") {

        init {
            this.prefixLength = prefixLength
        }

        override fun performCompletion(
            editor: CodeEditor,
            content: Content,
            line: Int,
            column: Int,
        ) {
            val start = (column - prefixLength).coerceAtLeast(0)
            runCatching { content.replace(line, start, line, column, word) }
        }
    }

    @Suppress("unused")
    private fun unusedPlaceholder() = Unit
}
