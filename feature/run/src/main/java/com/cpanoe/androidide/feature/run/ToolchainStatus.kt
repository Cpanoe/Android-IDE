package com.cpanoe.androidide.feature.run

import com.cpanoe.androidide.data.ToolchainPaths
import java.io.File

/**
 * 工具链就绪状态。
 *
 * 工具链最终由 CI 用 termux-packages 按我们的前缀编译后打进 APK（或首次启动解压）到
 * filesDir/usr，所以这里只做「文件在不在、能不能执行」的检测，不猜版本。
 */
data class ToolchainStatus(
    val clang: Boolean = false,
    val clangPlusPlus: Boolean = false,
    val clangd: Boolean = false,
    val lldb: Boolean = false,
    val python: Boolean = false,
    val javac: Boolean = false,
    val java: Boolean = false,
) {

    val javaReady: Boolean get() = javac && java

    val cReady: Boolean get() = clang
    val cppReady: Boolean get() = clangPlusPlus
    val pythonReady: Boolean get() = python

    /** 给界面用的一行摘要，例如 "Java ✓ · Python ✗"。 */
    fun summary(): String = buildList {
        add("Java " + if (javaReady) "✓" else "✗")
        add("C " + if (cReady) "✓" else "✗")
        add("C++ " + if (cppReady) "✓" else "✗")
        add("Python " + if (pythonReady) "✓" else "✗")
    }.joinToString(" · ")

    companion object {
        fun detect(paths: ToolchainPaths): ToolchainStatus {
            fun executable(vararg candidates: String): Boolean = candidates.any { relative ->
                val file = File(paths.prefix, relative)
                file.exists() && file.canExecute()
            }

            return ToolchainStatus(
                clang = executable("bin/clang", "bin/clang-19", "bin/clang-18", "bin/clang-17"),
                clangPlusPlus = executable("bin/clang++", "bin/clang++-19", "bin/clang++-18", "bin/clang++-17"),
                clangd = executable("bin/clangd"),
                lldb = executable("bin/lldb", "bin/lldb-dap"),
                python = executable("bin/python3", "bin/python"),
                javac = File(paths.javaHomeDir, "bin/javac").canExecute(),
                java = File(paths.javaHomeDir, "bin/java").canExecute(),
            )
        }
    }
}
