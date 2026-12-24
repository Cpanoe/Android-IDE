package com.cpanoe.androidide.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cpanoe.androidide.AppContainer
import com.cpanoe.androidide.data.EditorPreferences
import com.cpanoe.androidide.feature.debug.DebugViewModel
import com.cpanoe.androidide.feature.project.ProjectFilesViewModel
import com.cpanoe.androidide.feature.project.ProjectListScreen
import com.cpanoe.androidide.feature.project.ProjectListViewModel
import com.cpanoe.androidide.feature.project.ProjectScreen
import com.cpanoe.androidide.feature.project.v2.V2ProjectListScreen
import com.cpanoe.androidide.feature.project.v2.V2ProjectScreen
import com.cpanoe.androidide.feature.settings.SettingsScreen
import com.cpanoe.androidide.feature.settings.V2SettingsScreen
import com.cpanoe.androidide.feature.toolchain.ToolchainScreen
import com.cpanoe.androidide.feature.toolchain.ToolchainScreenV2
import com.cpanoe.androidide.feature.toolchain.ToolchainViewModel
import com.cpanoe.androidide.probe.RuntimeProbe
import com.cpanoe.androidide.probe.RuntimeProbeScreen
import com.cpanoe.androidide.probe.RuntimeProbeViewModel

private const val ROUTE_PROJECTS = "projects"
private const val ROUTE_PROJECT = "project/{projectId}"
private const val ROUTE_PROBE = "probe"
private const val ROUTE_TOOLCHAIN = "toolchain"
private const val ROUTE_SETTINGS = "settings"

@Composable
fun AndroidIdeNavHost(container: AppContainer) {
    val navController = rememberNavController()

    // 编辑偏好放在导航层持有：设置页改完立即生效，回到项目页无需再读一次磁盘。
    var preferences by remember { mutableStateOf(container.settingsRepository.load()) }
    // 切换界面风格后立刻存盘，重启 App 还是上次选的那一版。
    fun applyPreferences(updated: EditorPreferences) {
        preferences = updated
        container.settingsRepository.save(updated)
    }

    NavHost(navController = navController, startDestination = ROUTE_PROJECTS) {
        composable(ROUTE_PROJECTS) {
            val viewModel: ProjectListViewModel = viewModel(
                factory = ProjectListViewModel.factory(container.projectRepository),
            )
            if (preferences.legacyUi) {
                ProjectListScreen(
                    viewModel = viewModel,
                    onOpenProject = { project ->
                        navController.navigate("project/${project.id}")
                    },
                    onOpenProbe = { navController.navigate(ROUTE_PROBE) },
                    onOpenToolchain = { navController.navigate(ROUTE_TOOLCHAIN) },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                )
            } else {
                V2ProjectListScreen(
                    viewModel = viewModel,
                    onOpenProject = { project ->
                        navController.navigate("project/${project.id}")
                    },
                    onOpenToolchain = { navController.navigate(ROUTE_TOOLCHAIN) },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                )
            }
        }

        composable(
            route = ROUTE_PROJECT,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
        ) { entry ->
            val projectId = entry.arguments?.getString("projectId").orEmpty()
            val viewModel: ProjectFilesViewModel = viewModel(
                factory = ProjectFilesViewModel.factory(
                    container.projectRepository,
                    projectId,
                    container.toolchainPaths,
                ),
            )
            val debugViewModel: DebugViewModel = viewModel(
                factory = DebugViewModel.factory(
                    container.projectRepository,
                    container.toolchainPaths,
                    projectId,
                ),
            )
            if (preferences.legacyUi) {
                ProjectScreen(
                    viewModel = viewModel,
                    runController = container.runController,
                    debugViewModel = debugViewModel,
                    preferences = preferences,
                    onBack = { navController.popBackStack() },
                )
            } else {
                V2ProjectScreen(
                    viewModel = viewModel,
                    runController = container.runController,
                    debugViewModel = debugViewModel,
                    preferences = preferences,
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable(ROUTE_PROBE) {
            val probe = RuntimeProbe(
                context = container.application,
                toolchainPaths = container.toolchainPaths,
            )
            val viewModel: RuntimeProbeViewModel = viewModel(
                factory = RuntimeProbeViewModel.factory(probe),
            )
            RuntimeProbeScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }

        composable(ROUTE_TOOLCHAIN) {
            val viewModel: ToolchainViewModel = viewModel(
                factory = ToolchainViewModel.factory(container.toolchainInstaller, container.toolchainPaths),
            )
            if (preferences.legacyUi) {
                ToolchainScreen(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            } else {
                ToolchainScreenV2(
                    viewModel = viewModel,
                    onBack = { navController.popBackStack() },
                )
            }
        }

        composable(ROUTE_SETTINGS) {
            if (preferences.legacyUi) {
                SettingsScreen(
                    preferences = preferences,
                    onChange = ::applyPreferences,
                    onBack = { navController.popBackStack() },
                    legacyUi = true,
                    onToggleUi = { applyPreferences(preferences.copy(legacyUi = false)) },
                )
            } else {
                V2SettingsScreen(
                    preferences = preferences,
                    onChange = ::applyPreferences,
                    onBack = { navController.popBackStack() },
                    onToggleUi = { applyPreferences(preferences.copy(legacyUi = true)) },
                )
            }
        }
    }
}
