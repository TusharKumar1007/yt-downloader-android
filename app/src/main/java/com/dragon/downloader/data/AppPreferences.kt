package com.dragon.downloader.data

import android.content.Context
import com.dragon.downloader.domain.model.CompletedDownload
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.HistoryEntry
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pure Kotlin JSON serializer for history entries (unit-testable on the JVM). */
object HistorySerializer {

    private const val MAX_ITEMS = 100

    fun encode(entries: List<HistoryEntry>): String {
        val arr = JSONArray()
        entries.take(MAX_ITEMS).forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("title", entry.title)
                    put("display_name", entry.displayName)
                    put("quality_label", entry.qualityLabel)
                    put("content_uri", entry.contentUri)
                    put("mime_type", entry.mimeType)
                    put("location_label", entry.locationLabel)
                    put("timestamp_ms", entry.timestampMs)
                }
            )
        }
        return arr.toString()
    }

    fun decode(rawJson: String?): List<HistoryEntry> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isNotBlank()) {
                        add(
                            HistoryEntry(
                                id = id,
                                title = o.optString("title", "Untitled"),
                                displayName = o.optString("display_name", ""),
                                qualityLabel = o.optString("quality_label", ""),
                                contentUri = o.optString("content_uri", ""),
                                mimeType = o.optString("mime_type", "video/mp4"),
                                locationLabel = o.optString("location_label", ""),
                                timestampMs = o.optLong("timestamp_ms", 0L),
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun fromCompleted(item: CompletedDownload, nowMs: Long = System.currentTimeMillis()): HistoryEntry =
        HistoryEntry(
            id = UUID.randomUUID().toString(),
            title = item.title,
            displayName = item.displayName,
            qualityLabel = item.qualityLabel,
            contentUri = item.contentUri,
            mimeType = item.mimeType,
            locationLabel = item.locationLabel,
            timestampMs = nowMs,
        )
}

/** Lightweight local persistence using SharedPreferences (zero extra dependencies). */
class AppPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var darkTheme: Boolean
        get() = prefs.getBoolean(KEY_DARK_THEME, true)
        set(value) = prefs.edit().putBoolean(KEY_DARK_THEME, value).apply()

    var developerMode: Boolean
        get() = prefs.getBoolean(KEY_DEVELOPER_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_DEVELOPER_MODE, value).apply()

    var defaultMode: DownloadMode
        get() {
            val name = prefs.getString(KEY_DEFAULT_MODE, DownloadMode.VIDEO.name)
            return runCatching { DownloadMode.valueOf(name ?: DownloadMode.VIDEO.name) }
                .getOrDefault(DownloadMode.VIDEO)
        }
        set(value) = prefs.edit().putString(KEY_DEFAULT_MODE, value.name).apply()

    fun loadHistory(): List<HistoryEntry> =
        HistorySerializer.decode(prefs.getString(KEY_HISTORY, null))

    fun saveHistory(entries: List<HistoryEntry>) {
        prefs.edit().putString(KEY_HISTORY, HistorySerializer.encode(entries)).apply()
    }

    fun addHistoryEntry(item: CompletedDownload): List<HistoryEntry> {
        val current = loadHistory()
        // Avoid duplicating identical consecutive completion events across recompositions.
        if (current.firstOrNull()?.contentUri == item.contentUri && item.contentUri.isNotBlank()) {
            return current
        }
        val updated = (listOf(HistorySerializer.fromCompleted(item)) + current).take(100)
        saveHistory(updated)
        return updated
    }

    fun removeHistoryEntry(id: String): List<HistoryEntry> {
        val updated = loadHistory().filterNot { it.id == id }
        saveHistory(updated)
        return updated
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    companion object {
        private const val PREFS_NAME = "dragon_prefs"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_DEVELOPER_MODE = "developer_mode"
        private const val KEY_DEFAULT_MODE = "default_mode"
        private const val KEY_HISTORY = "download_history"
    }
}
