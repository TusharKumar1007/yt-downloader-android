package com.dragon.downloader.bridge

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.dragon.downloader.domain.model.AppError
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PlaylistInfo
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.RawDownloadOutput
import com.dragon.downloader.domain.model.StreamInfo
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.repository.DownloadProgressListener
import com.dragon.downloader.domain.repository.PythonEngine
import com.dragon.downloader.logging.DevLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Callback object passed into Chaquopy Python download functions. */
class ProgressBridgeCallback(
    private val listener: DownloadProgressListener,
) {
    @Suppress("unused")
    fun onProgress(phase: String, doneBytes: Long, totalBytes: Long, detail: String) {
        listener.onProgress(phase, doneBytes, totalBytes, detail)
    }
}

class ChaquopyPythonEngine(
    private val appContext: Context,
) : PythonEngine {

    private val initMutex = Mutex()
    private val downloadMutex = Mutex()

    @Volatile
    private var adapterModule: PyObject? = null

    private suspend fun getAdapter(): BridgeResult<PyObject> = initMutex.withLock {
        adapterModule?.let { return BridgeResult.Success(it) }
        return try {
            if (!Python.isStarted()) {
                DevLogger.i(TAG, "Starting Chaquopy Python runtime…")
                Python.start(AndroidPlatform(appContext))
                DevLogger.i(TAG, "Chaquopy Python runtime started.")
            }
            val module = Python.getInstance().getModule("android_adapter")
            adapterModule = module
            BridgeResult.Success(module)
        } catch (exc: Exception) {
            DevLogger.e(TAG, "Failed to initialize Python runtime", exc)
            BridgeResult.Failure(
                AppError(
                    userMessage = "Could not start the embedded Python engine on this device.",
                    errorType = exc::class.java.simpleName,
                    techDetails = exc.stackTraceToString(),
                )
            )
        }
    }

    override suspend fun ping(): BridgeResult<PythonStatus> = withContext(Dispatchers.IO) {
        val adapter = when (val result = getAdapter()) {
            is BridgeResult.Success -> result.data
            is BridgeResult.Failure -> return@withContext result
        }
        return@withContext try {
            DevLogger.d(TAG, "Invoking android_adapter.ping()")
            val raw = adapter.callAttr("ping").toString()
            PythonPayloadParser.parsePing(raw).also { parsed ->
                when (parsed) {
                    is BridgeResult.Success ->
                        DevLogger.i(TAG, "Python ${parsed.data.pythonVersion}, pytubefix ${parsed.data.pytubefixVersion}")
                    is BridgeResult.Failure ->
                        DevLogger.w(TAG, "Ping failed (${parsed.error.errorType})")
                }
            }
        } catch (exc: Exception) {
            DevLogger.e(TAG, "Exception during ping()", exc)
            BridgeResult.Failure(
                AppError(
                    userMessage = "Unable to communicate with the Python engine.",
                    errorType = exc::class.java.simpleName,
                    techDetails = exc.stackTraceToString(),
                )
            )
        }
    }

    override suspend fun fetchMetadata(videoUrl: String): BridgeResult<VideoMetadata> =
        withContext(Dispatchers.IO) {
            val adapter = when (val result = getAdapter()) {
                is BridgeResult.Success -> result.data
                is BridgeResult.Failure -> return@withContext result
            }
            return@withContext try {
                DevLogger.i(TAG, "Fetching metadata via pytubefix…")
                val raw = adapter.callAttr("fetch_metadata", videoUrl).toString()
                PythonPayloadParser.parseMetadata(raw).also { parsed ->
                    when (parsed) {
                        is BridgeResult.Success -> DevLogger.i(
                            TAG,
                            "Metadata OK via '${parsed.data.clientUsed}': ${parsed.data.title}"
                        )
                        is BridgeResult.Failure -> DevLogger.w(
                            TAG,
                            "Metadata failed (${parsed.error.errorType}): ${parsed.error.userMessage}"
                        )
                    }
                }
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Exception during fetchMetadata()", exc)
                BridgeResult.Failure(
                    AppError(
                        userMessage = "Something went wrong while fetching video metadata.",
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                )
            }
        }

    override suspend fun fetchPlaylist(playlistUrl: String): BridgeResult<PlaylistInfo> =
        withContext(Dispatchers.IO) {
            val adapter = when (val result = getAdapter()) {
                is BridgeResult.Success -> result.data
                is BridgeResult.Failure -> return@withContext result
            }
            return@withContext try {
                DevLogger.i(TAG, "Loading playlist entries…")
                val raw = adapter.callAttr("fetch_playlist_entries", playlistUrl).toString()
                PythonPayloadParser.parsePlaylist(raw).also { parsed ->
                    when (parsed) {
                        is BridgeResult.Success -> DevLogger.i(
                            TAG,
                            "Loaded playlist '${parsed.data.title}' (${parsed.data.entries.size} videos)"
                        )
                        is BridgeResult.Failure -> DevLogger.w(
                            TAG,
                            "Playlist failed (${parsed.error.errorType}): ${parsed.error.userMessage}"
                        )
                    }
                }
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Exception during fetchPlaylist()", exc)
                BridgeResult.Failure(
                    AppError(
                        userMessage = "Could not load playlist entries.",
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                )
            }
        }

    override suspend fun inspectStreams(videoUrl: String): BridgeResult<StreamInfo> =
        withContext(Dispatchers.IO) {
            val adapter = when (val result = getAdapter()) {
                is BridgeResult.Success -> result.data
                is BridgeResult.Failure -> return@withContext result
            }
            return@withContext try {
                DevLogger.i(TAG, "Inspecting streams…")
                val raw = adapter.callAttr("inspect_streams", videoUrl).toString()
                PythonPayloadParser.parseStreamInfo(raw).also { parsed ->
                    when (parsed) {
                        is BridgeResult.Success -> DevLogger.i(
                            TAG,
                            "Found ${parsed.data.videoOptions.size} video, ${parsed.data.audioOptions.size} audio options (${parsed.data.clientUsed})"
                        )
                        is BridgeResult.Failure -> DevLogger.w(
                            TAG,
                            "Inspect failed (${parsed.error.errorType}): ${parsed.error.userMessage}"
                        )
                    }
                }
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Exception during inspectStreams()", exc)
                BridgeResult.Failure(
                    AppError(
                        userMessage = "Could not inspect available qualities.",
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                )
            }
        }

    override suspend fun downloadVideo(
        videoUrl: String,
        resolution: String,
        outputDir: String,
        listener: DownloadProgressListener,
    ): BridgeResult<RawDownloadOutput> = withContext(Dispatchers.IO) {
        val adapter = when (val result = getAdapter()) {
            is BridgeResult.Success -> result.data
            is BridgeResult.Failure -> return@withContext result
        }
        downloadMutex.withLock {
            try {
                DevLogger.i(TAG, "Downloading video ($resolution)…")
                val cb = ProgressBridgeCallback(listener)
                val raw = adapter.callAttr("download_video", videoUrl, resolution, outputDir, cb).toString()
                PythonPayloadParser.parseRawDownload(raw)
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Exception during downloadVideo()", exc)
                BridgeResult.Failure(
                    AppError(
                        userMessage = "Video download failed unexpectedly.",
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                )
            }
        }
    }

    override suspend fun downloadAudio(
        videoUrl: String,
        itag: Int,
        outputDir: String,
        listener: DownloadProgressListener,
    ): BridgeResult<RawDownloadOutput> = withContext(Dispatchers.IO) {
        val adapter = when (val result = getAdapter()) {
            is BridgeResult.Success -> result.data
            is BridgeResult.Failure -> return@withContext result
        }
        downloadMutex.withLock {
            try {
                DevLogger.i(TAG, "Downloading audio (itag=$itag)…")
                val cb = ProgressBridgeCallback(listener)
                val raw = adapter.callAttr("download_audio", videoUrl, itag, outputDir, cb).toString()
                PythonPayloadParser.parseRawDownload(raw)
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Exception during downloadAudio()", exc)
                BridgeResult.Failure(
                    AppError(
                        userMessage = "Audio download failed unexpectedly.",
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                )
            }
        }
    }

    override fun pauseActive() {
        try {
            val module = adapterModule ?: if (Python.isStarted()) {
                Python.getInstance().getModule("android_adapter").also { adapterModule = it }
            } else {
                null
            }
            if (module == null) {
                DevLogger.w(TAG, "pauseActive(): Python not started yet.")
                return
            }
            module.callAttr("pause_active")
            DevLogger.i(TAG, "Sent pause signal to Python engine.")
        } catch (exc: Exception) {
            DevLogger.w(TAG, "Failed to signal Python pause: ${exc.message}")
        }
    }

    override fun cancelActive() {
        try {
            val module = adapterModule ?: if (Python.isStarted()) {
                Python.getInstance().getModule("android_adapter").also { adapterModule = it }
            } else {
                null
            }
            if (module == null) {
                DevLogger.w(TAG, "cancelActive(): Python not started yet.")
                return
            }
            module.callAttr("cancel_active")
            DevLogger.i(TAG, "Sent cancel signal to Python engine.")
        } catch (exc: Exception) {
            DevLogger.w(TAG, "Failed to signal Python cancel: ${exc.message}")
        }
    }

    companion object {
        private const val TAG = "DragonPythonBridge"
    }
}
