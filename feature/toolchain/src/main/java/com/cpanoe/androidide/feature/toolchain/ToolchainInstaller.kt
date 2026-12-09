package com.cpanoe.androidide.feature.toolchain

import android.content.Context
import com.cpanoe.androidide.archive.TarGzExtractor
import com.cpanoe.androidide.data.ToolchainPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 工具链安装器：从 GitHub Release 下载 tar.gz，校验 sha256，解压到 filesDir/usr。
 *
 * 三个来源（依次尝试）：GitHub 官方地址、两个国内可用的 GitHub 加速镜像。
 * 另外支持「本地文件导入」：把 tar.gz 放进 filesDir/toolchain-import/ 就能离线安装
 * （真机上用 adb 也能推，方便没有网络的机器）。
 */
class ToolchainInstaller(
    context: Context,
    private val paths: ToolchainPaths,
) {

    private val cacheDir = File(context.cacheDir, "toolchain").apply { mkdirs() }

    private val appContext = context.applicationContext

    /** 离线安装时把 tar.gz 放这里。 */
    val importDir = File(context.filesDir, "toolchain-import").apply { mkdirs() }

    /**
     * APK 里是否内置了这个组件（`assets/toolchain/prefix-*.tar.gz`）。
     *
     * 这是「单 APK、开箱离线可用」的入口：构建时把 tar.gz 放进 assets，用户点安装就不再联网。
     * 现在默认不打包（JDK/LLVM 加起来 600 MB+），构建时可用
     * `-PbundledToolchain=<目录>` 把归档复制进 assets。
     */
    fun bundledAsset(component: ToolchainComponent): String? {
        // 依次尝试 .targz / .tar.gz / .tar：AAPT2 会把 .tar.gz 解压改名成 .tar，
        // 所以同一个构建产物在不同打包行为下可能是不同名字（见 ToolchainComponent.bundledAssetNames）。
        for (name in component.bundledAssetNames) {
            val path = "toolchain/$name"
            if (runCatching { appContext.assets.open(path).close() }.isSuccess) return path
        }
        return null
    }

    /** 从 APK 的 assets 里安装（不联网、不校验 sha256，因为是打包时自己放进去的）。 */
    suspend fun installFromAssets(
        component: ToolchainComponent,
        onProgress: (Progress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val path = bundledAsset(component) ?: error("APK 里没有内置 ${component.assetName}（尝试过 ${component.bundledAssetNames.joinToString("/")}）")
            onProgress(Progress("安装内置工具链：${component.assetName}", 0.1f))
            appContext.assets.open(path).use { input -> extractWithProgress(input, onProgress) }
            onProgress(Progress("安装完成", 1f))
        }
    }

    data class Progress(val message: String, val fraction: Float = -1f)

    private data class Manifest(val asset: String, val sha256: String, val sizeBytes: Long)

    suspend fun downloadAndInstall(
        component: ToolchainComponent,
        onProgress: (Progress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val manifest = fetchManifest(component, onProgress)
            val archive = File(cacheDir, component.assetName)
            download(component, manifest, archive, onProgress)

            onProgress(Progress("校验 sha256", 0.8f))
            val actual = sha256(archive)
            check(actual.equals(manifest.sha256, ignoreCase = true)) {
                "sha256 不匹配：期望 ${manifest.sha256}，实际 $actual"
            }

            onProgress(Progress("解压到 ${paths.prefix.path}", 0.85f))
            extractWithProgress(FileInputStream(archive), onProgress)
            archive.delete()
            onProgress(Progress("安装完成", 1f))
        }
    }

    suspend fun installFromFile(
        archive: File,
        onProgress: (Progress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(archive.isFile) { "文件不存在：${archive.path}" }
            onProgress(Progress("解压 ${archive.name}"))
            extractWithProgress(FileInputStream(archive), onProgress)
            onProgress(Progress("安装完成", 1f))
        }
    }

    /**
     * 解压并汇报进度。
     *
     * JDK 那种包解开有上万个文件，界面如果一直停在「解压中」会让人以为卡死，
     * 所以每 200 个条目回调一次进度条文案（精确百分比意义不大，条目数更直观）。
     */
    private fun extractWithProgress(
        input: java.io.InputStream,
        onProgress: (Progress) -> Unit,
    ) {
        var count = 0
        TarGzExtractor.extractArchive(input, paths.prefix.parentFile) { _ ->
            count++
            if (count % 200 == 0) {
                onProgress(Progress("解压中… 已解压 $count 个条目", 0.85f))
            }
        }
        // 归档里通常不含 tmp/home；编译器与语言服务器都要写临时文件，
        // 这里补建，避免出现「unable to make temporary file」这类难查的错误。
        paths.ensureDirectories()
    }

    /** filesDir/toolchain-import/ 里现成的 tar.gz。 */
    fun localArchives(): List<File> = importDir.listFiles()
        ?.filter { it.isFile && (it.name.endsWith(".tar.gz") || it.name.endsWith(".targz") || it.name.endsWith(".tar")) }
        ?.sortedBy { it.name }
        .orEmpty()

    private fun fetchManifest(
        component: ToolchainComponent,
        onProgress: (Progress) -> Unit,
    ): Manifest {
        var lastError: Exception? = null
        for (base in BASE_URLS) {
            try {
                onProgress(Progress("读取清单 ${component.manifestName}"))
                val connection = open("$base/${component.manifestName}")
                try {
                    check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}：${connection.url}" }
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(text)
                    return Manifest(
                        asset = json.optString("asset", component.assetName),
                        sha256 = json.optString("sha256", ""),
                        sizeBytes = json.optLong("sizeBytes", -1L),
                    )
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IllegalStateException("读取清单失败：${lastError?.message ?: "所有镜像都不可用"}", lastError)
    }

    private fun download(
        component: ToolchainComponent,
        manifest: Manifest,
        target: File,
        onProgress: (Progress) -> Unit,
    ) {
        var lastError: Exception? = null
        for (base in BASE_URLS) {
            try {
                val connection = open("$base/${manifest.asset}")
                try {
                    check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}：${connection.url}" }
                    val total = if (manifest.sizeBytes > 0) manifest.sizeBytes else connection.contentLengthLong
                    connection.inputStream.use { input ->
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(128 * 1024)
                            var downloaded = 0L
                            var lastReported = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (downloaded - lastReported > 2L * 1024 * 1024 || downloaded == total) {
                                    lastReported = downloaded
                                    val fraction = if (total > 0) (downloaded.toFloat() / total) else -1f
                                    onProgress(
                                        Progress(
                                            "下载 ${component.assetName} ${mb(downloaded)} / ${if (total > 0) mb(total) else "?"}",
                                            fraction,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    return
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                lastError = error
                target.delete()
            }
        }
        throw IllegalStateException("下载失败：${lastError?.message ?: "所有镜像都不可用"}", lastError)
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Android-IDE")
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun mb(bytes: Long): String = String.format("%.1f MB", bytes / 1024.0 / 1024.0)

    companion object {
        private const val REPO = "Cpanoe/Android-IDE"

        private val BASE_URLS = listOf(
            "https://github.com/$REPO/releases/download/toolchain",
            "https://ghfast.top/https://github.com/$REPO/releases/download/toolchain",
            "https://ghproxy.net/https://github.com/$REPO/releases/download/toolchain",
        )
    }
}
