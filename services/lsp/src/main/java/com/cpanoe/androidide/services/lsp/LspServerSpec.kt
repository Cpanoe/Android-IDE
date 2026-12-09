package com.cpanoe.androidide.services.lsp

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.ProjectLanguage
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
}
