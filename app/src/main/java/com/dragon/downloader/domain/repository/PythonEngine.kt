package com.dragon.downloader.domain.repository

import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.VideoMetadata

interface PythonEngine {
    suspend fun ping(): BridgeResult<PythonStatus>
    suspend fun fetchMetadata(videoUrl: String): BridgeResult<VideoMetadata>
}
