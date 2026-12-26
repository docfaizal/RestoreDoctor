package io.github.docfaizal.restoredoctor.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.docfaizal.restoredoctor.core.OpLog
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

data class PreviewDialogState(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val destructive: Boolean = false,
    val onConfirm: () -> Unit,
)

/** One short confirmation shown once at the bottom of the screen. Never used for errors. */
data class Toast(val ticket: Long, val text: String)

/** Live verdict on the typed/selected target folder. */
data class FolderCheck(
    val path: Path?,
    val ok: Boolean,
    val level: NoticeLevel,
    val title: String,
    val detail: String,
) {
    companion object {
        val CHECKING = FolderCheck(null, false, NoticeLevel.INFO, "Checking folder…", "")
    }
}

/** Root Tools whose result is shown on the card they were started from. */
enum class Tool(val title: String) {
    ROOT_DIAG("Root diagnostics"),
    PATH_INSPECT("Folder inspection"),
    INTEGRITY("Media Integrity & Mismatch"),
    DUPLICATES("Duplicate Media Finder"),
    USERS("Multi-User / Dual Apps Storage"),
    MEDIA_DB("MediaProvider Inspector"),
}

/** Root manager packages, most likely first. Used only to offer an "Open manager" button. */
private val managerPackages = listOf(
    "me.weishu.kernelsu.next",
    "me.weishu.kernelsu",
    "me.weishu.sukisu.ultra",
    "me.bmax.apatch",
    "com.topjohnwu.magisk",
)

/**
 * All screen state. It is a real ViewModel so it survives screen rotation, and every job
 * runs on a background thread and reports back onto the card it belongs to.
 */
class DoctorViewModel(application: Application) : AndroidViewModel(application) {
    private val context: Context get() = getApplication<Application>()
    private val undoLog = UndoLog(context)
    private var folderJob: Job? = null
    private var taskJob: Job? = null

    var rootStatus by mutableStateOf(RootStatus(false, "Checking…", null, ""))
        private set
    var rootChecking by mutableStateOf(false)
        private set
    var hasAllFilesAccess by mutableStateOf(Environment.isExternalStorageManager())
        private set
    var appVersion by mutableStateOf("…")
        private set

    var selectedFolder by mutableStateOf("DCIM/Camera")
    var folderCheck by mutableStateOf(FolderCheck.CHECKING)
        private set

    /** The single running job, if any. */
    var task by mutableStateOf<TaskState?>(null)
        private set
    var taskArea by mutableStateOf<Area?>(null)
        private set

    var previewDialog by mutableStateOf<PreviewDialogState?>(null)
    var toast by mutableStateOf<Toast?>(null)
        private set

    /** Persistent per-card messages. */
    val notices = mutableStateMapOf<Area, Notice>()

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
    var toolResults by mutableStateOf<Map<Tool, PowerToolResult>>(emptyMap())
        private set

    // Undo log
    var undoEntries by mutableStateOf<List<UndoEntry>>(emptyList())
        private set

    val activityLog: List<OpLog.Entry> get() = OpLog.entries

