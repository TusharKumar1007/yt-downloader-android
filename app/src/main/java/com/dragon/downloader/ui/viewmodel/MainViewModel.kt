package com.dragon.downloader.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dragon.downloader.bridge.ChaquopyPythonEngine
import com.dragon.downloader.data.AppPreferences
import com.dragon.downloader.data.BookmarkStore
import com.dragon.downloader.data.NetworkMonitor
import com.dragon.downloader.domain.model.BookmarkEntry
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.DownloadStatus
import com.dragon.downloader.domain.model.HistoryEntry
import com.dragon.downloader.domain.model.LogEntry
import com.dragon.downloader.domain.model.PlaylistInfo
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.QueueItem
import com.dragon.downloader.domain.model.QueueItemStatus
import com.dragon.downloader.domain.model.StreamInfo
import com.dragon.downloader.domain.model.UiState
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.repository.PythonEngine
import com.dragon.downloader.logging.DevLogger
import com.dragon.downloader.service.ActiveJobParams
import com.dragon.downloader.service.DownloadController
import com.dragon.downloader.service.DownloadForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val prefs = AppPreferences(application.applicationContext)
    private val bookmarkStore = BookmarkStore(application.applicationContext)
    private val networkMonitor = NetworkMonitor(application.applicationContext)
    private val pythonEngine: PythonEngine = ChaquopyPythonEngine(application.applicationContext)

    private val _pythonState = MutableStateFlow<UiState<PythonStatus>>(UiState.Idle)
    val pythonState: StateFlow<UiState<PythonStatus>> = _pythonState.asStateFlow()

    private val _metadataState = MutableStateFlow<UiState<VideoMetadata>>(UiState.Idle)
    val metadataState: StateFlow<UiState<VideoMetadata>> = _metadataState.asStateFlow()

    private val _streamState = MutableStateFlow<UiState<StreamInfo>>(UiState.Idle)
    val streamState: StateFlow<UiState<StreamInfo>> = _streamState.asStateFlow()

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _diagnosticsUrlInput = MutableStateFlow(SAMPLE_VIDEO_URL)
    val diagnosticsUrlInput: StateFlow<String> = _diagnosticsUrlInput.asStateFlow()

    private val _downloadMode = MutableStateFlow(prefs.defaultMode)
    val downloadMode: StateFlow<DownloadMode> = _downloadMode.asStateFlow()

    private val _selectedResolution = MutableStateFlow<String?>(null)
    val selectedResolution: StateFlow<String?> = _selectedResolution.asStateFlow()

    private val _selectedAudioItag = MutableStateFlow<Int?>(null)
    val selectedAudioItag: StateFlow<Int?> = _selectedAudioItag.asStateFlow()

    private val _darkTheme = MutableStateFlow(prefs.darkTheme)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _developerMode = MutableStateFlow(prefs.developerMode)
    val developerMode: StateFlow<Boolean> = _developerMode.asStateFlow()

    private val _history = MutableStateFlow(prefs.loadHistory())
    val history: StateFlow<List<HistoryEntry>> = _history.asStateFlow()

    // Bookmarks state
    private val _bookmarks = MutableStateFlow(bookmarkStore.load())
    val bookmarks: StateFlow<List<BookmarkEntry>> = _bookmarks.asStateFlow()

    private val _selectedBookmarkIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedBookmarkIds: StateFlow<Set<String>> = _selectedBookmarkIds.asStateFlow()

    private val _bookmarkMode = MutableStateFlow(prefs.defaultMode)
    val bookmarkMode: StateFlow<DownloadMode> = _bookmarkMode.asStateFlow()

    private val _bookmarkResolution = MutableStateFlow("720p")
    val bookmarkResolution: StateFlow<String> = _bookmarkResolution.asStateFlow()

    private val _activeBookmarkId = MutableStateFlow<String?>(null)
    val activeBookmarkId: StateFlow<String?> = _activeBookmarkId.asStateFlow()

    private val _isBookmarkBatchRunning = MutableStateFlow(false)
    val isBookmarkBatchRunning: StateFlow<Boolean> = _isBookmarkBatchRunning.asStateFlow()

    private val _bookmarkSummary = MutableStateFlow("")
    val bookmarkSummary: StateFlow<String> = _bookmarkSummary.asStateFlow()

    private val _bookmarkItemStatuses = MutableStateFlow<Map<String, String>>(emptyMap())
    val bookmarkItemStatuses: StateFlow<Map<String, String>> = _bookmarkItemStatuses.asStateFlow()

    @Volatile
    private var stopBookmarkBatchRequested = false

    // Stage 4: Playlist & Batch Queue state
    private val _playlistUrl = MutableStateFlow("")
    val playlistUrl: StateFlow<String> = _playlistUrl.asStateFlow()

    private val _playlistState = MutableStateFlow<UiState<PlaylistInfo>>(UiState.Idle)
    val playlistState: StateFlow<UiState<PlaylistInfo>> = _playlistState.asStateFlow()

    private val _selectedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedPlaylistIds: StateFlow<Set<String>> = _selectedPlaylistIds.asStateFlow()

    private val _batchText = MutableStateFlow("")
    val batchText: StateFlow<String> = _batchText.asStateFlow()

    private val _queueMode = MutableStateFlow(prefs.defaultMode)
    val queueMode: StateFlow<DownloadMode> = _queueMode.asStateFlow()

    private val _queueResolution = MutableStateFlow("720p")
    val queueResolution: StateFlow<String> = _queueResolution.asStateFlow()

    private val _queueItems = MutableStateFlow<List<QueueItem>>(emptyList())
    val queueItems: StateFlow<List<QueueItem>> = _queueItems.asStateFlow()

    private val _isQueueRunning = MutableStateFlow(false)
    val isQueueRunning: StateFlow<Boolean> = _isQueueRunning.asStateFlow()

    private val _queueSummary = MutableStateFlow("")
    val queueSummary: StateFlow<String> = _queueSummary.asStateFlow()

    @Volatile
    private var stopQueueRequested = false

    @Volatile
    private var activeQueueItemId: String? = null

    private val _openDownloadTabSignal = MutableStateFlow(0)
    val openDownloadTabSignal: StateFlow<Int> = _openDownloadTabSignal.asStateFlow()

    private val _openQueueTabSignal = MutableStateFlow(0)
    val openQueueTabSignal: StateFlow<Int> = _openQueueTabSignal.asStateFlow()

    val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
    val downloadStatus: StateFlow<DownloadStatus> = DownloadController.status
    val logs: StateFlow<List<LogEntry>> = DevLogger.entries

    init {
        networkMonitor.start()
        viewModelScope.launch {
            DownloadController.status.collect { status ->
                if (status is DownloadStatus.Completed) {
                    _history.value = prefs.addHistoryEntry(status.item)
                }
                val qId = activeQueueItemId
                if (qId != null) {
                    when (status) {
                        is DownloadStatus.Running -> {
                            val detail = buildString {
                                append(status.phase)
                                if (status.progressPercent >= 0) append(" • ${status.progressPercent}%")
                                if (status.detail.isNotBlank()) append(" • ${status.detail}")
                            }
                            _queueItems.value = _queueItems.value.map { item ->
                                if (item.id == qId) {
                                    item.copy(
                                        title = status.title.ifBlank { item.title },
                                        status = QueueItemStatus.DOWNLOADING,
                                        progressPercent = status.progressPercent,
                                        detail = detail,
                                    )
                                } else {
                                    item
                                }
                            }
                        }

                        is DownloadStatus.Paused -> {
                            _queueItems.value = _queueItems.value.map { item ->
                                if (item.id == qId) {
                                    item.copy(
                                        title = status.title.ifBlank { item.title },
                                        status = QueueItemStatus.PAUSED,
                                        progressPercent = status.progressPercent,
                                        detail = if (status.progressPercent >= 0) "Paused at ${status.progressPercent}%" else "Paused",
                                    )
                                } else {
                                    item
                                }
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
        DevLogger.i(TAG, "Dragon Android Stage 3 initialized.")
    }

    override fun onCleared() {
        networkMonitor.stop()
        super.onCleared()
    }

    fun updateUrlInput(value: String) {
        _urlInput.value = value
        if (_streamState.value is UiState.Success || _streamState.value is UiState.Error) {
            _streamState.value = UiState.Idle
            _selectedResolution.value = null
            _selectedAudioItag.value = null
        }
    }

    fun applySharedUrl(url: String) {
        if (url.isBlank()) return
        val lowered = url.lowercase()
        val isPlaylist = lowered.contains("/playlist") || (lowered.contains("list=") && !lowered.contains("v="))
        if (isPlaylist) {
            _playlistUrl.value = url
            _openQueueTabSignal.value += 1
            DevLogger.i(TAG, "Received shared playlist URL.")
            loadPlaylist()
        } else {
            _urlInput.value = url
            _streamState.value = UiState.Idle
            _selectedResolution.value = null
            _selectedAudioItag.value = null
            DownloadController.resetIfFinished()
            _openDownloadTabSignal.value += 1
            DevLogger.i(TAG, "Received shared URL.")
            inspectStreams()
        }
    }

    fun updateDiagnosticsUrl(value: String) {
        _diagnosticsUrlInput.value = value
    }

    fun resetSampleUrl() {
        _diagnosticsUrlInput.value = SAMPLE_VIDEO_URL
    }

    fun fillDownloadSampleUrl() {
        updateUrlInput(SAMPLE_VIDEO_URL)
    }

    fun setDownloadMode(mode: DownloadMode) {
        _downloadMode.value = mode
        prefs.defaultMode = mode
    }

    fun selectResolution(resolution: String) {
        _selectedResolution.value = resolution
    }

    fun selectAudioItag(itag: Int) {
        _selectedAudioItag.value = itag
    }

    fun setDarkTheme(enabled: Boolean) {
        _darkTheme.value = enabled
        prefs.darkTheme = enabled
    }

    fun setDeveloperMode(enabled: Boolean) {
        _developerMode.value = enabled
        prefs.developerMode = enabled
    }

    fun removeHistoryEntry(id: String) {
        _history.value = prefs.removeHistoryEntry(id)
    }

    fun clearHistory() {
        prefs.clearHistory()
        _history.value = emptyList()
    }

    fun clearLogs() {
        DevLogger.clear()
    }

    // --- Bookmarks ---
    fun toggleCurrentVideoBookmark() {
        val info = (_streamState.value as? UiState.Success)?.data ?: return
        val url = _urlInput.value.trim()
        if (url.isBlank()) return
        val existing = _bookmarks.value.any { it.url.trim() == url }
        if (existing) {
            _bookmarks.value = bookmarkStore.removeByUrl(url)
            _bookmarkSummary.value = "Removed from bookmarks."
        } else {
            val (updated, _) = bookmarkStore.addMany(listOf(url to info.title))
            _bookmarks.value = updated
            _bookmarkSummary.value = "Bookmarked \"${info.title}\"."
        }
    }

    fun bookmarkSelectedPlaylist(): Int {
        val info = (_playlistState.value as? UiState.Success)?.data ?: return 0
        val selected = _selectedPlaylistIds.value
        val pairs = info.entries
            .filter { it.videoId in selected }
            .map { it.url to it.title }
        if (pairs.isEmpty()) return 0
        val (updated, added) = bookmarkStore.addMany(pairs)
        _bookmarks.value = updated
        _bookmarkSummary.value = if (added > 0) "Bookmarked $added new video${if (added == 1) "" else "s"}." else "Selected videos are already bookmarked."
        return added
    }

    fun bookmarkWholePlaylist(): Int {
        val info = (_playlistState.value as? UiState.Success)?.data ?: return 0
        val pairs = info.entries.map { it.url to it.title }
        if (pairs.isEmpty()) return 0
        val (updated, added) = bookmarkStore.addMany(pairs)
        _bookmarks.value = updated
        _bookmarkSummary.value = if (added > 0) "Bookmarked $added new video${if (added == 1) "" else "s"}." else "All playlist videos are already bookmarked."
        return added
    }

    fun toggleBookmarkSelection(id: String) {
        val current = _selectedBookmarkIds.value
        _selectedBookmarkIds.value = if (id in current) current - id else current + id
    }

    fun selectAllBookmarks() {
        _selectedBookmarkIds.value = _bookmarks.value.map { it.id }.toSet()
    }

    fun clearBookmarkSelection() {
        _selectedBookmarkIds.value = emptySet()
    }

    fun setBookmarkMode(mode: DownloadMode) {
        _bookmarkMode.value = mode
    }

    fun setBookmarkResolution(resolution: String) {
        _bookmarkResolution.value = resolution
    }

    fun removeBookmark(id: String) {
        _bookmarks.value = bookmarkStore.removeById(id)
        _selectedBookmarkIds.value = _selectedBookmarkIds.value - id
        _bookmarkItemStatuses.value = _bookmarkItemStatuses.value - id
    }

    fun removeSelectedBookmarks() {
        if (_isBookmarkBatchRunning.value) return
        val ids = _selectedBookmarkIds.value
        if (ids.isEmpty()) return
        _bookmarks.value = bookmarkStore.removeByIds(ids)
        _selectedBookmarkIds.value = emptySet()
        _bookmarkItemStatuses.value = _bookmarkItemStatuses.value - ids
        _bookmarkSummary.value = "Removed ${ids.size} selected bookmark${if (ids.size == 1) "" else "s"}."
    }

    fun clearAllBookmarks() {
        if (_isBookmarkBatchRunning.value) return
        bookmarkStore.clearAll()
        _bookmarks.value = emptyList()
        _selectedBookmarkIds.value = emptySet()
        _bookmarkItemStatuses.value = emptyMap()
        _bookmarkSummary.value = ""
    }

    fun downloadSingleBookmark(context: Context, entry: BookmarkEntry) {
        runBookmarkDownloads(context, listOf(entry))
    }

    fun downloadSelectedBookmarks(context: Context) {
        val selected = _selectedBookmarkIds.value
        val entries = _bookmarks.value.filter { it.id in selected }
        if (entries.isEmpty()) return
        runBookmarkDownloads(context, entries)
    }

    private fun runBookmarkDownloads(context: Context, entries: List<BookmarkEntry>) {
        if (_isBookmarkBatchRunning.value || _isQueueRunning.value) return
        val appCtx = context.applicationContext
        val mode = _bookmarkMode.value
        val res = _bookmarkResolution.value
        stopBookmarkBatchRequested = false
        _isBookmarkBatchRunning.value = true

        viewModelScope.launch {
            var completed = 0
            var failed = 0
            for (entry in entries) {
                if (stopBookmarkBatchRequested) break
                _activeBookmarkId.value = entry.id
                _bookmarkItemStatuses.value = _bookmarkItemStatuses.value + (entry.id to "Starting…")
                DownloadController.update(DownloadStatus.Idle)

                DownloadForegroundService.startDownload(
                    context = appCtx,
                    url = entry.url,
                    mode = mode,
                    resolution = res,
                    itag = 0,
                    titleHint = entry.title,
                )

                val terminal = DownloadController.status.first { status ->
                    status is DownloadStatus.Completed ||
                        status is DownloadStatus.Failed ||
                        status is DownloadStatus.Cancelled
                }

                when (terminal) {
                    is DownloadStatus.Completed -> {
                        completed++
                        _bookmarkItemStatuses.value = _bookmarkItemStatuses.value + (entry.id to "Saved to ${terminal.item.locationLabel}")
                    }
                    is DownloadStatus.Failed -> {
                        failed++
                        _bookmarkItemStatuses.value = _bookmarkItemStatuses.value + (entry.id to "Failed")
                    }
                    is DownloadStatus.Cancelled -> {
                        stopBookmarkBatchRequested = true
                        _bookmarkItemStatuses.value = _bookmarkItemStatuses.value + (entry.id to "Cancelled")
                    }
                    else -> Unit
                }
            }
            _activeBookmarkId.value = null
            _isBookmarkBatchRunning.value = false
            _bookmarkSummary.value = when {
                stopBookmarkBatchRequested -> "Stopped ($completed saved, $failed failed)."
                else -> "Done: $completed saved, $failed failed."
            }
        }
    }

    fun stopBookmarkDownloads(context: Context) {
        stopBookmarkBatchRequested = true
        DownloadForegroundService.cancelDownload(context.applicationContext)
    }

    // --- Stage 4: Playlist & Batch Queue ---
    fun updatePlaylistUrl(value: String) {
        _playlistUrl.value = value
    }

    fun loadPlaylist() {
        val url = _playlistUrl.value.trim()
        if (url.isBlank() || _playlistState.value is UiState.Loading) return
        viewModelScope.launch {
            _playlistState.value = UiState.Loading("Loading playlist…")
            when (val result = pythonEngine.fetchPlaylist(url)) {
                is BridgeResult.Success -> {
                    _selectedPlaylistIds.value = result.data.entries.map { it.videoId }.toSet()
                    _playlistState.value = UiState.Success(result.data)
                }

                is BridgeResult.Failure -> _playlistState.value = UiState.Error(result.error)
            }
        }
    }

    fun togglePlaylistEntry(videoId: String) {
        val current = _selectedPlaylistIds.value
        _selectedPlaylistIds.value = if (videoId in current) current - videoId else current + videoId
    }

    fun selectAllPlaylist() {
        val info = (_playlistState.value as? UiState.Success)?.data ?: return
        _selectedPlaylistIds.value = info.entries.map { it.videoId }.toSet()
    }

    fun clearPlaylistSelection() {
        _selectedPlaylistIds.value = emptySet()
    }

    fun addSelectedPlaylistToQueue() {
        val info = (_playlistState.value as? UiState.Success)?.data ?: return
        val selected = _selectedPlaylistIds.value
        val mode = _queueMode.value
        val res = _queueResolution.value
        val newItems = info.entries
            .filter { it.videoId in selected }
            .map { entry ->
                QueueItem(
                    id = UUID.randomUUID().toString(),
                    url = entry.url,
                    title = entry.title,
                    mode = mode,
                    resolution = res,
                )
            }
        if (newItems.isNotEmpty()) {
            _queueItems.value = _queueItems.value + newItems
            _queueSummary.value = "Added ${newItems.size} from playlist."
        }
    }

    fun updateBatchText(value: String) {
        _batchText.value = value
    }

    fun addBatchLinksToQueue() {
        val urls = _batchText.value
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()
            .toList()
        if (urls.isEmpty()) return
        val mode = _queueMode.value
        val res = _queueResolution.value
        val newItems = urls.mapIndexed { idx, url ->
            QueueItem(
                id = UUID.randomUUID().toString(),
                url = url,
                title = "Batch item ${idx + 1}",
                mode = mode,
                resolution = res,
            )
        }
        _queueItems.value = _queueItems.value + newItems
        _batchText.value = ""
        _queueSummary.value = "Added ${newItems.size} link${if (newItems.size == 1) "" else "s"}."
    }

    fun setQueueMode(mode: DownloadMode) {
        _queueMode.value = mode
    }

    fun setQueueResolution(resolution: String) {
        _queueResolution.value = resolution
    }

    fun removeQueueItem(id: String) {
        _queueItems.value = _queueItems.value.filterNot { it.id == id }
    }

    fun clearQueue() {
        if (_isQueueRunning.value) return
        _queueItems.value = emptyList()
        _queueSummary.value = ""
    }

    fun startQueue(context: Context) {
        if (_isQueueRunning.value) return
        val appCtx = context.applicationContext
        stopQueueRequested = false
        _isQueueRunning.value = true

        viewModelScope.launch {
            var completedCount = 0
            var failedCount = 0

            while (!stopQueueRequested) {
                val next = _queueItems.value.firstOrNull { it.status == QueueItemStatus.PENDING } ?: break
                activeQueueItemId = next.id
                updateQueueItem(next.id, QueueItemStatus.DOWNLOADING, "Starting…", -1)
                DownloadController.update(DownloadStatus.Idle)

                DownloadForegroundService.startDownload(
                    context = appCtx,
                    url = next.url,
                    mode = next.mode,
                    resolution = next.resolution,
                    itag = 0,
                    titleHint = next.title,
                )

                val terminal = DownloadController.status.first { status ->
                    status is DownloadStatus.Completed ||
                        status is DownloadStatus.Failed ||
                        status is DownloadStatus.Cancelled
                }

                when (terminal) {
                    is DownloadStatus.Completed -> {
                        completedCount++
                        updateQueueItem(
                            next.id,
                            QueueItemStatus.COMPLETED,
                            "Saved to ${terminal.item.locationLabel}",
                            100,
                            titleOverride = terminal.item.title,
                        )
                    }

                    is DownloadStatus.Failed -> {
                        failedCount++
                        updateQueueItem(next.id, QueueItemStatus.FAILED, terminal.error.userMessage, -1)
                    }

                    is DownloadStatus.Cancelled -> {
                        stopQueueRequested = true
                        updateQueueItem(next.id, QueueItemStatus.PENDING, "Stopped", -1)
                    }

                    else -> Unit
                }
                activeQueueItemId = null
            }

            activeQueueItemId = null
            _isQueueRunning.value = false
            _queueSummary.value = when {
                stopQueueRequested -> "Queue stopped ($completedCount saved, $failedCount failed)."
                else -> "Finished: $completedCount saved, $failedCount failed."
            }
        }
    }

    fun stopQueue(context: Context) {
        stopQueueRequested = true
        activeQueueItemId = null
        DownloadForegroundService.cancelDownload(context.applicationContext)
    }

    private fun updateQueueItem(
        id: String,
        status: QueueItemStatus,
        detail: String,
        progressPercent: Int = -1,
        titleOverride: String? = null,
    ) {
        _queueItems.value = _queueItems.value.map { item ->
            if (item.id == id) {
                item.copy(
                    title = titleOverride?.ifBlank { item.title } ?: item.title,
                    status = status,
                    progressPercent = progressPercent,
                    detail = detail,
                )
            } else {
                item
            }
        }
    }

    fun dismissDownloadResult() {
        DownloadController.resetIfFinished()
    }

    fun inspectStreams() {
        val url = _urlInput.value.trim()
        if (url.isBlank() || _streamState.value is UiState.Loading) return
        viewModelScope.launch {
            _streamState.value = UiState.Loading("Fetching available qualities…")
            when (val result = pythonEngine.inspectStreams(url)) {
                is BridgeResult.Success -> {
                    val info = result.data
                    _selectedResolution.value =
                        info.videoOptions.firstOrNull { it.resolution == "720p" }?.resolution
                            ?: info.videoOptions.firstOrNull()?.resolution
                    _selectedAudioItag.value = info.audioOptions.firstOrNull()?.itag
                    _streamState.value = UiState.Success(info)
                }

                is BridgeResult.Failure -> _streamState.value = UiState.Error(result.error)
            }
        }
    }

    fun startDownload(context: Context) {
        val url = _urlInput.value.trim()
        if (url.isBlank()) return
        val info = (_streamState.value as? UiState.Success)?.data
        val mode = _downloadMode.value
        val res = _selectedResolution.value ?: "720p"
        val itag = _selectedAudioItag.value ?: 0
        DownloadForegroundService.startDownload(
            context = context.applicationContext,
            url = url,
            mode = mode,
            resolution = res,
            itag = itag,
            titleHint = info?.title.orEmpty(),
        )
    }

    fun pauseDownload(context: Context) {
        DownloadForegroundService.pauseDownload(context.applicationContext)
    }

    fun resumeDownload(context: Context) {
        val pausedQueueItem = _queueItems.value.firstOrNull { it.status == QueueItemStatus.PAUSED }
        val activeBm = _activeBookmarkId.value?.let { id -> _bookmarks.value.firstOrNull { it.id == id } }
        val fallback = pausedQueueItem?.let {
            ActiveJobParams(
                jobId = it.id,
                url = it.url,
                mode = it.mode,
                resolution = it.resolution,
                itag = 0,
                titleHint = it.title,
            )
        } ?: activeBm?.let {
            ActiveJobParams(
                jobId = it.id,
                url = it.url,
                mode = _bookmarkMode.value,
                resolution = _bookmarkResolution.value,
                itag = 0,
                titleHint = it.title,
            )
        }
        DownloadForegroundService.resumeDownload(context.applicationContext, fallback = fallback)
    }

    fun cancelDownload(context: Context) {
        DownloadForegroundService.cancelDownload(context.applicationContext)
    }

    fun runPythonPing() {
        if (_pythonState.value is UiState.Loading) return
        viewModelScope.launch {
            _pythonState.value = UiState.Loading("Starting Python runtime…")
            when (val result = pythonEngine.ping()) {
                is BridgeResult.Success -> _pythonState.value = UiState.Success(result.data)
                is BridgeResult.Failure -> _pythonState.value = UiState.Error(result.error)
            }
        }
    }

    fun fetchVideoMetadata() {
        if (_metadataState.value is UiState.Loading) return
        val url = _diagnosticsUrlInput.value.trim()
        viewModelScope.launch {
            _metadataState.value = UiState.Loading("Contacting YouTube via pytubefix…")
            when (val result = pythonEngine.fetchMetadata(url)) {
                is BridgeResult.Success -> _metadataState.value = UiState.Success(result.data)
                is BridgeResult.Failure -> _metadataState.value = UiState.Error(result.error)
            }
        }
    }

    companion object {
        private const val TAG = "DragonViewModel"
        const val SAMPLE_VIDEO_URL = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
    }
}
