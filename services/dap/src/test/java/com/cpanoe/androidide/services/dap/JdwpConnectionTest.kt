package com.cpanoe.androidide.services.dap

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JDWP 传输层分帧测试。
 *
 * 这个测试专门防住曾经的真 bug：包在 flags 之后还有 2 个字节（命令包是
 * commandSet+command，响应包是 errorCode），如果只按 length-11 读数据，
 * 流会整体错位 2 字节，表现为请求超时 + 解出 90 这种不存在的「事件类型」。
 */
class JdwpConnectionTest {

    private class Wire(input: InputStream, output: OutputStream) {
        private val din = DataInputStream(input)
        private val dout = DataOutputStream(output)

        fun readHandshake() {
            val bytes = ByteArray(Jdwp.HANDSHAKE.length)
            din.readFully(bytes)
            assertEquals(Jdwp.HANDSHAKE, String(bytes, Charsets.US_ASCII))
        }

        fun writeHandshake() {
            dout.write(Jdwp.HANDSHAKE.toByteArray(Charsets.US_ASCII))
            dout.flush()
        }

        data class Packet(val id: Int, val flags: Int, val header0: Int, val header1: Int, val data: ByteArray)

        fun readPacket(): Packet {
            val length = din.readInt()
            val id = din.readInt()
            val flags = din.readUnsignedByte()
            val h0 = din.readUnsignedByte()
            val h1 = din.readUnsignedByte()
            val data = ByteArray(length - 11)
            din.readFully(data)
            return Packet(id, flags, h0, h1, data)
        }

        fun writePacket(id: Int, flags: Int, header0: Int, header1: Int, data: ByteArray) {
            dout.writeInt(11 + data.size)
            dout.writeInt(id)
            dout.writeByte(flags)
            dout.writeByte(header0)
            dout.writeByte(header1)
            dout.write(data)
            dout.flush()
        }
    }

    private class Fixture(serverScript: (Wire, Wire) -> Unit) {
        private val clientToServerIn = PipedInputStream(1 shl 16)
        private val clientToServerOut = PipedOutputStream(clientToServerIn)
        private val serverToClientIn = PipedInputStream(1 shl 16)
        private val serverToClientOut = PipedOutputStream(serverToClientIn)
        val serverWire = Wire(clientToServerIn, serverToClientOut)
        val clientWire = Wire(serverToClientIn, clientToServerOut)
        val connection = JdwpConnection(serverToClientIn, clientToServerOut, "test")
        private val thread = Thread {
            runCatching { serverScript(serverWire, clientWire) }
        }.apply { isDaemon = true; start() }

        fun close() {
            connection.close()
            runCatching { clientToServerIn.close() }
            runCatching { serverToClientIn.close() }
            runCatching { clientToServerOut.close() }
            runCatching { serverToClientOut.close() }
            thread.join(1_000)
        }
    }

    @Test
    fun `响应错的只有 errorCode 也能正确匹配，事件 payload 原样交给回调`() {
        val events = CopyOnWriteArrayList<ByteArray>()
        val eventPayload = byteArrayOf(2, 0, 0, 0, 1, 2, 0, 0, 0, 5, 0, 0, 0, 1)
        val fixture = Fixture { server, _ ->
            server.readHandshake()
            server.writeHandshake()
            // 先推一个事件（flags=0, commandSet=64, command=100），不能把后面的响应带偏
            server.writePacket(0, 0, Jdwp.CS_EVENT, 100, eventPayload)
            val request = server.readPacket()
            assertEquals(Jdwp.CS_VM, request.header0)
            assertEquals(Jdwp.VM_ID_SIZES, request.header1)
            val body = ByteBuffer.allocate(20)
                .putInt(4).putInt(4).putInt(4).putInt(4).putInt(4).array()
            server.writePacket(request.id, 0x80, 0, 0, body)
        }
        fixture.connection.onEvent = { events += it }
        try {
            runBlocking {
                fixture.connection.handshake()
                fixture.connection.start()
                val sizes = JdwpClient(fixture.connection).readIdSizes()
                assertEquals(4, sizes.fieldId)
                assertEquals(4, sizes.methodId)
                assertEquals(4, sizes.objectId)
                assertEquals(4, sizes.refTypeId)
                assertEquals(4, sizes.frameId)
            }
            waitUntil { events.isNotEmpty() }
            assertArrayEquals(eventPayload, events.first())
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `非零 errorCode 作为 JdwpException 抛给调用方`() {
        val fixture = Fixture { server, _ ->
            server.readHandshake()
            server.writeHandshake()
            val request = server.readPacket()
            server.writePacket(request.id, 0x80, 0, 4, ByteArray(0))
        }
        try {
            runBlocking {
                fixture.connection.handshake()
                fixture.connection.start()
                val error = runCatching {
                    fixture.connection.request(Jdwp.CS_VM, Jdwp.VM_VERSION)
                }.exceptionOrNull()
                assertTrue("应当抛 JdwpException，实际 $error", error is JdwpException)
                assertEquals(4, (error as JdwpException).errorCode)
            }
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
