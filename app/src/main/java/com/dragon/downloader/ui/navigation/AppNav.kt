package com.dragon.downloader.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dragon.downloader.ui.screens.DiagnosticsScreen
import com.dragon.downloader.ui.screens.HomeScreen
import com.dragon.downloader.ui.screens.SettingsScreen
import com.dragon.downloader.ui.viewmodel.MainViewModel

private enum class AppDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Home("home", "Home", Icons.Rounded.Home),
    Diagnostics("diagnostics", "Diagnostics", Icons.Rounded.Science),
    Settings("settings", "Settings", Icons.Rounded.Settings),
}

@Composable
fun DragonApp(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.Home.route

    val pythonState by viewModel.pythonState.collectAsState()
    val metadataState by viewModel.metadataState.collectAsState()
    val urlInput by viewModel.urlInput.collectAsState()
    val darkTheme by viewModel.darkTheme.collectAsState()
    val developerMode by viewModel.developerMode.collectAsState()
    val logs by viewModel.logs.collectAsState()

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route,
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                        label = { Text(destination.label) },
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = AppDestination.Home.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(AppDestination.Home.route) {
                HomeScreen(
                    pythonState = pythonState,
                    onOpenDiagnostics = {
                        navController.navigate(AppDestination.Diagnostics.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                )
            }
            composable(AppDestination.Diagnostics.route) {
                DiagnosticsScreen(
                    pythonState = pythonState,
                    metadataState = metadataState,
                    urlInput = urlInput,
                    developerMode = developerMode,
                    logs = logs,
                    onUrlChange = viewModel::updateUrlInput,
                    onResetSampleUrl = viewModel::resetSampleUrl,
                    onRunPing = viewModel::runPythonPing,
                    onFetchMetadata = viewModel::fetchVideoMetadata,
                    onClearLogs = viewModel::clearLogs,
                )
            }
            composable(AppDestination.Settings.route) {
                SettingsScreen(
                    darkTheme = darkTheme,
                    developerMode = developerMode,
                    onDarkThemeChange = viewModel::setDarkTheme,
                    onDeveloperModeChange = viewModel::setDeveloperMode,
                )
            }
        }
    }
}
