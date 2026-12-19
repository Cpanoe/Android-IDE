package com.cpanoe.androidide.feature.run

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import com.cpanoe.androidide.process.ProcessRunner
import java.io.File

/**
 * 把「一个项目」翻译成「按顺序执行的命令」。
 *
 * 用户项目不需要 Gradle / CMake：Java 直接 javac + java，C/C++ 直接 clang/clang++，
 * Python 直接 python3 —— 这也是 docs/02-架构设计.md 决策 D6 的做法。
 * 这里只负责生成命令，不负责执行，方便将来为 LSP 生成 compile_commands.json 时复用。
 */
object RunPlan {

    /** 一条要执行的命令（编译或运行）。 */
    data class Command(
        val label: String,
        val spec: ProcessRunner.Spec,
    )

    data class Plan(
        val commands: List<Command> = emptyList(),
        val error: String? = null,
    )

    fun build(
        project: Project,
        projectDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
    ): Plan {
        val env = paths.buildEnvironment()
        val buildDir = File(projectDir, BUILD_DIR)
        if (!buildDir.exists() && !buildDir.mkdirs()) {
            return Plan(error = "无法创建构建目录：${buildDir.absolutePath}")
        }

        return when (project.language) {
            ProjectLanguage.JAVA -> javaPlan(project, projectDir, buildDir, paths, status, env)
            ProjectLanguage.C -> cPlan(project, projectDir, buildDir, paths, status, env, cpp = false)
            ProjectLanguage.CPP -> cPlan(project, projectDir, buildDir, paths, status, env, cpp = true)
            ProjectLanguage.PYTHON -> pythonPlan(project, projectDir, paths, status, env)
        }
    }

    // ---------------------------------------------------------------------
    // 调试用：生成带调试信息的编译命令 + 启动调试所需的信息
    // ---------------------------------------------------------------------

    /** 一次调试启动所需的东西：编译命令（不含运行）+ 拉起调试器所需参数。 */
    data class DebugPlan(
        val compile: List<Command> = emptyList(),
        val error: String? = null,
        val javaMainClass: String? = null,
        val javaClasspath: String? = null,
        val jvmFlags: List<String> = emptyList(),
        val program: String? = null,
        val entry: String? = null,
        val args: List<String> = emptyList(),
    )

    fun debugPlan(
        project: Project,
        projectDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
    ): DebugPlan {
        val env = paths.buildEnvironment()
        val buildDir = File(projectDir, BUILD_DIR)
        if (!buildDir.exists() && !buildDir.mkdirs()) {
            return DebugPlan(error = "无法创建构建目录：${buildDir.absolutePath}")
        }
        return when (project.language) {
            ProjectLanguage.JAVA -> javaDebugPlan(project, projectDir, buildDir, paths, status, env)
            ProjectLanguage.C -> cDebugPlan(project, projectDir, buildDir, paths, status, env, cpp = false)
            ProjectLanguage.CPP -> cDebugPlan(project, projectDir, buildDir, paths, status, env, cpp = true)
            ProjectLanguage.PYTHON -> pythonDebugPlan(project, projectDir)
        }
    }

    private fun javaDebugPlan(
        project: Project,
        projectDir: File,
        buildDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
        env: Map<String, String>,
    ): DebugPlan {
        if (!status.javaReady) return DebugPlan(error = missing("JDK（javac / java）", paths))
        val sources = collectSources(projectDir, setOf("java"))
        if (sources.isEmpty()) return DebugPlan(error = "项目里没有 .java 文件")
        val javac = File(paths.javaHomeDir, "bin/javac").absolutePath
        val classesDir = File(buildDir, "classes")
        classesDir.mkdirs()
        val compile = ProcessRunner.Spec(
            command = listOf(javac, "-g", "-encoding", "UTF-8", "-d", classesDir.absolutePath) +
                sources.map { it.absolutePath },
            env = env,
            workDir = projectDir,
        )
        return DebugPlan(
            compile = listOf(Command("编译 ${sources.size} 个 Java 文件（带调试信息）", compile)),
            javaMainClass = entryName(project, projectDir),
            javaClasspath = classesDir.absolutePath,
            jvmFlags = androidJvmFlags(paths),
            args = runArgs(project),
        )
    }

