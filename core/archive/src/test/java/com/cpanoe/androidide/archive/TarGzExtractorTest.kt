package com.cpanoe.androidide.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

/**
 * tar 解析器测试：用内存里现造的 tar（以及 gzip 包装）验证解包逻辑。
 *
 * 这台机器上 `android.system.Os` 是空实现（单元测试环境），
 * 所以 chmod / symlink 会失败并被内部 `runCatching` 吞掉 —— 这里只验证**文件内容与目录结构**，
 * 权限位那部分只能在设备上验证（V0 自检 + python 导入都验过了）。
 */
class TarGzExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `裸 tar 能解出文件内容`() {
        val tar = buildTar(listOf("hello/world.txt" to "hello tar\n"))
        val target = tempFolder.newFolder("raw")

        TarGzExtractor.extractArchive(ByteArrayInputStream(tar), target)

        assertEquals("hello tar\n", File(target, "hello/world.txt").readText())
    }

    @Test
    fun `gzip 包装的 tar 也能解`() {
        val tar = buildTar(listOf("a.txt" to "a", "b/c.txt" to "c"))
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(tar) }
        }.toByteArray()
        val target = tempFolder.newFolder("gzip")

        TarGzExtractor.extractArchive(ByteArrayInputStream(gz), target)

        assertEquals("a", File(target, "a.txt").readText())
        assertEquals("c", File(target, "b/c.txt").readText())
    }

    @Test
    fun `越界路径会被跳过`() {
        val tar = buildTar(listOf("../evil.txt" to "boom", "safe.txt" to "ok"))
        val target = tempFolder.newFolder("safe-root")

        TarGzExtractor.extractArchive(ByteArrayInputStream(tar), target)

        assertFalse(File(target.parentFile, "evil.txt").exists())
        assertEquals("ok", File(target, "safe.txt").readText())
    }

    @Test
    fun `目录条目会建出目录`() {
        val tar = buildTar(listOf("dir/" to ""), isDirectory = setOf("dir/"))
        val target = tempFolder.newFolder("dirs")

        TarGzExtractor.extractArchive(ByteArrayInputStream(tar), target)

        assertTrue(File(target, "dir").isDirectory)
    }

    /** 造一个最小 tar：每块 512 字节，头 + 数据 + 全零块结尾。 */
    private fun buildTar(entries: List<Pair<String, String>>, isDirectory: Set<String> = emptySet()): ByteArray {
        val out = ByteArrayOutputStream()
        entries.forEach { (name, content) ->
            val data = content.toByteArray(Charsets.UTF_8)
            val header = ByteArray(512)
            writeString(header, 0, 100, name)
            writeOctal(header, 100, 8, if (name in isDirectory) 0x1EDL else 0x1A4L) // 0755 / 0644
            writeOctal(header, 108, 8, 0)
            writeOctal(header, 116, 8, 0)
            writeOctal(header, 124, 12, data.size.toLong())
            writeOctal(header, 136, 12, 0)
            header[156] = (if (name in isDirectory) '5' else '0').code.toByte()
            writeString(header, 257, 6, "ustar")
            header[263] = '0'.code.toByte()
            header[264] = '0'.code.toByte()
            var checksum = 0L
            header.forEachIndexed { index, byte ->
                checksum += if (index in 148..155) ' '.code.toLong() else (byte.toInt() and 0xFF).toLong()
            }
            writeOctal(header, 148, 8, checksum)
            out.write(header)
            if (name !in isDirectory) {
                out.write(data)
                val padding = (512 - data.size % 512) % 512
                if (padding > 0) out.write(ByteArray(padding))
            }
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun writeString(buffer: ByteArray, offset: Int, length: Int, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        bytes.copyInto(buffer, offset, 0, minOf(bytes.size, length - 1))
    }

    private fun writeOctal(buffer: ByteArray, offset: Int, length: Int, value: Long) {
        // tar 用 "0006447\0" 这种格式：长度含结尾的 NUL
        val text = java.lang.Long.toOctalString(value).padStart(length - 1, '0')
        writeString(buffer, offset, length, text)
    }
}
