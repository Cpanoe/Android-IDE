package com.cpanoe.androidide.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cpanoe.androidide.AppContainer
import com.cpanoe.androidide.feature.debug.DebugViewModel
import com.cpanoe.androidide.feature.project.ProjectFilesViewModel
import com.cpanoe.androidide.feature.project.ProjectListViewModel
import com.cpanoe.androidide.feature.project.ProjectListScreen
import com.cpanoe.androidide.feature.project.ProjectScreen
import com.cpanoe.androidide.probe.RuntimeProbe
import com.cpanoe.androidide.probe.RuntimeProbeScreen
import com.cpanoe.androidide.probe.RuntimeProbeViewModel
import com.cpanoe.androidide.feature.toolchain.ToolchainScreen
import com.cpanoe.androidide.feature.toolchain.ToolchainViewModel

private const val ROUTE_PROJECTS = "projects"
private const val ROUTE_PROJECT = "project/{projectId}"
private const val ROUTE_PROBE = "probe"
private const val ROUTE_TOOLCHAIN = "toolchain"

@Composable
fun AndroidIdeNavHost(container: AppContainer) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = ROUTE_PROJECTS) {
        composable(ROUTE_PROJECTS) {
            val viewModel: ProjectListViewModel = viewModel(
                factory = ProjectListViewModel.factory(container.projectRepository),
            )
            ProjectListScreen(
                viewModel = viewModel,
                onOpenProject = { project ->
                    navController.navigate("project/${project.id}")
                },
                onOpenProbe = { navController.navigate(ROUTE_PROBE) },
                onOpenToolchain = { navController.navigate(ROUTE_TOOLCHAIN) },
            )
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
            ProjectScreen(
                viewModel = viewModel,
                runController = container.runController,
                debugViewModel = viewModel(
                    factory = DebugViewModel.factory(
                        container.projectRepository,
                        container.toolchainPaths,
                        projectId,
                    ),
                ),
                onBack = { navController.popBackStack() },
            )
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
            ToolchainScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
