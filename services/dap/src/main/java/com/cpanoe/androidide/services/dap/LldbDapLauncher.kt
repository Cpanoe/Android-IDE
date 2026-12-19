package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * 用 lldb-dap 拉起 C/C++ 调试适配器（stdio 模式，DAP JSON-RPC 走它的 stdin/stdout）。
 *
 * lldb-dap 是 LLVM 21 自带的 DAP 适配器，前缀（prefix/usr/bin/lldb-dap）里已经有，
 * 它自己通过 stderr 打日志，这里把 stderr 按行转到调试面板的日志区。
 * 注意：lldb-dap 内部用 lldb-server / ptrace 去控制目标进程，
 * 部分设备可能因 ptrace 限制无法 attach——这时启动阶段的报错会原样展示给用户。
 */
class LldbDapLauncher(
    private val paths: ToolchainPaths,
) {

    class Session(
        private val process: ProcessStreams,
    ) {
        val input: InputStream = checkNotNull(process.stdout) { "lldb-dap 没有 stdout" }
        val output: OutputStream = checkNotNull(process.stdin) { "lldb-dap 没有 stdin" }

        fun close() {
            runCatching { output.close() }
            runCatching { input.close() }
            process.destroy()
        }
    }

    fun start(
        lldbDapPath: String,
        workDir: File,
        onLog: (String) -> Unit,
        onExit: (Int?) -> Unit,
    ): Result<Session> {
        if (!File(lldbDapPath).canExecute()) {
            return Result.failure(
                IllegalStateException("缺少 lldb-dap：$lldbDapPath 不存在或不可执行。"),
            )
        }
        val process = ProcessStreams(
            ProcessRunner.Spec(
                command = listOf(lldbDapPath),
                env = paths.buildEnvironment(),
                workDir = workDir,
            ),
        )
        return try {
            process.start()
            pumpStderr(process.stderr, onLog)
            Thread({
                val exit = process.awaitExit(Long.MAX_VALUE / 2)
                onExit(exit)
            }, "lldb-dap-wait-exit").apply { isDaemon = true }.start()
            Result.success(Session(process))
        } catch (e: Exception) {
            process.destroy()
            Result.failure(IllegalStateException("启动 lldb-dap 失败：${e.message}", e))
        }
    }

    private fun pumpStderr(stream: InputStream?, onLog: (String) -> Unit) {
        val source = stream ?: return
        Thread({
            runCatching {
                source.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line -> onLog("[lldb-dap] $line") }
                }
            }
        }, "lldb-dap-stderr").apply { isDaemon = true }.start()
    }
}
