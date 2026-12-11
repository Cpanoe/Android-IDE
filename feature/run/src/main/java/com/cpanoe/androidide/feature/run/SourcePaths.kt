package com.cpanoe.androidide.feature.run

import java.io.File

/**
 * 把编译器报错里的路径换算成「项目内的相对路径」。
 *
 * 三种编译器给的路径形态不一样：
 * - clang / gcc：我们传的是绝对路径，输出也是绝对路径；
 * - javac：`-sourcepath` 相对时输出可能是 `Main.java:5` 这种纯文件名；
 * - CPython traceback：绝对路径。
 *
 * 处理规则：绝对路径且位于项目目录下 → 去掉前缀；相对路径 → 原样返回；
 * 绝对路径在项目外（比如 JDK 的源码）→ null，调用方据此忽略点击。
 *
 * 注意：单测跑在 Windows 上，`File("/data/x")` 会被补上盘符（`D:\data\x`），
 * 所以两边都走同一套 `absoluteFile.normalize()` 再比较，并忽略盘符大小写差异。
 */
object SourcePaths {

    fun toProjectRelative(projectDir: File, reportedPath: String): String? {
        val reported = reportedPath.trim()
        if (reported.isEmpty()) return null

        if (!isAbsolute(reported)) {
            // javac 的相对路径：项目内直接用
            return reported.replace('\\', '/').trimStart('/').takeIf { it.isNotEmpty() }
        }

        val root = normalize(projectDir.path)
        val full = normalize(reported)
        if (full == root) return null
        if (!full.startsWith("$root/")) return null
        return full.removePrefix("$root/")
    }

    private fun isAbsolute(path: String): Boolean =
        path.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path)

    private fun normalize(path: String): String {
        val absolute = File(path).absoluteFile.normalize().path.replace('\\', '/')
        // Windows 下盘符大小写可能不一致（D: / d:），统一成大写再比较。
        val drive = Regex("^([A-Za-z]):/")
        val withUpperDrive = drive.replace(absolute) { m -> m.groupValues[1].uppercase() + ":/" }
        return withUpperDrive.trimEnd('/')
    }
}
