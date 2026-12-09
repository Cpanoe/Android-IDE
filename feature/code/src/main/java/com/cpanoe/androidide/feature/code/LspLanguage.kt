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
        if (items.isEmpty()) return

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

        items.forEach { item ->
            publisher.addItem(LspCompletionItemWrapper(item, prefixLength))
        }
        publisher.updateList()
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

    @Suppress("unused")
    private fun unusedPlaceholder() = Unit
}
