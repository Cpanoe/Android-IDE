package com.cpanoe.androidide.feature.run

import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * [RunPlan] 的纯逻辑测试：命令怎么拼、缺工具链时报什么错。
 *
 * 这些用例全部在 JVM 上跑（`.\gradlew.bat :feature:run:testDebugUnitTest`），
 * 不需要设备、也不需要真的把工具链装好 —— 它们验证的是「命令拼装」这一层，
 * 真正的编译执行仍然只能在 Android 设备上验证。
 */
class RunPlanTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun paths(): ToolchainPaths = ToolchainPaths(temp.newFolder("usr"))

    private fun project(
        language: ProjectLanguage,
        entryFile: String? = null,
        runArgs: String = "",
    ) = Project(
        id = "test",
        name = "Test",
        language = language,
        createdAt = 0L,
        entryFile = entryFile,
        runArgs = runArgs,
    )

    private fun writeProjectFile(name: String, content: String = "// noop\n"): File {
        val root = temp.newFolder("project-${System.nanoTime()}")
        val file = File(root, name)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return root
    }

    @Test
    fun `python 运行命令包含解释器与入口文件`() {
        val root = writeProjectFile("main.py", "print('hi')\n")
        val paths = paths()
        // pythonPlan 会优先用 bin/python3，找不到才退到 bin/python
        File(paths.binDir, "python3").apply {
            parentFile?.mkdirs()
            writeText("")
        }
        val plan = RunPlan.build(
            project(ProjectLanguage.PYTHON),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        assertNull(plan.error)
        assertEquals(1, plan.commands.size)
        val command = plan.commands.first().spec.command
        assertEquals(File(paths.binDir, "python3").absolutePath, command[0])
        assertEquals(File(root, "main.py").absolutePath, command[1])
        assertEquals(2, command.size)
    }

    @Test
    fun `只有 python 没有 python3 时使用 python`() {
        val root = writeProjectFile("main.py")
        val paths = paths()
        File(paths.binDir, "python").apply {
            parentFile?.mkdirs()
            writeText("")
        }
        val plan = RunPlan.build(
            project(ProjectLanguage.PYTHON),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        assertEquals(File(paths.binDir, "python").absolutePath, plan.commands.single().spec.command[0])
    }

    @Test
    fun `python 运行参数按空格切开追加在入口文件之后`() {
        val root = writeProjectFile("main.py")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.PYTHON, runArgs = "--name  demo -v"),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        val command = plan.commands.single().spec.command
        assertEquals(listOf("--name", "demo", "-v"), command.drop(2))
    }

    @Test
    fun `python 优先使用 entryFile`() {
        val root = writeProjectFile("tool.py")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.PYTHON, entryFile = "tool.py"),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        assertEquals(File(root, "tool.py").absolutePath, plan.commands.single().spec.command[1])
    }

    @Test
    fun `python 入口文件不存在时退化成第一个 py 文件`() {
        val root = writeProjectFile("other.py")
        File(root, "zzz.py").writeText("\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.PYTHON),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        val target = plan.commands.single().spec.command[1]
        assertTrue("应当选中一个 .py 文件，实际是 $target", target.endsWith(".py"))
        assertTrue(target, File(target).exists())
    }

    @Test
    fun `C 项目先生成 clang 编译命令再运行产物`() {
        val root = writeProjectFile("main.c", "int main(){return 0;}\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.C),
            root,
            paths,
            ToolchainStatus(clang = true),
        )

        assertNull(plan.error)
        assertEquals(2, plan.commands.size)
        val compile = plan.commands[0].spec.command
        assertEquals(File(paths.binDir, "clang").absolutePath, compile[0])
        assertTrue(compile.contains("-O2"))
        assertTrue(compile.contains(File(root, "main.c").absolutePath))
        assertTrue(compile.contains("-lm"))
        // 模拟器（x86_64 主机 + ARM 转译）上必须带上 arm64 的 bionic 库目录，否则 ld.lld 会挑到 x86_64 的 libc
        assertTrue(compile.contains("-L" + RunPlan.SYSTEM_LIB_DIR))
        assertEquals("-L" + paths.libDir.absolutePath, compile[compile.indexOf("-lm") - 1])
        // 产物必须是 build/app，运行命令直接执行它
        val binary = File(root, "build/app").absolutePath
        assertTrue(compile.contains(binary))
        assertEquals(binary, plan.commands[1].spec.command[0])
    }

    @Test
    fun `C++ 项目使用 clang++ 和 c++17`() {
        val root = writeProjectFile("main.cpp", "int main(){return 0;}\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.CPP),
            root,
            paths,
            ToolchainStatus(clangPlusPlus = true),
        )

        val compile = plan.commands[0].spec.command
        assertEquals(File(paths.binDir, "clang++").absolutePath, compile[0])
        assertTrue(compile.contains("-std=c++17"))
        // C++ 必须显式用 libc++，并让链接器找到 prefix/lib 下的 libc++_shared.so
        assertTrue(compile.contains("-stdlib=libc++"))
        assertTrue(compile.contains("-L" + paths.libDir.absolutePath))
    }

    @Test
    fun `Java 项目先 javac 再 java，类名取入口文件名`() {
        val root = writeProjectFile("Main.java", "class Main {}\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA, runArgs = "-Xmx256m"),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertNull(plan.error)
        assertEquals(2, plan.commands.size)
        val compile = plan.commands[0].spec.command
        assertEquals(File(paths.javaHomeDir, "bin/javac").absolutePath, compile[0])
        assertTrue(compile.contains("-encoding"))
        assertTrue(compile.contains("UTF-8"))

        val run = plan.commands[1].spec.command
        assertEquals(File(paths.javaHomeDir, "bin/java").absolutePath, run[0])
        assertEquals("Main", run[run.size - 2])
        assertEquals("-Xmx256m", run.last())
    }

    @Test
    fun `entryFile 决定 Java 主类名`() {
        val root = writeProjectFile("App.java")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA, entryFile = "src/App.java"),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        val run = plan.commands[1].spec.command
        assertEquals("App", run[run.size - 1])
    }

    @Test
    fun `缺少工具链时给出 human readable 错误而不是空命令`() {
        val root = writeProjectFile("main.py")
        val paths = paths()
        val plan = RunPlan.build(project(ProjectLanguage.PYTHON), root, paths, ToolchainStatus())

        assertNotNull(plan.error)
        assertTrue(plan.error!!.contains("工具链未就绪"))
        assertTrue(plan.error.contains("python3"))
        assertTrue(plan.error.contains(paths.prefix.absolutePath))
        assertTrue(plan.commands.isEmpty())
    }

    @Test
    fun `没有源文件时报错`() {
        val root = temp.newFolder("empty")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertNotNull(plan.error)
        assertTrue(plan.error!!.contains("没有 .java 文件"))
    }

    @Test
    fun `编译时跳过 build 目录里的产物`() {
        val root = writeProjectFile("main.c")
        val generated = File(root, "build/generated.c")
        generated.parentFile?.mkdirs()
        generated.writeText("// generated\n")

        val paths = paths()
        val plan = RunPlan.build(project(ProjectLanguage.C), root, paths, ToolchainStatus(clang = true))

        val compile = plan.commands[0].spec.command
        assertTrue(compile.none { it.endsWith("generated.c") })
    }

    @Test
    fun `Java 源文件带 package 时主类名要带你包名`() {
        val root = temp.newFolder("pkg")
        File(root, "Main.java").writeText(
            """
            package com.example.app;

            public class Main {
                public static void main(String[] args) {
                    System.out.println("hi");
                }
            }
            """.trimIndent(),
        )
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        val run = plan.commands[1].spec.command
        // 不带包名时 java 会报「找不到或无法加载主类 Main」
        assertEquals("com.example.app.Main", run[run.size - 1])
        assertTrue(plan.commands[1].label.contains("com.example.app.Main"))
    }

    @Test
    fun `Java package 有多级、且注释里的 package 不算数`() {
        val root = temp.newFolder("pkg2")
        File(root, "Main.java").writeText(
            """
            // package fake.name;  <- 这是注释，不能被当成声明
            /* package also.fake; */
            package a.b.c;

            public class Main {}
            """.trimIndent(),
        )
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertEquals("a.b.c.Main", plan.commands[1].spec.command.last())
    }

    @Test
    fun `Java 没有 package 声明时保持简单类名`() {
        val root = temp.newFolder("nopkg")
        File(root, "Main.java").writeText("public class Main {}\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertEquals("Main", plan.commands[1].spec.command.last())
    }

    @Test
    fun `Java 没指定入口时优先 Main_java`() {
        val root = temp.newFolder("pick")
        File(root, "App.java").writeText("public class App {}\n")
        File(root, "Main.java").writeText("public class Main {}\n")
        val paths = paths()
        val plan = RunPlan.build(
            project(ProjectLanguage.JAVA),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertEquals("Main", plan.commands[1].spec.command.last())
    }

    // systemLibDir: real arm64 device has only /system/lib64;
    // x86_64 host + ARM translation (MuMu) also has /system/lib64/arm64, prefer it.
    @Test
    fun systemLibDirPrefersArm64TranslationDirWhenPresent() {
        assertEquals(
            RunPlan.ARM64_TRANSLATION_LIB_DIR,
            RunPlan.systemLibDir(exists = { true }),
        )
    }

    @Test
    fun systemLibDirFallsBackToSystemLib64() {
        assertEquals(
            RunPlan.SYSTEM_LIB_DIR,
            RunPlan.systemLibDir(exists = { it == RunPlan.SYSTEM_LIB_DIR }),
        )
    }

    @Test
    fun systemLibDirFallsBackWhenNothingExists() {
        assertEquals(RunPlan.SYSTEM_LIB_DIR, RunPlan.systemLibDir(exists = { false }))
    }

    // ------------------------------------------------------------------
    // debugPlan：调试前编译命令与启动信息
    // ------------------------------------------------------------------

    @Test
    fun `Java 调试编译带 -g 且返回主类与类路径`() {
        val root = writeProjectFile("Main.java", "public class Main {}\n")
        val paths = paths()
        val plan = RunPlan.debugPlan(
            project(ProjectLanguage.JAVA, runArgs = "--foo bar"),
            root,
            paths,
            ToolchainStatus(javac = true, java = true),
        )

        assertNull(plan.error)
        assertEquals(1, plan.compile.size)
        val command = plan.compile.single().spec.command
        assertEquals(File(paths.javaHomeDir, "bin/javac").absolutePath, command[0])
        assertTrue(command.contains("-g"))
        assertEquals("Main", plan.javaMainClass)
        assertEquals(File(root, "build/classes").absolutePath, plan.javaClasspath)
        assertEquals(listOf("--foo", "bar"), plan.args)
    }

    @Test
    fun `C 调试编译带 -g 与 -O0`() {
        val root = writeProjectFile("main.c", "int main(){return 0;}\n")
        val paths = paths()
        val plan = RunPlan.debugPlan(
            project(ProjectLanguage.C, runArgs = "a b"),
            root,
            paths,
            ToolchainStatus(clang = true),
        )

        assertNull(plan.error)
        val command = plan.compile.single().spec.command
        assertTrue(command.contains("-g"))
        assertTrue(command.contains("-O0"))
        assertEquals(File(root, "build/app").absolutePath, plan.program)
        assertEquals(listOf("a", "b"), plan.args)
    }

    @Test
    fun `Python 调试不需要编译`() {
        val root = writeProjectFile("tool.py", "print(1)\n")
        val paths = paths()
        val plan = RunPlan.debugPlan(
            project(ProjectLanguage.PYTHON, runArgs = "--x 1"),
            root,
            paths,
            ToolchainStatus(python = true),
        )

        assertNull(plan.error)
        assertTrue(plan.compile.isEmpty())
        assertEquals(File(root, "tool.py").absolutePath, plan.entry)
        assertEquals(listOf("--x", "1"), plan.args)
    }

    @Test
    fun `调试缺工具链时报错`() {
        val root = writeProjectFile("main.cpp", "int main(){return 0;}\n")
        val paths = paths()
        val plan = RunPlan.debugPlan(project(ProjectLanguage.CPP), root, paths, ToolchainStatus())
        assertNotNull(plan.error)
        assertTrue(plan.error!!.contains("工具链未就绪"))
        assertTrue(plan.compile.isEmpty())
    }
}