    init {
        refreshEnvironment()
        viewModelScope.launch(Dispatchers.IO) {
            appVersion = readVersion()
        }
        viewModelScope.launch {
            OpLog.log("app", "RestoreDoctor $appVersion started · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
        }
    }

    private fun readVersion(): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"

    // ---------------------------------------------------------------- environment

    fun refreshEnvironment(retryRoot: Boolean = false) {
        hasAllFilesAccess = Environment.isExternalStorageManager()
        loadUndoEntries()
        refreshRoot(retry = retryRoot)
        recheckFolder()
    }

    fun refreshRoot(retry: Boolean) {
        if (rootChecking) return
        rootChecking = true
        viewModelScope.launch {
            try {
                rootStatus = RootBridge.checkRoot(retry)
                OpLog.log("root", if (rootStatus.available) "${rootStatus.label} · ${rootStatus.detail}" else "No root · ${rootStatus.managerHint}")
            } finally {
                rootChecking = false
            }
        }
    }

    /** Intent that opens the installed root manager, or null when no known manager is installed. */
    fun rootManagerIntent(): Intent? {
        val pm = context.packageManager
        return managerPackages.firstNotNullOfOrNull { pkg -> pm.getLaunchIntentForPackage(pkg) }
    }

    // ---------------------------------------------------------------- folder

    fun onFolderInputChanged(value: String) {
        selectedFolder = value
        folderJob?.cancel()
        folderJob = viewModelScope.launch {
            delay(250)
            recheckFolder()
        }
    }

    fun selectFolder(relative: String) {
        selectedFolder = relative
        folderJob?.cancel()
        recheckFolder()
    }

    private fun recheckFolder() {
        viewModelScope.launch(Dispatchers.IO) { folderCheck = checkFolder() }
    }

    private fun checkFolder(): FolderCheck {
        val input = selectedFolder
        val resolved = runCatching { StorageScope.resolveShared(input) }.getOrElse {
            return FolderCheck(
                null, false, NoticeLevel.ERROR, "Invalid folder path",
                it.message ?: "Enter a safe relative path such as DCIM/Camera.",
            )
        }
        return when {
            !hasAllFilesAccess -> FolderCheck(
                resolved, false, NoticeLevel.WARN, "All Files Access is off",
                "RestoreDoctor cannot read shared storage until you allow it. Tap \"Allow storage\" at the top.",
            )
            StorageScope.isAndroidRestricted(resolved) -> FolderCheck(
                resolved, false, NoticeLevel.ERROR, "Restricted folder",
                "Android/data and Android/obb cannot be browsed directly. Pick a normal folder such as DCIM, Pictures, Download or WhatsApp.",
            )
            Files.isSymbolicLink(resolved) || !Files.isDirectory(resolved, NOFOLLOW_LINKS) -> FolderCheck(
                resolved, false, NoticeLevel.ERROR, "Folder not found",
                "\"${input.trim().trim('/')}\" does not exist in internal storage. Browse to it or correct the path.",
            )
            else -> FolderCheck(resolved, true, NoticeLevel.OK, "", "")
        }
    }

    fun displayFolder(): String = "Internal storage/${selectedFolder.trim().trim('/')}"

    /** The validated target folder, or null after explaining on the Folder card why it cannot be used. */
    private fun targetOrComplain(): Path? {
        val check = folderCheck
        if (!check.ok || check.path == null) {
            val detail = listOf(check.title, check.detail).filter { it.isNotBlank() }.joinToString(" ")
            notices[Area.FOLDER] = Notice(NoticeLevel.ERROR, "Fix the target folder first", detail)
            showToast("Fix the target folder first")
            return null
        }
        return check.path
    }

    // ---------------------------------------------------------------- task runner

    fun cancelTask() {
        val running = taskJob ?: return
        if (!running.isActive) return
        running.cancel()
        task = task?.copy(label = "Cancelling…", detail = "Stops at the next safe point.")
        OpLog.log("task", "Cancel requested.")
    }

    /** Updates the line under the progress bar. Safe to call from a running job. */
    fun setTaskDetail(detail: String) {
        task = task?.copy(detail = detail)
    }

    fun showToast(text: String) {
        toast = Toast(System.nanoTime(), text)
    }

    fun dismissToast() {
        toast = null
    }

    fun dismissNotice(area: Area) {
        notices.remove(area)
    }

    /**
     * Runs one job at a time on a background thread. Whatever the job returns becomes a
     * persistent notice on [area]; exceptions and cancellations are reported there too.
     */
    private fun runTask(area: Area, label: String, block: suspend () -> String?) {
        if (taskJob?.isActive == true) {
            showToast("Still busy: ${task?.label ?: "another job"} is running. Wait, or tap Cancel.")
            OpLog.log("task", "Ignored \"$label\" because \"${task?.label}\" is still running.")
            return
        }
        OpLog.log(area.label, "Started: $label")
        notices.remove(area)
        task = TaskState(label)
        taskArea = area
        taskJob = viewModelScope.launch {
            var summary: String? = null
            var cancelled = false
            try {
                summary = withContext(Dispatchers.IO) { block() }
            } catch (ce: CancellationException) {
                cancelled = true
            } catch (t: Throwable) {
                val reason = describeError(t)
                OpLog.log(area.label, "Failed: $label\n$reason")
                notices[area] = Notice(NoticeLevel.ERROR, "Failed · $label", reason)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { undoEntries = undoLog.list() }
                task = null
                taskArea = null
            }
            when {
                cancelled -> {
                    OpLog.log(area.label, "Stopped: $label")
                    notices[area] = Notice(
                        NoticeLevel.INFO, "Stopped · $label",
                        "Cancelled at a safe point. Nothing was left half-changed; repairs already finished are in History.",
                    )
                }
                summary != null -> {
                    val level = levelForSummary(summary)
                    OpLog.log(area.label, "Done ($level): $summary")
                    notices[area] = Notice(level, label, summary)
                }
            }
        }
    }

    /** Fails loudly on the card when a root tool is started without root. */
    private fun requireRoot(area: Area): Boolean {
        if (rootStatus.available) return true
        notices[area] = Notice(
            NoticeLevel.WARN, "Needs root",
            "Allow RestoreDoctor in your root manager (KernelSU Next), then tap Retry next to the root chip.",
        )
        return false
    }

    private fun loadUndoEntries() {
        viewModelScope.launch(Dispatchers.IO) { undoEntries = undoLog.list() }
    }

    // ---------------------------------------------------------------- scan

    fun scanAll() {
        val target = targetOrComplain() ?: return
        val folder = displayFolder()
        runTask(Area.FOLDER, "Scanning $folder") {
            val failures = ArrayList<String>()
            suspend fun step(area: Area, stage: String, action: suspend () -> Unit) {
                setTaskDetail(stage)
                try {
                    action()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    OpLog.log(area.label, "Scan step failed\n${describeError(t)}")
                    failures += "${area.label}: ${describeError(t)}"
                }
            }
            step(Area.MEDIA, "Reading the Gallery index…") { mediaReport = MediaSyncEngine.audit(context, target) }
            step(Area.PICKER, "Looking for hidden folders…") { pickerStatus = PhotoPickerEngine.inspect(context, target) }
            step(Area.TIME, "Checking photo and video dates…") {
                timestampCandidates = TimestampEngine.scan(target)
                timestampScanned = true
            }
            step(Area.OWNERSHIP, "Checking app folder ownership…") { permissionReport = PermissionEngine.auditAppStorage(context) }
            step(Area.CLEANUP, "Looking for leftovers…") {
                leftovers = CleanupEngine.scan(context, target)
                leftoversScanned = true
            }
            if (failures.isEmpty()) "Scan of $folder finished. Every check ran." else {
                "Scan of $folder finished, but ${failures.size} check(s) could not run:\n${failures.joinToString("\n")}"
            }
        }
    }

    // ---------------------------------------------------------------- media index

    fun rescanMissingMedia() {
        val missing = mediaReport?.missingFromIndex.orEmpty()
        val target = targetOrComplain() ?: return
        runTask(Area.MEDIA, "Asking Gallery to index ${missing.size} file(s)") {
            val outcome = MediaSyncEngine.rescanPaths(context, missing)
            mediaReport = MediaSyncEngine.audit(context, target)
            outcome.message + "\nNow missing: ${mediaReport?.missingFromIndex?.size ?: 0}"
        }
    }

    fun rescanMismatchedDates() {
        val paths = mediaReport?.mismatchedDates.orEmpty()
        val target = targetOrComplain() ?: return
        runTask(Area.MEDIA, "Syncing ${paths.size} date(s) with the Gallery index") {
            val outcome = MediaSyncEngine.rescanPaths(context, paths)
            mediaReport = MediaSyncEngine.audit(context, target)
            outcome.message + "\nStill out of date: ${mediaReport?.mismatchedDates?.size ?: 0}"
        }
    }

    fun rootTriggerFullScan() {
        val target = targetOrComplain() ?: return
        if (!requireRoot(Area.MEDIA)) return
        runTask(Area.MEDIA, "Running a full media scan (root)") {
            MediaSyncEngine.rootTriggerFullMediaScan(target).getOrElse { throw it }
        }
    }

    fun promptResetMediaDb() {
        previewDialog = PreviewDialogState(
            title = "Rebuild the Gallery index?",
            body = "This erases Android's media database so it is built again from scratch. Your photos, videos and files are NOT deleted.\n\n" +
                "Side effects: custom ringtones and notification sounds reset to default, and Gallery may take 1-3 minutes to repopulate.\n\n" +
                "Needs root.",
            confirmLabel = "Rebuild index",
            destructive = true,
            onConfirm = {
                previewDialog = null
                if (!requireRoot(Area.MEDIA)) return@PreviewDialogState
                runTask(Area.MEDIA, "Rebuilding the Gallery index (root)") {
                    MediaSyncEngine.rootResetMediaProviderDatabase().getOrElse { throw it }
                }
            },
        )
    }

    // ---------------------------------------------------------------- photo picker / .nomedia

    fun toggleNoMedia(hit: NoMediaHit) {
        val verb = if (hit.isDisabled) "restore" else "disable"
        previewDialog = PreviewDialogState(
            title = "${verb.replaceFirstChar { it.titlecase() }} this .nomedia marker?",
            body = "Folder: ${hit.parentFolder}\nMedia files directly inside: ${hit.hiddenMediaCount}\n\n" +
                if (hit.isDisabled) "The folder will be hidden from Gallery and the Photo Picker again."
                else "The folder becomes visible to Gallery and the Photo Picker. This can be undone from the History tab.",
            confirmLabel = verb.replaceFirstChar { it.titlecase() },
            onConfirm = {
                previewDialog = null
                val action = if (hit.isDisabled) "Re-hiding" else "Unhiding"
                runTask(Area.PICKER, "$action ${hit.parentFolder.fileName ?: hit.parentFolder}") {
                    val message = PhotoPickerEngine.toggleMarker(context, hit, undoLog).getOrElse { throw it }
                    resolveTarget()?.let { pickerStatus = PhotoPickerEngine.inspect(context, it) }
                    message
                }
            },
        )
    }

    // ---------------------------------------------------------------- timestamps

    fun promptApplyTimestamps() {
        val items = timestampCandidates
        if (items.isEmpty()) return
        val target = targetOrComplain() ?: return
        val sample = items.take(8).joinToString("\n") { "• ${it.path.fileName}  (${it.source.name})" }
        val extra = if (items.size > 8) "\n…and ${items.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Repair ${items.size} file date(s)?",
            body = "Sets each file's date back to the date recorded inside the photo/video (or its file name), then tells the Gallery. Every change is logged for Undo.\n\n$sample$extra",
            confirmLabel = "Apply dates",
            onConfirm = {
                previewDialog = null
                runTask(Area.TIME, "Repairing ${items.size} file date(s)") {
                    val message = TimestampEngine.apply(context, items, undoLog)
                    timestampCandidates = TimestampEngine.scan(target)
                    mediaReport = MediaSyncEngine.audit(context, target)
                    message
                }
            },
        )
    }

