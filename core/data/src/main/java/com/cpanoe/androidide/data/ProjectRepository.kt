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
                            entryFile = obj.optString("entryFile").takeIf { it.isNotBlank() },
                            runArgs = obj.optString("runArgs"),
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

    /** 更新项目设置（入口文件、运行参数等），返回更新后的项目。 */
    fun updateProject(project: Project): Project {
        val projects = listProjects().map { if (it.id == project.id) project else it }
        saveProjects(projects)
        return project
    }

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

    /**
     * 把一个 zip 解成新项目。[openStream] 由调用方提供（比如 SAF 的 ContentResolver）。
     *
     * 语言按压缩包里出现过的文件后缀猜：.java → Java，.cpp/.cc → C++，.c → C，.py → Python；
     * 都没有就当作 Python（模板最简单）。
     */
    fun importProject(rawName: String, openStream: () -> java.io.InputStream): Project {
        val name = sanitizeProjectName(rawName)
        val existing = listProjects()
        val uniqueName = uniqueProjectName(name, existing)
        val project = Project(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            name = uniqueName,
            language = ProjectLanguage.PYTHON,
            createdAt = System.currentTimeMillis(),
        )
        val dir = projectDir(project.id)
        if (!dir.mkdirs()) throw IllegalStateException("无法创建项目目录：${dir.absolutePath}")

        var detected: ProjectLanguage? = null
        val rootPath = dir.canonicalPath
        // 很多 zip（GitHub 的 "repo-main.zip"、各种导出工具）会多套一层顶层目录。
        // 两层目录在 IDE 里就是多余的嵌套，所以先扫一遍算出公共顶层，再正式解压时剥掉。
        val wrapperPrefix = runCatching { detectWrapperPrefix(openStream) }.getOrNull()
        try {
            java.util.zip.ZipInputStream(openStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val entryName = entry.name.replace('\\', '/')
                    if (!entry.isDirectory) {
                        detected = detected ?: languageOfFileName(entryName)
                    }
                    val cleaned = stripWrapper(entryName, wrapperPrefix).trimStart('/')
                    if (cleaned.isEmpty() || cleaned.split('/').any { it == ".." }) {
                        zip.closeEntry()
                        continue
                    }
                    val target = File(dir, cleaned)
                    val canonical = target.canonicalPath
                    if (canonical != rootPath && !canonical.startsWith(rootPath + File.separator)) {
                        zip.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { output -> zip.copyTo(output) }
                    }
                    zip.closeEntry()
                }
            }
        } catch (error: Exception) {
            dir.deleteRecursively()
            throw IllegalStateException("导入失败：${error.message}", error)
        }

        val language = detected ?: ProjectLanguage.PYTHON
        val imported = project.copy(language = language)
        if (!File(dir, language.sourceFileName).exists()) {
            ProjectTemplates.writeStarterFiles(dir, imported)
        }
        saveProjects(existing + imported)
        return imported
    }

    /**
     * 扫描 zip 的条目名，找出「所有条目都在同一个顶层目录下」时的那层目录名。
     *
     * 例：`Demo-main/Main.java`、`Demo-main/README.md` → 返回 `"Demo-main/"`；
     * 只要有一个条目在根上（如 `Main.java`）就返回 null，不做任何剥离。
     * 只读文件名、不解压数据，代价很小。
     */
    private fun detectWrapperPrefix(openStream: () -> java.io.InputStream): String? {
        var top: String? = null
        java.util.zip.ZipInputStream(openStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name.replace('\\', '/').trimStart('/')
                if (name.isEmpty()) continue
                val firstSlash = name.indexOf('/')
                if (firstSlash <= 0) return null // 根上直接有文件，说明没有包装目录
                val current = name.substring(0, firstSlash)
                if (top == null) top = current else if (top != current) return null
            }
        }
        return top?.let { "$it/" }
    }

    /** 去掉包装目录前缀；[prefix] 为 null 时原样返回。 */
    private fun stripWrapper(name: String, prefix: String?): String {
        if (prefix == null) return name
        val normalized = name.replace('\\', '/').trimStart('/')
        return if (normalized.startsWith(prefix)) normalized.removePrefix(prefix) else normalized
    }

    /** 把项目打包成 zip 写进 [openOut] 提供的输出流。 */
    fun exportProject(id: String, openOut: () -> java.io.OutputStream) {
        val root = projectDir(id)
        require(root.isDirectory) { "项目不存在" }
        val rootPath = root.canonicalPath
        java.util.zip.ZipOutputStream(openOut()).use { zip ->
            root.walkTopDown()
                .filter { it != root && it.isFile }
                .forEach { file ->
                    val relative = file.canonicalPath.removePrefix(rootPath + File.separator)
                    zip.putNextEntry(java.util.zip.ZipEntry(relative.replace(File.separatorChar, '/')))
                    file.inputStream().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
        }
    }

    private fun languageOfFileName(path: String): ProjectLanguage? = when {
        path.endsWith(".java", true) -> ProjectLanguage.JAVA
        path.endsWith(".cpp", true) || path.endsWith(".cc", true) || path.endsWith(".cxx", true) ->
            ProjectLanguage.CPP
        path.endsWith(".c", true) -> ProjectLanguage.C
        path.endsWith(".py", true) -> ProjectLanguage.PYTHON
        else -> null
    }

    private fun sanitizeProjectName(rawName: String): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".zip")
            .trim()
        val cleaned = base.filterNot { it in charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|') }
            .trim()
            .take(40)
        return cleaned.ifBlank { "导入的项目" }
    }

    private fun uniqueProjectName(base: String, existing: List<Project>): String {
        if (existing.none { it.name.equals(base, ignoreCase = true) }) return base
        var index = 2
        while (true) {
            val candidate = "$base($index)"
            if (existing.none { it.name.equals(candidate, ignoreCase = true) }) return candidate
            index++
        }
    }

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
                    .put("entryFile", project.entryFile ?: "")
                    .put("runArgs", project.runArgs)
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
