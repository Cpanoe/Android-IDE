package com.cpanoe.androidide.services.dap

import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 真实 JVM 的 JDWP 联调目标：用 suspend=y 启动，等待调试器连上后再跑。 */
object JdwpTargetMain {
    @JvmStatic
    fun main(args: Array<String>) {
        JdwpTargetHelper.hello()
    }
}

/** 在 main 之后才加载，用来验证 ClassPrepare 事件。 */
object JdwpTargetHelper {
    @JvmStatic
    fun hello() {
        println("hello")
    }
}

/**
 * 用本机 JDK 起一个真实的、开着 JDWP 的 JVM，验证握手、请求/响应、事件回调都能正确对齐。
 * 找不到 java 时跳过（CI 的 JDK 环境里通常会跑）。
 */
class JdwpRealJvmTest {

    @Test
    fun `真实 JVM 的握手、读取 ID 宽度与类加载事件`() {
        val exeName = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
        val javaExe = File(System.getProperty("java.home"), "bin/$exeName")
        assumeTrue("没有 java 可执行文件", javaExe.canExecute())
        val classpath = System.getProperty("java.class.path").orEmpty()
        val mainName = JdwpTargetMain::class.java.name
        val helperName = JdwpTargetHelper::class.java.name

        val port = ServerSocket(0).use { it.localPort }
        val process = ProcessBuilder(
            javaExe.absolutePath,
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port",
            "-cp",
            classpath,
            mainName,
        ).redirectErrorStream(true).start()
        try {
            val socket = connectWithRetry(port)
            val connection = JdwpConnection(socket.getInputStream(), socket.getOutputStream(), "real")
            val events = CopyOnWriteArrayList<ByteArray>()
            connection.onEvent = { events += it }
            try {
                runBlocking {
                    connection.handshake()
                    connection.start()
                    val client = JdwpClient(connection)
                    val sizes = client.readIdSizes()
                    assertTrue("objectId 宽度应为 4 或 8，实际 ${sizes.objectId}", sizes.objectId == 4 || sizes.objectId == 8)
                    val version = client.version()
                    assertTrue("版本字符串应包含 OpenJDK 或 Java，实际 $version", version.contains("OpenJDK") || version.contains("Java"))

                    client.setEventRequest(
                        Jdwp.EK_CLASS_PREPARE,
                        Jdwp.SUSPEND_ALL,
                        listOf(EventModifier.ClassMatch(helperName)),
                    )
                    client.resumeVm()

                    val deadline = System.currentTimeMillis() + 10_000
                    var all = emptyList<JdwpEvent>()
                    var event: JdwpEvent? = null
                    var sawVmStart = false
                    while (System.currentTimeMillis() < deadline) {
                        all = events.flatMap { client.decodeEvent(it) }
                        sawVmStart = all.any { it.kind == Jdwp.EK_VM_START }
                        event = all.firstOrNull { it.kind == Jdwp.EK_CLASS_PREPARE }
                        if (event != null) break
                        Thread.sleep(50)
                    }
                    // JVM 启动时默认会推一个 VMStart(kind=90) 事件；曾经因为没处理它，
                    // 界面直接报「未支持的 JDWP 事件类型：90」。
                    assertTrue("应当解出 VMStart(kind=90)，实际 $all", sawVmStart)
                    assertTrue("事件里应该有 ClassPrepare，实际 $all", event != null)
                    assertEquals(helperName, event!!.signature?.removePrefix("L")?.removeSuffix(";")?.replace('/', '.'))
                    // 让我们挂起的 VM 继续跑完
                    client.resumeVm()
                }
            } finally {
                runCatching { connection.close() }
                runCatching { socket.close() }
            }
        } finally {
            runCatching { process.destroy() }
            runCatching { process.waitFor(3, TimeUnit.SECONDS) }
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun connectWithRetry(port: Int): Socket {
        val deadline = System.currentTimeMillis() + 20_000
        var last: Exception? = null
        while (System.currentTimeMillis() < deadline) {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                return socket
            } catch (e: Exception) {
                last = e
                Thread.sleep(100)
            }
        }
        throw IllegalStateException("连不上 JDWP 端口 $port", last)
    }
}
