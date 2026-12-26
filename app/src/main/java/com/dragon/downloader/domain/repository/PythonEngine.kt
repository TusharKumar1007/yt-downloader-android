package com.dragon.downloader.domain.repository

import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PlaylistInfo
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.RawDownloadOutput
import com.dragon.downloader.domain.model.StreamInfo
import com.dragon.downloader.domain.model.VideoMetadata

fun interface DownloadProgressListener {
    fun onProgress(phase: String, doneBytes: Long, totalBytes: Long, detail: String)
}

interface PythonEngine {
    suspend fun ping(): BridgeResult<PythonStatus>
    suspend fun fetchMetadata(videoUrl: String): BridgeResult<VideoMetadata>
    suspend fun fetchPlaylist(playlistUrl: String): BridgeResult<PlaylistInfo>
    suspend fun inspectStreams(videoUrl: String): BridgeResult<StreamInfo>
    suspend fun downloadVideo(
        videoUrl: String,
        resolution: String,
        outputDir: String,
        listener: DownloadProgressListener,
    ): BridgeResult<RawDownloadOutput>
    suspend fun downloadAudio(
        videoUrl: String,
        itag: Int,
        outputDir: String,
        listener: DownloadProgressListener,
    ): BridgeResult<RawDownloadOutput>
    fun pauseActive()
    fun cancelActive()
}
