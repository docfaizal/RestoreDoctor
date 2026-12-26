package io.github.docfaizal.restoredoctor.engines

import android.content.Context
import android.os.Build
import android.provider.MediaStore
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

data class NoMediaHit(
    val markerPath: Path,
    val isDisabled: Boolean,
    val parentFolder: Path,
    val hiddenMediaCount: Int,
)

data class PhotoPickerStatus(
    val apiLevel: Int,
    val mediaStoreVersion: String,
    val pickerProvider: String,
    val isRootAvailable: Boolean,
    val markers: List<NoMediaHit>,
    val note: String,
)

/**
 * Diagnoses Photo Picker sync & visibility issues:
 * - Finds active and previously disabled `.nomedia` files hiding restored photos
 * - Reversibly toggles `.nomedia` <-> `.restoredoctor-nomedia-disabled` with UndoLog
 * - Inspects MediaStore version & CloudMediaProvider state
 */
object PhotoPickerEngine {
    private const val DISABLED_NAME = ".restoredoctor-nomedia-disabled"
    private const val MAX_VISITS = 40_000

    suspend fun inspect(context: Context, scope: Path): PhotoPickerStatus = withContext(Dispatchers.IO) {
        val markers = ArrayList<NoMediaHit>()
        var visited = 0

        if (Files.isDirectory(scope, NOFOLLOW_LINKS) && !StorageScope.isAndroidRestricted(scope)) {
            Files.walkFileTree(scope, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_VISITS) return FileVisitResult.TERMINATE
                    if (StorageScope.isAndroidRestricted(dir)) return FileVisitResult.SKIP_SUBTREE
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (++visited > MAX_VISITS) return FileVisitResult.TERMINATE
                    val name = file.fileName.toString()
                    if (name == ".nomedia" || name == DISABLED_NAME) {
                        val mediaCount = countDirectMedia(file.parent)
                        markers.add(
                            NoMediaHit(
                                markerPath = file,
                                isDisabled = name == DISABLED_NAME,
                                parentFolder = file.parent,
                                hiddenMediaCount = mediaCount,
                            )
                        )
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult = FileVisitResult.CONTINUE
            })
        }

        val msVersion = runCatching {
            MediaStore.getVersion(context, MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }.getOrDefault("unavailable")

        val isRoot = RootBridge.isRootGranted()
        val provider = if (isRoot) {
            val res = RootBridge.exec(
                "settings get secure cloud_media_provider_authority 2>/dev/null || " +
                    "dumpsys activity provider com.google.android.providers.media.module/photopicker 2>/dev/null | head -n 5"
            )
            res.stdout.firstOrNull { it.isNotBlank() && it != "null" } ?: "Default local Photo Picker"
        } else {
            "Grant root for CloudMediaProvider diagnostics"
        }

        val note = when {
            markers.any { !it.isDisabled && it.hiddenMediaCount > 0 } ->
                "Active .nomedia marker(s) are hiding media from Gallery and Photo Picker."
            markers.any { !it.isDisabled } ->
                "Active .nomedia marker(s) found (no media directly inside those folders)."
            else ->
                "No active .nomedia blockers inside ${scope.fileName ?: scope}."
        }

        PhotoPickerStatus(
            apiLevel = Build.VERSION.SDK_INT,
            mediaStoreVersion = msVersion,
            pickerProvider = provider,
            isRootAvailable = isRoot,
            markers = markers.sortedByDescending { it.hiddenMediaCount },
            note = note,
        )
    }

    private fun countDirectMedia(dir: Path): Int = runCatching {
        Files.list(dir).use { stream ->
            stream.limit(5_000).filter { p ->
                Files.isRegularFile(p, NOFOLLOW_LINKS) && StorageScope.isMediaExtension(p.fileName.toString())
            }.count().toInt()
        }
    }.getOrDefault(0)

    suspend fun toggleMarker(context: Context, hit: NoMediaHit, undoLog: UndoLog): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(!StorageScope.isAndroidRestricted(hit.markerPath)) {
                    "Refusing to modify restricted Android directory."
                }
                val targetName = if (hit.isDisabled) ".nomedia" else DISABLED_NAME
                val target = hit.markerPath.resolveSibling(targetName)
                check(!Files.exists(target, NOFOLLOW_LINKS)) {
                    "Target already exists: ${target.fileName}"
                }
                val useRoot = !Files.isWritable(hit.parentFolder) && RootBridge.isRootGranted()
                if (useRoot) {
                    val res = RootBridge.exec(
                        "mv -n -- ${RootBridge.quote(hit.markerPath.toString())} ${RootBridge.quote(target.toString())}"
                    )
                    check(res.isSuccess) { "Root rename failed: ${res.errText}" }
                } else {
                    Files.move(hit.markerPath, target)
                }
                val actionLabel = if (hit.isDisabled) "Restored .nomedia" else "Disabled .nomedia"
                undoLog.record(
                    kind = UndoKind.RENAME,
                    summary = "$actionLabel in ${hit.parentFolder.fileName ?: hit.parentFolder}",
                    targetPath = hit.parentFolder.toString(),
                    previousValue = hit.markerPath.toString(),
                    newValue = target.toString(),
                    usedRoot = useRoot,
                )
                "$actionLabel. Run MediaStore rescan so Gallery & Photo Picker update."
            }
        }
}
