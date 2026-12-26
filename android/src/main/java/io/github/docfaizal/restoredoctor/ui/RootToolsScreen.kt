package io.github.docfaizal.restoredoctor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RootToolsScreen(state: DoctorViewModel) {
    val copier = rememberCopier { state.showToast("Copied") }
    val rooted = state.rootStatus.available
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { BusyRow(state.task, onCancel = state::cancelTask) }
        if (!rooted) {
            item {
                RdCard {
                    CardHeader(ChipKind.ROOT_OFF, "NO ROOT", "Root tools are locked")
                    HelpText(
                        "Allow RestoreDoctor in your root manager (for example KernelSU Next), then go to the " +
                            "Repair tab and tap Retry root. \"Media integrity\" and \"Duplicate media\" work without root.",
                    )
                }
            }
        }
        item {
            ToolCard(
                state = state,
                area = Area.ROOT,
                tool = Tool.ROOT_DIAG,
                title = "Root diagnostics",
                help = "Read-only check of the root manager, shell, mount view, SELinux and the tools available on this phone. Takes about 30 seconds.",
                needsRoot = false,
                action = state::runRootDiagnostics,
                actionLabel = "Check root setup",
                copier = copier,
            )
        }
        item {
            ToolCard(
                state = state,
                area = Area.INTEGRITY,
                tool = Tool.INTEGRITY,
                title = "Media integrity",
                help = "Finds empty (truncated) files and files whose extension does not match their real content, such as a WebP saved as .jpg.",
                needsRoot = false,
                action = state::runCorruptCheck,
                actionLabel = "Scan integrity",
                copier = copier,
            )
        }
        item {
            ToolCard(
                state = state,
                area = Area.DUPLICATES,
                tool = Tool.DUPLICATES,
                title = "Duplicate media",
                help = "Finds photos and videos that exist more than once after overlapping restores. Nothing is deleted.",
                needsRoot = false,
                action = state::runDuplicateFinder,
                actionLabel = "Find duplicates",
                copier = copier,
            )
        }
        item {
            ToolCard(
                state = state,
                area = Area.USERS,
                tool = Tool.USERS,
                title = "User profiles",
                help = "Shows the storage of each user profile, including Dual Apps (XSpace).",
                needsRoot = true,
                action = state::runMultiUserCheck,
                actionLabel = "Read profiles",
                copier = copier,
            )
        }
        item {
            ToolCard(
                state = state,
                area = Area.MEDIA_DB,
                tool = Tool.MEDIA_DB,
                title = "Gallery index details",
                help = "Shows the version and size of Android's media database.",
                needsRoot = true,
                action = state::runMediaProviderInspector,
                actionLabel = "Inspect index",
                copier = copier,
            )
        }
        item {
            ToolCard(
                state = state,
                area = Area.DEXOPT,
                tool = null,
                title = "App optimization",
                help = "Runs Android's built-in optimization so apps launch smoothly after a restore. Takes a few minutes.",
                needsRoot = true,
                action = state::promptBackgroundDexopt,
                actionLabel = "Run optimization",
                copier = copier,
            )
        }
    }
}

/** One root tool: status chip, explanation, its button, and its own result and messages. */
@Composable
private fun ToolCard(
    state: DoctorViewModel,
    area: Area,
    tool: Tool?,
    title: String,
    help: String,
    needsRoot: Boolean,
    action: () -> Unit,
    actionLabel: String,
    copier: (String) -> Unit,
) {
    val notice = state.notices[area]
    val result = tool?.let { state.toolResults[it] }
    val chip = if (result != null) {
        ChipKind.OK to "DONE"
    } else {
        cardChip(
            running = state.taskArea == area,
            notice = notice,
            scanned = false,
            issues = 0,
        )
    }
    val usable = !needsRoot || state.rootStatus.available
    RdCard(accent = noticeAccent(notice)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StatusChip(chip.first, chip.second)
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = RdPalette.TextPrimary,
            )
        }
        if (needsRoot) {
            StatusChip(
                kind = if (usable) ChipKind.ROOT else ChipKind.ROOT_OFF,
                text = if (usable) "ROOT" else "NEEDS ROOT",
            )
        }
        HelpText(help)
        if (usable || !needsRoot) {
            Button(onClick = action) { Text(actionLabel) }
        } else {
            // Still clickable: the tap explains on this card exactly what is missing.
            OutlinedButton(onClick = action) { Text(actionLabel) }
        }
        result?.let { ToolResultBlock(it) }
        notice?.let { InlineNotice(it, onDismiss = { state.dismissNotice(area) }, onCopy = copier) }
    }
}
