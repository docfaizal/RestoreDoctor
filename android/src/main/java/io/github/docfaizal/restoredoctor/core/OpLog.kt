package io.github.docfaizal.restoredoctor.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * In-memory activity log shown on the History tab. Every root command and every job result
 * is recorded here so a failure can be understood without a computer.
 * Nothing here is persisted to disk or sent anywhere.
 */
object OpLog {
    data class Entry(val atMs: Long, val tag: String, val message: String)

    private const val MAX_ENTRIES = 400
    private const val MAX_MESSAGE = 2000
    private val whitespace = Regex("\\s+")
    private val lock = Any()
    private val buffer = ArrayDeque<Entry>()

    /** Newest first. Replaced atomically so readers always see a consistent list. */
    var entries by mutableStateOf<List<Entry>>(emptyList())
        private set

    fun log(tag: String, message: String) {
        val clean = message.trim().take(MAX_MESSAGE)
        if (clean.isEmpty()) return
        synchronized(lock) {
            buffer.addFirst(Entry(System.currentTimeMillis(), tag, clean))
            while (buffer.size > MAX_ENTRIES) buffer.removeLast()
            entries = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            entries = emptyList()
        }
    }

    /** Plain-text export, oldest first. */
    fun render(limit: Int = 300): String {
        val time = DateTimeFormatter.ofPattern("HH:mm:ss")
        return entries.take(limit).asReversed().joinToString("\n") { e ->
            "${Instant.ofEpochMilli(e.atMs).atZone(ZoneId.systemDefault()).format(time)} [${e.tag}] ${e.message}"
        }
    }

    /** Collapses a command/script to one short line for the log. */
    fun oneLine(text: String, max: Int = 300): String {
        val flat = text.trim().replace(whitespace, " ")
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }
}
