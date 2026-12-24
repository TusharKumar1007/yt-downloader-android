package com.dragon.downloader.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dragon.downloader.bridge.ChaquopyPythonEngine
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.LogEntry
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.UiState
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.repository.PythonEngine
import com.dragon.downloader.logging.DevLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(
    application: Application,
) : AndroidViewModel(application) {

    private val pythonEngine: PythonEngine = ChaquopyPythonEngine(application.applicationContext)

    private val _pythonState = MutableStateFlow<UiState<PythonStatus>>(UiState.Idle)
    val pythonState: StateFlow<UiState<PythonStatus>> = _pythonState.asStateFlow()

    private val _metadataState = MutableStateFlow<UiState<VideoMetadata>>(UiState.Idle)
    val metadataState: StateFlow<UiState<VideoMetadata>> = _metadataState.asStateFlow()

    private val _urlInput = MutableStateFlow(SAMPLE_VIDEO_URL)
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _darkTheme = MutableStateFlow(true)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val _developerMode = MutableStateFlow(false)
    val developerMode: StateFlow<Boolean> = _developerMode.asStateFlow()

    val logs: StateFlow<List<LogEntry>> = DevLogger.entries

    init {
        DevLogger.i(TAG, "Dragon Android Stage 1 initialized.")
    }

    fun updateUrlInput(value: String) {
        _urlInput.value = value
    }

    fun resetSampleUrl() {
        _urlInput.value = SAMPLE_VIDEO_URL
    }

    fun setDarkTheme(enabled: Boolean) {
        _darkTheme.value = enabled
    }

    fun setDeveloperMode(enabled: Boolean) {
        _developerMode.value = enabled
    }

    fun clearLogs() {
        DevLogger.clear()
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
        val url = _urlInput.value.trim()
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
        // Publicly accessible YouTube video ("Me at the zoo") for Stage 1 smoke testing.
        const val SAMPLE_VIDEO_URL = "https://www.youtube.com/watch?v=jNQXAC9IVRw"
    }
}
