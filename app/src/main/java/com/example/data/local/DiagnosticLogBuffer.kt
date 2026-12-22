package com.example.data.local

import android.util.Log
import com.example.data.model.DiagnosticLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

class DiagnosticLogBuffer(private val maxEntries: Int = 120) {
    private val nextId = AtomicLong(1L)
    private val _entries = MutableStateFlow<List<DiagnosticLogEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticLogEntry>> = _entries.asStateFlow()

    fun info(tag: String, message: String) {
        Log.i(tag, message)
        append("INFO", tag, message)
    }

    fun warn(tag: String, message: String) {
        Log.w(tag, message)
        append("WARN", tag, message)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        val detail = if (throwable?.message != null) "$message (${throwable.message})" else message
        append("ERR", tag, detail)
    }

    fun clear() {
        _entries.value = emptyList()
    }

    @Synchronized
    private fun append(level: String, tag: String, message: String) {
        val entry = DiagnosticLogEntry(
            id = nextId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message
        )
        val updated = buildList {
            add(entry)
            addAll(_entries.value.take(maxEntries - 1))
        }
        _entries.value = updated
    }
}
