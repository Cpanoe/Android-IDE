package com.cpanoe.androidide.feature.code

/**
 * 文件扩展名 → TextMate scopeName。
 *
 * scopeName 必须与 assets/textmate/languages.json 里注册的一致，
 * 否则 TextMateLanguage.create 会找不到语法而退化成纯文本。
 */
enum class LanguageScope(val scopeName: String, val extensions: List<String>) {
    JAVA("source.java", listOf("java")),
    C("source.c", listOf("c", "h")),
    CPP("source.cpp", listOf("cpp", "cc", "cxx", "hpp", "hh", "hxx")),
    PYTHON("source.python", listOf("py")),
    ;

    companion object {
        fun ofPath(filePath: String): LanguageScope? {
            val ext = filePath.substringAfterLast('.', "").lowercase()
            if (ext.isEmpty()) return null
            return entries.firstOrNull { ext in it.extensions }
        }
    }
}
