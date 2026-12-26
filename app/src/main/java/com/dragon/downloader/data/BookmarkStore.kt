package com.dragon.downloader.data

import android.content.Context
import com.dragon.downloader.domain.model.BookmarkEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Pure Kotlin JSON serializer for bookmarks (unit-testable on the JVM). */
object BookmarkSerializer {

    fun encode(entries: List<BookmarkEntry>): String {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("url", entry.url)
                    put("title", entry.title)
                    put("saved_at_ms", entry.savedAtMs)
                }
            )
        }
        return arr.toString()
    }

    fun decode(rawJson: String?): List<BookmarkEntry> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val url = o.optString("url")
                    if (id.isNotBlank() && url.isNotBlank()) {
                        add(
                            BookmarkEntry(
                                id = id,
                                url = url,
                                title = o.optString("title").ifBlank { url },
                                savedAtMs = o.optLong("saved_at_ms", 0L),
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun mergeUnique(
        existing: List<BookmarkEntry>,
        incoming: List<Pair<String, String>>, // (url, title)
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<List<BookmarkEntry>, Int> {
        val seen = existing.map { it.url.trim() }.toMutableSet()
        val added = mutableListOf<BookmarkEntry>()
        for ((rawUrl, rawTitle) in incoming) {
            val url = rawUrl.trim()
            if (url.isBlank() || !seen.add(url)) continue
            added.add(
                BookmarkEntry(
                    id = UUID.randomUUID().toString(),
                    url = url,
                    title = rawTitle.trim().ifBlank { "Saved Video" },
                    savedAtMs = nowMs,
                )
            )
        }
        return (added + existing) to added.size
    }
}

/**
 * File-backed store for saved bookmarks (`filesDir/bookmarks.json`).
 * Zero extra dependencies; survives app restarts.
 */
class BookmarkStore(context: Context) {

    private val file = File(context.filesDir, FILE_NAME)

    fun load(): List<BookmarkEntry> {
        if (!file.isFile) return emptyList()
        return runCatching { BookmarkSerializer.decode(file.readText(Charsets.UTF_8)) }
            .getOrDefault(emptyList())
    }

    fun save(entries: List<BookmarkEntry>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(BookmarkSerializer.encode(entries), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(BookmarkSerializer.encode(entries), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun addMany(items: List<Pair<String, String>>): Pair<List<BookmarkEntry>, Int> {
        val (updated, addedCount) = BookmarkSerializer.mergeUnique(load(), items)
        if (addedCount > 0) save(updated)
        return updated to addedCount
    }

    fun removeById(id: String): List<BookmarkEntry> {
        val updated = load().filterNot { it.id == id }
        save(updated)
        return updated
    }

    fun removeByIds(ids: Set<String>): List<BookmarkEntry> {
        val updated = load().filterNot { it.id in ids }
        save(updated)
        return updated
    }

    fun removeByUrl(url: String): List<BookmarkEntry> {
        val trimmed = url.trim()
        val updated = load().filterNot { it.url.trim() == trimmed }
        save(updated)
        return updated
    }

    fun clearAll() {
        runCatching { if (file.exists()) file.delete() }
    }

    companion object {
        private const val FILE_NAME = "bookmarks.json"
    }
}
