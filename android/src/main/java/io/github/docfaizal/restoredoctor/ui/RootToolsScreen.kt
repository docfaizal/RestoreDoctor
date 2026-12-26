package io.github.docfaizal.restoredoctor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun RootToolsScreen(state: DoctorState) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        if (state.isBusy) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(state.busyLabel, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        item {
            ModuleCard(
                title = "Media Integrity & Mismatch",
                subtitle = "Detect zero-byte restored files and wrong extensions (e.g. WebP/HEIC saved as .jpg) inside ${state.selectedFolder}.",
            ) {
                FilledTonalButton(onClick = { state.runCorruptCheck() }, enabled = !state.isBusy) {
                    Text("Scan Integrity")
                }
            }
        }

        item {
            ModuleCard(
                title = "Duplicate Media Finder",
                subtitle = "Fast size + head/tail SHA-256 check to spot duplicate photos/videos after overlapping restores.",
            ) {
                FilledTonalButton(onClick = { state.runDuplicateFinder() }, enabled = !state.isBusy) {
                    Text("Find Duplicates")
                }
            }
        }

        item {
            ModuleCard(
                title = "Multi-User / Dual Apps Storage",
                subtitle = "Inspect /data/media/0, Dual Apps (999), and secondary profiles (root).",
            ) {
                OutlinedButton(onClick = { state.runMultiUserCheck() }, enabled = !state.isBusy && state.rootStatus.available) {
                    Text(if (state.rootStatus.available) "Inspect Users" else "Root Required")
                }
            }
        }

        item {
            ModuleCard(
                title = "MediaProvider DB Inspector",
                subtitle = "Check MediaProvider package version and database disk size (root).",
            ) {
                OutlinedButton(onClick = { state.runMediaProviderInspector() }, enabled = !state.isBusy && state.rootStatus.available) {
                    Text(if (state.rootStatus.available) "Inspect DB" else "Root Required")
                }
            }
        }

        item {
            ModuleCard(
                title = "Post-ROM ART Optimization",
                subtitle = "Runs Android's built-in bg-dexopt-job to smooth app launch after a ROM flash or bulk restore (root).",
            ) {
                FilledTonalButton(onClick = { state.promptBackgroundDexopt() }, enabled = !state.isBusy && state.rootStatus.available) {
                    Text(if (state.rootStatus.available) "Run bg-dexopt-job" else "Root Required")
                }
            }
        }

        state.toolResult?.let { result ->
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(result.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(result.summary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            items(result.items) { issue ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    Text(issue.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(issue.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
