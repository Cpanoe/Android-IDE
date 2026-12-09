package com.cpanoe.androidide.services.lsp

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.ProjectLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一种语言对应一个语言服务器的启动方式。
 *
 * 注意：这三个服务器目前**都不在工具链里**（CI 只编了 python/openjdk/libllvm），
 * 所以 [forLanguage] 会在找不到可执行文件时返回失败，并给出人话解释，
 * 而不是假装启动成功（见 docs/05 的「还没做的」）。
 */
data class LspServerSpec(
    val id: String,
    val displayName: String,
    val command: List<String>,
    val languageId: String,
    val initializationOptions: JSONObject? = null,
)

object LspServers {

    fun forLanguage(
        language: ProjectLanguage,
        paths: ToolchainPaths,
        projectDir: File,
    ): Result<LspServerSpec> = when (language) {
        ProjectLanguage.PYTHON -> {
            val pylsp = File(paths.binDir, "pylsp")
            if (pylsp.canExecute()) {
                Result.success(
                    LspServerSpec(
                        id = "pylsp",
                        displayName = "python-lsp-server",
                        command = listOf(pylsp.absolutePath),
                        languageId = "python",
                    )
                )
            } else {
                Result.failure(
                    IllegalStateException(
                        "缺少 pylsp：${pylsp.absolutePath} 不存在。\n" +
                            "python 工具链能跑，但语言服务器还没打包（需要在 CI 里 pip 安装 python-lsp-server）。"
                    )
                )
            }
        }

        ProjectLanguage.C, ProjectLanguage.CPP -> {
            val clangd = File(paths.binDir, "clangd")
            if (clangd.canExecute()) {
                // clangd 靠 compile_commands.json 才知道每个文件用什么参数编译，
                // 没有它就只能瞎猜（补全会退化成纯文本）。启动前先替项目生成一份。
                writeCompileCommandsIfMissing(projectDir, paths, language)
                Result.success(
                    LspServerSpec(
                        id = "clangd",
                        displayName = "clangd",
                        command = listOf(
                            clangd.absolutePath,
                            "--background-index=false",
                            "--pch-storage=memory",
                            "--log=error",
                            "--compile-commands-dir=${projectDir.absolutePath}",
                        ),
                        languageId = if (language == ProjectLanguage.CPP) "cpp" else "c",
                    )
                )
            } else {
                Result.failure(
                    IllegalStateException(
                        "缺少 clangd：${clangd.absolutePath} 不存在。\n" +
                            "clangd 由 CI 的 llvm 组（libllvm 包）产出，还没构建完成。"
                    )
                )
            }
        }

        ProjectLanguage.JAVA -> {
            val jdtls = File(paths.binDir, "jdtls")
            if (jdtls.canExecute()) {
                Result.success(
                    LspServerSpec(
                        id = "jdtls",
                        displayName = "Eclipse JDT Language Server",
                        command = listOf(
                            jdtls.absolutePath,
                            "-data", File(paths.prefix, "tmp/jdtls-workspace").absolutePath,
                        ),
                        languageId = "java",
                    )
                )
            } else {
                Result.failure(
                    IllegalStateException(
                        "缺少 jdtls：${jdtls.absolutePath} 不存在。\n" +
                            "JDT LS 是一个 Java 程序（约 40MB jar 包），需要和 OpenJDK 一起打包，目前还没做。"
                    )
                )
            }
        }
    }

    /**
     * 给 clangd 生成 `compile_commands.json`（只在文件不存在时写，用户手写的优先）。
     *
     * 参数与 [com.cpanoe.androidide.feature.run.RunPlan] 里编译命令保持一致的风格：
     * 固定 `-std`、`-Wall`、`-I<prefix>/include`，足够让 clangd 解析出正确的类型与宏。
     */
    private fun writeCompileCommandsIfMissing(
        projectDir: File,
        paths: ToolchainPaths,
        language: ProjectLanguage,
    ) {
        val target = File(projectDir, "compile_commands.json")
        if (target.exists()) return

        val cExtensions = setOf("c", "h")
        val cppExtensions = setOf("cpp", "cc", "cxx", "c++", "hpp", "hh", "hxx", "h")
        val wanted = if (language == ProjectLanguage.CPP) cppExtensions else cExtensions
        val std = if (language == ProjectLanguage.CPP) "c++17" else "c17"

        val sources = projectDir.walkTopDown()
            .onEnter { it == projectDir || it.name != "build" }
            .filter { it.isFile && it.extension.lowercase() in wanted }
            .map { it.absolutePath }
            .toList()
        if (sources.isEmpty()) return

        val driver = if (language == ProjectLanguage.CPP) "clang++" else "clang"
        // 注意：必须用 JSONObject/JSONArray 序列化，不能手拼字符串 ——
        // Windows 路径里的反斜杠会变成非法转义（\U、\P），
        // clangd 解析失败就会退化成纯文本补全。
        val arguments = JSONArray()
            .put(driver)
            .put("-std=$std")
            .put("-Wall")
            .put("-I${paths.includeDir.absolutePath}")
        val array = JSONArray()
        sources.forEach { file ->
            array.put(
                JSONObject()
                    .put("directory", projectDir.absolutePath)
                    .put("file", file)
                    .put("arguments", arguments)
            )
        }

        runCatching { target.writeText(array.toString(2)) }
    }
}
