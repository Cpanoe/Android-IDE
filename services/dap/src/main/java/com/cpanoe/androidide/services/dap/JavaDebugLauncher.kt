package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections

/**
 * 用 JDWP 代理拉起一个 Java 调试会话。
 *
 * 目标 JVM 以 `suspend=y` 启动（还没执行 main 就暂停），JDWP 代理监听一个本地端口，
 * 我们连上去以后通过 [JdwpConnection] 控制它。
 * 目标进程的 stdout/stderr 按行转发给 UI；失败时把最后几行 stderr 带进错误信息。
 */
class JavaDebugLauncher(
    private val paths: ToolchainPaths,
) {
    class Session(
        val process: ProcessStreams,
        private val socket: Socket,
        val port: Int,
        val mainClass: String,
    ) {
        val input: InputStream = socket.getInputStream().buffered()
        val output: OutputStream = socket.getOutputStream().buffered()

        fun close() {
            runCatching { output.close() }
            runCatching { input.close() }
            runCatching { socket.close() }
            runCatching { process.destroy() }
        }
    }

    fun start(
        javaPath: String,
        jvmFlags: List<String>,
        classpath: String,
        mainClass: String,
        args: List<String>,
        workDir: File,
        onOutput: (category: String, text: String) -> Unit,
        onExit: (Int?) -> Unit,
        onLog: (String) -> Unit,
    ): Result<Session> {
        if (!File(javaPath).canExecute()) {
            return Result.failure(IllegalStateException("缺少 java：$javaPath 不存在或不可执行。"))
        }
        val port = freePort()
        val command = buildList {
            add(javaPath)
            addAll(jvmFlags)
            add("-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port")
            add("-cp")
            add(classpath)
            add(mainClass)
            addAll(args)
        }
        onLog("启动 JVM：$mainClass（JDWP 端口 $port）")
        val process = ProcessStreams(
            ProcessRunner.Spec(command = command, env = paths.buildEnvironment(), workDir = workDir),
        )
        val stderrLines = Collections.synchronizedList(mutableListOf<String>())
        return try {
            process.start()
            pump(process.stdout, "stdout", onOutput, null)
            pump(process.stderr, "stderr", onOutput, stderrLines)
            Thread({
                val exit = process.awaitExit(Long.MAX_VALUE / 2)
                onExit(exit)
            }, "jdwp-wait-exit").apply { isDaemon = true }.start()

            val socket = connectWithRetry(port, process, timeoutMs = SOCKET_TIMEOUT_MS)
            Result.success(Session(process = process, socket = socket, port = port, mainClass = mainClass))
        } catch (error: Exception) {
            val exitCode = process.awaitExit(0)
            // 给 stderr 泵一点时间把最后几行刷出来
            Thread.sleep(100)
            process.destroy()
            val tail = synchronized(stderrLines) { stderrLines.takeLast(8).joinToString("\n") }
            val detail = buildString {
                append("启动 JVM 调试失败：").append(error.message)
                if (exitCode != null) append("\nJVM 已退出，退出码 $exitCode")
                if (tail.isNotBlank()) append("\n").append(tail.take(800))
            }
            Result.failure(IllegalStateException(detail))
        }
    }

    private fun pump(
        stream: InputStream?,
        category: String,
        onOutput: (String, String) -> Unit,
        collect: MutableList<String>?,
    ) {
        if (stream == null) return
        Thread({
            runCatching {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        collect?.add(line)
                        onOutput(category, line)
                    }
                }
            }
        }, "jdwp-$category").apply { isDaemon = true }.start()
    }

    private fun connectWithRetry(port: Int, process: ProcessStreams, timeoutMs: Long): Socket {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastError: Exception? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                return socket
            } catch (e: Exception) {
                lastError = e
                if (!process.isAlive()) {
                    throw IllegalStateException("JVM 进程已退出（端口 $port 未监听）", e)
                }
                Thread.sleep(150)
            }
        }
        throw lastError ?: IllegalStateException("连接 JDWP 端口 $port 超时")
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 20_000L
    }
}
