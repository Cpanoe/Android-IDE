package com.cpanoe.androidide.services.dap

import java.io.File

/**
 * 要调试的目标：由 UI 层（feature:debug）根据项目语言和编译结果构造，
 * 交给 [DapManager.start] 去拉起对应的调试后端。
 *
 * - Python：debugpy（DAP over socket）
 * - Java：JDWP（自己启动 JVM，进程内实现 JDWP 客户端，不经 DAP）
 * - C/C++：lldb-dap（DAP over stdio）
 */
sealed interface DebugTarget {
    data class Python(
        val scriptPath: String,
        val projectDir: File,
        val args: List<String> = emptyList(),
    ) : DebugTarget

    data class Java(
        val javaPath: String,
        val jvmFlags: List<String>,
        val classpath: String,
        val mainClass: String,
        val args: List<String>,
        val projectDir: File,
        /** 非空时不去启动 JVM，而是直接附加到已监听在该端口的 JDWP 服务（本机回环）。 */
        val attachPort: Int? = null,
    ) : DebugTarget

    data class Native(
        val lldbDapPath: String,
        val program: String,
        val args: List<String>,
        val projectDir: File,
        val env: Map<String, String> = emptyMap(),
    ) : DebugTarget
}
