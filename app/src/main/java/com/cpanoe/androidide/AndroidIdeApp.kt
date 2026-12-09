package com.cpanoe.androidide

import android.app.Application
import com.cpanoe.androidide.data.ProjectRepository
import com.cpanoe.androidide.data.ToolchainPaths
import com.cpanoe.androidide.feature.run.RunController
import com.cpanoe.androidide.feature.toolchain.ToolchainInstaller
import java.io.File

/**
 * 手写的最简依赖容器。模块数量还少，先不引入 Hilt/Koin；
 * 等 services/lsp、services:dap 落地后再评估是否换成 Koin。
 */
class AppContainer(val application: Application) {

    private val filesDir: File = application.filesDir

    val projectRepository: ProjectRepository by lazy {
        ProjectRepository(File(filesDir, "projects"))
    }

    val toolchainPaths: ToolchainPaths by lazy {
        ToolchainPaths(File(filesDir, "usr"))
    }

    /** 运行窗口的状态放在容器里，切页面回来输出还在。 */
    val runController: RunController by lazy {
        RunController(projectRepository, toolchainPaths)
    }

    /** 用于在「工具链」页把 usr 包装进 filesDir/usr。 */
    val toolchainInstaller: ToolchainInstaller by lazy {
        ToolchainInstaller(application, toolchainPaths)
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
