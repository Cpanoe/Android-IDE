package com.cpanoe.androidide.data

import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectLanguage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 新建项目的入门代码。
 *
 * 这些模板必须"能直接编译运行"（docs/02 的约定），所以除了检查文件名，
 * 还检查各自语言的最小特征：Java 要 `public class Main` 和 `public static void main`、
 * C 要 `int main(void)` 和 `printf`、C++ 要 `std::cout`、Python 要 `__main__`。
 */
class ProjectTemplatesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun project(language: ProjectLanguage, name: String = "Demo") =
        Project(id = "id", name = name, language = language, createdAt = 0L)

    @Test
    fun `四种语言各自生成正确的入口文件`() {
        val expected = mapOf(
            ProjectLanguage.JAVA to "Main.java",
            ProjectLanguage.C to "main.c",
            ProjectLanguage.CPP to "main.cpp",
            ProjectLanguage.PYTHON to "main.py",
        )
        for ((language, fileName) in expected) {
            val dir = temp.newFolder(language.id)
            ProjectTemplates.writeStarterFiles(dir, project(language))
            val file = File(dir, fileName)
            assertTrue("${language.id} 缺少 $fileName", file.isFile)
            assertTrue("${language.id} 模板为空", file.readText().isNotBlank())
        }
    }

    @Test
    fun `Java 模板是可编译的 Main 类`() {
        val text = ProjectTemplates.templateFor(ProjectLanguage.JAVA, "HelloWorld")
        assertTrue(text.contains("public class Main"))
        assertTrue(text.contains("public static void main(String[] args)"))
        assertTrue(text.contains("Hello from HelloWorld (Java)"))
        assertTrue(text.startsWith("public class Main"))
    }

    @Test
    fun `C 模板包含 stdio 与 main`() {
        val text = ProjectTemplates.templateFor(ProjectLanguage.C, "HelloWorld")
        assertTrue(text.contains("#include <stdio.h>"))
        assertTrue(text.contains("int main(void)"))
        assertTrue(text.contains("printf("))
        // 换行转义要保留在 C 字符串里，不能被 Kotlin 模板吃掉
        assertTrue(text.contains("(C)\\n"))
    }

    @Test
    fun `C++ 模板用 iostream`() {
        val text = ProjectTemplates.templateFor(ProjectLanguage.CPP, "HelloWorld")
        assertTrue(text.contains("#include <iostream>"))
        assertTrue(text.contains("int main()"))
        assertTrue(text.contains("std::cout"))
        assertTrue(text.contains("std::endl"))
    }

    @Test
    fun `Python 模板有 main 保护`() {
        val text = ProjectTemplates.templateFor(ProjectLanguage.PYTHON, "HelloWorld")
        assertTrue(text.contains("def main():"))
        assertTrue(text.contains("if __name__ == \"__main__\":"))
        assertTrue(text.contains("main()"))
    }

    @Test
    fun `项目名会写进输出的欢迎语`() {
        for (language in ProjectLanguage.entries) {
            val text = ProjectTemplates.templateFor(language, "MyProj")
            assertTrue("${language.id} 没带上项目名", text.contains("MyProj"))
        }
    }

    @Test
    fun `同一语言重复写入会覆盖而不是追加`() {
        val dir = temp.newFolder("overwrite")
        val p = project(ProjectLanguage.PYTHON)
        ProjectTemplates.writeStarterFiles(dir, p)
        ProjectTemplates.writeStarterFiles(dir, p)
        val file = File(dir, "main.py")
        assertEquals(1, file.readText().split("def main():").size - 1)
    }
}
