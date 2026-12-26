package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import android.media.MediaScannerConnection
import android.provider.MediaStore
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.StorageScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.resume

data class MediaSyncReport(
    val scope: Path,
    val diskMediaCount: Int,
    val indexedCount: Int,
    val missingFromIndex: List<Path>,
    val staleGhostRows: List<String>,
    val mismatchedDates: List<Path>,
    val nomediaExcluded: Int,
    val unreadableCount: Int,
    val providerUnavailable: Boolean,
)

data class RescanOutcome(
    val requested: Int,
    val callbacks: Int,
    val returnedUris: Int,
    val message: String,
)

private data class MediaRow(
    val uriString: String,
    val path: Path,
    val dateModifiedSec: Long?,
)

/**
 * Diagnoses and repairs MediaStore quirks:
 * - Files on disk missing from MediaStore
 * - Ghost/stale rows pointing to deleted files
 * - Mismatched DATE_MODIFIED vs filesystem mtime
 * - Verified MediaScannerConnection batch rescans
 * - Root MediaProvider index refresh & cache reset
 */
object MediaSyncEngine {
    private const val MAX_ITEMS = 50_000
    private const val SCAN_BATCH = 64

    suspend fun audit(context: Context, scope: Path): MediaSyncReport = withContext(Dispatchers.IO) {
        val root = StorageScope.sharedRoot
        val diskMedia = LinkedHashMap<Path, Long>()
        var excluded = 0
        var unreadable = 0
        var visited = 0
        val markerCache = HashMap<Path, Boolean>()

        if (Files.isDirectory(scope, NOFOLLOW_LINKS) && !StorageScope.isAndroidRestricted(scope)) {
            Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_ITEMS) return FileVisitResult.TERMINATE
                    if (StorageScope.isAndroidRestricted(dir)) {
                        unreadable++
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_ITEMS) return FileVisitResult.TERMINATE
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    if (!StorageScope.isMediaExtension(file.fileName.toString())) return FileVisitResult.CONTINUE
                    val parent = file.parent
                    val isExcluded = markerCache.getOrPut(parent) {
                        StorageScope.hasNoMediaAncestor(root, parent) != null
                    }
                    if (isExcluded) {
                        excluded++
                    } else {
                        diskMedia[file] = attrs.lastModifiedTime().toInstant().epochSecond
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    unreadable++
                    return FileVisitResult.CONTINUE
                }
            })
        }

        val rows = queryMediaRows(context, root, scope)
        val indexedByPath = rows?.associateBy { it.path }.orEmpty()
        val missing = if (rows == null) emptyList() else diskMedia.keys.filter { it !in indexedByPath }
        val stale = rows.orEmpty()
            .filter { !StorageScope.isAndroidRestricted(it.path) && Files.notExists(it.path, NOFOLLOW_LINKS) }
            .map { it.path.toString() }
        val mismatched = diskMedia.entries.filter { (path, mtimeSec) ->
            val row = indexedByPath[path] ?: return@filter false
            val dbSec = row.dateModifiedSec ?: return@filter false
            kotlin.math.abs(dbSec - mtimeSec) > 2L
        }.map { it.key }

        MediaSyncReport(
            scope = scope,
            diskMediaCount = diskMedia.size,
            indexedCount = indexedByPath.size,
            missingFromIndex = missing,
            staleGhostRows = stale,
            mismatchedDates = mismatched,
            nomediaExcluded = excluded,
            unreadableCount = unreadable,
            providerUnavailable = rows == null,
        )
    }

    private fun queryMediaRows(context: Context, root: Path, scope: Path): List<MediaRow>? {
        val relative = root.relativize(scope).toString()
        val likeArg = if (relative.isEmpty()) "%" else {
            val escaped = relative.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            "$escaped/%"
        }
        val uris = listOf(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        )
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        return try {
            val out = ArrayList<MediaRow>()
            for (collection in uris) {
                context.contentResolver.query(
                    collection,
                    proj,
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'",
                    arrayOf(likeArg),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext() && out.size < MAX_ITEMS) {
                        val id = cursor.getLong(0)
                        val rel = cursor.getString(1) ?: continue
                        val name = cursor.getString(2) ?: continue
                        if (name.isBlank() || '/' in name || name == "." || name == "..") continue
                        val resolved = runCatching { root.resolve(rel + name).normalize() }.getOrNull() ?: continue
                        if (!resolved.startsWith(scope)) continue
                        val mod = if (cursor.isNull(3)) null else cursor.getLong(3)
                        out.add(MediaRow("$collection/$id", resolved, mod))
                    }
                } ?: return null
            }
            out
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun rescanPaths(context: Context, paths: List<Path>): RescanOutcome = withContext(Dispatchers.IO) {
        val unique = paths.distinct().take(2_000)
        if (unique.isEmpty()) return@withContext RescanOutcome(0, 0, 0, "Nothing to rescan.")
        var callbacks = 0
        var uris = 0
        for (chunk in unique.chunked(SCAN_BATCH)) {
            val map = LinkedHashMap<String, Boolean>()
            withTimeoutOrNull(30_000) {
                suspendCancellableCoroutine { cont ->
                    MediaScannerConnection.scanFile(
                        context,
                        chunk.map(Path::toString).toTypedArray(),
                        null,
                    ) { path, uri ->
                        synchronized(map) {
                            map[path] = uri != null
                            if (map.size == chunk.size && cont.isActive) {
                                cont.resume(Unit)
                            }
                        }
                    }
                }
            }
            synchronized(map) {
                callbacks += map.size
                uris += map.values.count { it }
            }
        }
        RescanOutcome(
            requested = unique.size,
            callbacks = callbacks,
            returnedUris = uris,
            message = "Scanned $callbacks/${unique.size} files · $uris returned valid MediaStore URIs.",
        )
    }

    /**
     * Root-only: forces Android's MediaProvider to trigger a full rescan broadcast/call
     * for external_primary without wiping user files.
     */
    suspend fun rootTriggerFullMediaScan(scope: Path): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(RootBridge.isRootGranted()) { "Root access is required." }
            val q = RootBridge.quote(scope.toString())
            // Android 13-16 MediaProvider scan_volume + folder broadcast fallback
            val cmd = """
                content call --uri content://media --method scan_volume --arg external_primary 2>&1 || true
                am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://${'$'}(echo $q | sed 's/ /%20/g')" 2>&1 || true
            """.trimIndent()
            val res = RootBridge.exec(cmd)
            check(res.isSuccess || res.outText.isNotBlank()) { "Media scan trigger failed: ${res.errText}" }
            "Triggered external_primary MediaProvider scan for $scope.\n${res.outText.take(300)}"
        }
    }

    /**
     * Root-only: clears stale MediaProvider cache/data so Android cleanly re-indexes everything on reboot/rescan.
     * Safe: does NOT touch any photos/videos/files on shared storage.
     */
    suspend fun rootResetMediaProviderDatabase(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(RootBridge.isRootGranted()) { "Root access is required." }
            val pkg = detectMediaProviderPackage()
            val res = RootBridge.exec(
                "pm clear --user 0 $pkg && content call --uri content://media --method scan_volume --arg external_primary"
            )
            check(res.isSuccess) { "pm clear $pkg failed: ${res.errText}" }
            "Cleared index cache for $pkg and triggered full rebuild. Allow 1–3 minutes for Photos/Gallery to repopulate."
        }
    }

    private fun detectMediaProviderPackage(): String {
        val check = RootBridge.exec("pm path com.google.android.providers.media.module")
        return if (check.isSuccess && check.outText.contains("package:")) {
            "com.google.android.providers.media.module"
        } else {
            "com.android.providers.media.module"
        }
    }
}
