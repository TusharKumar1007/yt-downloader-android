package com.dragon.downloader.logging

import android.util.Log
import com.dragon.downloader.domain.model.LogEntry
import com.dragon.downloader.domain.model.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DevLogger {
    private const val MAX_ENTRIES = 120
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun d(tag: String, message: String) = record(LogLevel.DEBUG, tag, message)
    fun i(tag: String, message: String) = record(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String) = record(LogLevel.WARN, tag, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable != null) "$message\n${throwable.message ?: throwable::class.java.simpleName}" else message
        record(LogLevel.ERROR, tag, full)
    }

    fun clear() {
        _entries.value = emptyList()
    }

    private fun record(level: LogLevel, tag: String, message: String) {
        when (level) {
            LogLevel.DEBUG -> Log.d(tag, message)
            LogLevel.INFO -> Log.i(tag, message)
            LogLevel.WARN -> Log.w(tag, message)
            LogLevel.ERROR -> Log.e(tag, message)
        }
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = LogEntry(timestamp = ts, level = level, tag = tag, message = message)
        val current = _entries.value
        _entries.value = (listOf(entry) + current).take(MAX_ENTRIES)
    }
}
