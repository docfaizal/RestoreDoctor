package io.github.docfaizal.restoredoctor.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.docfaizal.restoredoctor.engines.PowerToolResult

/** Tonal level of a card background. */
enum class CardTone(val container: Color) {
    LOW(RdPalette.CardLow),
    MID(RdPalette.Card),
    HIGH(RdPalette.CardHigh),
}

/** Flat bordered card: tonal dark background, 1 dp hairline border, no shadow. */
@Composable
fun RdCard(
    modifier: Modifier = Modifier,
    tone: CardTone = CardTone.LOW,
    /** Optional accent colour for the border (e.g. the severity of the notice inside). */
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = tone.container,
            contentColor = RdPalette.TextPrimary,
        ),
        border = BorderStroke(1.dp, accent ?: RdPalette.Hairline),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
        ),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

private fun ChipKind.foreground(): Color = when (this) {
    ChipKind.OK -> RdPalette.Ok
    ChipKind.WARN -> RdPalette.Warn
    ChipKind.ERROR -> RdPalette.Error
    ChipKind.ROOT -> RdPalette.Root
    ChipKind.ROOT_OFF -> RdPalette.TextSecondary
    ChipKind.INFO -> RdPalette.Info
    ChipKind.BUSY -> RdPalette.Accent
    ChipKind.IDLE -> RdPalette.TextSecondary
}

private fun ChipKind.background(): Color = when (this) {
    ChipKind.OK -> RdPalette.OkContainer
    ChipKind.WARN -> RdPalette.WarnContainer
    ChipKind.ERROR -> RdPalette.ErrorContainer
    ChipKind.ROOT -> RdPalette.RootContainer
    ChipKind.ROOT_OFF -> RdPalette.CardHigh
    ChipKind.INFO -> RdPalette.InfoContainer
    ChipKind.BUSY -> RdPalette.CardHigh
    ChipKind.IDLE -> Color.Transparent
}

/** Crisp status chip: coloured dot + label on a tonal container. */
@Composable
fun StatusChip(kind: ChipKind, text: String, modifier: Modifier = Modifier) {
    val foreground = kind.foreground()
    val background = kind.background()
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = background,
        contentColor = foreground,
        border = if (background == Color.Transparent) BorderStroke(1.dp, RdPalette.Outline) else null,
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(foreground))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Card title row: status chip on the left, title next to it. */
@Composable
fun CardHeader(chip: ChipKind, chipText: String, title: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatusChip(chip, chipText)
        Spacer(Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = RdPalette.TextPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Small secondary line under a card title. */
@Composable
fun HelpText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = RdPalette.TextSecondary,
        modifier = modifier,
    )
}

/**
 * Persistent inline feedback. Unlike a snackbar it stays on its card until dismissed,
 * shows the real technical reason in monospace, and can be copied.
 * [onCopy] receives the full text of the notice.
 */
@Composable
fun InlineNotice(
    notice: Notice,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onCopy: ((String) -> Unit)? = null,
) {
    val color = notice.level.color
    val shape = MaterialTheme.shapes.small
    var expanded by remember(notice) { mutableStateOf(false) }
    val isLong = notice.detail.length > 240 || notice.detail.count { it == '\n' } >= 5

    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(color.copy(alpha = 0.07f))
            .border(1.dp, color.copy(alpha = 0.35f), shape),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(color),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = notice.title,
                    color = color,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (onCopy != null && notice.detail.isNotBlank()) {
                    TextButton(
                        onClick = { onCopy(notice.title + "\n" + notice.detail) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Copy") }
                }
                if (onDismiss != null) {
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) { Text("Dismiss") }
                }
            }
            if (notice.detail.isNotBlank()) {
                Text(
                    text = notice.detail,
                    color = RdPalette.TextSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = if (expanded) Int.MAX_VALUE else 5,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isLong && !expanded) {
                    TextButton(
                        onClick = { expanded = true },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                    ) { Text("Show all") }
                }
            }
        }
    }
}

/** Progress line for a running job, with an optional Cancel button. */
@Composable
fun BusyRow(task: TaskState?, modifier: Modifier = Modifier, onCancel: (() -> Unit)? = null) {
    if (task == null) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(task.label, style = MaterialTheme.typography.bodyMedium, color = RdPalette.TextPrimary)
                if (task.detail.isNotBlank()) HelpText(task.detail)
            }
            if (onCancel != null) {
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
        val progress = task.progress
        if (progress == null) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = RdPalette.Accent,
                trackColor = RdPalette.Outline,
            )
        } else {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
                color = RdPalette.Accent,
                trackColor = RdPalette.Outline,
            )
        }
    }
}

/** Label on the left, value on the right. */
@Composable
fun StatRow(label: String, value: String, warn: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RdPalette.TextSecondary,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = if (warn) RdPalette.Warn else RdPalette.TextPrimary,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
    }
}

/** Monospace text for paths, commands and other technical detail. */
@Composable
fun TechText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = RdPalette.TextSecondary,
    )
}

/** Shows a power tool's outcome: summary, then each finding with its technical detail. */
@Composable
fun ToolResultBlock(result: PowerToolResult, modifier: Modifier = Modifier) {
    SelectionContainer {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = result.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = RdPalette.TextPrimary,
            )
            result.items.forEach { issue ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = issue.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = RdPalette.TextPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                    if (issue.detail.isNotBlank() && issue.detail != issue.title) TechText(issue.detail)
                }
            }
        }
    }
}

fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("RestoreDoctor", text))
}

/** Returns a function that copies text to the clipboard and then calls [onCopied]. */
@Composable
fun rememberCopier(onCopied: () -> Unit = {}): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            copyText(context, text)
            onCopied()
        }
    }
}

/** Border colour that echoes the severity of the message shown on a card. */
fun noticeAccent(notice: Notice?): Color? = when (notice?.level) {
    NoticeLevel.ERROR -> RdPalette.Error
    NoticeLevel.WARN -> RdPalette.Warn
    else -> null
}
