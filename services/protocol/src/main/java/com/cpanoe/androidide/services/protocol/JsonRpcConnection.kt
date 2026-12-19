package com.cpanoe.androidide.services.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 极简 JSON-RPC 2.0 客户端，实现 LSP / DAP 共用的 `Content-Length` 分帧。
 *
 * 之所以自己写而不是引第三方库：这里只需要「发请求-收响应-收通知」三件事，
 * 引一个大库反而增加离线打包体积和 API 风险（见 docs/02-架构设计.md 决策 D5）。
 */
class JsonRpcConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val name: String = "jsonrpc",
    /** 参数/事件体字段名：JSON-RPC（LSP）用 params，DAP 用 arguments / body。 */
    private val paramsKey: String = "params",
    /** 响应体字段名：JSON-RPC（LSP）用 result，DAP 用 body。 */
    private val resultKey: String = "result",
    /** 通知/事件体字段名：LSP 用 params，DAP 的事件用 body。 */
    private val eventKey: String = paramsKey,
    /**
     * 响应里回指请求的字段名：JSON-RPC（LSP）用 `id`，DAP 用 `request_seq`。
     * 这一点在真机上踩过：DAP 的响应没有 `id` 字段，用 `id` 去找永远匹配不上，
     * 表现为每个请求都超时（日志里是「initialize 没有响应」）。
     */
    private val responseIdKey: String = "id",
    /**
     * 请求里标识自己的字段名：JSON-RPC（LSP）用 `id`，DAP 用 `seq`。
     * DAP 的 Adapter 会把它原样回填到响应的 `request_seq` 里。
     */
    private val requestIdKey: String = "id",
    /**
     * 外层消息类型字段：JSON-RPC（LSP）没有这个字段（传 null），
     * DAP 必须带 `"type": "request"`，否则 Adapter 不认。
     */
    private val requestType: String? = null,
    /**
     * 请求里「要执行什么」的字段名：JSON-RPC（LSP）用 `method`，DAP 用 `command`。
     * 这一点也是真机上试出来的：字段名写错时 debugpy 不报错、也不回响应，
     * 表现为「initialize 没有响应」。
     */
    private val commandKey: String = "method",
) {

    private val writeLock = Any()
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Any?>>()

    @Volatile
    private var closed = false

    /** 服务端发来的通知（没有 id 的消息）。 */
    @Volatile
    var onNotification: ((method: String, params: JSONObject?) -> Unit)? = null

    /** 服务端发起的请求；返回 true 表示自定义处理了，否则统一回 null。 */
    @Volatile
    var onServerRequest: ((method: String, params: JSONObject?, reply: (JSONObject?) -> Unit) -> Boolean)? = null

    /** 连接断开（进程退出、流被关）时回调。 */
    @Volatile
    var onClosed: ((message: String) -> Unit)? = null

    @Volatile
    var onLog: ((String) -> Unit)? = null

    fun start() {
        if (closed) return
        Thread(::readLoop, "$name-reader").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * 发请求并等响应；[timeoutMs] 内没有响应返回 null（不会抛异常打断调用方）。
     *
     * 返回值是响应里的 `result`（LSP）/`body`（DAP）原样对象：可能是 JSONObject，也可能是 JSONArray，
     * 所以用 Any? 而不是 JSONObject? —— 否则 `textDocument/references` 这种数组结果会被吞掉。
     */
    suspend fun request(method: String, params: JSONObject?, timeoutMs: Long = 15_000L): Any? {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<Any?>()
        pending[id] = deferred
        val message = JSONObject()
        if (requestIdKey == "id") {
            message.put("jsonrpc", "2.0")
        }
        if (requestType != null) {
            message.put("type", requestType)
        }
        message.put(requestIdKey, id)
        message.put(commandKey, method)
        if (params != null) message.put(paramsKey, params)
        return try {
            if (!send(message.toString())) {
                pending.remove(id)
                return null
            }
            withTimeoutOrNull(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    fun notify(method: String, params: JSONObject?) {
        // 目前只用于 LSP 的通知（DAP 客户端不发通知：它只发 request）
        val message = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
        if (params != null) message.put(paramsKey, params)
        send(message.toString())
    }

    fun close() {
        closed = true
        pending.values.forEach { it.cancel() }
        pending.clear()
        runCatching { output.close() }
    }

    private fun send(body: String): Boolean {
        if (closed) return false
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "Content-Length: ${bytes.size}\r\n\r\n".toByteArray(Charsets.US_ASCII)
        return try {
            synchronized(writeLock) {
                output.write(header)
                output.write(bytes)
                output.flush()
            }
            true
        } catch (e: Exception) {
            onLog?.invoke("写失败：${e.message}")
            false
        }
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val length = readHeaderLength() ?: break
                if (length <= 0 || length > MAX_MESSAGE_BYTES) {
                    onLog?.invoke("消息长度异常：$length")
                    break
                }
                val body = readFully(length) ?: break
                // 单个消息的处理异常不应该干掉整条读线程（真机上 debugpy 的
                // debugpySockets 事件曾把读线程带走，表现为后续请求全部超时）。
                runCatching { dispatch(String(body, Charsets.UTF_8)) }
                    .onFailure { onLog?.invoke("消息处理异常：${it.message}") }
            }
        } catch (e: Exception) {
            if (!closed) onLog?.invoke("读取异常：${e.message}")
        }
        if (!closed) {
            closed = true
            pending.values.forEach { it.complete(null) }
            pending.clear()
            onClosed?.invoke("连接已断开")
        }
    }

    private fun readHeaderLength(): Int? {
        var contentLength = -1
        while (true) {
            val line = readLine() ?: return null
            if (line.isEmpty()) break
            val lower = line.lowercase()
            if (lower.startsWith("content-length:")) {
                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: -1
            }
        }
        return if (contentLength >= 0) contentLength else null
    }

    private fun readLine(): String? {
        val buffer = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buffer.isEmpty()) null else buffer.toString()
            if (b == '\n'.code) {
                // 兼容 \r\n
                if (buffer.isNotEmpty() && buffer.last() == '\r') buffer.deleteCharAt(buffer.length - 1)
                return buffer.toString()
            }
            buffer.append(b.toChar())
            if (buffer.length > MAX_HEADER_LINE) return null
        }
    }

    private fun readFully(length: Int): ByteArray? {
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(data, offset, length - offset)
            if (read <= 0) return null
            offset += read
        }
        return data
    }

    private fun dispatch(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: run {
            onLog?.invoke("无法解析的消息：${text.take(200)}")
            return
        }
        val type = message.optString("type", "")
        val id = if (message.has("id") && !message.isNull("id")) message.optInt("id", -1) else -1
        val responseId = if (message.has(responseIdKey) && !message.isNull(responseIdKey)) {
            message.optInt(responseIdKey, -1)
        } else {
            -1
        }
        val method = message.optString("method", "")

        when {
            // DAP：事件（没有 method 字段，事件名在 event 里，参数在 body 里）
            type == "event" -> {
                val eventName = message.optString("event", method)
                onNotification?.invoke(eventName, message.optJSONObject(eventKey))
            }
            // DAP：响应（用 request_seq 回指请求，失败时 success=false + message）
            type == "response" -> {
                val deferred = pending.remove(responseId)
                if (!message.optBoolean("success", true)) {
                    // 多数适配器的错误说明在 body.error.format / variables 里，message 往往是空的。
                    val error = message.optJSONObject("body")?.optJSONObject("error")
                    val detail = buildString {
                        append(message.optString("message"))
                        val format = error?.optString("format").orEmpty()
                        if (format.isNotBlank()) {
                            if (isNotEmpty()) append(" | ")
                            append(format)
                        }
                        error?.optJSONArray("variables")?.let { vars ->
                            if (vars.length() > 0) append(" ").append(vars)
                        }
                    }.ifBlank { message.optJSONObject("body")?.toString().orEmpty() }
                    onLog?.invoke("请求失败（${message.optString(commandKey, method)}）：$detail")
                    deferred?.complete(null)
                } else {
                    deferred?.complete(message.opt(resultKey))
                }
            }
            method.isNotEmpty() && id >= 0 -> {
                // 服务端发起的请求
                val params = message.optJSONObject(paramsKey)
                val handled = onServerRequest?.invoke(method, params) { result ->
                    reply(id, result, null)
                } ?: false
                if (!handled) reply(id, defaultServerRequestResult(method), null)
            }
            method.isNotEmpty() -> onNotification?.invoke(method, message.optJSONObject(eventKey))
            id >= 0 -> {
                val deferred = pending.remove(id)
                if (message.has("error")) {
                    val error = message.optJSONObject("error")
                    onLog?.invoke("请求失败（${message.optString(commandKey, method)}）：${error?.optString("message")}")
                    deferred?.complete(null)
                } else {
                    deferred?.complete(message.opt(resultKey))
                }
            }
            else -> onLog?.invoke("忽略消息：${text.take(120)}")
        }
    }

    private fun defaultServerRequestResult(method: String): Any? = when (method) {
        "workspace/configuration" -> JSONArray()
        "workspace/workspaceFolders" -> JSONArray()
        else -> null
    }

    private fun reply(id: Int, result: Any?, error: JSONObject?) {
        val message = JSONObject().put("jsonrpc", "2.0").put("id", id)
        if (error != null) message.put("error", error) else message.put(resultKey, result ?: JSONObject.NULL)
        send(message.toString())
    }

    private companion object {
        const val MAX_MESSAGE_BYTES = 64 * 1024 * 1024
        const val MAX_HEADER_LINE = 8 * 1024
    }
}
