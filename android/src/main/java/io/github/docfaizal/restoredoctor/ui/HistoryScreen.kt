package io.github.docfaizal.restoredoctor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.docfaizal.restoredoctor.core.OpLog
import io.github.docfaizal.restoredoctor.core.UndoEntry
import io.github.docfaizal.restoredoctor.core.UndoKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeOfDay: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private fun formatTime(epochMs: Long): String =
    Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(timeOfDay)

private fun kindLabel(kind: UndoKind): String = when (kind) {
    UndoKind.RENAME -> "Renamed"
    UndoKind.MTIME -> "Date changed"
    UndoKind.CHOWN_MODE -> "Owner changed"
}

@Composable
fun HistoryScreen(state: DoctorViewModel) {
    val copier = rememberCopier { state.showToast("Copied") }
    val entries = state.undoEntries
    val log = state.activityLog
    val historyNotice = state.notices[Area.HISTORY]
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { BusyRow(state.task.takeIf { state.taskArea == Area.HISTORY }, onCancel = state::cancelTask) }

        item {
            RdCard(accent = noticeAccent(historyNotice)) {
                CardHeader(
                    chip = if (entries.isEmpty()) ChipKind.IDLE else ChipKind.INFO,
                    chipText = if (entries.isEmpty()) "EMPTY" else "${entries.size} CHANGE(S)",
                    title = "Repairs & Undo",
                )
                HelpText("Every change RestoreDoctor makes is listed here and can be undone.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { copier(state.buildDiagnosticSummary()) },
                        modifier = Modifier.weight(1f),
                    ) { Text("Copy report") }
                    OutlinedButton(
                        onClick = state::clearHistory,
                        enabled = entries.isNotEmpty(),
                    ) { Text("Clear history") }
                }
                historyNotice?.let {
                    InlineNotice(it, onDismiss = { state.dismissNotice(Area.HISTORY) }, onCopy = copier)
                }
            }
        }

        if (entries.isEmpty()) {
            item {
                RdCard(tone = CardTone.MID) {
                    HelpText("No repairs yet. Scan a folder on the Repair tab to begin.")
                }
            }
        } else {
            items(entries, key = { it.id }) { entry ->
                UndoRow(entry, state)
                HorizontalDivider(thickness = 1.dp, color = RdPalette.Hairline)
            }
        }

        item { ActivityLogCard(log, state, copier) }
    }
}

@Composable
private fun UndoRow(entry: UndoEntry, state: DoctorViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.summary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (entry.undone) RdPalette.TextSecondary else RdPalette.TextPrimary,
            )
            HelpText(
                formatTime(entry.timestampEpochSec * 1000L) + " · " + kindLabel(entry.kind) +
                    (if (entry.usedRoot) " · root" else ""),
            )
            TechText(entry.targetPath)
        }
        if (entry.undone) {
            StatusChip(ChipKind.IDLE, "UNDONE")
        } else {
            OutlinedButton(onClick = { state.undoEntry(entry) }) { Text("Undo") }
        }
    }
}

@Composable
private fun ActivityLogCard(log: List<OpLog.Entry>, state: DoctorViewModel, copier: (String) -> Unit) {
    RdCard {
        CardHeader(
            chip = if (log.isEmpty()) ChipKind.IDLE else ChipKind.INFO,
            chipText = if (log.isEmpty()) "EMPTY" else "${log.size} EVENT(S)",
            title = "Activity log",
        )
        HelpText("What RestoreDoctor did, with exit codes and error text. This is the first place to look when something fails.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = { copier(OpLog.render()) },
                enabled = log.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("Copy log") }
            OutlinedButton(
                onClick = state::clearActivityLog,
                enabled = log.isNotEmpty(),
            ) { Text("Clear log") }
        }
        if (log.isEmpty()) {
            HelpText("Nothing recorded yet.")
        } else {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    log.take(150).forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "${formatTime(entry.atMs)} · ${entry.tag}",
                                style = MaterialTheme.typography.labelSmall,
                                color = RdPalette.Info,
                            )
                            TechText(entry.message)
                        }
                    }
                    if (log.size > 150) HelpText("Showing the latest 150 of ${log.size} events. Copy log for everything.")
                }
            }
        }
    }
}
