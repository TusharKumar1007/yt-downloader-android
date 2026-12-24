package com.dragon.downloader.bridge

import com.dragon.downloader.domain.model.AppError
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.VideoMetadata
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin JSON parser for `android_adapter.py` responses.
 * Kept separate from Chaquopy APIs so it can be unit-tested on the JVM.
 */
object PythonPayloadParser {

    fun parsePing(rawJson: String): BridgeResult<PythonStatus> {
        return try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                return BridgeResult.Failure(parseError(json))
            }
            BridgeResult.Success(
                PythonStatus(
                    pythonVersion = json.optString("python_version", "unknown"),
                    platform = json.optString("platform", "unknown"),
                    pytubefixVersion = json.optString("pytubefix_version", "unknown"),
                    message = json.optString("message", "Python runtime ready."),
                )
            )
        } catch (exc: Exception) {
            BridgeResult.Failure(
                AppError(
                    userMessage = "Received an unexpected response from the Python engine.",
                    errorType = exc::class.java.simpleName,
                    techDetails = rawJson,
                )
            )
        }
    }

    fun parseMetadata(rawJson: String): BridgeResult<VideoMetadata> {
        return try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                return BridgeResult.Failure(parseError(json))
            }
            BridgeResult.Success(
                VideoMetadata(
                    videoId = json.optString("video_id", ""),
                    title = json.optString("title", "Untitled"),
                    author = json.optString("author", "Unknown channel"),
                    lengthSeconds = json.optInt("length_seconds", 0),
                    views = json.optLong("views", 0L),
                    thumbnailUrl = json.optString("thumbnail_url", ""),
                    clientUsed = json.optString("client_used", "default"),
                    videoResolutions = json.optJSONArray("video_resolutions").toStringList(),
                    audioBitrates = json.optJSONArray("audio_bitrates").toStringList(),
                    streamCount = json.optInt("stream_count", 0),
                    attempts = json.optJSONArray("attempts").toStringList(),
                )
            )
        } catch (exc: Exception) {
            BridgeResult.Failure(
                AppError(
                    userMessage = "Could not read video metadata response.",
                    errorType = exc::class.java.simpleName,
                    techDetails = rawJson,
                )
            )
        }
    }

    private fun parseError(json: JSONObject): AppError = AppError(
        userMessage = json.optString("user_message", "Something went wrong."),
        errorType = json.optString("error_type", "PythonError"),
        techDetails = json.optString("tech_details", ""),
    )

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return List(length()) { index -> optString(index, "") }.filter { it.isNotBlank() }
    }
}
