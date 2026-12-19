package com.cpanoe.androidide.services.dap

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * JDWP 的传输层：
 * - 握手（`JDWP-Handshake`）
 * - 发送命令包、按 id 等待响应包
 * - 单独的读线程接收事件包（commandSet=64），回调给上层
 *
 * 包格式：length(4) + id(4) + flags(1) + [commandSet(1) + command(1)] 或 [errorCode(2)] + data。
 */
internal class JdwpConnection(
    input: InputStream,
    output: OutputStream,
    private val name: String = "jdwp",
) {
    private val dataIn = DataInputStream(input)
    private val dataOut = DataOutputStream(output)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<ByteArray>>()
    private val nextId = AtomicInteger(1)

    @Volatile
    private var closed = false

    var onEvent: ((ByteArray) -> Unit)? = null
    var onClosed: ((String?) -> Unit)? = null
    var onLog: ((String) -> Unit)? = null

    /** 发起握手；服务端会回送同样的 14 个字节。 */
    fun handshake() {
        val bytes = Jdwp.HANDSHAKE.toByteArray(Charsets.US_ASCII)
        dataOut.write(bytes)
        dataOut.flush()
        val reply = ByteArray(bytes.size)
        dataIn.readFully(reply)
        if (!reply.contentEquals(bytes)) {
            throw IllegalStateException("JDWP 握手失败：收到 ${String(reply, Charsets.US_ASCII)}")
        }
    }

    fun start() {
        val thread = Thread({ readLoop() }, "jdwp-reader-$name")
        thread.isDaemon = true
        thread.start()
    }

    suspend fun request(
        commandSet: Int,
        command: Int,
        payload: ByteArray = ByteArray(0),
        timeoutMs: Long = 20_000L,
    ): ByteArray {
        check(!closed) { "JDWP 连接已关闭" }
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<ByteArray>()
        pending[id] = deferred
        try {
            sendPacket(id, flags = 0, commandSet = commandSet, command = command, payload = payload)
            return withTimeout(timeoutMs) { deferred.await() }
        } catch (error: Exception) {
            pending.remove(id)
            if (error is kotlinx.coroutines.TimeoutCancellationException) {
                throw IllegalStateException(
                    "$name 请求超时（commandSet=$commandSet, command=$command）",
                )
            }
            throw error
        }
    }

    private fun sendPacket(id: Int, flags: Int, commandSet: Int, command: Int, payload: ByteArray) {
        synchronized(dataOut) {
            dataOut.writeInt(11 + payload.size)
            dataOut.writeInt(id)
            dataOut.writeByte(flags)
            dataOut.writeByte(commandSet)
            dataOut.writeByte(command)
            dataOut.write(payload)
            dataOut.flush()
        }
    }

    private fun readLoop() {
        var reason: String? = null
        try {
            while (!closed) {
                val length = dataIn.readInt()
                if (length < 11) throw IllegalStateException("JDWP 包长度非法：$length")
                val id = dataIn.readInt()
                val flags = dataIn.readUnsignedByte()
                val data = ByteArray(length - 11)
                dataIn.readFully(data)
                if (flags and 0x80 != 0) {
                    // 响应包：errorCode(2) + data
                    val errorCode = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    val body = data.copyOfRange(2, data.size)
                    val deferred = pending.remove(id)
                    if (deferred != null) {
                        if (errorCode == 0) deferred.complete(body)
                        else deferred.completeExceptionally(JdwpException(errorCode))
                    }
                } else if (data[0].toInt() == Jdwp.CS_EVENT) {
                    // 事件包：commandSet(1) + command(1) + payload
                    val payload = data.copyOfRange(2, data.size)
                    onEvent?.invoke(payload)
                }
            }
        } catch (error: Exception) {
            reason = error.message ?: error.javaClass.simpleName
        } finally {
            closed = true
            pending.values.forEach { it.completeExceptionally(IllegalStateException("JDWP 连接已关闭：$reason")) }
            pending.clear()
            runCatching { dataIn.close() }
            runCatching { dataOut.close() }
            onClosed?.invoke(reason)
        }
    }

    fun close() {
        closed = true
        runCatching { dataOut.close() }
        runCatching { dataIn.close() }
    }
}
