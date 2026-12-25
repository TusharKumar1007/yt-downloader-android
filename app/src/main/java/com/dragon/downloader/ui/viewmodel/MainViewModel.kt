package com.dragon.downloader.ui.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dragon.downloader.bridge.ChaquopyPythonEngine
import com.dragon.downloader.data.AppPreferences
import com.dragon.downloader.data.NetworkMonitor
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.DownloadStatus
import com.dragon.downloader.domain.model.HistoryEntry
import com.dragon.downloader.domain.model.LogEntry
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.StreamInfo
import com.dragon.downloader.domain.model.UiState
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.repository.PythonEngine
import com.dragon.downloader.logging.DevLogger
import com.dragon.downloader.service.DownloadController
import com.dragon.downloader.service.DownloadForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val prefs = AppPreferences(application.applicationContext)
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

    private val _openDownloadTabSignal = MutableStateFlow(0)
    val openDownloadTabSignal: StateFlow<Int> = _openDownloadTabSignal.asStateFlow()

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
        _urlInput.value = url
        _streamState.value = UiState.Idle
        _selectedResolution.value = null
        _selectedAudioItag.value = null
        DownloadController.resetIfFinished()
        _openDownloadTabSignal.value += 1
        DevLogger.i(TAG, "Received shared URL.")
        inspectStreams()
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
        DownloadForegroundService.resumeDownload(context.applicationContext)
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
