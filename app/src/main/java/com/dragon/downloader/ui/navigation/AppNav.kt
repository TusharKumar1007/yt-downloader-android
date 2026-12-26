package com.dragon.downloader.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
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
import com.dragon.downloader.ui.screens.BookmarksScreen
import com.dragon.downloader.ui.screens.DiagnosticsScreen
import com.dragon.downloader.ui.screens.DownloadScreen
import com.dragon.downloader.ui.screens.HistoryScreen
import com.dragon.downloader.ui.screens.LicensesScreen
import com.dragon.downloader.ui.screens.QueueScreen
import com.dragon.downloader.ui.screens.SettingsScreen
import com.dragon.downloader.ui.viewmodel.MainViewModel

private const val ROUTE_DIAGNOSTICS = "diagnostics"
private const val ROUTE_LICENSES = "licenses"

private enum class AppDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
) {
    Download("download", "Download", Icons.Rounded.Download),
    Queue("queue", "Queue", Icons.AutoMirrored.Rounded.PlaylistPlay),
    Bookmarks("bookmarks", "Saved", Icons.Rounded.Bookmark),
    History("history", "History", Icons.Rounded.History),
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
    val playlistUrl by viewModel.playlistUrl.collectAsState()
    val playlistState by viewModel.playlistState.collectAsState()
    val selectedPlaylistIds by viewModel.selectedPlaylistIds.collectAsState()
    val batchText by viewModel.batchText.collectAsState()
    val queueMode by viewModel.queueMode.collectAsState()
    val queueResolution by viewModel.queueResolution.collectAsState()
    val queueItems by viewModel.queueItems.collectAsState()
    val isQueueRunning by viewModel.isQueueRunning.collectAsState()
    val queueSummary by viewModel.queueSummary.collectAsState()

    val bookmarks by viewModel.bookmarks.collectAsState()
    val selectedBookmarkIds by viewModel.selectedBookmarkIds.collectAsState()
    val bookmarkMode by viewModel.bookmarkMode.collectAsState()
    val bookmarkResolution by viewModel.bookmarkResolution.collectAsState()
    val activeBookmarkId by viewModel.activeBookmarkId.collectAsState()
    val isBookmarkBatchRunning by viewModel.isBookmarkBatchRunning.collectAsState()
    val bookmarkSummary by viewModel.bookmarkSummary.collectAsState()
    val bookmarkItemStatuses by viewModel.bookmarkItemStatuses.collectAsState()

    val openDownloadTabSignal by viewModel.openDownloadTabSignal.collectAsState()
    val openQueueTabSignal by viewModel.openQueueTabSignal.collectAsState()

    LaunchedEffect(openDownloadTabSignal) {
        if (openDownloadTabSignal > 0 && currentRoute != AppDestination.Download.route) {
            navController.navigate(AppDestination.Download.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(openQueueTabSignal) {
        if (openQueueTabSignal > 0 && currentRoute != AppDestination.Queue.route) {
            navController.navigate(AppDestination.Queue.route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val isBookmarked = bookmarks.any { it.url.trim() == urlInput.trim() && urlInput.isNotBlank() }

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppDestination.entries.forEach { destination ->
                    NavigationBarItem(
                        selected = currentRoute == destination.route ||
                            (destination == AppDestination.Settings && (currentRoute == ROUTE_DIAGNOSTICS || currentRoute == ROUTE_LICENSES)),
                        onClick = {
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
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
                    isBookmarked = isBookmarked,
                    onToggleBookmark = viewModel::toggleCurrentVideoBookmark,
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
            composable(AppDestination.Queue.route) {
                QueueScreen(
                    playlistUrl = playlistUrl,
                    playlistState = playlistState,
                    selectedPlaylistIds = selectedPlaylistIds,
                    batchText = batchText,
                    queueMode = queueMode,
                    queueResolution = queueResolution,
                    queueItems = queueItems,
                    isQueueRunning = isQueueRunning,
                    queueSummary = queueSummary,
                    onPlaylistUrlChange = viewModel::updatePlaylistUrl,
                    onLoadPlaylist = viewModel::loadPlaylist,
                    onTogglePlaylistEntry = viewModel::togglePlaylistEntry,
                    onSelectAllPlaylist = viewModel::selectAllPlaylist,
                    onClearPlaylistSelection = viewModel::clearPlaylistSelection,
                    onAddSelectedPlaylistToQueue = viewModel::addSelectedPlaylistToQueue,
                    onBookmarkSelectedPlaylist = viewModel::bookmarkSelectedPlaylist,
                    onBookmarkWholePlaylist = viewModel::bookmarkWholePlaylist,
                    onBatchTextChange = viewModel::updateBatchText,
                    onAddBatchLinksToQueue = viewModel::addBatchLinksToQueue,
                    onQueueModeChange = viewModel::setQueueMode,
                    onQueueResolutionChange = viewModel::setQueueResolution,
                    onStartQueue = {
                        onRequestNotificationPermission()
                        viewModel.startQueue(context)
                    },
                    onPauseActive = { viewModel.pauseDownload(context) },
                    onResumeActive = {
                        onRequestNotificationPermission()
                        viewModel.resumeDownload(context)
                    },
                    onStopQueue = { viewModel.stopQueue(context) },
                    onRemoveQueueItem = viewModel::removeQueueItem,
                    onClearQueue = viewModel::clearQueue,
                )
            }
            composable(AppDestination.Bookmarks.route) {
                BookmarksScreen(
                    bookmarks = bookmarks,
                    selectedIds = selectedBookmarkIds,
                    downloadMode = bookmarkMode,
                    downloadResolution = bookmarkResolution,
                    activeBookmarkId = activeBookmarkId,
                    isBatchRunning = isBookmarkBatchRunning,
                    bookmarkSummary = bookmarkSummary,
                    bookmarkItemStatuses = bookmarkItemStatuses,
                    downloadStatus = downloadStatus,
                    onToggleSelect = viewModel::toggleBookmarkSelection,
                    onSelectAll = viewModel::selectAllBookmarks,
                    onClearSelection = viewModel::clearBookmarkSelection,
                    onModeChange = viewModel::setBookmarkMode,
                    onResolutionChange = viewModel::setBookmarkResolution,
                    onDownloadSingle = { entry ->
                        onRequestNotificationPermission()
                        viewModel.downloadSingleBookmark(context, entry)
                    },
                    onDownloadSelected = {
                        onRequestNotificationPermission()
                        viewModel.downloadSelectedBookmarks(context)
                    },
                    onPauseActive = { viewModel.pauseDownload(context) },
                    onResumeActive = {
                        onRequestNotificationPermission()
                        viewModel.resumeDownload(context)
                    },
                    onCancelActive = { viewModel.stopBookmarkDownloads(context) },
                    onRemoveBookmark = viewModel::removeBookmark,
                    onRemoveSelected = viewModel::removeSelectedBookmarks,
                    onClearAll = viewModel::clearAllBookmarks,
                )
            }
            composable(AppDestination.History.route) {
                HistoryScreen(
                    history = history,
                    onRemoveEntry = viewModel::removeHistoryEntry,
                    onClearAll = viewModel::clearHistory,
                )
            }
            composable(AppDestination.Settings.route) {
                SettingsScreen(
                    darkTheme = darkTheme,
                    developerMode = developerMode,
                    onDarkThemeChange = viewModel::setDarkTheme,
                    onDeveloperModeChange = viewModel::setDeveloperMode,
                    onOpenDiagnostics = {
                        navController.navigate(ROUTE_DIAGNOSTICS) { launchSingleTop = true }
                    },
                    onOpenLicenses = {
                        navController.navigate(ROUTE_LICENSES) { launchSingleTop = true }
                    },
                )
            }
            composable(ROUTE_LICENSES) {
                LicensesScreen()
            }
            composable(ROUTE_DIAGNOSTICS) {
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
        }
    }
}
