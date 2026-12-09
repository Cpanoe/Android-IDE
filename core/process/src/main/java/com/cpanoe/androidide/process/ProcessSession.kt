package com.cpanoe.androidide.process

import java.io.InputStream
import java.io.InputStreamReader

/**
 * 长时间运行的子进程会话（运行程序、LSP、DAP 都走这里）。
 *
 * 和 [ProcessRunner] 的区别：
 * - [ProcessRunner] 是「跑完再取结果」，适合编译这种一次性命令；
 * - [ProcessSession] 是「边跑边吐」：输出通过回调实时上报，并且支持往 stdin 写数据
 *   （程序运行时的标准输入），也支持随时 [stop]。
 *
 * 注意：这里用的是管道，不是 PTY。需要真终端的程序（ncurses 界面、python REPL 的提示符）
 * 在第二阶段的 forkpty JNI 实现前行为不完整，见 docs/02-架构设计.md 决策 D3。
 */
class ProcessSession(
    private val spec: ProcessRunner.Spec,
    private val listener: Listener,
) {

    interface Listener {
        fun onStart() {}
        fun onStdout(text: String) {}
        fun onStderr(text: String) {}
        /** [stopped] 为 true 表示是我们主动 [stop] 掉的，不是程序自己退出。 */
        fun onExit(exitCode: Int, durationMs: Long, stopped: Boolean) {}
        fun onFailure(message: String) {}
    }

    @Volatile
    private var process: Process? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var started = false

    private val stdinLock = Any()

    fun start() {
        if (started) return
        started = true
        Thread(::body, "process-session").apply {
            isDaemon = true
            start()
        }
    }

    /** 往子进程的标准输入写数据（例如运行中的程序等待 scanf / input()）。 */
    fun writeStdin(text: String) {
        if (text.isEmpty()) return
        val p = process ?: return
        synchronized(stdinLock) {
            runCatching {
                p.outputStream.write(text.toByteArray(Charsets.UTF_8))
                p.outputStream.flush()
            }
        }
    }

    fun stop() {
        stopRequested = true
        process?.let { ProcessKiller.killTree(it) }
    }

    private fun body() {
        val startedAtNanos = System.nanoTime()

        val builder = ProcessBuilder(spec.command)
        if (spec.env != null) {
            builder.environment().clear()
            builder.environment().putAll(spec.env)
        }
        spec.workDir?.let {
            builder.directory(it)
            builder.environment()["PWD"] = it.absolutePath
        }

        val p = try {
            builder.start()
        } catch (e: Exception) {
            listener.onFailure("启动失败：${e::class.java.simpleName}: ${e.message}")
            return
        }
        process = p
        listener.onStart()

        val outThread = pump(p.inputStream) { listener.onStdout(it) }
        val errThread = pump(p.errorStream) { listener.onStderr(it) }

        // 有初始 stdin 就先写进去；之后保持流打开，等待用户输入。
        spec.stdin?.let { writeStdin(it) }

        val exitCode = try {
            p.waitFor()
        } catch (e: InterruptedException) {
            ProcessKiller.killTree(p)
            Thread.currentThread().interrupt()
            -1
        }

        outThread.join(STREAM_JOIN_MS)
        errThread.join(STREAM_JOIN_MS)
        runCatching { p.outputStream.close() }

        listener.onExit(
            exitCode = exitCode,
            durationMs = (System.nanoTime() - startedAtNanos) / 1_000_000,
            stopped = stopRequested,
        )
    }

    private fun pump(source: InputStream, sink: (String) -> Unit): Thread =
        Thread({
            try {
                InputStreamReader(source, Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val read = reader.read(buffer)
                        if (read <= 0) break
                        sink(String(buffer, 0, read))
                    }
                }
            } catch (_: Exception) {
                // 进程被杀时流会抛异常，忽略。
            }
        }, "process-session-pump").apply {
            isDaemon = true
            start()
        }

    private companion object {
        const val STREAM_JOIN_MS = 1_000L
    }
}
