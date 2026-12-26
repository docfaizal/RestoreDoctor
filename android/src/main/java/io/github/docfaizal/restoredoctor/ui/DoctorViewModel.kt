package io.github.docfaizal.restoredoctor.ui

import android.content.Context
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.docfaizal.restoredoctor.core.RootBridge
import io.github.docfaizal.restoredoctor.core.RootStatus
import io.github.docfaizal.restoredoctor.core.StorageScope
import io.github.docfaizal.restoredoctor.core.UndoEntry
import io.github.docfaizal.restoredoctor.core.UndoLog
import io.github.docfaizal.restoredoctor.engines.CleanupEngine
import io.github.docfaizal.restoredoctor.engines.LeftoverItem
import io.github.docfaizal.restoredoctor.engines.MediaSyncEngine
import io.github.docfaizal.restoredoctor.engines.MediaSyncReport
import io.github.docfaizal.restoredoctor.engines.NoMediaHit
import io.github.docfaizal.restoredoctor.engines.PermissionAuditReport
import io.github.docfaizal.restoredoctor.engines.PermissionEngine
import io.github.docfaizal.restoredoctor.engines.PhotoPickerEngine
import io.github.docfaizal.restoredoctor.engines.PhotoPickerStatus
import io.github.docfaizal.restoredoctor.engines.PowerToolResult
import io.github.docfaizal.restoredoctor.engines.PowerToolsEngine
import io.github.docfaizal.restoredoctor.engines.TimestampCandidate
import io.github.docfaizal.restoredoctor.engines.TimestampEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.nio.file.Path

data class PreviewDialogState(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val destructive: Boolean = false,
    val onConfirm: () -> Unit,
)

