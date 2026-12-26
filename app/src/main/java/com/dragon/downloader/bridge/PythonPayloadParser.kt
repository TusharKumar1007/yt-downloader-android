package com.dragon.downloader.bridge

import com.dragon.downloader.domain.model.AppError
import com.dragon.downloader.domain.model.AudioStreamOption
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.PlaylistEntry
import com.dragon.downloader.domain.model.PlaylistInfo
import com.dragon.downloader.domain.model.PythonStatus
import com.dragon.downloader.domain.model.RawDownloadOutput
import com.dragon.downloader.domain.model.StreamInfo
import com.dragon.downloader.domain.model.VideoMetadata
import com.dragon.downloader.domain.model.VideoStreamOption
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

    fun parsePlaylist(rawJson: String): BridgeResult<PlaylistInfo> {
        return try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                return BridgeResult.Failure(parseError(json))
            }
            val entries = buildList {
                val arr = json.optJSONArray("entries") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val url = o.optString("url")
                    if (url.isNotBlank()) {
                        add(
                            PlaylistEntry(
                                videoId = o.optString("video_id", ""),
                                url = url,
                                title = o.optString("title", url),
                            )
                        )
                    }
                }
            }
            BridgeResult.Success(
                PlaylistInfo(
                    playlistId = json.optString("playlist_id", ""),
                    title = json.optString("title", "YouTube Playlist"),
                    entries = entries,
                )
            )
        } catch (exc: Exception) {
            BridgeResult.Failure(
                AppError(
                    userMessage = "Could not parse playlist response.",
                    errorType = exc::class.java.simpleName,
                    techDetails = rawJson,
                )
            )
        }
    }

    fun parseStreamInfo(rawJson: String): BridgeResult<StreamInfo> {
        return try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                return BridgeResult.Failure(parseError(json))
            }
            val videos = buildList {
                val arr = json.optJSONArray("video_options") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        VideoStreamOption(
                            itag = o.optInt("itag", 0),
                            resolution = o.optString("resolution", ""),
                            fps = o.optInt("fps", 0),
                            sizeBytes = o.optLong("size_bytes", 0L),
                            progressive = o.optBoolean("progressive", false),
                            mime = o.optString("mime", "video/mp4"),
                        )
                    )
                }
            }
            val audios = buildList {
                val arr = json.optJSONArray("audio_options") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        AudioStreamOption(
                            itag = o.optInt("itag", 0),
                            abr = o.optString("abr", ""),
                            codec = o.optString("codec", "mp4a"),
                            sizeBytes = o.optLong("size_bytes", 0L),
                            ext = o.optString("ext", "m4a"),
                        )
                    )
                }
            }
            BridgeResult.Success(
                StreamInfo(
                    videoId = json.optString("video_id", ""),
                    title = json.optString("title", "Untitled"),
                    author = json.optString("author", "Unknown channel"),
                    lengthSeconds = json.optInt("length_seconds", 0),
                    views = json.optLong("views", 0L),
                    thumbnailUrl = json.optString("thumbnail_url", ""),
                    clientUsed = json.optString("client_used", "default"),
                    videoOptions = videos,
                    audioOptions = audios,
                )
            )
        } catch (exc: Exception) {
            BridgeResult.Failure(
                AppError(
                    userMessage = "Could not parse available stream options.",
                    errorType = exc::class.java.simpleName,
                    techDetails = rawJson,
                )
            )
        }
    }

    fun parseRawDownload(rawJson: String): BridgeResult<RawDownloadOutput> {
        return try {
            val json = JSONObject(rawJson)
            if (!json.optBoolean("ok", false)) {
                return BridgeResult.Failure(parseError(json))
            }
            BridgeResult.Success(
                RawDownloadOutput(
                    mode = json.optString("mode", "direct"),
                    title = json.optString("title", "media"),
                    resolution = json.optString("resolution", ""),
                    videoPath = json.optString("video_path", ""),
                    audioPath = json.optString("audio_path", ""),
                    outputName = json.optString("output_name", "media"),
                    ext = json.optString("ext", "mp4"),
                    clientUsed = json.optString("client_used", "default"),
                )
            )
        } catch (exc: Exception) {
            BridgeResult.Failure(
                AppError(
                    userMessage = "Could not read download result from Python.",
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
