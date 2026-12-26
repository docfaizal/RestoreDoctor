package io.github.docfaizal.restoredoctor.ui

import androidx.compose.ui.graphics.Color

/** Severity of a message shown to the user. */
enum class NoticeLevel {
    OK, WARN, ERROR, INFO;

    val color: Color
        get() = when (this) {
            OK -> RdPalette.Ok
            WARN -> RdPalette.Warn
            ERROR -> RdPalette.Error
            INFO -> RdPalette.Info
        }
}

/** A message that stays on the card it belongs to until the user dismisses it or re-runs the job. */
data class Notice(
    val level: NoticeLevel,
    val title: String,
    val detail: String = "",
    val atMs: Long = System.currentTimeMillis(),
)

/** What a running job is doing right now. */
data class TaskState(
    val label: String,
    val detail: String = "",
    /** null = indeterminate. */
    val progress: Float? = null,
)

/** The part of the screen a job or message belongs to. */
enum class Area(val label: String) {
    ROOT("Root"),
    FOLDER("Folder"),
    MEDIA("Media sync"),
    PICKER("Photo picker"),
    TIME("File dates"),
    OWNERSHIP("Ownership"),
    CLEANUP("Leftovers"),
    INTEGRITY("Integrity"),
    DUPLICATES("Duplicates"),
    USERS("User profiles"),
    MEDIA_DB("Media index"),
    DEXOPT("App optimization"),
    HISTORY("History"),
}

/** Visual state of a status chip. */
enum class ChipKind { OK, WARN, ERROR, ROOT, ROOT_OFF, INFO, BUSY, IDLE }

private val nonZeroFailed = Regex("""\b([1-9]\d*) failed""")

/**
 * Engines still return plain summary strings. Until each engine returns a structured result,
 * treat "N failed" (N > 0) as a warning instead of a success.
 */
fun levelForSummary(summary: String): NoticeLevel =
    if (nonZeroFailed.containsMatchIn(summary)) NoticeLevel.WARN else NoticeLevel.OK

/** Full technical explanation of a failure, for the inline notice and the activity log. */
fun describeError(t: Throwable): String = buildString {
    append(t.javaClass.simpleName)
    if (!t.message.isNullOrBlank()) append(": ").append(t.message)
    var cause = t.cause
    var depth = 0
    while (cause != null && depth < 4) {
        append("\nCaused by ").append(cause.javaClass.simpleName)
        if (!cause.message.isNullOrBlank()) append(": ").append(cause.message)
        cause = cause.cause
        depth++
    }
}