    // ---------------------------------------------------------------- ownership & permissions

    fun promptRepairOwnership() {
        val issues = permissionReport?.issues.orEmpty()
        if (issues.isEmpty()) return
        val sample = issues.take(8).joinToString("\n") {
            "• ${it.packageName}: ${it.currentUid}:${it.currentGid} → ${it.expectedUid}:${it.expectedGid}"
        }
        val extra = if (issues.size > 8) "\n…and ${issues.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Fix ${issues.size} app folder owner(s)?",
            body = "Sets the correct owner and SELinux label on mismatched app folders in Android/data, Android/obb and Android/media.\n\n$sample$extra\n\nNeeds root. Logged for Undo.",
            confirmLabel = "Fix ownership",
            onConfirm = {
                previewDialog = null
                if (!requireRoot(Area.OWNERSHIP)) return@PreviewDialogState
                runTask(Area.OWNERSHIP, "Fixing ${issues.size} app folder owner(s)") {
                    val message = PermissionEngine.repairOwnership(issues, undoLog).getOrElse { throw it }
                    permissionReport = PermissionEngine.auditAppStorage(context)
                    message
                }
            },
        )
    }

    fun promptRepairSharedFolderPermissions() {
        val target = targetOrComplain() ?: return
        if (!requireRoot(Area.OWNERSHIP)) return
        val direct = StorageScope.toDirectMediaPath(target)
        previewDialog = PreviewDialogState(
            title = "Fix permissions of this folder?",
            body = "Sets media_rw ownership and standard permissions on everything inside:\n$direct\n\nNeeds root.",
            confirmLabel = "Fix permissions",
            onConfirm = {
                previewDialog = null
                runTask(Area.OWNERSHIP, "Fixing folder permissions") {
                    PermissionEngine.repairSharedFolderPermissions(target).getOrElse { throw it }
                }
            },
        )
    }

    fun inspectCurrentPathPermissions() {
        val target = targetOrComplain() ?: return
        runTask(Area.OWNERSHIP, "Inspecting ${displayFolder()}") {
            val details = PermissionEngine.inspectSinglePath(target)
            toolResults = toolResults + (Tool.PATH_INSPECT to PowerToolResult(Tool.PATH_INSPECT.title, details))
            null
        }
    }

    // ---------------------------------------------------------------- cleanup

    fun promptQuarantineLeftovers() {
        val items = leftovers
        if (items.isEmpty()) return
        val sample = items.take(8).joinToString("\n") { "• ${it.kind.name}: ${it.path.substringAfterLast('/')}" }
        val extra = if (items.size > 8) "\n…and ${items.size - 8} more." else ""
        previewDialog = PreviewDialogState(
            title = "Quarantine ${items.size} leftover(s)?",
            body = "Renames each item in place with a .rd-quarantined suffix. NOTHING is deleted, and every item can be restored from the History tab.\n\n$sample$extra",
            confirmLabel = "Quarantine",
            onConfirm = {
                previewDialog = null
                runTask(Area.CLEANUP, "Quarantining ${items.size} leftover(s)") {
                    val message = CleanupEngine.quarantine(items, undoLog)
                    resolveTarget()?.let { leftovers = CleanupEngine.scan(context, it) }
                    message
                }
            },
        )
    }

    // ---------------------------------------------------------------- root power tools

    private fun runTool(area: Area, tool: Tool, label: String, needsRoot: Boolean, block: suspend () -> PowerToolResult) {
        if (needsRoot && !requireRoot(area)) return
        runTask(area, label) {
            val result = block()
            toolResults = toolResults + (tool to result)
            null
        }
    }

    fun runRootDiagnostics() {
        runTool(Area.ROOT, Tool.ROOT_DIAG, "Reading root diagnostics (takes about 30 s)", needsRoot = false) {
            PowerToolsEngine.rootDiagnostics(context)
        }
    }

    fun runCorruptCheck() {
        val target = targetOrComplain() ?: return
        runTool(Area.INTEGRITY, Tool.INTEGRITY, "Checking media integrity in ${displayFolder()}", needsRoot = false) {
            PowerToolsEngine.findCorruptAndMismatched(target)
        }
    }

    fun runDuplicateFinder() {
        val target = targetOrComplain() ?: return
        runTool(Area.DUPLICATES, Tool.DUPLICATES, "Looking for duplicate media in ${displayFolder()}", needsRoot = false) {
            PowerToolsEngine.findDuplicates(target)
        }
    }

    fun runMultiUserCheck() {
        runTool(Area.USERS, Tool.USERS, "Reading storage profiles", needsRoot = true) {
            PowerToolsEngine.inspectMultiUserStorage()
        }
    }

    fun runMediaProviderInspector() {
        runTool(Area.MEDIA_DB, Tool.MEDIA_DB, "Inspecting the media index", needsRoot = true) {
            PowerToolsEngine.inspectMediaProviderStats()
        }
    }

    fun promptBackgroundDexopt() {
        previewDialog = PreviewDialogState(
            title = "Run Android's app optimization?",
            body = "Compiles installed apps for faster launch after a ROM change or bulk restore. Takes 1-5 minutes and briefly uses CPU.\n\nNeeds root.",
            confirmLabel = "Run optimization",
            onConfirm = {
                previewDialog = null
                if (!requireRoot(Area.DEXOPT)) return@PreviewDialogState
                runTask(Area.DEXOPT, "Optimizing apps (this takes a few minutes)") {
                    PowerToolsEngine.runBackgroundDexopt().getOrElse { throw it }
                }
            },
        )
    }

    // ---------------------------------------------------------------- history

    fun undoEntry(entry: UndoEntry) {
        runTask(Area.HISTORY, "Undoing: ${entry.summary}") {
            undoLog.undo(entry.id).getOrElse { throw it }
        }
    }

    fun clearHistory() {
        runTask(Area.HISTORY, "Clearing repair history") {
            undoLog.clear()
            undoEntries = emptyList()
            "Repair history cleared."
        }
    }

    fun clearActivityLog() {
        OpLog.clear()
        showToast("Activity log cleared")
    }

    /** Plain-text report for sharing or copying. Contains no secrets. */
    fun buildDiagnosticSummary(): String = buildString {
        appendLine("RestoreDoctor $appVersion · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
        appendLine("Root: ${rootStatus.label} · ${rootStatus.detail}")
        appendLine("All files access: $hasAllFilesAccess · Folder: ${displayFolder()} (${folderCheck.title.ifBlank { "OK" }})")
        mediaReport?.let {
            appendLine(
                "Media index: disk=${it.diskMediaCount} indexed=${it.indexedCount} missing=${it.missingFromIndex.size} " +
                    "ghost=${it.staleGhostRows.size} dateDrift=${it.mismatchedDates.size} hiddenByNomedia=${it.nomediaExcluded}",
            )
        }
        pickerStatus?.let { appendLine("Photo picker: MediaStore ${it.mediaStoreVersion} · ${it.pickerProvider} · markers=${it.markers.size}") }
        if (timestampScanned) appendLine("Date repair candidates: ${timestampCandidates.size}")
        permissionReport?.let { appendLine("Ownership issues: ${it.issues.size} / ${it.inspectedCount}") }
        if (leftoversScanned) appendLine("Leftovers: ${leftovers.size}")
        if (notices.isNotEmpty()) {
            appendLine()
            appendLine("-- Messages --")
            notices.toSortedMap(compareBy<Area> { it.ordinal }).forEach { (area, notice) ->
                appendLine("[${notice.level}] ${area.label}: ${notice.title}")
                if (notice.detail.isNotBlank()) appendLine(notice.detail.prependIndent("    "))
            }
        }
        appendLine()
        appendLine("-- Activity log --")
        append(OpLog.render())
    }

    private fun resolveTarget(): Path? = folderCheck.path?.takeIf { folderCheck.ok }
}
