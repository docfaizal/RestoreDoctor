package io.github.docfaizal.restoredoctor.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.FileTime
import java.time.Instant

enum class UndoKind {
    RENAME,
    MTIME,
    CHOWN_MODE,
}

data class UndoEntry(
    val id: String,
    val timestampEpochSec: Long,
    val kind: UndoKind,
    val summary: String,
    val targetPath: String,
    val previousValue: String,
    val newValue: String,
    val usedRoot: Boolean,
    val undone: Boolean = false,
)

/**
 * Persistent local JSON audit & rollback log stored privately in app filesDir.
 * Every modifying repair records an UndoEntry so changes remain reversible.
 */
class UndoLog(context: Context) {
    private val file = File(context.filesDir, "undo-history.json")
    private val maxEntries = 300

    @Synchronized
    fun list(): List<UndoEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        UndoEntry(
                            id = o.getString("id"),
                            timestampEpochSec = o.getLong("ts"),
                            kind = UndoKind.valueOf(o.getString("kind")),
                            summary = o.getString("summary"),
                            targetPath = o.getString("target"),
                            previousValue = o.getString("prev"),
                            newValue = o.getString("next"),
                            usedRoot = o.optBoolean("root", false),
                            undone = o.optBoolean("undone", false),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun record(
        kind: UndoKind,
        summary: String,
        targetPath: String,
        previousValue: String,
        newValue: String,
        usedRoot: Boolean,
    ) {
        val current = list().toMutableList()
        val now = Instant.now().epochSecond
        current.add(
            0,
            UndoEntry(
                id = "${now}-${current.size}-${(1000..9999).random()}",
                timestampEpochSec = now,
                kind = kind,
                summary = summary,
                targetPath = targetPath,
                previousValue = previousValue,
                newValue = newValue,
                usedRoot = usedRoot,
            )
        )
        save(current.take(maxEntries))
    }

    @Synchronized
    fun undo(entryId: String): Result<String> = runCatching {
        val entries = list().toMutableList()
        val idx = entries.indexOfFirst { it.id == entryId }
        require(idx >= 0) { "Entry not found." }
        val e = entries[idx]
        require(!e.undone) { "This action was already undone." }
        require(!StorageScope.isForbiddenSystemPath(e.targetPath)) { "Refusing unsafe path." }

        when (e.kind) {
            UndoKind.RENAME -> {
                val from = Paths.get(e.newValue)
                val to = Paths.get(e.previousValue)
                if (e.usedRoot && RootBridge.isRootGranted()) {
                    val res = RootBridge.exec("mv -n -- ${RootBridge.quote(from.toString())} ${RootBridge.quote(to.toString())}")
                    check(res.isSuccess) { "Root mv failed: ${res.errText}" }
                } else {
                    check(Files.exists(from, NOFOLLOW_LINKS)) { "Moved item no longer exists: $from" }
                    check(!Files.exists(to, NOFOLLOW_LINKS)) { "Original name already exists: $to" }
                    Files.move(from, to)
                }
            }

            UndoKind.MTIME -> {
                val prevEpoch = e.previousValue.toLong()
                if (e.usedRoot && RootBridge.isRootGranted()) {
                    val res = RootBridge.exec("touch -d @${prevEpoch} -- ${RootBridge.quote(e.targetPath)}")
                    check(res.isSuccess) { "Root touch failed: ${res.errText}" }
                } else {
                    Files.setLastModifiedTime(Paths.get(e.targetPath), FileTime.from(Instant.ofEpochSecond(prevEpoch)))
                }
            }

            UndoKind.CHOWN_MODE -> {
                // Format: "uid:gid:octalMode"
                val parts = e.previousValue.split(':')
                require(parts.size == 3) { "Invalid saved ownership record." }
                check(RootBridge.isRootGranted()) { "Root is required to revert ownership/mode." }
                val qPath = RootBridge.quote(e.targetPath)
                val res = RootBridge.exec("chown ${parts[0]}:${parts[1]} $qPath && chmod ${parts[2]} $qPath")
                check(res.isSuccess) { "Revert failed: ${res.errText}" }
            }
        }

        entries[idx] = e.copy(undone = true)
        save(entries)
        "Reverted: ${e.summary}"
    }

    @Synchronized
    fun clear() {
        if (file.exists()) file.delete()
    }

    private fun save(entries: List<UndoEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("ts", e.timestampEpochSec)
                    .put("kind", e.kind.name)
                    .put("summary", e.summary)
                    .put("target", e.targetPath)
                    .put("prev", e.previousValue)
                    .put("next", e.newValue)
                    .put("root", e.usedRoot)
                    .put("undone", e.undone)
            )
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString())
            tmp.delete()
        }
    }
}