    private fun cDebugPlan(
        project: Project,
        projectDir: File,
        buildDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
        env: Map<String, String>,
        cpp: Boolean,
    ): DebugPlan {
        val ready = if (cpp) status.cppReady else status.cReady
        if (!ready) return DebugPlan(error = missing(if (cpp) "clang++" else "clang", paths))
        val extensions = if (cpp) setOf("cpp", "cc", "cxx") else setOf("c")
        val sources = collectSources(projectDir, extensions)
        if (sources.isEmpty()) {
            return DebugPlan(
                error = "项目里没有 " + extensions.joinToString("/") { ".$it" } + " 文件",
            )
        }
        val compiler = File(paths.binDir, if (cpp) "clang++" else "clang").absolutePath
        val binary = File(buildDir, "app").absolutePath
        val flags = mutableListOf(compiler, "-g", "-O0", "-Wall")
        if (cpp) flags += listOf("-std=c++17", "-stdlib=libc++")
        val linkFlags = buildList {
            add("-L" + systemLibDir())
            add("-L" + paths.libDir.absolutePath)
            add("-lm")
        }
        val compile = ProcessRunner.Spec(
            command = flags + sources.map { it.absolutePath } + listOf("-o", binary) + linkFlags,
            env = env,
            workDir = projectDir,
        )
        return DebugPlan(
            compile = listOf(Command("编译 ${sources.size} 个源文件（带调试信息）", compile)),
            program = binary,
            args = runArgs(project),
        )
    }

    private fun pythonDebugPlan(project: Project, projectDir: File): DebugPlan {
        val entry = File(projectDir, project.entryFile ?: project.language.sourceFileName)
        if (entry.exists()) {
            return DebugPlan(entry = entry.absolutePath, args = runArgs(project))
        }
        val candidates = collectSources(projectDir, setOf("py"))
        if (candidates.isEmpty()) return DebugPlan(error = "项目里没有 .py 文件")
        return DebugPlan(entry = candidates.first().absolutePath, args = runArgs(project))
    }

    private fun javaPlan(
        project: Project,
        projectDir: File,
        buildDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
        env: Map<String, String>,
    ): Plan {
        if (!status.javaReady) {
            return Plan(error = missing("JDK（javac / java）", paths))
        }
        val sources = collectSources(projectDir, setOf("java"))
        if (sources.isEmpty()) return Plan(error = "项目里没有 .java 文件")

        val javac = File(paths.javaHomeDir, "bin/javac").absolutePath
        val java = File(paths.javaHomeDir, "bin/java").absolutePath
        val classesDir = File(buildDir, "classes")
        classesDir.mkdirs()

        val compile = ProcessRunner.Spec(
            command = listOf(javac, "-encoding", "UTF-8", "-d", classesDir.absolutePath) +
                sources.map { it.absolutePath },
            env = env,
            workDir = projectDir,
        )
        val mainClass = entryName(project, projectDir)
        val run = ProcessRunner.Spec(
            command = listOf(java) + androidJvmFlags(paths) +
                listOf("-cp", classesDir.absolutePath, mainClass) + runArgs(project),
            env = env,
            workDir = projectDir,
        )
        return Plan(
            commands = listOf(
                Command("编译 ${sources.size} 个 Java 文件", compile),
                Command("运行 $mainClass", run),
            ),
        )
    }

