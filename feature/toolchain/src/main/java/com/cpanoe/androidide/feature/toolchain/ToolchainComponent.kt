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

    /**
     * 打进 APK 时用的文件名的候选列表（按优先级）。
     *
     * 为什么不用 `.tar.gz`：AAPT2 会把 `assets/` 里以 `.tar.gz` 结尾的文件**自动解压成裸 tar**
     * 并存成 `xxx.tar`（构建产物里实测到过，python 归档 36.5 MB → 124 MB），
     * 体积会翻三倍；LLVM 那种包更夸张。改成 `.targz` 后 AAPT2 就不动它。
     * 但老版本构建产物可能还是 `.tar`，所以这里按顺序都试一遍。
     */
    val bundledAssetNames: List<String>
        get() = listOf("prefix-$id.targz", "prefix-$id.tar.gz", "prefix-$id.tar")

    /** 安装后在 app 里用来验证的入口。 */
    fun entryPoint(paths: ToolchainPaths): String = when (this) {
        PYTHON -> File(paths.binDir, "python3").absolutePath
        JAVA -> File(File(paths.javaHomeDir, "bin"), "javac").absolutePath
        LLVM -> File(paths.binDir, "clang").absolutePath
    }
}
