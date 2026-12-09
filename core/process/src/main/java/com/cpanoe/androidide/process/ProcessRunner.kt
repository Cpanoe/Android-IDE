package com.cpanoe.androidide.process

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 在 Android 应用进程里启动一个本地子进程并收集输出。
 *
 * 这是后面「编译 / 运行 / LSP / DAP」共用的底座，所以刻意只依赖 java.lang.ProcessBuilder，
 * 不掺任何业务逻辑。注意：这里用的是管道（pipe）而不是 PTY —— 交互式程序（例如 python REPL）
 * 在第二阶段的 forkpty JNI 实现前不会有真正的终端行为，见 docs/02-架构设计.md 决策 D3。
 */
class ProcessRunner {

    data class Spec(
        /** 完整命令行，例如 ["/data/.../usr/bin/clang", "-O2", "main.c", "-o", "a.out"] */
        val command: List<String>,
        /** 完整环境变量。传 null 表示继承父进程环境（调试时方便，正式运行请显式传）。 */
        val env: Map<String, String>? = null,
        val workDir: File? = null,
        val stdin: String? = null,
        val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    )

    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val durationMs: Long,
        val timedOut: Boolean,
    ) {
        val isSuccess: Boolean get() = !timedOut && exitCode == 0
    }

    suspend fun run(spec: Spec): Result = withContext(Dispatchers.IO) {
        val startedAt = System.nanoTime()
        val builder = ProcessBuilder(spec.command)
        if (spec.env != null) {
            builder.environment().clear()
            builder.environment().putAll(spec.env)
        }
        if (spec.workDir != null) {
            builder.directory(spec.workDir)
            builder.environment()["PWD"] = spec.workDir.absolutePath
        }

        val process = try {
            builder.start()
        } catch (e: Exception) {
            // 最常见的情况：文件不存在或没有执行权限（EACCES / ENOENT）。
            return@withContext Result(
                exitCode = -1,
                stdout = "",
                stderr = "启动失败：${e::class.java.simpleName}: ${e.message}",
                durationMs = elapsedMs(startedAt),
                timedOut = false,
            )
        }

        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()
        val outThread = streamPump(process.inputStream, stdoutBuf)
        val errThread = streamPump(process.errorStream, stderrBuf)

        if (spec.stdin != null) {
            try {
                process.outputStream.bufferedWriter().use { it.write(spec.stdin) }
            } catch (_: Exception) {
                // 子进程可能立刻退出、不读 stdin，忽略即可。
            }
        } else {
            runCatching { process.outputStream.close() }
        }

        val finished = try {
            process.waitFor(spec.timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            killTree(process)
            Thread.currentThread().interrupt()
            false
        }

        if (!finished) {
            killTree(process)
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
        }

        outThread.join(STREAM_JOIN_MS)
        errThread.join(STREAM_JOIN_MS)

        Result(
            exitCode = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1,
            stdout = stdoutBuf.toString(Charsets.UTF_8.name()),
            stderr = stderrBuf.toString(Charsets.UTF_8.name()),
            durationMs = elapsedMs(startedAt),
            timedOut = !finished,
        )
    }

    private fun streamPump(source: java.io.InputStream, sink: ByteArrayOutputStream) =
        Thread({
            try {
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = source.read(buffer)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                }
            } catch (_: Exception) {
                // 进程被杀时流会抛异常，忽略。
            }
        }, "process-pump").apply {
            isDaemon = true
            start()
        }

    private fun killTree(process: Process) = ProcessKiller.killTree(process)

    private fun elapsedMs(startedAtNanos: Long): Long = (System.nanoTime() - startedAtNanos) / 1_000_000

    companion object {
        const val DEFAULT_TIMEOUT_MS: Long = 120_000
        private const val STREAM_JOIN_MS: Long = 2_000
    }
}