    /**
     * Android 上跑 HotSpot 的一组保守参数。
     *
     * 真机实测 `java` 会以 139（SIGSEGV）退出：压缩指针 / 压缩类指针在部分设备上初始化就崩，
     * 分层编译的 C1/C2 也会和 arm64 的链接方式打架。这里统一降级到最保守配置（更慢但先能跑），
     * 同时把 java.io.tmpdir 指到 prefix/tmp，避免默认写 /tmp 失败。
     */
    private fun androidJvmFlags(paths: ToolchainPaths): List<String> = listOf(
        "-XX:-UseCompressedOops",
        "-XX:-UseCompressedClassPointers",
        "-XX:+UseSerialGC",
        "-XX:TieredStopAtLevel=1",
        "-Xmx256m",
        "-Xss2m",
        "-Djava.io.tmpdir=" + paths.tmpDir.absolutePath,
    )

    private fun cPlan(
        project: Project,
        projectDir: File,
        buildDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
        env: Map<String, String>,
        cpp: Boolean,
    ): Plan {
        val ready = if (cpp) status.cppReady else status.cReady
        if (!ready) return Plan(error = missing(if (cpp) "clang++" else "clang", paths))

        // C 和 C++ 混编时，两种源文件都参与编译（clang++ 也能编 .c，但这里按项目语言选主编译器）。
        val extensions = if (cpp) setOf("cpp", "cc", "cxx", "c") else setOf("c")
        val sources = collectSources(projectDir, extensions)
        if (sources.isEmpty()) {
            return Plan(error = "项目里没有 " + extensions.joinToString("/") { ".$it" } + " 文件")
        }

        val compiler = File(paths.binDir, if (cpp) "clang++" else "clang").absolutePath
        val binary = File(buildDir, "app").absolutePath
        val flags = mutableListOf(compiler, "-O2", "-Wall")
        if (cpp) flags += listOf("-std=c++17", "-stdlib=libc++")
        // 链接参数：
        //  - 系统 bionic 库目录随设备而变：真 arm64 设备是 /system/lib64；
        //    x86_64 宿主 + ARM 转译（MuMu 等模拟器）是 /system/lib64/arm64。
        //    用 systemLibDir() 运行时探测，避免把模拟器路径带到真机上。
        //  - prefix/lib 提供 libc++_shared.so / libunwind.a。
        val linkFlags = buildList {
            add("-L" + systemLibDir())
            add("-L" + paths.libDir.absolutePath)
            add("-lm")
        }
        val compile = ProcessRunner.Spec(
            command = flags + sources.map { it.absolutePath } + listOf("-o", binary) + linkFlags,
            env = env,
            workDir = projectDir,
        )
        val run = ProcessRunner.Spec(
            command = listOf(binary) + runArgs(project),
            env = env,
            workDir = projectDir,
        )
        return Plan(
            commands = listOf(
                Command("编译 ${sources.size} 个源文件", compile),
                Command("运行 ${binary.substringAfterLast('/')}", run),
            ),
        )
    }

    private fun pythonPlan(
        project: Project,
        projectDir: File,
        paths: ToolchainPaths,
        status: ToolchainStatus,
        env: Map<String, String>,
    ): Plan {
        if (!status.python) return Plan(error = missing("python3", paths))
        val python = File(paths.binDir, "python3").let {
            if (it.exists()) it else File(paths.binDir, "python")
        }.absolutePath
        val entry = File(projectDir, project.entryFile ?: project.language.sourceFileName)
        if (!entry.exists()) {
            val candidates = collectSources(projectDir, setOf("py"))
            if (candidates.isEmpty()) return Plan(error = "项目里没有 .py 文件")
            return Plan(
                commands = listOf(
                    Command("运行 ${candidates.first().name}", ProcessRunner.Spec(
                        command = listOf(python, candidates.first().absolutePath) + runArgs(project),
                        env = env,
                        workDir = projectDir,
                    )),
                ),
            )
        }
        return Plan(
            commands = listOf(
                Command("运行 ${entry.name}", ProcessRunner.Spec(
                    command = listOf(python, entry.absolutePath) + runArgs(project),
                    env = env,
                    workDir = projectDir,
                )),
            ),
        )
    }

