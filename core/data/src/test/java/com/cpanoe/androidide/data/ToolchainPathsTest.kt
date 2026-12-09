package com.cpanoe.androidide.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 工具链目录约定与子进程环境变量。
 *
 * 这几条看着琐碎，但真机上 CPython 第一次跑不起来就是因为 `LD_LIBRARY_PATH`
 * 里混进了 `/system/lib64`（模拟器是 x86_64，加载 aarch64 的 libc 直接报
 * `is for EM_X86_64 instead of EM_AARCH64`）。所以环境变量必须固定、可测。
 */
class ToolchainPathsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun paths() = ToolchainPaths(File(temp.root, "usr"))

    @Test
    fun `目录都挂在 prefix 下`() {
        val p = paths()
        assertEquals(File(p.prefix, "bin"), p.binDir)
        assertEquals(File(p.prefix, "lib"), p.libDir)
        assertEquals(File(p.prefix, "include"), p.includeDir)
        assertEquals(File(p.prefix, "opt/openjdk"), p.javaHomeDir)
    }

    @Test
    fun `ensureDirectories 建出全部目录`() {
        val p = paths()
        assertFalse(p.binDir.exists())
        p.ensureDirectories()
        listOf(p.prefix, p.binDir, p.libDir, p.includeDir, p.shareDir, p.tmpDir, p.homeDir)
            .forEach { assertTrue("目录缺失：$it", it.isDirectory) }
    }

    @Test
    fun `PATH 顺序是 bin 优先、java 其次、system 最后`() {
        val p = paths()
        val path = p.buildEnvironment(emptyMap())["PATH"]!!
        // 注意：Android 上分隔符固定是 ":"，但本机（Windows）路径里自带 "C:"，
        // 所以这里比较整串而不是 split 后逐项比。
        val expected = listOf(
            p.binDir.absolutePath,
            File(p.javaHomeDir, "bin").absolutePath,
            "/system/bin",
            "/system/xbin",
        ).joinToString(":")
        assertEquals(expected, path)
    }

    @Test
    fun `LD_LIBRARY_PATH 只有 prefix 下的 lib 和 lib64`() {
        val p = paths()
        val libPath = p.buildEnvironment(emptyMap())["LD_LIBRARY_PATH"]!!
        // 关键：绝不能出现 /system/lib64，否则会加载到平台自己的 bionic
        assertFalse(libPath.contains("/system/lib"))
        val expected = listOf(p.libDir.absolutePath, File(p.prefix, "lib64").absolutePath).joinToString(":")
        assertEquals(expected, libPath)
    }

    @Test
    fun `PREFIX HOME TMPDIR JAVA_HOME 都指向 prefix`() {
        val p = paths()
        val env = p.buildEnvironment(mapOf("KEEP" to "1"))
        assertEquals(p.prefix.absolutePath, env["PREFIX"])
        assertEquals(p.homeDir.absolutePath, env["HOME"])
        assertEquals(p.tmpDir.absolutePath, env["TMPDIR"])
        assertEquals(p.javaHomeDir.absolutePath, env["JAVA_HOME"])
        // 传进来的基础环境要保留
        assertEquals("1", env["KEEP"])
    }

    @Test
    fun `没有 JDK 时回退到约定位置`() {
        val p = paths()
        assertEquals(File(p.prefix, "opt/openjdk"), p.javaHomeDir)
    }

    @Test
    fun `JDK 在 lib jvm 下时自动探测`() {
        val prefix = File(temp.root, "usr")
        val jdk = File(prefix, "lib/jvm/java-21-openjdk")
        File(jdk, "bin").mkdirs()
        File(jdk, "bin/javac").writeText("")

        assertEquals(jdk, ToolchainPaths(prefix).javaHomeDir)
    }

    @Test
    fun `JDK 目录带版本后缀时也能探测到`() {
        val prefix = File(temp.root, "usr")
        val jdk = File(prefix, "lib/jvm/java-21-openjdk-21.0.13.1")
        File(jdk, "bin").mkdirs()
        File(jdk, "bin/javac").writeText("")

        assertEquals(jdk, ToolchainPaths(prefix).javaHomeDir)
    }

    @Test
    fun `opt openjdk 优先于 lib jvm`() {
        val prefix = File(temp.root, "usr")
        val ours = File(prefix, "opt/openjdk")
        File(ours, "bin").mkdirs()
        File(ours, "bin/javac").writeText("")
        val termux = File(prefix, "lib/jvm/java-21-openjdk")
        File(termux, "bin").mkdirs()
        File(termux, "bin/javac").writeText("")

        assertEquals(ours, ToolchainPaths(prefix).javaHomeDir)
    }

    @Test
    fun `java home 目录后装也能识别（不能被构造时缓存）`() {
        val prefix = temp.newFolder("prefix-late-jdk")
        val paths = ToolchainPaths(prefix)
        val fallback = paths.javaHomeDir

        val late = java.io.File(prefix, "lib/jvm/java-21-openjdk")
        java.io.File(late, "bin").mkdirs()
        java.io.File(late, "bin/javac").writeText("#!/bin/sh\n")

        val detected = ToolchainPaths(prefix).javaHomeDir
        assertEquals("应该探测到后装的 JDK", late.canonicalPath, detected.canonicalPath)
        assertNotEquals("在 JDK 不存在时应该回退到约定位置", fallback.canonicalPath, detected.canonicalPath)
    }
}
