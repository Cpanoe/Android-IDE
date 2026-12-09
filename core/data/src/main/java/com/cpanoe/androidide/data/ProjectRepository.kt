package com.cpanoe.androidide.data

import com.cpanoe.androidide.data.model.Project
import com.cpanoe.androidide.data.model.ProjectEntry
import com.cpanoe.androidide.data.model.ProjectLanguage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 项目仓库：负责项目清单（index.json）与每个项目的磁盘目录。
 *
 * 所有方法都是阻塞 IO，调用方应放在 Dispatchers.IO 上执行。
 */
class ProjectRepository(private val projectsRoot: File) {

    private val indexFile = File(projectsRoot, "index.json")

    init {
        if (!projectsRoot.exists()) projectsRoot.mkdirs()
    }

    fun listProjects(): List<Project> {
        val text = if (indexFile.exists()) indexFile.readText() else ""
        if (text.isBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(text)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        Project(
                            id = obj.getString("id"),
                            name = obj.getString("name"),
                            language = ProjectLanguage.fromId(obj.optString("language")),
                            createdAt = obj.optLong("createdAt"),
                        )
                    )
                }
            }.filter { projectDir(it.id).isDirectory }
        }.getOrDefault(emptyList())
    }

    /**
     * 创建项目并写入模板文件。名称不合法或重复时抛 IllegalArgumentException（消息可直接展示给用户）。
     */
    fun createProject(name: String, language: ProjectLanguage): Project {
        val trimmed = name.trim()
        validateName(trimmed)
        val existing = listProjects()
        if (existing.any { it.name.equals(trimmed, ignoreCase = true) }) {
            throw IllegalArgumentException("已存在同名项目：$trimmed")
        }
        val project = Project(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            name = trimmed,
            language = language,
            createdAt = System.currentTimeMillis(),
        )
        val dir = projectDir(project.id)
        if (!dir.mkdirs()) throw IllegalStateException("无法创建项目目录：${dir.absolutePath}")
        ProjectTemplates.writeStarterFiles(dir, project)
        saveProjects(existing + project)
        return project
    }

    fun deleteProject(id: String) {
        val remaining = listProjects().filterNot { it.id == id }
        saveProjects(remaining)
        projectDir(id).deleteRecursively()
    }

    fun projectDir(id: String): File = File(projectsRoot, id)

    fun findProject(id: String): Project? = listProjects().firstOrNull { it.id == id }

    /** 列出项目内的全部文件与目录；目录在前，同类按名称排序。 */
    fun listEntries(id: String): List<ProjectEntry> {
        val root = projectDir(id)
        if (!root.isDirectory) return emptyList()
        val entries = mutableListOf<ProjectEntry>()
        root.walkTopDown()
            .filter { it != root }
            .forEach { file ->
                val relative = file.relativeTo(root).invariantSeparatorsPath
                entries += ProjectEntry(
                    path = relative,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                )
            }
        return entries.sortedWith(compareBy({ !it.isDirectory }, { it.path.lowercase() }))
    }

    fun readFile(id: String, relativePath: String): String =
        fileInProject(id, relativePath).readText()

    fun writeFile(id: String, relativePath: String, content: String) {
        val file = fileInProject(id, relativePath)
        file.parentFile?.mkdirs()
        file.writeText(content)
    }

    /** 新建文件；已存在时抛 IllegalArgumentException。返回规范化后的相对路径。 */
    fun createFile(id: String, relativePath: String, content: String = ""): String {
        val safe = validateRelativePath(relativePath)
        val file = fileInProject(id, safe)
        if (file.exists()) throw IllegalArgumentException("已经存在同名文件或目录：$safe")
        file.parentFile?.mkdirs()
        file.writeText(content)
        return safe
    }

    /** 新建目录；已存在时抛 IllegalArgumentException。 */
    fun createDirectory(id: String, relativePath: String): String {
        val safe = validateRelativePath(relativePath)
        val dir = fileInProject(id, safe)
        if (dir.exists()) throw IllegalArgumentException("已经存在同名文件或目录：$safe")
        if (!dir.mkdirs()) throw IllegalStateException("无法创建目录：$safe")
        return safe
    }

    /** 重命名或移动（跨目录也行）。 */
    fun renamePath(id: String, from: String, to: String): String {
        val source = fileInProject(id, validateRelativePath(from))
        val target = fileInProject(id, validateRelativePath(to))
        require(source.exists()) { "文件不存在：$from" }
        require(!target.exists()) { "目标已存在：$to" }
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) {
            // 极少数情况下 renameTo 会失败（比如跨文件系统），退化为复制 + 删除
            source.copyRecursively(target, overwrite = false)
            source.deleteRecursively()
        }
        return validateRelativePath(to)
    }

    /** 删除文件或整个目录。 */
    fun deletePath(id: String, relativePath: String) {
        val target = fileInProject(id, validateRelativePath(relativePath))
        if (!target.exists()) return
        if (target.isDirectory) target.deleteRecursively() else target.delete()
    }

    fun pathExists(id: String, relativePath: String): Boolean =
        runCatching { fileInProject(id, validateRelativePath(relativePath)).exists() }.getOrDefault(false)

    private fun validateRelativePath(path: String): String {
        val normalized = path.trim().replace('\\', '/').trim('/')
        require(normalized.isNotEmpty()) { "路径不能为空" }
        require(!normalized.split('/').any { it.isEmpty() || it == "." || it == ".." }) {
            "路径不合法：$path"
        }
        require(normalized.length <= 200) { "路径太长：$path" }
        return normalized
    }

    private fun fileInProject(id: String, relativePath: String): File {
        val root = projectDir(id).canonicalFile
        val target = File(root, relativePath).canonicalFile
        require(target.path.startsWith(root.path + File.separator) || target == root) {
            "非法的项目路径：$relativePath"
        }
        return target
    }

    private fun validateName(name: String) {
        require(name.isNotEmpty()) { "项目名不能为空" }
        require(name.length <= 40) { "项目名不能超过 40 个字符" }
        require(!name.startsWith(".")) { "项目名不能以点开头" }
        val illegal = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
        require(name.none { it in illegal }) { "项目名不能包含 / \\ : * ? \" < > |" }
    }

    private fun saveProjects(projects: List<Project>) {
        val array = JSONArray()
        projects.forEach { project ->
            array.put(
                JSONObject()
                    .put("id", project.id)
                    .put("name", project.name)
                    .put("language", project.language.id)
                    .put("createdAt", project.createdAt)
            )
        }
        val tmp = File(projectsRoot, "index.json.tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(indexFile)) {
            indexFile.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
