package com.cpanoe.androidide.services.lsp

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.ProjectLanguage
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 语言服务器启动参数的纯 JVM 测试。
 *
 * 重点验证两件事：
 * 1. 找不到可执行文件时给出「缺少 X」的失败，而不是假装启动成功；
 * 2. 找到 clangd 时会替项目生成 `compile_commands.json`（clangd 靠它才能正确解析）。
 */
class LspServerSpecTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun toolchain(): ToolchainPaths =
        ToolchainPaths(File(tempFolder.root, "files/usr").also { it.mkdirs() })

    /** 造一个假的「可执行文件」；Windows 上只要文件存在就视为可执行。 */
    private fun fakeBinary(paths: ToolchainPaths, name: String): File {
        paths.binDir.mkdirs()
        return File(paths.binDir, name).apply { writeText("#!/bin/sh\nexit 0\n") }
    }

    @Test
    fun `缺少 clangd 时返回失败并给出路径`() {
        val paths = toolchain()
        val result = LspServers.forLanguage(ProjectLanguage.C, paths, tempFolder.newFolder("p1"))

        assertTrue(result.isFailure)
        val message = result.exceptionOrNull()!!.message.orEmpty()
        assertTrue(message.contains("缺少 clangd"))
        assertTrue(message.contains(paths.binDir.absolutePath))
    }

    @Test
    fun `缺少 pylsp 时返回失败`() {
        val result = LspServers.forLanguage(ProjectLanguage.PYTHON, toolchain(), tempFolder.newFolder("p2"))

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("缺少 pylsp"))
    }

    @Test
    fun `有 pylsp 时启动命令与语言 id 正确`() {
        val paths = toolchain()
        val pylsp = fakeBinary(paths, "pylsp")

        val spec = LspServers.forLanguage(ProjectLanguage.PYTHON, paths, tempFolder.newFolder("p3"))
            .getOrThrow()

        assertEquals("pylsp", spec.id)
        assertEquals("python", spec.languageId)
        assertEquals(listOf(pylsp.absolutePath), spec.command)
    }

    @Test
    fun `有 clangd 时会生成 compile_commands_json`() {
        val paths = toolchain()
        fakeBinary(paths, "clangd")
        val project = tempFolder.newFolder("c-project")
        File(project, "main.c").writeText("int main(void){return 0;}\n")

        val spec = LspServers.forLanguage(ProjectLanguage.C, paths, project).getOrThrow()

        assertEquals("c", spec.languageId)
        assertTrue(spec.command.any { it.startsWith("--compile-commands-dir=") })

        val commands = File(project, "compile_commands.json")
        assertTrue("应生成 compile_commands.json", commands.isFile)
        val array = JSONArray(commands.readText())
        assertEquals(1, array.length())
        val entry = array.getJSONObject(0)
        assertEquals(project.absolutePath, entry.getString("directory"))
        assertTrue(entry.getString("file").endsWith("main.c"))
        val arguments = entry.getJSONArray("arguments")
        val flattened = (0 until arguments.length()).map { arguments.getString(it) }
        assertEquals("clang", flattened.first())
        assertTrue(flattened.contains("-std=c17"))
        assertTrue(flattened.any { it.startsWith("-I") })
    }

    @Test
    fun `cpp 项目会用 clang++ 与 c++17`() {
        val paths = toolchain()
        fakeBinary(paths, "clangd")
        val project = tempFolder.newFolder("cpp-project")
        File(project, "app.cpp").writeText("int main(){return 0;}\n")

        LspServers.forLanguage(ProjectLanguage.CPP, paths, project).getOrThrow()

        val entry = JSONArray(File(project, "compile_commands.json").readText()).getJSONObject(0)
        val arguments = entry.getJSONArray("arguments")
        val flattened = (0 until arguments.length()).map { arguments.getString(it) }
        assertEquals("clang++", flattened.first())
        assertTrue(flattened.contains("-std=c++17"))
    }

    @Test
    fun `已存在的 compile_commands_json 不会被覆盖`() {
        val paths = toolchain()
        fakeBinary(paths, "clangd")
        val project = tempFolder.newFolder("keep-project")
        File(project, "main.c").writeText("int main(void){return 0;}\n")
        val existing = File(project, "compile_commands.json").apply { writeText("[{\"directory\":\"/manual\"}]") }

        LspServers.forLanguage(ProjectLanguage.C, paths, project).getOrThrow()

        assertTrue(existing.readText().contains("/manual"))
    }

    @Test
    fun `build 目录里的源文件不会进 compile_commands_json`() {
        val paths = toolchain()
        fakeBinary(paths, "clangd")
        val project = tempFolder.newFolder("build-skip")
        File(project, "main.c").writeText("int main(void){return 0;}\n")
        File(project, "build").mkdirs()
        File(project, "build/generated.c").writeText("int generated(void){return 0;}\n")

        LspServers.forLanguage(ProjectLanguage.C, paths, project).getOrThrow()

        val array = JSONArray(File(project, "compile_commands.json").readText())
        val files = (0 until array.length()).map { array.getJSONObject(it).getString("file") }
        assertEquals(1, files.size)
        assertTrue(files.first().endsWith("main.c"))
    }
}
