package com.cpanoe.androidide.archive

import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * 极简 tar.gz 解包器（只做我们真正需要的事）。
 *
 * 为什么不用 Apache Commons Compress：只想为「解压工具链」引一个几百 KB 的依赖不值得，
 * 而 tar 格式本身足够简单（512 字节头 + 数据块 + 全零块结束）。
 *
 * 支持：普通文件、目录、符号链接、硬链接、GNU 长文件名（type 'L'）、pax 扩展头（type 'x'，取 path=）。
 * 不支持：稀疏文件、设备节点（工具链里没有）。
 *
 * 解包后会按 tar 头里的 mode 设置权限 —— 这一点很关键：SDK 里的二进制必须带可执行位。
 */
object TarGzExtractor {

    private const val TAG = "TarGzExtractor"
    private const val BLOCK = 512

    fun extract(gzipStream: InputStream, destination: File, onEntry: (String) -> Unit = {}) {
        destination.mkdirs()
        GZIPInputStream(gzipStream, 64 * 1024).use { input -> extractTar(input, destination, onEntry) }
    }

    /**
     * 自动识别 gzip 与裸 tar。
     *
     * 这不是"顺手加的"：`assets/` 里的 `xxx.tar.gz` 会被 AAPT2 **自动解压成裸 tar**
     * 并改名为 `xxx.tar`（见 docs/07 的踩坑记录），所以内置工具链的归档
     * 进 APK 后不再有 gzip 头。这里靠魔数 1F 8B 判断，两种都能吃。
     */
    fun extractArchive(input: InputStream, destination: File, onEntry: (String) -> Unit = {}) {
        val buffered = input.buffered(64 * 1024)
        buffered.mark(2)
        val first = buffered.read()
        val second = buffered.read()
        buffered.reset()
        val isGzip = first == 0x1f && second == 0x8b
        Log.i(TAG, "解包归档：${if (isGzip) "gzip" else "tar"}")
        if (isGzip) extract(buffered, destination, onEntry)
        else {
            destination.mkdirs()
            extractTar(buffered, destination, onEntry)
        }
    }

    private fun extractTar(input: InputStream, destination: File, onEntry: (String) -> Unit) {
        val header = ByteArray(BLOCK)
        var pendingPath: String? = null

        while (true) {
            if (!readFully(input, header)) break
            if (isZeroHeader(header)) break

            val typeFlag = (header[156].toInt() and 0xFF).toChar()
            val size = readOctal(header, 124, 12)

            when (typeFlag) {
                'x', 'g' -> {
                    val body = readBody(input, size)
                    val path = parsePaxPath(body)
                    if (path != null) pendingPath = path
                }

                'L' -> pendingPath = readBody(input, size)
                    .toString(Charsets.UTF_8)
                    .trimEnd('\u0000')

                'K' -> readBody(input, size)

                else -> {
                    val rawName = readString(header, 0, 100)
                    val prefix = readString(header, 345, 155)
                    val linkName = readString(header, 157, 100)
                    val mode = readOctal(header, 100, 8)

                    val name = pendingPath
                        ?: if (prefix.isEmpty()) rawName else "$prefix/$rawName"
                    pendingPath = null

                    val target = resolveSafely(destination, name)
                    if (target == null) {
                        Log.w(TAG, "跳过不安全路径：$name")
                        skipBody(input, size)
                        continue
                    }

                    when (typeFlag) {
                        '5' -> target.mkdirs()
                        '2' -> createSymlink(target, linkName)
                        '1' -> createHardLink(destination, linkName, target)
                        else -> writeFile(input, target, size, mode)
                    }
                    onEntry(name)
                }
            }
        }
    }

    private fun writeFile(input: InputStream, target: File, size: Long, mode: Long) {
        target.parentFile?.mkdirs()
        if (target.exists() && target.isDirectory) target.deleteRecursively()

        FileOutputStream(target).use { output ->
            copyExactly(input, output, size)
        }
        skipPadding(input, size)
        applyMode(target, mode)
    }

    private fun createSymlink(target: File, linkName: String) {
        if (linkName.isEmpty()) return
        runCatching {
            target.delete()
            target.parentFile?.mkdirs()
            Os.symlink(linkName, target.absolutePath)
        }.onFailure { Log.w(TAG, "创建软链失败 ${target.path} -> $linkName：${it.message}") }
    }

    private fun createHardLink(root: File, linkName: String, target: File) {
        val source = resolveSafely(root, linkName) ?: return
        runCatching {
            target.delete()
            Os.link(source.absolutePath, target.absolutePath)
        }.onFailure {
            // 硬链接失败（跨分区等）就退化成复制
            runCatching { source.copyTo(target, overwrite = true) }
        }
    }

    private fun applyMode(file: File, mode: Long) {
        if (mode == 0L) return
        runCatching { Os.chmod(file.absolutePath, (mode and 0x1FF).toInt()) }
            .onFailure { Log.w(TAG, "chmod 失败 ${file.path}：${it.message}") }
    }

    private fun resolveSafely(root: File, rawName: String): File? {
        val cleaned = rawName.trimStart('.', '/')
        if (cleaned.isEmpty()) return root
        if (cleaned.contains("..")) return null
        val rootPath = root.canonicalPath
        val candidate = File(root, cleaned)
        val canonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return null
        return if (canonical == rootPath || canonical.startsWith(rootPath + File.separator)) candidate else null
    }

    private fun parsePaxPath(body: ByteArray): String? {
        var index = 0
        while (index < body.size) {
            val space = indexOf(body, ' '.code.toByte(), index)
            if (space <= index) break
            val length = body.copyOfRange(index, space).toString(Charsets.US_ASCII).trim().toIntOrNull() ?: break
            if (length <= 0 || index + length > body.size) break
            val record = body.copyOfRange(space + 1, index + length - 1).toString(Charsets.UTF_8)
            val equals = record.indexOf('=')
            if (equals > 0) {
                val key = record.substring(0, equals)
                val value = record.substring(equals + 1)
                if (key == "path") return value
            }
            index += length
        }
        return null
    }

    private fun indexOf(data: ByteArray, value: Byte, from: Int): Int {
        var i = from
        while (i < data.size) {
            if (data[i] == value) return i
            i++
        }
        return -1
    }

    private fun readBody(input: InputStream, size: Long): ByteArray {
        val body = ByteArray(size.toInt())
        readFully(input, body)
        skipPadding(input, size)
        return body
    }

    private fun skipBody(input: InputStream, size: Long) {
        skipExactly(input, size)
        skipPadding(input, size)
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val remainder = (size % BLOCK).toInt()
        if (remainder != 0) skipExactly(input, (BLOCK - remainder).toLong())
    }

    private fun copyExactly(input: InputStream, output: FileOutputStream, size: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun skipExactly(input: InputStream, count: Long) {
        var remaining = count
        val buffer = ByteArray(4096)
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) return
            remaining -= read
        }
    }

    private fun readFully(input: InputStream, buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) return offset != 0
            offset += read
        }
        return true
    }

    private fun readString(header: ByteArray, offset: Int, length: Int): String {
        val end = (offset until offset + length)
            .firstOrNull { header[it] == 0.toByte() }
            ?: (offset + length)
        return String(header, offset, end - offset, Charsets.UTF_8)
    }

    private fun readOctal(header: ByteArray, offset: Int, length: Int): Long {
        val text = String(header, offset, length, Charsets.US_ASCII)
            .trim { it == ' ' || it == '\u0000' }
        return text.toLongOrNull(8) ?: 0L
    }

    private fun isZeroHeader(header: ByteArray): Boolean = header.all { it == 0.toByte() }
}
