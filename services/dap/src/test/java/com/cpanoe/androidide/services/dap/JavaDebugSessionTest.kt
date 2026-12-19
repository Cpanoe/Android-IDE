package com.cpanoe.androidide.services.dap

import com.cpanoe.androidide.process.ProcessRunner
import com.cpanoe.androidide.process.ProcessStreams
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

/**
 * 用本机 JDK 起一个真实 JVM，端到端跑一遍 JavaDebugSession：
 * 断点命中 → 线程/调用栈 → 局部变量 → 表达式求值 → 单步跳过。
 * 找不到 JDK 可执行文件时跳过。
 */
class JavaDebugSessionTest {

    @Test
    fun `真实 JVM 上断点、调用栈、变量、单步与求值`() {
        val windows = System.getProperty("os.name").startsWith("Windows")
        val javaExe = File(System.getProperty("java.home"), "bin/" + if (windows) "java.exe" else "java")
        val javacExe = File(System.getProperty("java.home"), "bin/" + if (windows) "javac.exe" else "javac")
        assumeTrue("缺少 JDK 可执行文件", javaExe.canExecute() && javacExe.canExecute())

        val tmp = File(System.getProperty("java.io.tmpdir"), "ide-jdwp-test-${System.nanoTime()}").apply { mkdirs() }
        val source = File(tmp, "Main.java")
        source.writeText(
            """
            public class Main {
                public static void main(String[] args) {
                    int a = 2;
                    int b = 5;
                    int sum = add(a, b);
                    System.out.println("sum=" + sum);
                }

                static int add(int x, int y) {
                    int r = x + y;
                    return r;
                }
            }
            """.trimIndent()
        )
        val classesDir = File(tmp, "classes").apply { mkdirs() }
        val compile = ProcessBuilder(
            javacExe.absolutePath, "-g", "-d", classesDir.absolutePath, source.absolutePath,
        ).redirectErrorStream(true).start()
        val compileOut = compile.inputStream.bufferedReader().readText()
        assertTrue("编译失败：$compileOut", compile.waitFor(30, TimeUnit.SECONDS) && compile.exitValue() == 0)

        val port = ServerSocket(0).use { it.localPort }
        val command = listOf(
            javaExe.absolutePath,
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$port",
            "-cp",
            classesDir.absolutePath,
            "Main",
        )
        val process = ProcessStreams(ProcessRunner.Spec(command = command, workDir = tmp))
        process.start()
        val socket = connectWithRetry(port)
        val session = JavaDebugSession(JavaDebugLauncher.Session(process, socket, port, "Main"), tmp)
        val states = CopyOnWriteArrayList<DapState>()
        val logs = CopyOnWriteArrayList<String>()
        session.onState = { states += it }
        session.onLog = { logs += it }
        try {
            runBlocking {
                session.start()
                session.applyBreakpoints(mapOf(source.absolutePath to setOf(5)), emptyMap())
                session.resume()

                waitFor("断点没有命中；日志=$logs") { states.lastOrNull() is DapState.Paused }
                val paused = states.last() as DapState.Paused
                assertEquals("breakpoint", paused.reason)

                val threads = session.threads()
                assertTrue("线程列表为空", threads.isNotEmpty())

                val threadId = paused.threadId
                assertTrue("暂停状态没有线程号", threadId != null)
                val frames = session.stackTrace(threadId!!)
                assertTrue("调用栈为空", frames.isNotEmpty())
                val top = frames.first()
                assertEquals("main", top.name)
                assertEquals(5, top.line)
                assertTrue("源文件路径不对：${top.sourcePath}", top.sourcePath?.endsWith("Main.java") == true)

                val locals = session.locals(top.id)
                assertEquals("locals=$locals logs=$logs", "2", locals.firstOrNull { it.name == "a" }?.value)
                assertEquals("5", locals.firstOrNull { it.name == "b" }?.value)
                assertEquals("2", session.evaluate("a", top.id))

                session.stepOver(threadId)
                waitFor("单步后没有停住；日志=$logs") {
                    states.lastOrNull() is DapState.Paused && (states.last() as DapState.Paused).reason != "breakpoint"
                }
                val stepped = states.last() as DapState.Paused
                assertEquals("step", stepped.reason)
                val stepFrames = session.stackTrace(stepped.threadId!!)
                assertEquals(6, stepFrames.first().line)
            }
        } finally {
            runBlocking { runCatching { session.disconnect() } }
            runCatching { socket.close() }
            runCatching { process.destroy() }
            tmp.deleteRecursively()
        }
    }

    private fun waitFor(message: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
        assertTrue(message, condition())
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
