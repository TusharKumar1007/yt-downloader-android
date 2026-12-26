package com.dragon.downloader.domain.model

data class PythonStatus(
    val pythonVersion: String,
    val platform: String,
    val pytubefixVersion: String,
    val message: String,
)

data class VideoMetadata(
    val videoId: String,
    val title: String,
    val author: String,
    val lengthSeconds: Int,
    val views: Long,
    val thumbnailUrl: String,
    val clientUsed: String,
    val videoResolutions: List<String>,
    val audioBitrates: List<String>,
    val streamCount: Int,
    val attempts: List<String>,
)

data class VideoStreamOption(
    val itag: Int,
    val resolution: String,
    val fps: Int,
    val sizeBytes: Long,
    val progressive: Boolean,
    val mime: String,
)

data class AudioStreamOption(
    val itag: Int,
    val abr: String,
    val codec: String,
    val sizeBytes: Long,
    val ext: String,
)

data class StreamInfo(
    val videoId: String,
    val title: String,
    val author: String,
    val lengthSeconds: Int,
    val views: Long,
    val thumbnailUrl: String,
    val clientUsed: String,
    val videoOptions: List<VideoStreamOption>,
    val audioOptions: List<AudioStreamOption>,
)

data class RawDownloadOutput(
    val mode: String, // "mux" or "direct"
    val title: String,
    val resolution: String,
    val videoPath: String,
    val audioPath: String,
    val outputName: String,
    val ext: String,
    val clientUsed: String,
)

data class CompletedDownload(
    val title: String,
    val displayName: String,
    val qualityLabel: String,
    val contentUri: String,
    val mimeType: String,
    val locationLabel: String,
)

data class HistoryEntry(
    val id: String,
    val title: String,
    val displayName: String,
    val qualityLabel: String,
    val contentUri: String,
    val mimeType: String,
    val locationLabel: String,
    val timestampMs: Long,
)

data class PlaylistEntry(
    val videoId: String,
    val url: String,
    val title: String,
)

data class PlaylistInfo(
    val playlistId: String,
    val title: String,
    val entries: List<PlaylistEntry>,
)

enum class QueueItemStatus { PENDING, DOWNLOADING, PAUSED, COMPLETED, FAILED }

data class QueueItem(
    val id: String,
    val url: String,
    val title: String,
    val mode: DownloadMode,
    val resolution: String,
    val status: QueueItemStatus = QueueItemStatus.PENDING,
    val progressPercent: Int = -1,
    val detail: String = "",
)

data class BookmarkEntry(
    val id: String,
    val url: String,
    val title: String,
    val savedAtMs: Long,
)

enum class DownloadMode { VIDEO, AUDIO }

sealed interface DownloadStatus {
    data object Idle : DownloadStatus
    data class Running(
        val phase: String,
        val progressPercent: Int, // -1 for indeterminate
        val detail: String,
        val title: String = "",
        val canPause: Boolean = false,
    ) : DownloadStatus
    data class Paused(
        val phase: String,
        val progressPercent: Int,
        val detail: String,
        val title: String = "",
    ) : DownloadStatus
    data class Completed(val item: CompletedDownload) : DownloadStatus
    data class Cancelled(val message: String = "Download cancelled.") : DownloadStatus
    data class Failed(val error: AppError) : DownloadStatus
}

data class AppError(
    val userMessage: String,
    val errorType: String,
    val techDetails: String = "",
)

sealed interface BridgeResult<out T> {
    data class Success<T>(val data: T) : BridgeResult<T>
    data class Failure(val error: AppError) : BridgeResult<Nothing>
}

sealed interface UiState<out T> {
    data object Idle : UiState<Nothing>
    data class Loading(val message: String) : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val error: AppError) : UiState<Nothing>
}

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
)
