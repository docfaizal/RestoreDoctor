package io.github.docfaizal.restoredoctor.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.docfaizal.restoredoctor.core.StorageScope
import io.github.docfaizal.restoredoctor.engines.LeftoverKind

private val repairAreas = setOf(Area.FOLDER, Area.MEDIA, Area.PICKER, Area.TIME, Area.OWNERSHIP, Area.CLEANUP)

@Composable
fun RepairScreen(state: DoctorViewModel, onRequestStoragePermission: () -> Unit) {
    val copier = rememberCopier { state.showToast("Copied") }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { StatusCard(state, onRequestStoragePermission, copier) }
        item { BusyRow(state.task.takeIf { state.taskArea in repairAreas }, onCancel = state::cancelTask) }
        item { FolderCard(state, copier) }
        item { MediaCard(state, copier) }
        item { PickerCard(state, copier) }
        item { TimeCard(state, copier) }
        item { OwnershipCard(state, copier) }
        item { LeftoversCard(state, copier) }
    }
}

/** Shared chip logic for every card. */
internal fun cardChip(
    running: Boolean,
    notice: Notice?,
    scanned: Boolean,
    issues: Int,
    unavailable: Boolean = false,
): Pair<ChipKind, String> = when {
    running -> ChipKind.BUSY to "WORKING"
    notice?.level == NoticeLevel.ERROR -> ChipKind.ERROR to "ERROR"
    !scanned -> ChipKind.IDLE to "NOT SCANNED"
    unavailable -> ChipKind.ERROR to "CAN'T READ"
    issues > 0 -> ChipKind.WARN to (if (issues == 1) "1 ISSUE" else "$issues ISSUES")
    else -> ChipKind.OK to "OK"
}

@Composable
private fun StatusCard(
    state: DoctorViewModel,
    onAllowStorage: () -> Unit,
    copier: (String) -> Unit,
) {
    val context = LocalContext.current
    val rooted = state.rootStatus.available
    val checking = state.rootChecking
    val managerIntent = remember(rooted, checking) { state.rootManagerIntent() }
    RdCard {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusChip(
                kind = when {
                    checking -> ChipKind.BUSY
                    rooted -> ChipKind.ROOT
                    else -> ChipKind.ROOT_OFF
                },
                text = when {
                    checking -> "CHECKING ROOT"
                    rooted -> "ROOT"
                    else -> "NO ROOT"
                },
            )
            StatusChip(
                kind = if (state.hasAllFilesAccess) ChipKind.OK else ChipKind.WARN,
                text = if (state.hasAllFilesAccess) "STORAGE OK" else "NO STORAGE",
            )
            StatusChip(ChipKind.INFO, "v${state.appVersion}")
        }
        if (rooted) {
            HelpText("${state.rootStatus.managerHint} · ${state.rootStatus.detail}")
        } else if (!checking) {
            InlineNotice(
                notice = Notice(
                    NoticeLevel.WARN,
                    "Root is off",
                    "Root tools stay locked until RestoreDoctor is allowed in the root manager (for example KernelSU Next). " +
                        state.rootStatus.detail,
                ),
                onCopy = copier,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { state.refreshRoot(retry = true) }) { Text("Retry root") }
                if (managerIntent != null) {
                    OutlinedButton(onClick = { runCatching { context.startActivity(managerIntent) } }) {
                        Text("Open root manager")
                    }
                } else {
                    HelpText("No known root manager app is installed.", Modifier.padding(top = 12.dp))
                }
            }
        }
        if (!state.hasAllFilesAccess) {
            InlineNotice(
                notice = Notice(
                    NoticeLevel.WARN,
                    "All Files Access is off",
                    "RestoreDoctor cannot see your files until you allow \"All files access\" for it.",
                ),
                onCopy = copier,
            )
            OutlinedButton(onClick = onAllowStorage) { Text("Allow storage") }
        }
    }
}

