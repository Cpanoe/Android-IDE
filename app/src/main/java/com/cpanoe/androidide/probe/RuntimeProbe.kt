package com.cpanoe.androidide.probe

import android.content.Context
import android.os.Build
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.process.ProcessRunner
import java.io.File

/**
 * V0 探针：验证「应用能不能执行自己私有目录里的 ELF 文件」。
 *
 * 这是整个产品的前置闸门（docs/03-可行性验证计划.md）：如果这里失败，
 * clang / javac / python3 / lldb / LSP 全部都无从谈起，必须先换执行方案。
 */
class RuntimeProbe(
    private val context: Context,
    private val toolchainPaths: ToolchainPaths,
    private val runner: ProcessRunner = ProcessRunner(),
) {

    enum class Status { PASS, FAIL, INFO }

    data class Step(val title: String, val status: Status, val detail: String)

    suspend fun run(): List<Step> {
        val steps = mutableListOf<Step>()

        val dataDir = context.applicationInfo.dataDir
        steps += Step(
            title = "运行环境",
            status = Status.INFO,
            detail = "ABI=${Build.SUPPORTED_ABIS.joinToString()} / " +
                "SDK=${Build.VERSION.SDK_INT} / " +
                "targetSdk=${context.applicationInfo.targetSdkVersion}\n" +
                "dataDir=$dataDir",
        )

        toolchainPaths.ensureDirectories()
        val binary = File(toolchainPaths.binDir, "hello")

        // 1. 从 APK assets 释放可执行文件
        val releaseStep = try {
            context.assets.open("probe/hello").use { input ->
                binary.outputStream().use { output -> input.copyTo(output) }
            }
            Step(
                title = "释放 assets/probe/hello",
                status = Status.PASS,
                detail = "写入 ${binary.absolutePath}（${binary.length()} 字节）",
            )
        } catch (e: Exception) {
            Step(
                title = "释放 assets/probe/hello",
                status = Status.FAIL,
                detail = "APK 里没有 probe/hello：${e.message}\n（需要在电脑上执行 tools/build-probe.ps1 后重新打包）",
            )
        }
        steps += releaseStep
        if (releaseStep.status == Status.FAIL) return steps

        // 2. 加可执行位（Android 上等价于 chmod 700）
        val chmodOk = binary.setExecutable(true, false)
        steps += Step(
            title = "chmod 700",
            status = if (chmodOk && binary.canExecute()) Status.PASS else Status.FAIL,
            detail = "setExecutable=$chmodOk canExecute=${binary.canExecute()} " +
                "canRead=${binary.canRead()} size=${binary.length()}",
        )

        val env = toolchainPaths.buildEnvironment()

        // 3. 直接 exec —— V0 的核心
        val direct = runner.run(
            ProcessRunner.Spec(
                command = listOf(binary.absolutePath),
                env = env,
                workDir = toolchainPaths.tmpDir,
                timeoutMs = 15_000,
            ),
        )
        val directOk = direct.isSuccess && direct.stdout.contains("probe-ok")
        steps += Step(
            title = "直接执行 ELF（核心）",
            status = if (directOk) Status.PASS else Status.FAIL,
            detail = buildString {
                appendLine("exitCode=${direct.exitCode} 耗时=${direct.durationMs}ms timedOut=${direct.timedOut}")
                if (direct.stdout.isNotBlank()) appendLine("--- stdout ---\n" + direct.stdout.trim())
                if (direct.stderr.isNotBlank()) appendLine("--- stderr ---\n" + direct.stderr.trim())
            }.trim(),
        )

        // 4. 对照：通过 /system/bin/sh 执行同一个文件
        val shell = runner.run(
            ProcessRunner.Spec(
                command = listOf("/system/bin/sh", "-c", binary.absolutePath),
                env = env,
                workDir = toolchainPaths.tmpDir,
                timeoutMs = 15_000,
            ),
        )
        steps += Step(
            title = "对照：sh -c 执行",
            status = Status.INFO,
            detail = "exitCode=${shell.exitCode} 耗时=${shell.durationMs}ms\n" +
                "stdout=${shell.stdout.trim().take(300)}\n" +
                "stderr=${shell.stderr.trim().take(300)}",
        )

        // 5. 结论
        steps += Step(
            title = "V0 结论",
            status = if (directOk) Status.PASS else Status.FAIL,
            detail = if (directOk) {
                "通过：可以从 filesDir 直接执行 arm64 ELF，后续工具链方案继续按 targetSdk 28 + filesDir/usr 走。"
            } else {
                "失败：不能直接执行。需要改方案（nativeLibraryDir 的 lib*.so 方式，或重新评估）。"
            },
        )

        return steps
    }
}
