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

    /**
     * JDK 安装位置。
     *
     * 我们自己打包时放在 `opt/openjdk`，但 Termux 的 openjdk-21 recipe 默认装在
     * `lib/jvm/java-21-openjdk`；直接照搬官方归档时路径会不一样。
     * 所以这里按几种常见位置探测（谁先有 `bin/javac` 就用谁），都不存在才回退到约定位置，
     * 让「工具链未就绪」的提示里显示一个合理的路径。
     */
    val javaHomeDir: File
        get() = resolveJavaHome(prefix)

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

    private companion object {
        /** 约定位置（我们自己打包时用这个）。 */
        private const val DEFAULT_JAVA_SUBDIR = "opt/openjdk"

        fun resolveJavaHome(prefix: File): File {
            val candidates = listOf(
                File(prefix, DEFAULT_JAVA_SUBDIR),
                File(prefix, "lib/jvm/java-21-openjdk"),
                File(prefix, "lib/jvm/java-17-openjdk"),
                File(prefix, "lib/jvm"),
            )
            candidates.firstOrNull { File(it, "bin/javac").isFile }?.let { return it }
            // Termux 可能带版本后缀（java-21-openjdk-21.0.13.1），扫一层
            File(prefix, "lib/jvm").listFiles()
                ?.filter { it.isDirectory }
                ?.sortedBy { it.name }
                ?.firstOrNull { File(it, "bin/javac").isFile }
                ?.let { return it }
            return File(prefix, DEFAULT_JAVA_SUBDIR)
        }
    }
}