@Composable
private fun FolderCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val check = state.folderCheck
    val chip = when {
        check.ok -> ChipKind.OK to "READY"
        check.level == NoticeLevel.ERROR -> ChipKind.ERROR to "FOLDER ERROR"
        check.level == NoticeLevel.WARN -> ChipKind.WARN to "NEEDS ACCESS"
        else -> ChipKind.BUSY to "CHECKING"
    }
    RdCard(accent = if (!check.ok && check.level == NoticeLevel.ERROR) RdPalette.Error else null) {
        CardHeader(chip.first, chip.second, "Target folder")
        HelpText("The restored folder to check, inside internal storage. Nothing outside it is touched.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Internal storage/",
                style = MaterialTheme.typography.bodyMedium,
                color = RdPalette.TextSecondary,
            )
            OutlinedTextField(
                value = state.selectedFolder,
                onValueChange = state::onFolderInputChanged,
                singleLine = true,
                modifier = Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = RdPalette.TextPrimary),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = RdPalette.Accent,
                    unfocusedBorderColor = RdPalette.Outline,
                    focusedTextColor = RdPalette.TextPrimary,
                    unfocusedTextColor = RdPalette.TextPrimary,
                    cursorColor = RdPalette.Accent,
                ),
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StorageScope.commonFolders
                .filter { it != "Android/data" && it != "Android/obb" }
                .forEach { folder ->
                    FilterChip(
                        selected = state.selectedFolder == folder,
                        onClick = { state.selectFolder(folder) },
                        label = { Text(folder) },
                    )
                }
        }
        if (!check.ok && check.level != NoticeLevel.INFO && check.title.isNotBlank()) {
            InlineNotice(Notice(check.level, check.title, check.detail), onCopy = copier)
        }
        state.notices[Area.FOLDER]?.let {
            InlineNotice(it, onDismiss = { state.dismissNotice(Area.FOLDER) }, onCopy = copier)
        }
        Button(
            onClick = state::scanAll,
            enabled = check.ok,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Scan this folder") }
    }
}

@Composable
private fun MediaCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val r = state.mediaReport
    val notice = state.notices[Area.MEDIA]
    val issues = (r?.missingFromIndex?.size ?: 0) + (r?.mismatchedDates?.size ?: 0)
    val chip = cardChip(
        running = state.taskArea == Area.MEDIA,
        notice = notice,
        scanned = r != null,
        issues = issues,
        unavailable = r?.providerUnavailable == true,
    )
    RdCard(accent = noticeAccent(notice)) {
        CardHeader(chip.first, chip.second, "Gallery index")
        HelpText(
            when {
                r == null -> "Finds photos and videos that are on the phone but missing from the Gallery index, and files whose Gallery date is wrong."
                r.providerUnavailable -> "The Gallery index could not be read. Check All Files Access at the top, then scan again."
                else -> "Compares the files on disk with what the Gallery knows."
            },
        )
        if (r != null && !r.providerUnavailable) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                StatRow("Media files on disk", "${r.diskMediaCount}")
                StatRow("Known to the Gallery", "${r.indexedCount}")
                StatRow("Missing from the Gallery", "${r.missingFromIndex.size}", warn = r.missingFromIndex.isNotEmpty())
                StatRow("Gallery date is wrong", "${r.mismatchedDates.size}", warn = r.mismatchedDates.isNotEmpty())
                StatRow("Ghost entries (file is gone)", "${r.staleGhostRows.size}", warn = r.staleGhostRows.isNotEmpty())
                if (r.nomediaExcluded > 0) StatRow("Hidden by .nomedia", "${r.nomediaExcluded}")
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if ((r?.missingFromIndex?.size ?: 0) > 0) {
                Button(onClick = state::rescanMissingMedia) { Text("Index ${r!!.missingFromIndex.size} missing") }
            }
            if ((r?.mismatchedDates?.size ?: 0) > 0) {
                FilledTonalButton(onClick = state::rescanMismatchedDates) { Text("Sync ${r!!.mismatchedDates.size} dates") }
            }
            OutlinedButton(onClick = state::rootTriggerFullScan) { Text("Full scan · root") }
            OutlinedButton(onClick = state::promptResetMediaDb) { Text("Rebuild index · root") }
        }
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(Area.MEDIA) }, onCopy = copier) }
    }
}

@Composable
private fun PickerCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val p = state.pickerStatus
    val notice = state.notices[Area.PICKER]
    val hiding = p?.markers?.count { !it.isDisabled && it.hiddenMediaCount > 0 } ?: 0
    val chip = cardChip(
        running = state.taskArea == Area.PICKER,
        notice = notice,
        scanned = p != null,
        issues = hiding,
    )
    RdCard(accent = noticeAccent(notice)) {
        CardHeader(chip.first, chip.second, "Hidden folders & Photo Picker")
        HelpText(
            when {
                p == null -> "Finds .nomedia markers that keep restored photos out of the Gallery and the Photo Picker."
                hiding > 0 -> "$hiding folder(s) are hidden by a .nomedia marker. Unhide them to make their photos visible."
                else -> "No folder in the target is being hidden from the Gallery."
            },
        )
        p?.markers?.take(20)?.forEach { hit ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = hit.parentFolder.toString().substringAfter("/0/"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = RdPalette.TextPrimary,
                    )
                    HelpText(
                        if (hit.isDisabled) "Marker disabled · ${hit.hiddenMediaCount} media file(s) can be indexed"
                        else "Active · hides ${hit.hiddenMediaCount} media file(s)",
                    )
                }
                FilledTonalButton(onClick = { state.toggleNoMedia(hit) }) {
                    Text(if (hit.isDisabled) "Re-hide" else "Unhide")
                }
            }
        }
        if (p != null) HelpText("Media index version ${p.mediaStoreVersion}")
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(Area.PICKER) }, onCopy = copier) }
    }
}