    /**
     * Java 的入口类名。
     *
     * 默认是「入口文件去掉扩展名」，但如果源文件里写了 `package foo.bar;`，
     * `java -cp classes Main` 会报 `找不到或无法加载主类`——必须带上包名。
     * 这里直接读入口文件里的 package 声明，不引入任何解析器。
     */
    private fun entryName(project: Project, projectDir: File): String {
        val relative = project.entryFile?.takeIf { it.isNotBlank() }
            ?: findJavaEntryFile(projectDir)
            ?: project.language.sourceFileName
        val simpleName = relative.substringAfterLast('/').substringBeforeLast('.')
        val source = runCatching { File(projectDir, relative).readText() }.getOrNull()
        val packageName = source?.let { PACKAGE_REGEX.find(it)?.groupValues?.get(1) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return if (packageName == null) simpleName else "$packageName.$simpleName"
    }

    /** 没有指定入口时，优先 Main.java，否则取第一个 .java。 */
    private fun findJavaEntryFile(projectDir: File): String? {
        val sources = collectSources(projectDir, setOf("java"))
        val main = sources.firstOrNull { it.name == "Main.java" }
        return (main ?: sources.firstOrNull())?.let {
            it.relativeTo(projectDir).invariantSeparatorsPath
        }
    }

    /** 运行参数：暂按空白切分（不支持引号转义，够用且不会静默出错）。 */
    private fun runArgs(project: Project): List<String> =
        project.runArgs.split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun missing(tool: String, paths: ToolchainPaths): String = buildString {
        append("工具链未就绪：缺少 ").append(tool).append("。\n")
        append("把 CI 编好的 usr 目录解压到 ").append(paths.prefix.absolutePath).append(" 之后即可运行。\n")
        append("当前 prefix 下的内容：")
        val bin = paths.binDir
        val files = if (bin.isDirectory) bin.listFiles()?.take(12)?.joinToString("、") { it.name } else null
        append(if (files.isNullOrBlank()) "（空）" else files)
    }

    /** 递归收集源码；跳过 build/ 目录，避免把产物当源码。 */
    private fun collectSources(root: File, extensions: Set<String>): List<File> =
        root.walkTopDown()
            .onEnter { it == root || it.name != BUILD_DIR }
            .filter { it.isFile && it.extension.lowercase() in extensions }
            .sortedBy { it.absolutePath }
            .toList()

    private const val BUILD_DIR = "build"

    /** 真 arm64 设备上的 bionic 库目录。 */
    internal const val SYSTEM_LIB_DIR = "/system/lib64"

    /** x86_64 宿主 + ARM 转译（MuMu 等模拟器）上额外的 arm64 库目录。 */
    internal const val ARM64_TRANSLATION_LIB_DIR = "/system/lib64/arm64"

    /**
     * 选一个真实存在的系统库目录给 `-L`。
     *
     * 转译环境里 `/system/lib64` 放的是宿主的 x86_64 库，arm64 的 bionic 库在
     * `/system/lib64/arm64`；真机上反过来只有 `/system/lib64`。所以运行时探测，
     * 而不是把模拟器路径写死（写死的后果是真机链接失败）。
     *
     * @param exists 便于单测注入，默认查文件系统。
     */
    internal fun systemLibDir(exists: (String) -> Boolean = { File(it).isDirectory }): String =
        if (exists(ARM64_TRANSLATION_LIB_DIR)) ARM64_TRANSLATION_LIB_DIR else SYSTEM_LIB_DIR

    /** 匹配源文件里的 `package foo.bar;`（允许前导空白与注释行）。 */
    private val PACKAGE_REGEX = Regex("(?m)^\\s*package\\s+([A-Za-z_][\\w.]*)\\s*;")
}
