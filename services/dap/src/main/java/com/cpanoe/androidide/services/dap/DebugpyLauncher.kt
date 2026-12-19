package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 用 debugpy 拉起一个 Python 调试会话。
 *
 * 采用官方推荐的「适配器监听端口、客户端连上去」模式：
 * `python3 -m debugpy --listen 127.0.0.1:<port> --wait-for-client <script>`。
 *
 * 注意：debugpy 本身需要通过 pip 装进工具链，目前 CI 还没编这个包，
 * 所以 [start] 在缺少 debugpy 时会返回失败，并在 message 里说明原因。
 */
class DebugpyLauncher(
    private val paths: ToolchainPaths,
) {

    class Session(
        val process: ProcessStreams,
        val input: InputStream,
        val output: OutputStream,
        val port: Int,
        val scriptPath: String,
    ) {
        fun close() {
            runCatching { output.close() }
            runCatching { input.close() }
            process.destroy()
        }
    }

    fun start(
        scriptPath: String,
        projectDir: File,
        args: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
    ): Result<Session> {
        val python = File(paths.prefix, "bin/python3")
        if (!python.canExecute()) {
            return Result.failure(IllegalStateException("缺少 python3：${python.absolutePath} 不存在或不可执行。"))
        }
        val port = freePort()
        val command = listOf(
            python.absolutePath,
            "-m", "debugpy",
            "--listen", "127.0.0.1:$port",
            "--wait-for-client",
            scriptPath,
        ) + args
        val process = ProcessStreams(ProcessRunner.Spec(command = command, env = paths.buildEnvironment(env), workDir = projectDir))
        return try {
            process.start()
            val socket = connectWithRetry(port, process, timeoutMs = SOCKET_TIMEOUT_MS)
            Result.success(
                Session(
                    process = process,
                    input = socket.getInputStream().buffered(),
                    output = socket.getOutputStream().buffered(),
                    port = port,
                    scriptPath = scriptPath,
                ),
            )
        } catch (error: Exception) {
            val exitCode = process.awaitExit(0)
            // 先读 stderr 再 destroy：destroy 会关闭流，读出来就空了。
            val stderr = runCatching {
                process.stderr?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            process.destroy()
            val detail = buildString {
                append("启动 debugpy 失败：")
                append(error.message)
                if (exitCode != null) append("\n子进程已退出，退出码 $exitCode")
                if (!stderr.isNullOrBlank()) append("\n").append(stderr.trim().take(600))
                if (stderr.isNullOrBlank() && exitCode == 0) {
                    append("\n（没有 stderr 输出；请确认工具链里装了 debugpy：python3 -m pip install debugpy）")
                }
            }
            Result.failure(IllegalStateException(detail))
        }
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
                // 适配器已经退出就没必要再等了（典型场景：没装 debugpy）。
                if (!process.isAlive()) {
                    throw IllegalStateException("debugpy 进程已退出（端口 $port 未监听）", e)
                }
                Thread.sleep(200)
            }
        }
        throw lastError ?: IllegalStateException("连接调试端口 $port 超时")
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 20_000L
    }
}