@Composable
private fun TimeCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val count = state.timestampCandidates.size
    val notice = state.notices[Area.TIME]
    val chip = cardChip(
        running = state.taskArea == Area.TIME,
        notice = notice,
        scanned = state.timestampScanned,
        issues = count,
    )
    RdCard(accent = noticeAccent(notice)) {
        CardHeader(chip.first, chip.second, "Photo & video dates")
        HelpText(
            when {
                !state.timestampScanned -> "Finds photos and videos whose date was flattened to the restore day and restores the original date from inside the file or its name."
                count == 0 -> "Every scanned photo and video already has its original date."
                else -> "$count file(s) have the wrong date. Preview the list before anything changes."
            },
        )
        if (count > 0) {
            Button(onClick = state::promptApplyTimestamps) { Text("Preview $count date(s)") }
        }
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(Area.TIME) }, onCopy = copier) }
    }
}

@Composable
private fun OwnershipCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val pr = state.permissionReport
    val notice = state.notices[Area.OWNERSHIP]
    val rooted = state.rootStatus.available
    val issues = pr?.issues?.size ?: 0
    val chip = if (!rooted && pr == null) {
        ChipKind.ROOT_OFF to "NEEDS ROOT"
    } else {
        cardChip(
            running = state.taskArea == Area.OWNERSHIP,
            notice = notice,
            scanned = pr != null,
            issues = issues,
        )
    }
    RdCard(accent = noticeAccent(notice)) {
        CardHeader(chip.first, chip.second, "App data & permissions")
        HelpText(
            pr?.summary ?: "Needs root. Checks that each app's Android/data, obb and media folders belong to the right app. " +
                "After a restore apps often get new IDs and cannot open their old data.",
        )
        if (pr != null) {
            StatRow("App folders checked", "${pr.inspectedCount}")
            StatRow("Owner mismatch", "${pr.issues.size}", warn = pr.issues.isNotEmpty())
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (issues > 0) {
                Button(onClick = state::promptRepairOwnership) { Text("Fix $issues owner(s)") }
            }
            OutlinedButton(onClick = state::promptRepairSharedFolderPermissions) { Text("Fix folder permissions · root") }
            OutlinedButton(onClick = state::inspectCurrentPathPermissions) { Text("Inspect target folder") }
        }
        state.toolResults[Tool.PATH_INSPECT]?.let { result ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = Tool.PATH_INSPECT.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = RdPalette.TextPrimary,
                )
                TechText(result.summary)
            }
        }
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(Area.OWNERSHIP) }, onCopy = copier) }
    }
}

private val leftoverLabels = mapOf(
    LeftoverKind.STAGING_DIR to "Interrupted backup staging",
    LeftoverKind.TEMP_FILE to "Temporary files",
    LeftoverKind.EMPTY_DIR to "Empty folders",
    LeftoverKind.BROKEN_SYMLINK to "Broken shortcuts",
    LeftoverKind.ORPHAN_APP_DIR to "Data of uninstalled apps",
)

@Composable
private fun LeftoversCard(state: DoctorViewModel, copier: (String) -> Unit) {
    val items = state.leftovers
    val notice = state.notices[Area.CLEANUP]
    val chip = cardChip(
        running = state.taskArea == Area.CLEANUP,
        notice = notice,
        scanned = state.leftoversScanned,
        issues = items.size,
    )
    RdCard(accent = noticeAccent(notice)) {
        CardHeader(chip.first, chip.second, "Leftovers")
        HelpText(
            when {
                !state.leftoversScanned -> "Finds leftover files and folders from an interrupted backup or restore. Items are quarantined (renamed), never deleted."
                items.isEmpty() -> "No leftovers found in the target folder."
                else -> "${items.size} item(s) can be quarantined. Nothing is deleted; everything can be restored from History."
            },
        )
        if (items.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items.groupBy { it.kind }.toSortedMap().forEach { (kind, group) ->
                    StatRow(leftoverLabels[kind] ?: kind.name, "${group.size}")
                }
            }
            Button(onClick = state::promptQuarantineLeftovers) { Text("Review ${items.size} leftover(s)") }
        }
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(Area.CLEANUP) }, onCopy = copier) }
    }
}
