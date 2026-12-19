package com.cpanoe.androidide.services.dap

/**
 * 调试后端的最小抽象。
 *
 * DAP 适配器（debugpy / lldb-dap）走 [DapClient]；Java 用进程内的 JDWP 客户端
 * [JavaDebugSession]。两者对 [DapManager] 提供同一组查询/控制操作，
 * UI 层不需要知道当前是哪种协议。
 */
interface DebugBackend {
    var onState: ((DapState) -> Unit)?
    var onOutput: ((category: String, text: String) -> Unit)?
    var onLog: ((String) -> Unit)?

    suspend fun applyBreakpoints(
        breakpoints: Map<String, Set<Int>>,
        conditions: Map<String, Map<Int, String>> = emptyMap(),
    )

    suspend fun threads(): List<DapThread>
    suspend fun stackTrace(threadId: Int): List<DapStackFrame>

    /** 当前栈帧的「可展示变量」：DAP 的各个 scope 变量，或 JDWP 的局部变量 + this 字段。 */
    suspend fun locals(frameId: Int): List<DapVariable>

    suspend fun evaluate(expression: String, frameId: Int?): String?
    suspend fun continueExecution(threadId: Int?)
    suspend fun pause(threadId: Int?)
    suspend fun stepOver(threadId: Int?)
    suspend fun stepInto(threadId: Int?)
    suspend fun stepOut(threadId: Int?)
    suspend fun disconnect(terminate: Boolean = true)
}
