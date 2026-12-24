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
