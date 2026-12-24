package com.dragon.downloader.bridge

import android.content.Context
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.dragon.downloader.domain.model.AppError
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.repository.PythonEngine
import com.dragon.downloader.logging.DevLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ChaquopyPythonEngine(
    private val appContext: Context,
) : PythonEngine {

    private val initMutex = Mutex()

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
            val parsed = PythonPayloadParser.parsePing(raw)
            when (parsed) {
                is BridgeResult.Success ->
                    DevLogger.i(TAG, "Python ready: ${parsed.data.pythonVersion}, pytubefix ${parsed.data.pytubefixVersion}")
                is BridgeResult.Failure ->
                    DevLogger.w(TAG, "Ping failed (${parsed.error.errorType}): ${parsed.error.userMessage}")
            }
            parsed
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
                val parsed = PythonPayloadParser.parseMetadata(raw)
                when (parsed) {
                    is BridgeResult.Success -> DevLogger.i(
                        TAG,
                        "Metadata OK via '${parsed.data.clientUsed}': ${parsed.data.title} (${parsed.data.streamCount} streams)"
                    )
                    is BridgeResult.Failure -> DevLogger.w(
                        TAG,
                        "Metadata failed (${parsed.error.errorType}): ${parsed.error.userMessage}"
                    )
                }
                parsed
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

    companion object {
        private const val TAG = "DragonPythonBridge"
    }
}
