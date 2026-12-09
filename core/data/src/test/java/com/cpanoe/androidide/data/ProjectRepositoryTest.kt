package com.cpanoe.androidide.data

import com.cpanoe.androidide.data.model.ProjectLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 项目仓库的纯 JVM 测试：不碰 Android API，只用临时目录。
 *
 * 覆盖创建/删除、index.json 持久化、文件树排序、路径越界防护、
 * zip 导入导出（含 zip-slip 与语言识别）。
 */
class ProjectRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun repository(): ProjectRepository =
        ProjectRepository(File(tempFolder.root, "projects"))

    @Test
    fun `创建项目会建目录并写入模板`() {
        val repository = repository()
        val project = repository.createProject("Demo", ProjectLanguage.JAVA)

        assertTrue(repository.projectDir(project.id).isDirectory)
        val main = File(repository.projectDir(project.id), "Main.java")
        assertTrue(main.isFile)
        assertTrue(main.readText().contains("public class Main"))
        assertEquals(1, repository.listProjects().size)
    }

    @Test
    fun `项目清单会持久化到 index_json`() {
        val root = File(tempFolder.root, "projects")
        val first = ProjectRepository(root)
        first.createProject("A", ProjectLanguage.C)
        first.createProject("B", ProjectLanguage.PYTHON)

        val reopened = ProjectRepository(root)
        assertEquals(listOf("A", "B"), reopened.listProjects().map { it.name })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `重名项目会被拒绝`() {
        val repository = repository()
        repository.createProject("Same", ProjectLanguage.JAVA)
        repository.createProject("same", ProjectLanguage.JAVA)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `项目名不能含路径分隔符`() {
        repository().createProject("a/b", ProjectLanguage.JAVA)
    }

    @Test
    fun `文件树目录在前且按名称排序`() {
        val repository = repository()
        val project = repository.createProject("Tree", ProjectLanguage.JAVA)
        repository.createDirectory(project.id, "src")
        repository.createFile(project.id, "src/Zeta.java", "class Zeta {}")
        repository.createFile(project.id, "Alpha.java", "class Alpha {}")

        val entries = repository.listEntries(project.id)
        val dirIndex = entries.indexOfFirst { it.path == "src" }
        val fileIndex = entries.indexOfFirst { it.path == "Alpha.java" }
        assertTrue("目录应排在文件前面", dirIndex in 0 until fileIndex)
        assertTrue(entries.any { it.path == "src/Zeta.java" })
    }

    @Test
    fun `读写嵌套路径会自动建父目录`() {
        val repository = repository()
        val project = repository.createProject("Nested", ProjectLanguage.PYTHON)
        repository.writeFile(project.id, "pkg/sub/main.py", "print(1)\n")

        assertEquals("print(1)\n", repository.readFile(project.id, "pkg/sub/main.py"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `重复创建同名文件会被拒绝`() {
        val repository = repository()
        val project = repository.createProject("Dup", ProjectLanguage.JAVA)
        repository.createFile(project.id, "Main.java")
    }

    @Test
    fun `重命名会移动文件并保留内容`() {
        val repository = repository()
        val project = repository.createProject("Rename", ProjectLanguage.JAVA)
        repository.createFile(project.id, "Old.java", "class Old {}")

        repository.renamePath(project.id, "Old.java", "src/New.java")

        assertFalse(repository.pathExists(project.id, "Old.java"))
        assertEquals("class Old {}", repository.readFile(project.id, "src/New.java"))
    }

    @Test
    fun `删除目录会连同内容一起删掉`() {
        val repository = repository()
        val project = repository.createProject("Delete", ProjectLanguage.JAVA)
        repository.createFile(project.id, "src/a/A.java")
        repository.deletePath(project.id, "src")

        assertFalse(repository.pathExists(project.id, "src"))
        assertTrue(repository.pathExists(project.id, "Main.java"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `路径越界会被拒绝`() {
        val repository = repository()
        val project = repository.createProject("Escape", ProjectLanguage.JAVA)
        repository.readFile(project.id, "../index.json")
    }

    @Test
    fun `导入 zip 会识别语言并写入项目`() {
        val repository = repository()
        val archive = zipOf(
            "hello.cpp" to "#include <iostream>\nint main(){return 0;}\n",
            "notes.txt" to "hi",
        )

        val imported = repository.importProject("Uploaded.zip", { ByteArrayInputStream(archive) })

        assertEquals("Uploaded", imported.name)
        assertEquals(ProjectLanguage.CPP, imported.language)
        assertEquals(1, repository.listProjects().size)
        assertEquals(
            "#include <iostream>\nint main(){return 0;}\n",
            repository.readFile(imported.id, "hello.cpp"),
        )
    }

    @Test
    fun `导入 zip 会跳过越界条目`() {
        val repository = repository()
        val archive = zipOf("../evil.txt" to "boom", "main.py" to "print('ok')\n")

        val imported = repository.importProject("safe.zip", { ByteArrayInputStream(archive) })

        assertEquals(ProjectLanguage.PYTHON, imported.language)
        assertFalse(File(tempFolder.root, "evil.txt").exists())
        assertTrue(repository.pathExists(imported.id, "main.py"))
    }

    @Test
    fun `导入同名项目会自动加序号`() {
        val repository = repository()
        repository.createProject("Same", ProjectLanguage.JAVA)
        val imported = repository.importProject("Same.zip", { ByteArrayInputStream(zipOf("a.py" to "x")) })

        assertEquals("Same(2)", imported.name)
    }

    @Test
    fun `导出 zip 能读回全部文件`() {
        val repository = repository()
        val project = repository.createProject("Export", ProjectLanguage.JAVA)
        repository.createFile(project.id, "src/Extra.java", "class Extra {}\n")

        val output = ByteArrayOutputStream()
        repository.exportProject(project.id) { output }

        val names = mutableListOf<String>()
        val contents = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                names += entry.name
                contents[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        assertTrue("Main.java" in names)
        assertTrue("src/Extra.java" in names)
        assertEquals("class Extra {}\n", contents["src/Extra.java"])
    }

    @Test
    fun `导入带包装目录的 zip 会剥掉顶层目录`() {
        // GitHub 的 "repo-main.zip" 以及多数导出工具都会多套一层
        val repository = repository()
        val archive = zipOf(
            "Demo-main/Main.java" to "public class Main {}\n",
            "Demo-main/util/Helper.java" to "class Helper {}\n",
            "Demo-main/README.md" to "readme\n",
        )

        val imported = repository.importProject("Demo-main.zip", { ByteArrayInputStream(archive) })

        assertTrue(repository.pathExists(imported.id, "Main.java"))
        assertTrue(repository.pathExists(imported.id, "util/Helper.java"))
        assertFalse(repository.pathExists(imported.id, "Demo-main/Main.java"))
        assertEquals(ProjectLanguage.JAVA, imported.language)
    }

    @Test
    fun `根上直接有文件的 zip 不剥层`() {
        val repository = repository()
        val archive = zipOf("main.py" to "print(1)\n", "lib/x.py" to "x=1\n")

        val imported = repository.importProject("flat.zip", { ByteArrayInputStream(archive) })

        assertTrue(repository.pathExists(imported.id, "main.py"))
        assertTrue(repository.pathExists(imported.id, "lib/x.py"))
    }

    @Test
    fun `两个不同顶层目录的 zip 不剥层`() {
        val repository = repository()
        val archive = zipOf("a/main.py" to "a\n", "b/main.py" to "b\n")

        val imported = repository.importProject("two.zip", { ByteArrayInputStream(archive) })

        assertTrue(repository.pathExists(imported.id, "a/main.py"))
        assertTrue(repository.pathExists(imported.id, "b/main.py"))
    }

    @Test
    fun `只有一层包装时剥掉但不影响更深的目录`() {
        val repository = repository()
        val archive = zipOf("proj/src/Main.java" to "class Main {}\n")

        val imported = repository.importProject("deep.zip", { ByteArrayInputStream(archive) })

        assertTrue(repository.pathExists(imported.id, "src/Main.java"))
        assertFalse(repository.pathExists(imported.id, "proj/src/Main.java"))
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
