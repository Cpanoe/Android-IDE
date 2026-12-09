package com.cpanoe.androidide.process

import java.io.InputStream
import java.io.OutputStream

/**
 * 按字节流访问子进程（[ProcessSession] 是「按行读文本」，不适合 JSON-RPC 的
 * `Content-Length` 分帧协议，所以这里单独提供一个字节级的包装）。
 *
 * 用途：LSP / DAP 客户端。生命周期由调用方负责，务必在结束时调用 [destroy]，
 * 否则残留的 clangd / jdtls 会一直占内存。
 */
class ProcessStreams(private val spec: ProcessRunner.Spec) {

    @Volatile
    private var process: Process? = null

    val stdin: OutputStream?
        get() = process?.outputStream

    val stdout: InputStream?
        get() = process?.inputStream

    val stderr: InputStream?
        get() = process?.errorStream

    /** 启动子进程；失败时抛异常，由调用方转成用户可见的错误。 */
    fun start() {
        check(process == null) { "ProcessStreams 已经启动过" }
        val builder = ProcessBuilder(spec.command)
        if (spec.env != null) {
            builder.environment().clear()
            builder.environment().putAll(spec.env)
        }
        spec.workDir?.let {
            builder.directory(it)
            builder.environment()["PWD"] = it.absolutePath
        }
        process = builder.start()
    }

    /** 进程是否还活着。 */
    fun isAlive(): Boolean = process?.isAlive == true

    /** 等待进程结束并返回退出码；[timeoutMs] 内没结束返回 null（不会杀进程）。 */
    fun awaitExit(timeoutMs: Long): Int? {
        val p = process ?: return null
        val finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        return if (finished) p.exitValue() else null
    }

    /** 杀掉进程树并关闭三个流。 */
    fun destroy() {
        val p = process ?: return
        runCatching { p.outputStream.close() }
        ProcessKiller.killTree(p)
        runCatching { p.inputStream.close() }
        runCatching { p.errorStream.close() }
    }
}
