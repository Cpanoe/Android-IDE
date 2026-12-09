package com.cpanoe.androidide.services.protocol

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [JsonRpcConnection] 的协议层测试：`Content-Length` 分帧、请求/响应、通知、服务端请求，
 * 以及 LSP（`params/result`）与 DAP（`arguments/body`）两套字段名。
 *
 * 用跑在线程里的假服务器 + 两对 PipedStream 完成，全程在 JVM 上，不需要设备。
 */
class JsonRpcConnectionTest {

    private class Wire(input: InputStream, private val output: OutputStream) {
        private val buffered = BufferedInputStream(input)

        fun readFrame(): String? {
            var contentLength = -1
            val header = StringBuilder()
            while (true) {
                val b = buffered.read()
                if (b == -1) return null
                if (b == '\n'.code) {
                    if (header.isNotEmpty() && header.last() == '\r') header.deleteCharAt(header.length - 1)
                    val line = header.toString()
                    header.setLength(0)
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: -1
                    }
                } else {
                    header.append(b.toChar())
                }
            }
            if (contentLength < 0) return null
            val data = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = buffered.read(data, offset, contentLength - offset)
                if (read <= 0) return null
                offset += read
            }
            return String(data, Charsets.UTF_8)
        }

        fun writeFrame(body: String) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            output.write("Content-Length: ${bytes.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }
    }

    private class FakeServer(private val wire: Wire, private val handler: (JSONObject) -> List<JSONObject>) {
        val requests = CopyOnWriteArrayList<JSONObject>()
        private val thread = Thread {
            try {
                while (true) {
                    val body = wire.readFrame() ?: break
                    val request = JSONObject(body)
                    requests += request
                    handler(request).forEach { wire.writeFrame(it.toString()) }
                }
            } catch (_: Exception) {
                // 管道关闭属于正常结束
            }
        }.apply { isDaemon = true; start() }

        fun join() = thread.join(2_000)
    }

    private class Fixture(
        paramsKey: String = "params",
        resultKey: String = "result",
        eventKey: String = paramsKey,
        responseIdKey: String = "id",
        requestIdKey: String = "id",
        handler: (JSONObject) -> List<JSONObject>,
    ) {
        // 客户端 -> 服务端
        private val serverSideIn = PipedInputStream(1 shl 20)
        private val clientOut = PipedOutputStream(serverSideIn)
        // 服务端 -> 客户端
        private val clientIn = PipedInputStream(1 shl 20)
        private val serverSideOut = PipedOutputStream(clientIn)

        val serverWire = Wire(serverSideIn, serverSideOut)
        val server = FakeServer(serverWire, handler)
        val connection = JsonRpcConnection(clientIn, clientOut, "test", paramsKey, resultKey, eventKey, responseIdKey, requestIdKey)
        val logs = CopyOnWriteArrayList<String>()

        init {
            connection.onLog = { logs += it }
            connection.start()
        }

        fun close() {
            connection.close()
            runCatching { clientIn.close() }
            runCatching { serverSideIn.close() }
        }
    }

    @Test
    fun `request 把 params 和 id 写进帧并解析 result`() {
        val fixture = Fixture { request ->
            listOf(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", request.optInt("id"))
                    .put("result", JSONObject().put("ok", true)),
            )
        }
        try {
            val result = runBlocking { fixture.connection.request("initialize", JSONObject().put("a", 1)) }
            assertTrue("result 应该是 JSONObject，实际 $result", result is JSONObject)
            assertTrue((result as JSONObject).optBoolean("ok"))

            fixture.server.join()
            val sent = fixture.server.requests.single()
            assertEquals("initialize", sent.optString("method"))
            assertEquals(1, sent.getJSONObject("params").optInt("a"))
            assertTrue(sent.has("id"))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `request 能拿到数组结果（references 那种）`() {
        val fixture = Fixture { request ->
            listOf(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", request.optInt("id"))
                    .put("result", JSONArray().put(JSONObject().put("uri", "file:///a.kt"))),
            )
        }
        try {
            val result = runBlocking { fixture.connection.request("textDocument/references", null) }
            assertTrue("result 应该是 JSONArray，实际 $result", result is JSONArray)
            assertEquals(1, (result as JSONArray).length())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `服务端通知会走 onNotification，且用 eventKey 取参数`() {
        val received = CopyOnWriteArrayList<Pair<String, JSONObject?>>()
        val fixture = Fixture { _ -> emptyList() }
        fixture.connection.onNotification = { method, params -> received += method to params }
        try {
            fixture.serverWire.writeFrame(
                """{"jsonrpc":"2.0","method":"window/logMessage","params":{"message":"hi"}}"""
            )
            waitUntil { received.isNotEmpty() }
            assertEquals("window/logMessage", received.first().first)
            assertEquals("hi", received.first().second?.optString("message"))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `服务端请求默认回空数组（workspace-configuration）`() {
        val serverIn = PipedInputStream(1 shl 20)
        val clientOut = PipedOutputStream(serverIn)
        val clientIn = PipedInputStream(1 shl 20)
        val serverOut = PipedOutputStream(clientIn)
        val connection = JsonRpcConnection(clientIn, clientOut, "test")
        val serverWire = Wire(serverIn, serverOut)
        val latch = CountDownLatch(1)
        var reply: JSONObject? = null

        connection.start()
        val reader = Thread {
            runCatching { serverWire.readFrame() }.getOrNull()?.let {
                reply = JSONObject(it)
                latch.countDown()
            }
        }.apply { isDaemon = true; start() }

        try {
            serverWire.writeFrame("""{"jsonrpc":"2.0","id":7,"method":"workspace/configuration","params":{"items":[]}}""")
            assertTrue("没有收到回复", latch.await(2, TimeUnit.SECONDS))
            val body = reply!!
            assertEquals(7, body.optInt("id"))
            assertTrue("reply.result 应该是空数组，实际 ${body.opt("result")}", body.get("result") is JSONArray)
        } finally {
            connection.close()
            runCatching { clientIn.close() }
            runCatching { serverIn.close() }
            reader.join(1_000)
        }
    }

    @Test
    fun `DAP 风格字段名 arguments 与 body`() {
        val fixture = Fixture(paramsKey = "arguments", resultKey = "body", eventKey = "body") { request ->
            listOf(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", request.optInt("id"))
                    .put("body", JSONObject().put("allThreadsContinued", true)),
            )
        }
        try {
            val result = runBlocking {
                fixture.connection.request("continue", JSONObject().put("threadId", 1))
            }
            assertTrue("result 应该是 JSONObject，实际 $result", result is JSONObject)
            assertTrue((result as JSONObject).optBoolean("allThreadsContinued"))

            fixture.server.join()
            val sent = fixture.server.requests.single()
            assertEquals("continue", sent.optString("method"))
            assertTrue("DAP 请求体字段应该是 arguments", sent.has("arguments"))
            assertEquals(1, sent.getJSONObject("arguments").optInt("threadId"))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `DAP 响应用 request_seq 回指请求（没有 id 字段）`() {
        val fixture = Fixture(
            paramsKey = "arguments",
            resultKey = "body",
            eventKey = "body",
            responseIdKey = "request_seq",
            requestIdKey = "seq",
        ) { request ->
            listOf(
                // 先来一条事件（DAP 真正启动时 Adapter 会先发 telemetry 事件）
                JSONObject()
                    .put("seq", 1)
                    .put("type", "event")
                    .put("event", "output")
                    .put("body", JSONObject().put("output", "telemetry")),
                // 再来响应：注意没有 id，只有 request_seq
                JSONObject()
                    .put("seq", 2)
                    .put("type", "response")
                    .put("request_seq", request.optInt("seq"))
                    .put("success", true)
                    .put("command", "initialize")
                    .put("body", JSONObject().put("supportsConfigurationDoneRequest", true)),
            )
        }
        try {
            val result = runBlocking {
                fixture.connection.request("initialize", JSONObject().put("clientID", "test"))
            }
            assertTrue("DAP 响应应当被 request_seq 匹配到，实际 $result", result is JSONObject)
            assertTrue((result as JSONObject).optBoolean("supportsConfigurationDoneRequest"))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `DAP 事件用 event 字段分发到 onNotification`() {
        val events = CopyOnWriteArrayList<Pair<String, JSONObject?>>()
        val fixture = Fixture(
            paramsKey = "arguments",
            resultKey = "body",
            eventKey = "body",
            responseIdKey = "request_seq",
            requestIdKey = "seq",
        ) { request ->
            listOf(
                JSONObject()
                    .put("seq", 1)
                    .put("type", "event")
                    .put("event", "initialized")
                    .put("body", JSONObject().put("ok", 1)),
                JSONObject()
                    .put("seq", 2)
                    .put("type", "response")
                    .put("request_seq", request.optInt("seq"))
                    .put("success", true)
                    .put("command", "initialize")
                    .put("body", JSONObject()),
            )
        }
        fixture.connection.onNotification = { name, params -> events += name to params }
        try {
            // 先发一个请求，FakeServer 收到后才会把事件推回来
            runBlocking { fixture.connection.request("initialize", JSONObject()) }
            waitUntil { events.isNotEmpty() }
            assertEquals("initialized", events.first().first)
            assertEquals(1, events.first().second?.optInt("ok"))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `DAP 失败响应返回 null 并记日志`() {
        val fixture = Fixture(
            paramsKey = "arguments",
            resultKey = "body",
            eventKey = "body",
            responseIdKey = "request_seq",
            requestIdKey = "seq",
        ) { request ->
            listOf(
                JSONObject()
                    .put("seq", 1)
                    .put("type", "response")
                    .put("request_seq", request.optInt("seq"))
                    .put("success", false)
                    .put("command", "setBreakpoints")
                    .put("message", "unable to set breakpoint"),
            )
        }
        try {
            val result = runBlocking {
                fixture.connection.request("setBreakpoints", JSONObject().put("lines", JSONArray()))
            }
            assertNull(result)
            waitUntil { fixture.logs.any { it.contains("unable to set breakpoint") } }
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `错误响应不会抛异常，只记日志并返回 null`() {
        val fixture = Fixture { request ->
            listOf(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", request.optInt("id"))
                    .put("error", JSONObject().put("code", -32601).put("message", "method not found")),
            )
        }
        try {
            val result = runBlocking { fixture.connection.request("unknown", null) }
            assertNull(result)
            waitUntil { fixture.logs.any { it.contains("method not found") } }
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `超时返回 null 而不是卡住`() {
        val fixture = Fixture { _ -> emptyList() }
        try {
            val start = System.currentTimeMillis()
            val result = runBlocking { fixture.connection.request("never/answers", null, timeoutMs = 300) }
            val elapsed = System.currentTimeMillis() - start
            assertNull(result)
            assertTrue("应该在 300ms 左右超时，实际 $elapsed ms", elapsed < 2_000)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `notify 不带 id`() {
        val fixture = Fixture { _ -> emptyList() }
        try {
            fixture.connection.notify("initialized", JSONObject())
            fixture.server.join()
            val sent = fixture.server.requests.single()
            assertEquals("initialized", sent.optString("method"))
            assertTrue("通知不应该有 id", !sent.has("id"))
        } finally {
            fixture.close()
        }
    }

    private fun waitUntil(timeoutMs: Long = 2_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("等待条件超时", condition())
    }
}
