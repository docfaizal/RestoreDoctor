package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import io.github.docfaizal.restoredoctor.core.UndoKind
import io.github.docfaizal.restoredoctor.core.UndoLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class TimestampSource { EXIF, VIDEO_METADATA, FILENAME }

data class TimestampCandidate(
    val path: Path,
    val currentEpochSec: Long,
    val targetEpochSec: Long,
    val source: TimestampSource,
) {
    val deltaSeconds: Long get() = kotlin.math.abs(targetEpochSec - currentEpochSec)
}

object TimestampParser {
    private val exifFmt = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
    private val compactDateTime = Regex("""(?:^|\D)(20[0-2]\d)(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])[_-]([01]\d|2[0-3])([0-5]\d)([0-5]\d)(?:\d{1,3})?(?:\D|$)""")
    private val dashedDateTime = Regex("""(?:^|\D)(20[0-2]\d)-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])[_ -]([01]\d|2[0-3])[.:-]([0-5]\d)[.:-]([0-5]\d)(?:\D|$)""")
    private val whatsappDate = Regex("""(?:IMG|VID)-(20[0-2]\d)(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])-WA\d+""", RegexOption.IGNORE_CASE)
    private val mp4Fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSSX")
    private val mp4FmtNoFrac = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX")

    fun parseExifDate(raw: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val text = raw?.trim()?.take(19) ?: return null
        if (text.startsWith("0000")) return null
        return runCatching {
            LocalDateTime.parse(text, exifFmt).atZone(zone).toEpochSecond()
        }.getOrNull()?.takeIf { isReasonableEpoch(it) }
    }

    fun parseVideoMetadataDate(raw: String?): Long? {
        val text = raw?.trim() ?: return null
        val instant = runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { Instant.from(mp4Fmt.parse(text)) }.getOrNull()
            ?: runCatching { Instant.from(mp4FmtNoFrac.parse(text)) }.getOrNull()
            ?: return null
        return instant.epochSecond.takeIf { isReasonableEpoch(it) }
    }

    fun parseFromFilename(name: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        compactDateTime.find(name)?.let { m ->
            val (y, mo, d, h, mi, s) = m.destructured
            return runCatching {
                LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                    .atZone(zone).toEpochSecond()
            }.getOrNull()?.takeIf { isReasonableEpoch(it) }
        }
        dashedDateTime.find(name)?.let { m ->
            val (y, mo, d, h, mi, s) = m.destructured
            return runCatching {
                LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                    .atZone(zone).toEpochSecond()
            }.getOrNull()?.takeIf { isReasonableEpoch(it) }
        }
        whatsappDate.find(name)?.let { m ->
            val (y, mo, d) = m.destructured
            return runCatching {
                LocalDate.of(y.toInt(), mo.toInt(), d.toInt())
                    .atTime(12, 0, 0).atZone(zone).toEpochSecond()
            }.getOrNull()?.takeIf { isReasonableEpoch(it) }
        }
        return null
    }

    private fun isReasonableEpoch(sec: Long): Boolean {
        val min = 946_684_800L // 2000-01-01
        val max = Instant.now().epochSecond + 86_400L * 2 // allow small timezone skew
        return sec in min..max
    }
}

/**
 * Finds restored photos/videos whose file modification time was flattened to "today"
 * and repairs mtime from EXIF, MP4 metadata, or filename patterns — with UndoLog + rescan.
 */
object TimestampEngine {
    private const val MIN_DRIFT_SECONDS = 60L // ignore minor <1 min skew
    private const val MAX_SCAN = 20_000

    suspend fun scan(scope: Path): List<TimestampCandidate> = withContext(Dispatchers.IO) {
        if (!Files.isDirectory(scope, NOFOLLOW_LINKS) || StorageScope.isAndroidRestricted(scope)) {
            return@withContext emptyList()
        }
        val candidates = ArrayList<TimestampCandidate>()
        var visited = 0

        Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (++visited > MAX_SCAN) return FileVisitResult.TERMINATE
                return if (StorageScope.isAndroidRestricted(dir)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (++visited > MAX_SCAN) return FileVisitResult.TERMINATE
                if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                val name = file.fileName.toString()
                if (!StorageScope.isImageExtension(name) && !StorageScope.isVideoExtension(name)) {
                    return FileVisitResult.CONTINUE
                }
                val currentSec = attrs.lastModifiedTime().toInstant().epochSecond
                val resolved = resolveOriginalTimestamp(file, name) ?: return FileVisitResult.CONTINUE
                val (targetSec, source) = resolved
                if (kotlin.math.abs(targetSec - currentSec) >= MIN_DRIFT_SECONDS) {
                    candidates.add(TimestampCandidate(file, currentSec, targetSec, source))
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
        })
        candidates
    }

    private fun resolveOriginalTimestamp(file: Path, name: String): Pair<Long, TimestampSource>? {
        if (StorageScope.isImageExtension(name)) {
            val exif = runCatching {
                val iface = ExifInterface(file.toFile())
                TimestampParser.parseExifDate(iface.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                    ?: TimestampParser.parseExifDate(iface.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))
            }.getOrNull()
            if (exif != null) return exif to TimestampSource.EXIF
        } else if (StorageScope.isVideoExtension(name)) {
            val videoDate = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.toString())
                    TimestampParser.parseVideoMetadataDate(
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                    )
                } finally {
                    retriever.release()
                }
            }.getOrNull()
            if (videoDate != null) return videoDate to TimestampSource.VIDEO_METADATA
        }
        val fromName = TimestampParser.parseFromFilename(name)
        if (fromName != null) return fromName to TimestampSource.FILENAME
        return null
    }

    suspend fun apply(
        context: Context,
        candidates: List<TimestampCandidate>,
        undoLog: UndoLog,
    ): String = withContext(Dispatchers.IO) {
        var applied = 0
        var failed = 0
        val rescanned = ArrayList<Path>()
        val hasRoot = RootBridge.isRootGranted()

        for (c in candidates) {
            val ok = runCatching {
                var usedRoot = false
                try {
                    Files.setLastModifiedTime(c.path, FileTime.from(Instant.ofEpochSecond(c.targetEpochSec)))
                } catch (_: Exception) {
                    check(hasRoot) { "Not writable without root." }
                    val res = RootBridge.exec("touch -d @${c.targetEpochSec} -- ${RootBridge.quote(c.path.toString())}")
                    check(res.isSuccess) { res.errText }
                    usedRoot = true
                }
                undoLog.record(
                    kind = UndoKind.MTIME,
                    summary = "Repaired date (${c.source.name}) for ${c.path.fileName}",
                    targetPath = c.path.toString(),
                    previousValue = c.currentEpochSec.toString(),
                    newValue = c.targetEpochSec.toString(),
                    usedRoot = usedRoot,
                )
                rescanned.add(c.path)
            }.isSuccess
            if (ok) applied++ else failed++
        }

        if (rescanned.isNotEmpty()) {
            MediaSyncEngine.rescanPaths(context, rescanned)
        }
        "Updated timestamps: $applied succeeded, $failed failed (MediaStore rescanned)."
    }
}