class DoctorState(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val undoLog = UndoLog(context)

    var rootStatus by mutableStateOf(RootStatus(false, "Checking…", null, ""))
        private set
    var hasAllFilesAccess by mutableStateOf(Environment.isExternalStorageManager())
        private set
    var selectedFolder by mutableStateOf("DCIM/Camera")
    var isBusy by mutableStateOf(false)
        private set
    var busyLabel by mutableStateOf("")
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    var previewDialog by mutableStateOf<PreviewDialogState?>(null)

    // Module reports
    var mediaReport by mutableStateOf<MediaSyncReport?>(null)
        private set
    var pickerStatus by mutableStateOf<PhotoPickerStatus?>(null)
        private set
    var timestampCandidates by mutableStateOf<List<TimestampCandidate>>(emptyList())
        private set
    var timestampScanned by mutableStateOf(false)
        private set
    var permissionReport by mutableStateOf<PermissionAuditReport?>(null)
        private set
    var leftovers by mutableStateOf<List<LeftoverItem>>(emptyList())
        private set
    var leftoversScanned by mutableStateOf(false)
        private set

    // Root Power Tools
    var toolResult by mutableStateOf<PowerToolResult?>(null)
        private set

    // Undo log
    var undoEntries by mutableStateOf<List<UndoEntry>>(emptyList())
        private set

    fun refreshEnvironment() {
        hasAllFilesAccess = Environment.isExternalStorageManager()
        undoEntries = undoLog.list()
        scope.launch {
            rootStatus = RootBridge.checkRoot()
        }
    }

    fun dismissStatus() {
        statusMessage = null
    }

    private fun resolveTarget(): Path? = runCatching {
        StorageScope.resolveShared(selectedFolder)
    }.onFailure {
        statusMessage = it.message ?: "Invalid folder path."
    }.getOrNull()

    private fun runTask(label: String, block: suspend () -> String?) {
        if (isBusy) return
        isBusy = true
        busyLabel = label
        scope.launch {
            try {
                val msg = block()
                if (!msg.isNullOrBlank()) statusMessage = msg
            } catch (ex: Exception) {
                statusMessage = ex.message ?: "Operation failed."
            } finally {
                undoEntries = undoLog.list()
                isBusy = false
                busyLabel = ""
            }
        }
    }

    fun scanAll() {
        val target = resolveTarget() ?: return
        runTask("Scanning $selectedFolder…") {
            mediaReport = MediaSyncEngine.audit(context, target)
            pickerStatus = PhotoPickerEngine.inspect(context, target)
            timestampCandidates = TimestampEngine.scan(target)
            timestampScanned = true
            permissionReport = PermissionEngine.auditAppStorage(context)
            leftovers = CleanupEngine.scan(context, target)
            leftoversScanned = true
            "Scan complete for $selectedFolder."
        }
    }

    fun rescanMissingMedia() {
        val missing = mediaReport?.missingFromIndex.orEmpty()
        if (missing.isEmpty()) return
        runTask("Rescanning ${missing.size} file(s)…") {
            val out = MediaSyncEngine.rescanPaths(context, missing)
            resolveTarget()?.let { mediaReport = MediaSyncEngine.audit(context, it) }
            out.message
        }
    }

    fun rescanMismatchedDates() {
        val paths = mediaReport?.mismatchedDates.orEmpty()
        if (paths.isEmpty()) return
        runTask("Syncing ${paths.size} MediaStore date(s)…") {
            val out = MediaSyncEngine.rescanPaths(context, paths)
            resolveTarget()?.let { mediaReport = MediaSyncEngine.audit(context, it) }
            out.message
        }
    }

    fun rootTriggerFullScan() {
        val target = resolveTarget() ?: return
        runTask("Triggering MediaProvider scan…") {
            MediaSyncEngine.rootTriggerFullMediaScan(target).getOrElse { it.message }
        }
    }

    fun promptResetMediaDb() {
        previewDialog = PreviewDialogState(
            title = "Rebuild MediaProvider Index?",
            body = "This clears Android's MediaStore database cache (com.google.android.providers.media.module) and triggers a full rescan.\n\nYour photos, videos, and files are NOT deleted. Gallery may take 1–3 minutes to repopulate.",
            confirmLabel = "Rebuild Index",
            destructive = true,
            onConfirm = {
                previewDialog = null
                runTask("Rebuilding MediaProvider DB…") {
                    MediaSyncEngine.rootResetMediaProviderDatabase().getOrElse { it.message }
                }
            },
        )
    }

    fun toggleNoMedia(hit: NoMediaHit) {
        val verb = if (hit.isDisabled) "Restore" else "Disable"
        previewDialog = PreviewDialogState(
            title = "$verb .nomedia?",
            body = "Folder: ${hit.parentFolder}\nDirect media files: ${hit.hiddenMediaCount}\n\nThis is reversible from the Log tab.",
            confirmLabel = verb,
            onConfirm = {
                previewDialog = null
                runTask("$verb .nomedia…") {
                    val msg = PhotoPickerEngine.toggleMarker(context, hit, undoLog).getOrElse { it.message }
                    resolveTarget()?.let { pickerStatus = PhotoPickerEngine.inspect(context, it) }
                    msg
                }
            },
        )
    }

    fun promptApplyTimestamps() {
        val items = timestampCandidates
        if (items.isEmpty()) return
        val sample = items.take(8).joinToString("\n") {
            "• ${it.path.fileName} (${it.source.name})"
        }
        val extra = if (items.size > 8) "\n…and ${items.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Repair ${items.size} file date(s)?",
            body = "Restores filesystem modification time from EXIF, video metadata, or filename and rescans MediaStore. Every change is logged for Undo.\n\n$sample$extra",
            confirmLabel = "Apply Dates",
            onConfirm = {
                previewDialog = null
                runTask("Updating ${items.size} timestamps…") {
                    val msg = TimestampEngine.apply(context, items, undoLog)
                    resolveTarget()?.let {
                        timestampCandidates = TimestampEngine.scan(it)
                        mediaReport = MediaSyncEngine.audit(context, it)
                    }
                    msg
                }
            },
        )
    }

    fun promptRepairOwnership() {
        val issues = permissionReport?.issues.orEmpty()
        if (issues.isEmpty()) return
        val sample = issues.take(8).joinToString("\n") {
            "• ${it.packageName}: ${it.currentUid}:${it.currentGid} → ${it.expectedUid}:${it.expectedGid}"
        }
        val extra = if (issues.size > 8) "\n…and ${issues.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Fix ${issues.size} app folder owner(s)?",
            body = "Runs chown + restorecon -RF on mismatched Android/data, Android/obb, and Android/media folders.\n\n$sample$extra",
            confirmLabel = "Fix Ownership",
            onConfirm = {
                previewDialog = null
                runTask("Fixing app ownership…") {
                    val msg = PermissionEngine.repairOwnership(issues, undoLog).getOrElse { it.message }
                    permissionReport = PermissionEngine.auditAppStorage(context)
                    msg
                }
            },
        )
    }

    fun promptRepairSharedFolderPermissions() {
        val target = resolveTarget() ?: return
        previewDialog = PreviewDialogState(
            title = "Fix shared folder permissions?",
            body = "Sets media_rw ownership (1023:1023), modes (2775 dirs / 0664 files), and runs restorecon -RF on:\n${StorageScope.toDirectMediaPath(target)}",
            confirmLabel = "Fix Permissions",
            onConfirm = {
                previewDialog = null
                runTask("Repairing folder permissions…") {
                    PermissionEngine.repairSharedFolderPermissions(target).getOrElse { it.message }
                }
            },
        )
    }

    fun promptQuarantineLeftovers() {
        val items = leftovers
        if (items.isEmpty()) return
        val sample = items.take(8).joinToString("\n") { "• ${it.kind.name}: ${it.path.substringAfterLast('/')}" }
        val extra = if (items.size > 8) "\n…and ${items.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Quarantine ${items.size} leftover(s)?",
            body = "Renames each item in place with a .rd-quarantined suffix so NOTHING is permanently deleted. You can restore any item from the Log tab.\n\n$sample$extra",
            confirmLabel = "Quarantine",
            onConfirm = {
                previewDialog = null
                runTask("Quarantining ${items.size} items…") {
                    val msg = CleanupEngine.quarantine(items, undoLog)
                    resolveTarget()?.let { leftovers = CleanupEngine.scan(context, it) }
                    msg
                }
            },
        )
    }

    fun inspectCurrentPathPermissions() {
        val target = resolveTarget() ?: return
        runTask("Inspecting path permissions…") {
            val details = PermissionEngine.inspectSinglePath(target)
            toolResult = PowerToolResult("Path Inspector", details)
            null
        }
    }

    fun runCorruptCheck() {
        val target = resolveTarget() ?: return
        runTask("Checking media integrity…") {
            toolResult = PowerToolsEngine.findCorruptAndMismatched(target)
            null
        }
    }

    fun runDuplicateFinder() {
        val target = resolveTarget() ?: return
        runTask("Finding duplicate media…") {
            toolResult = PowerToolsEngine.findDuplicates(target)
            null
        }
    }

    fun runMultiUserCheck() {
        runTask("Inspecting /data/media profiles…") {
            toolResult = PowerToolsEngine.inspectMultiUserStorage()
            null
        }
    }

    fun runMediaProviderInspector() {
        runTask("Inspecting MediaProvider…") {
            toolResult = PowerToolsEngine.inspectMediaProviderStats()
            null
        }
    }

    fun promptBackgroundDexopt() {
        previewDialog = PreviewDialogState(
            title = "Run ART bg-dexopt-job?",
            body = "Compiles installed apps for faster launch and lower stutter after a ROM flash/restore. Takes 1–5 minutes and uses CPU briefly.",
            confirmLabel = "Run Optimize",
            onConfirm = {
                previewDialog = null
                runTask("Running ART optimization…") {
                    PowerToolsEngine.runBackgroundDexopt().getOrElse { it.message }
                }
            },
        )
    }

    fun undoEntry(entry: UndoEntry) {
        runTask("Reverting change…") {
            undoLog.undo(entry.id).getOrElse { it.message }
        }
    }

    fun clearHistory() {
        undoLog.clear()
        undoEntries = emptyList()
        statusMessage = "Cleared local undo log."
    }

    fun buildDiagnosticSummary(): String = buildString {
        appendLine("RestoreDoctor Diagnostic Summary")
        appendLine("Root: ${rootStatus.label} · Kernel: ${rootStatus.kernelVersion}")
        appendLine("All files access: $hasAllFilesAccess")
        appendLine("Folder: $selectedFolder")
        mediaReport?.let {
            appendLine("MediaStore: disk=${it.diskMediaCount} indexed=${it.indexedCount} missing=${it.missingFromIndex.size} ghost=${it.staleGhostRows.size} dateDrift=${it.mismatchedDates.size} nomediaExcluded=${it.nomediaExcluded}")
        }
        pickerStatus?.let {
            appendLine("Photo Picker: API ${it.apiLevel} · MS=${it.mediaStoreVersion} · markers=${it.markers.size}")
        }
        if (timestampScanned) appendLine("Timestamp drift candidates: ${timestampCandidates.size}")
        permissionReport?.let { appendLine("Ownership issues: ${it.issues.size} / ${it.inspectedCount}") }
        if (leftoversScanned) appendLine("Cleanup leftovers: ${leftovers.size}")
    }
}
