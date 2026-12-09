package com.cpanoe.androidide.data

import java.io.File

/**
 * 本地工具链的目录约定（对应 docs/02-架构设计.md 的决策 D1/D2）。
 *
 * 所有工具链解压到 filesDir/usr 下，二进制里硬编码的 prefix 必须是
 * /data/data/com.cpanoe.androidide/files/usr，所以这里用绝对路径，
 * 而不是 sysroot 之外的位置。
 */
class ToolchainPaths(val prefix: File) {

    val binDir: File = File(prefix, "bin")
    val libDir: File = File(prefix, "lib")
    val includeDir: File = File(prefix, "include")
    val shareDir: File = File(prefix, "share")
    val tmpDir: File = File(prefix, "tmp")
    val homeDir: File = File(prefix, "home")
    val javaHomeDir: File = File(prefix, "opt/openjdk")

    fun ensureDirectories() {
        listOf(prefix, binDir, libDir, includeDir, shareDir, tmpDir, homeDir).forEach {
            if (!it.exists()) it.mkdirs()
        }
    }

    /**
     * 启动子进程（clang / javac / python3 / clangd ...）时注入的环境变量。
     * 与 Termux 的约定保持一致，工具链里的脚本和 rpath 才能找到依赖。
     */
    fun buildEnvironment(base: Map<String, String> = System.getenv()): Map<String, String> {
        val path = listOf(
            binDir.absolutePath,
            javaHomeDir.resolve("bin").absolutePath,
            "/system/bin",
            "/system/xbin",
        ).joinToString(":")
        val libPath = listOf(
            libDir.absolutePath,
            File(prefix, "lib64").absolutePath,
        ).joinToString(":")
        return base + mapOf(
            "PREFIX" to prefix.absolutePath,
            "HOME" to homeDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "PATH" to path,
            "LD_LIBRARY_PATH" to libPath,
            "JAVA_HOME" to javaHomeDir.absolutePath,
        )
    }
}
