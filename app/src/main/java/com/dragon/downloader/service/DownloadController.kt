package com.dragon.downloader.service

import com.dragon.downloader.domain.model.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide download status holder shared between ForegroundService and ViewModels. */
object DownloadController {
    private val _status = MutableStateFlow<DownloadStatus>(DownloadStatus.Idle)
    val status: StateFlow<DownloadStatus> = _status.asStateFlow()

    fun update(newStatus: DownloadStatus) {
        _status.value = newStatus
    }

    fun resetIfFinished() {
        val current = _status.value
        if (current !is DownloadStatus.Running) {
            _status.value = DownloadStatus.Idle
        }
    }
}
