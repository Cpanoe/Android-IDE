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

/** 断点表：文件绝对路径 -> 行号集合（行号从 0 开始，和编辑器一致）。 */
data class BreakpointTable(val lines: Map<String, Set<Int>>) {
    fun linesOf(path: String): Set<Int> = lines[path].orEmpty()

    fun toggle(path: String, line: Int): BreakpointTable {
        val current = lines[path].orEmpty()
        val next = if (line in current) current - line else current + line
        return BreakpointTable(
            if (next.isEmpty()) lines - path else lines + (path to next),
        )
    }

    fun clear(): BreakpointTable = BreakpointTable(emptyMap())
}
