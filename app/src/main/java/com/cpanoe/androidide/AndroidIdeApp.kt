package com.cpanoe.androidide

import android.app.Application
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import java.io.File

/**
 * 手写的最简依赖容器。模块数量还少，先不引入 Hilt/Koin；
 * 等 services/lsp、services/dap 落地后再评估是否换成 Koin。
 */
class AppContainer(val application: Application) {

    private val filesDir: File = application.filesDir

    val projectRepository: ProjectRepository by lazy {
        ProjectRepository(File(filesDir, "projects"))
    }

    val toolchainPaths: ToolchainPaths by lazy {
        ToolchainPaths(File(filesDir, "usr"))
    }
}

class AndroidIdeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
