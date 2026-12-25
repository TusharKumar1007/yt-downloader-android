package com.dragon.downloader.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.dragon.downloader.ui.screens.DiagnosticsScreen
import com.dragon.downloader.ui.screens.DownloadScreen
import com.dragon.downloader.ui.screens.HistoryScreen
import com.dragon.downloader.ui.screens.SettingsScreen
import com.dragon.downloader.ui.viewmodel.MainViewModel

private enum class AppDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Download("download", "Download", Icons.Rounded.Download),
    History("history", "History", Icons.Rounded.History),
    Diagnostics("diagnostics", "Diagnostics", Icons.Rounded.Science),
    Settings("settings", "Settings", Icons.Rounded.Settings),
}

@Composable
fun DragonApp(
    viewModel: MainViewModel,
    onRequestNotificationPermission: () -> Unit = {},
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppDestination.Download.route

    val pythonState by viewModel.pythonState.collectAsState()
    val metadataState by viewModel.metadataState.collectAsState()
    val streamState by viewModel.streamState.collectAsState()
    val urlInput by viewModel.urlInput.collectAsState()
    val diagnosticsUrl by viewModel.diagnosticsUrlInput.collectAsState()
    val downloadMode by viewModel.downloadMode.collectAsState()
    val selectedResolution by viewModel.selectedResolution.collectAsState()
    val selectedAudioItag by viewModel.selectedAudioItag.collectAsState()
    val downloadStatus by viewModel.downloadStatus.collectAsState()
    val darkTheme by viewModel.darkTheme.collectAsState()
    val developerMode by viewModel.developerMode.collectAsState()
    val history by viewModel.history.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val openDownloadTabSignal by viewModel.openDownloadTabSignal.collectAsState()

    LaunchedEffect(openDownloadTabSignal) {
        if (openDownloadTabSignal > 0 && currentRoute != AppDestination.Download.route) {
            navController.navigate(AppDestination.Download.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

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
            startDestination = AppDestination.Download.route,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(AppDestination.Download.route) {
                DownloadScreen(
                    urlInput = urlInput,
                    downloadMode = downloadMode,
                    streamState = streamState,
                    selectedResolution = selectedResolution,
                    selectedAudioItag = selectedAudioItag,
                    downloadStatus = downloadStatus,
                    developerMode = developerMode,
                    isOnline = isOnline,
                    onUrlChange = viewModel::updateUrlInput,
                    onFillSample = viewModel::fillDownloadSampleUrl,
                    onModeChange = viewModel::setDownloadMode,
                    onInspectStreams = viewModel::inspectStreams,
                    onSelectResolution = viewModel::selectResolution,
                    onSelectAudioItag = viewModel::selectAudioItag,
                    onStartDownload = {
                        onRequestNotificationPermission()
                        viewModel.startDownload(context)
                    },
                    onPauseDownload = { viewModel.pauseDownload(context) },
                    onResumeDownload = {
                        onRequestNotificationPermission()
                        viewModel.resumeDownload(context)
                    },
                    onCancelDownload = { viewModel.cancelDownload(context) },
                    onDismissResult = viewModel::dismissDownloadResult,
                )
            }
            composable(AppDestination.History.route) {
                HistoryScreen(
                    history = history,
                    onRemoveEntry = viewModel::removeHistoryEntry,
                    onClearAll = viewModel::clearHistory,
                )
            }
            composable(AppDestination.Diagnostics.route) {
                DiagnosticsScreen(
                    pythonState = pythonState,
                    metadataState = metadataState,
                    urlInput = diagnosticsUrl,
                    developerMode = developerMode,
                    logs = logs,
                    onUrlChange = viewModel::updateDiagnosticsUrl,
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
