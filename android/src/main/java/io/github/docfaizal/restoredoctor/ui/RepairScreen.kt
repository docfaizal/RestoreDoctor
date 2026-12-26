package io.github.docfaizal.restoredoctor.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.docfaizal.restoredoctor.core.StorageScope

@Composable
fun RepairScreen(
    state: DoctorState,
    onRequestStoragePermission: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Hero Status Card
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.rootStatus.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        StatusPill(
                            text = if (state.hasAllFilesAccess) "Storage OK" else "Grant Storage",
                            ok = state.hasAllFilesAccess,
                        )
                    }
                    if (!state.hasAllFilesAccess) {
                        OutlinedButton(onClick = onRequestStoragePermission) {
                            Text("Enable All Files Access")
                        }
                    }
                    if (state.rootStatus.kernelVersion.isNotBlank()) {
                        Text(
                            text = "Kernel ${state.rootStatus.kernelVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }

        // Folder Selector + Scan All
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Target Folder", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StorageScope.commonFolders.forEach { folder ->
                            FilterChip(
                                selected = state.selectedFolder == folder,
                                onClick = { state.selectedFolder = folder },
                                label = { Text(folder) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = state.selectedFolder,
                        onValueChange = { state.selectedFolder = it },
                        label = { Text("Relative shared-storage path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { state.scanAll() },
                        enabled = !state.isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.isBusy) state.busyLabel else "Scan All Post-Restore Issues")
                    }
                    if (state.isBusy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }

        // 1. MediaStore Sync Card
        item {
            val r = state.mediaReport
            ModuleCard(
                title = "MediaStore Sync",
                subtitle = when {
                    r == null -> "Detect missing files, ghost rows, and date drift."
                    r.providerUnavailable -> "MediaStore query unavailable — check storage permission."
                    else -> "${r.diskMediaCount} on disk · ${r.indexedCount} indexed · ${r.missingFromIndex.size} missing · ${r.staleGhostRows.size} ghost · ${r.mismatchedDates.size} date drift"
                },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    if ((r?.missingFromIndex?.size ?: 0) > 0) {
                        FilledTonalButton(onClick = { state.rescanMissingMedia() }, enabled = !state.isBusy) {
                            Text("Rescan Missing (${r!!.missingFromIndex.size})")
                        }
                    }
                    if ((r?.mismatchedDates?.size ?: 0) > 0) {
                        FilledTonalButton(onClick = { state.rescanMismatchedDates() }, enabled = !state.isBusy) {
                            Text("Sync Dates (${r!!.mismatchedDates.size})")
                        }
                    }
                    if (state.rootStatus.available) {
                        OutlinedButton(onClick = { state.rootTriggerFullScan() }, enabled = !state.isBusy) {
                            Text("Root Full Scan")
                        }
                        OutlinedButton(onClick = { state.promptResetMediaDb() }, enabled = !state.isBusy) {
                            Text("Rebuild DB")
                        }
                    }
                }
            }
        }

        // 2. Photo Picker & .nomedia Card
        item {
            val p = state.pickerStatus
            ModuleCard(
                title = "Photo Picker & .nomedia",
                subtitle = when {
                    p == null -> "Find hidden folders and check Photo Picker visibility."
                    else -> "${p.note}\nMediaStore ${p.mediaStoreVersion} · ${p.pickerProvider}"
                },
            ) {
                p?.markers?.take(6)?.forEach { hit ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                hit.parentFolder.toString().substringAfter("/0/"),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                if (hit.isDisabled) "Disabled marker" else "Active · hides ${hit.hiddenMediaCount} media file(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = { state.toggleNoMedia(hit) }, enabled = !state.isBusy) {
                            Text(if (hit.isDisabled) "Restore" else "Disable")
                        }
                    }
                }
            }
        }

        // 3. Timestamp Repair Card
        item {
            ModuleCard(
                title = "Timestamp Repair",
                subtitle = when {
                    !state.timestampScanned -> "Restore file dates from EXIF, video metadata, or filename."
                    state.timestampCandidates.isEmpty() -> "All scanned photos/videos match their original dates."
                    else -> "${state.timestampCandidates.size} file(s) have flattened/drifted timestamps."
                },
            ) {
                if (state.timestampCandidates.isNotEmpty()) {
                    FilledTonalButton(onClick = { state.promptApplyTimestamps() }, enabled = !state.isBusy) {
                        Text("Preview & Fix Dates (${state.timestampCandidates.size})")
                    }
                }
            }
        }

        // 4. Permissions, UID/GID & SELinux Card
        item {
            val pr = state.permissionReport
            ModuleCard(
                title = "Permissions, UID & SELinux",
                subtitle = pr?.summary ?: "Audit Android/data, obb, media ownership and SELinux labels.",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    if ((pr?.issues?.size ?: 0) > 0) {
                        FilledTonalButton(onClick = { state.promptRepairOwnership() }, enabled = !state.isBusy) {
                            Text("Fix Ownership (${pr!!.issues.size})")
                        }
                    }
                    if (state.rootStatus.available) {
                        OutlinedButton(onClick = { state.promptRepairSharedFolderPermissions() }, enabled = !state.isBusy) {
                            Text("Fix Folder Perms")
                        }
                    }
                    OutlinedButton(onClick = { state.inspectCurrentPathPermissions() }, enabled = !state.isBusy) {
                        Text("Inspect")
                    }
                }
            }
        }

        // 5. Leftovers & Orphans Card
        item {
            ModuleCard(
                title = "Leftovers & Orphans",
                subtitle = when {
                    !state.leftoversScanned -> "Find .fenrir-* stages, .tmp/.partial files, empty dirs, and orphan app data."
                    state.leftovers.isEmpty() -> "No post-restore leftovers found."
                    else -> "${state.leftovers.size} item(s) ready for safe quarantine (reversible)."
                },
            ) {
                if (state.leftovers.isNotEmpty()) {
                    FilledTonalButton(onClick = { state.promptQuarantineLeftovers() }, enabled = !state.isBusy) {
                        Text("Preview & Quarantine (${state.leftovers.size})")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
internal fun ModuleCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit = {},
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun StatusPill(text: String, ok: Boolean) {
    Surface(
        color = if (ok) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
