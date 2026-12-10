package com.cpanoe.androidide.feature.run

/**
 * 从编译器 / 解释器的输出里认出「文件:行[:列]」这种位置信息。
 *
 * 认出来之后，控制台里那一行就可以点击跳到源码对应行（IDEA 的行为）。
 * 目前覆盖三种最常见的格式：
 * - clang / gcc：`/path/main.c:2:15: error: expected ';' at end of declaration`
 * - javac：`Main.java:5: error: ';' expected`
 * - CPython traceback：`  File "/path/main.py", line 3, in <module>`
 *
 * 认不出就返回 null（这一行只是普通文本，不可点击）。
 */
object CompileErrorParser {

    /** 编译器输出里的文件路径 + 行号 + 列号。line 是 1 基（与编辑器行号一致）。 */
    data class Location(val path: String, val line: Int, val column: Int)

    private val COMPILER = Regex("^([^\\s:][^:]*?\\.(?:c|cc|cpp|cxx|h|hpp|java|py)):(\\d+)(?::(\\d+))?:")

    private val TRACEBACK = Regex("^File \"([^\"]+\\.(?:py|c))\", line (\\d+)")

    fun parse(line: String): Location? {
        val trimmed = line.trimStart()
        val compiler = COMPILER.find(trimmed)
        if (compiler != null) {
            val path = compiler.groupValues[1]
            val row = compiler.groupValues[2].toIntOrNull() ?: return null
            val column = compiler.groupValues[3].toIntOrNull() ?: 1
            return Location(path, row, column)
        }
        val traceback = TRACEBACK.find(trimmed) ?: return null
        val path = traceback.groupValues[1]
        val row = traceback.groupValues[2].toIntOrNull() ?: return null
        return Location(path, row, 1)
    }
}
