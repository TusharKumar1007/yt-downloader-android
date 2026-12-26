package com.dragon.downloader.service

import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ActiveJobParams(
    val jobId: String,
    val url: String,
    val mode: DownloadMode,
    val resolution: String,
    val itag: Int,
    val titleHint: String,
)

/** Process-wide download status holder shared between ForegroundService and ViewModels. */
object DownloadController {
    private val _status = MutableStateFlow<DownloadStatus>(DownloadStatus.Idle)
    val status: StateFlow<DownloadStatus> = _status.asStateFlow()

    @Volatile
    var pausedJob: ActiveJobParams? = null

    @Volatile
    var lastProgressPercent: Int = -1

    fun update(newStatus: DownloadStatus) {
        if (newStatus is DownloadStatus.Running && newStatus.progressPercent >= 0) {
            lastProgressPercent = newStatus.progressPercent
        }
        _status.value = newStatus
    }

    fun resetIfFinished() {
        val current = _status.value
        if (current !is DownloadStatus.Running && current !is DownloadStatus.Paused) {
            _status.value = DownloadStatus.Idle
        }
    }
}
