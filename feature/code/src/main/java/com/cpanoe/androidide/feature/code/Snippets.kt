package com.cpanoe.androidide.feature.code

/**
 * 内置补全：代码模板（snippet）与关键字候选。
 *
 * 为什么需要它：
 * - 手机上没有 Tab 键，用户习惯「输入 sout / psvm 然后回车」直接出模板；
 * - 语言服务器没装或还没就绪时（例如只有 Python 工具链、没装 jdtls），也应有基础提示。
 *
 * 模板用 `|` 标记插入后光标的位置。
 */
object Snippets {

    data class Snippet(
        val trigger: String,
        val label: String,
        val detail: String,
        val body: String,
    ) {
        /** 插入文本（去掉光标标记）。 */
        val insertText: String get() = body.replace("|", "")

        /** 光标相对插入文本的偏移。 */
        val caretOffset: Int get() = body.indexOf('|').let { if (it < 0) insertText.length else it }
    }

    private val JAVA = listOf(
        Snippet("sout", "sout", "System.out.println()", "System.out.println(|);"),
        Snippet("serr", "serr", "System.err.println()", "System.err.println(|);"),
        Snippet(
            "psvm", "psvm", "public static void main",
            "public static void main(String[] args) {\n    |\n}",
        ),
        Snippet("fori", "fori", "for 循环", "for (int i = 0; i < |; i++) {\n}"),
        Snippet("soutv", "soutv", "System.out.println(变量)", "System.out.println(\"|\" );"),
    )

    private val C = listOf(
        Snippet("main", "main", "C 入口函数", "int main(void) {\n    |\n    return 0;\n}"),
        Snippet("fori", "fori", "for 循环", "for (int i = 0; i < |; i++) {\n}"),
        Snippet("if", "if", "if 语句", "if (|) {\n}"),
    )

    private val CPP = listOf(
        Snippet(
            "main", "main", "C++ 入口函数",
            "int main() {\n    |\n    return 0;\n}",
        ),
        Snippet("fori", "fori", "for 循环", "for (int i = 0; i < |; i++) {\n}"),
        Snippet("cout", "cout", "std::cout", "std::cout << | << std::endl;"),
    )

    private val PYTHON = listOf(
        Snippet(
            "main", "main", "Python 入口",
            "if __name__ == \"__main__\":\n    |\n",
        ),
        Snippet("fori", "fori", "for 循环", "for i in range(|):\n    "),
        Snippet("def", "def", "定义函数", "def |():\n    "),
        Snippet("pdbg", "pdbg", "调试打印", "print(f\"{|=}\")"),
    )

    private val WORDS = mapOf(
        "java" to listOf(
            "System.out.println", "System.err.println", "System.exit", "String", "StringBuilder",
            "public", "private", "static", "void", "final", "class", "import", "return", "new",
        ),
        "c" to listOf(
            "printf", "scanf", "fprintf", "main", "int", "char", "float", "double", "return",
            "include", "malloc", "free", "strlen", "sizeof", "NULL", "while", "for", "if", "else",
        ),
        "cpp" to listOf(
            "std::cout", "std::cin", "std::endl", "printf", "std::vector", "std::string", "auto",
            "nullptr", "include", "namespace", "using", "class", "return", "int", "auto",
        ),
        "python" to listOf(
            "print", "len", "range", "input", "str", "int", "float", "list", "dict", "def",
            "import", "from", "return", "if", "elif", "else", "for", "while", "with", "open", "None",
        ),
    )

    /** 由文件路径推断语言键（用于选模板/关键字）。 */
    fun languageOfPath(path: String): String {
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            name.endsWith(".java", ignoreCase = true) -> "java"
            ext == "c" -> "c"
            ext == "h" -> "c"
            ext == "cpp" || ext == "cc" || ext == "cxx" || ext == "hpp" -> "cpp"
            ext == "py" -> "python"
            else -> ""
        }
    }

    fun snippetsFor(path: String): List<Snippet> = when (languageOfPath(path)) {
        "java" -> JAVA
        "c" -> C
        "cpp" -> CPP
        "python" -> PYTHON
        else -> emptyList()
    }

    /** 前缀完全等于 trigger 时返回该模板（回车即展开）。 */
    fun matchTrigger(path: String, prefix: String): Snippet? {
        if (prefix.isEmpty()) return null
        return snippetsFor(path).firstOrNull { it.trigger == prefix }
    }

    /** 前缀匹配的模板（如输入 so 时先给 sout 候选）。 */
    fun snippetCandidates(path: String, prefix: String): List<Snippet> {
        if (prefix.isEmpty()) return emptyList()
        return snippetsFor(path).filter { it.trigger.startsWith(prefix, ignoreCase = true) }
    }

    /** 关键字候选，按前缀过滤。 */
    fun wordCandidates(path: String, prefix: String, limit: Int = 20): List<String> {
        if (prefix.isEmpty()) return emptyList()
        val words = WORDS[languageOfPath(path)] ?: return emptyList()
        return words.asSequence()
            .filter { it.startsWith(prefix, ignoreCase = true) && it.length > prefix.length }
            .take(limit)
            .toList()
    }
}
