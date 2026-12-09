package com.cpanoe.androidide.feature.toolchain

import com.cpanoe.androidide.data.ToolchainPaths
import java.io.File

/**
 * 可以单独安装的工具链组件。
 *
 * 每个组件对应 GitHub Release `toolchain` 里的一个 tar.gz（里面是 usr/... 完整前缀树），
 * 解压后直接落到 filesDir/usr，多个组件可以叠加安装到同一个前缀里。
 */
enum class ToolchainComponent(
    val id: String,
    val displayName: String,
    val assetName: String,
    val manifestName: String,
) {
    PYTHON("python", "Python 3", "prefix-python.tar.gz", "manifest-python.json"),
    JAVA("java", "OpenJDK 21", "prefix-java.tar.gz", "manifest-java.json"),
    LLVM("llvm", "Clang / LLDB (C/C++)", "prefix-llvm.tar.gz", "manifest-llvm.json"),
    ;

    fun isInstalled(paths: ToolchainPaths): Boolean = when (this) {
        PYTHON -> File(paths.binDir, "python3").let { it.exists() && it.canExecute() }
        JAVA -> File(File(paths.javaHomeDir, "bin"), "javac").let { it.exists() && it.canExecute() }
        LLVM -> File(paths.binDir, "clang").let { it.exists() && it.canExecute() }
    }

    /** 安装后在 app 里用来验证的入口。 */
    fun entryPoint(paths: ToolchainPaths): String = when (this) {
        PYTHON -> File(paths.binDir, "python3").absolutePath
        JAVA -> File(File(paths.javaHomeDir, "bin"), "javac").absolutePath
        LLVM -> File(paths.binDir, "clang").absolutePath
    }
}
