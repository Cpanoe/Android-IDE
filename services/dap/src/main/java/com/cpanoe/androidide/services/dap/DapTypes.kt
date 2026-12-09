package com.cpanoe.androidide.services.dap

/** 调试相关的基础数据结构，字段与 DAP 协议一一对应。 */

data class DapBreakpoint(
    val id: Int? = null,
    val verified: Boolean = false,
    val line: Int? = null,
    val source: String? = null,
    val message: String? = null,
)

data class DapThread(val id: Int, val name: String)

data class DapStackFrame(
    val id: Int,
    val name: String,
    val sourcePath: String?,
    val line: Int,
    val column: Int,
)

data class DapScope(val name: String, val variablesReference: Int, val expensive: Boolean)

data class DapVariable(
    val name: String,
    val value: String,
    val type: String?,
    val variablesReference: Int,
)

/** 调试会话的整体状态，UI 只需要看这个枚举 + 消息。 */
sealed interface DapState {
    data object Stopped : DapState
    data class Starting(val message: String) : DapState
    data class Running(val message: String) : DapState
    data class Paused(val reason: String, val threadId: Int?) : DapState
    data class Terminated(val exitCode: Int?) : DapState
    data class Failed(val message: String) : DapState
}

/**
 * 断点表：文件绝对路径 -> 行号集合（行号从 1 开始，与编辑器显示的行号一致），
 * 外加可选的命中条件（条件断点）。条件为空表示无条件断点。
 */
data class BreakpointTable(
    val lines: Map<String, Set<Int>>,
    val conditions: Map<String, Map<Int, String>> = emptyMap(),
) {
    fun linesOf(path: String): Set<Int> = lines[path].orEmpty()

    fun conditionOf(path: String, line: Int): String? = conditions[path]?.get(line)

    fun toggle(path: String, line: Int): BreakpointTable {
        val current = lines[path].orEmpty()
        val next = if (line in current) current - line else current + line
        val nextConditions = conditions[path].orEmpty().toMutableMap()
        if (line !in next) nextConditions.remove(line)
        return BreakpointTable(
            if (next.isEmpty()) lines - path else lines + (path to next),
            if (nextConditions.isEmpty()) conditions - path else conditions + (path to nextConditions),
        )
    }

    /** 设置或清除某一行的条件；行必须已经是断点。 */
    fun setCondition(path: String, line: Int, condition: String?): BreakpointTable {
        if (line !in linesOf(path)) return this
        val current = conditions[path].orEmpty().toMutableMap()
        if (condition.isNullOrBlank()) current.remove(line) else current[line] = condition
        return copy(conditions = if (current.isEmpty()) conditions - path else conditions + (path to current))
    }

    fun clear(): BreakpointTable = BreakpointTable(emptyMap(), emptyMap())
}
