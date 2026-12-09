package com.metrix.writer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import com.metrix.writer.ui.design.*
import com.metrix.writer.ui.design.Tone as DTone
import com.metrix.writer.ui.design.Chip as DChip

/*
 * The renewal kit (MW-ANDROID-02 "Visual system"). One primary button per surface, tonal for
 * secondary actions, text buttons for tertiary ones, red text for destructive ones (which always
 * confirm). Every control is at least 48 × 48 dp, every size is in sp, and spoken text resolves
 * its direction from its content while times and media stay left-to-right.
 */

/** How a state reads. Each has a text colour and a container colour with at least 4.5:1 contrast. */
enum class Status { Neutral, Ok, Warn, Err }

private data class StatusColors(val content: Color, val container: Color)

@Composable private fun Status.colors(): StatusColors {
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    return when (this) {
        Status.Neutral -> StatusColors(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceContainerHigh)
        Status.Ok -> if (dark) StatusColors(Color(0xFF9FD8AE), Color(0xFF1F3A28)) else StatusColors(Color(0xFF1E5B32), Color(0xFFDDF0E1))
        Status.Warn -> if (dark) StatusColors(Color(0xFFF2C77B), Color(0xFF41321A)) else StatusColors(Color(0xFF7A4D00), Color(0xFFFBEBCB))
        Status.Err -> if (dark) StatusColors(Color(0xFFFFB4A8), Color(0xFF4A2420)) else StatusColors(Color(0xFF9C2A1D), Color(0xFFFADBD5))
    }
}
private fun Color.luminance() = .2126f * red + .7152f * green + .0722f * blue

@Composable fun Status.textColor(): Color = colors().content

private fun Status.tone() = when (this) { Status.Neutral -> DTone.Neutral; Status.Ok -> DTone.Ok; Status.Warn -> DTone.Warn; Status.Err -> DTone.Bad }

/** A small status label: "Inserted", "Not inserted", "Check the field". */
@Composable fun StatusPill(text: String, status: Status, modifier: Modifier = Modifier) { DChip(text, status.tone(), modifier, dot = true) }

/**
 * A contextual notice: what happened, what it means, and the actions for it. Retry and recovery
 * actions live only here, next to what failed, never as a page-wide button stack.
 */
@Composable fun Notice(title: String, body: String?, status: Status, modifier: Modifier = Modifier, actions: (@Composable FlowRowScope.() -> Unit)? = null) {
    val tone = status.tone()
    val c = W.colors
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.card)).background(tone.soft())
        .border(1.dp, tone.content().copy(alpha = .25f), RoundedCornerShape(Corner.card))
        .semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LineIcon(when (status) { Status.Ok -> "okCircle"; Status.Warn -> "alertTri"; Status.Err -> "xCircle"; else -> "info" }, size = 20.dp, tint = tone.content())
            Spacer(Modifier.width(10.dp))
            Text(title, style = W.type.bodyStrong, color = c.text, modifier = Modifier.semantics { heading() })
        }
        body?.let { Text(it, style = W.type.small, color = c.text2) }
        actions?.let { FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = it) }
    }
}

/** A single-select group: a capsule segmented control, or a dropdown when the options do not fit on one line. */
@Composable fun <T> ChoiceChips(label: String, options: List<T>, selected: T?, name: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, tag: (T) -> String? = { null }) {
    val current = selected ?: options.firstOrNull() ?: return
    Segmented(label, options, current, name, onSelect, modifier, tag)
}

/** Spoken text: its direction comes from its content, independently of the layout direction. */
@Composable fun SpokenText(text: String, modifier: Modifier = Modifier, large: Boolean = false, maxLines: Int = Int.MAX_VALUE) {
    Text(text, modifier, style = if (large) MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp)
        else MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp), maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Times, timers, durations and the audio player read left to right in every layout (D-6). */
@Composable fun LeftToRight(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)
}

/** A time or count in tabular figures, so a running timer does not jitter. */
@Composable fun Figures(text: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.labelLarge, color: Color = Color.Unspecified) {
    Text(text, modifier, style = style.copy(fontFeatureSettings = "tnum", textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), color = color, maxLines = 1)
}

/** m:ss for timers and elapsed stage time; h:mm:ss past an hour. */
fun formatClock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "${s / 3600}:${((s % 3600) / 60).toString().padStart(2, '0')}:${(s % 60).toString().padStart(2, '0')}"
    else "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

/** Copies only when the person taps Copy. */
fun copyToClipboard(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
}

/** The page column: a single column, capped at 600 dp on large screens and centred. */
@Composable fun PageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
