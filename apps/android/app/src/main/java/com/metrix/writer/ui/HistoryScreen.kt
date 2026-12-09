package com.metrix.writer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrix.writer.PRODUCT_NAME
import com.metrix.writer.ui.design.*
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/*
 * History (MW-ANDROID-02 "History", MW-132 layout): a pill search with ⋮ beside it, the filter as a
 * capsule segmented control, then dictations grouped by day in panels with hairline rows. Each row
 * shows two lines of text and one metadata line (time · duration · version) with its status chip
 * at the end. Needs attention shows notices with their one inline next action.
 */

private enum class Filter(val label: String) { ALL("All"), ATTENTION("Attention"), POLISHED("Polished"), HEBREW("Hebrew") }

private val hebrew = Regex("[\\u0590-\\u05FF]")

@Composable internal fun HistoryScreen(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit, attentionOnly: Boolean) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(if (attentionOnly) Filter.ATTENTION else Filter.ALL) }
    val list = rememberLazyListState()
    val rows = state.records.filter { row ->
        when (filter) {
            Filter.ALL -> true
            Filter.ATTENTION -> row.attention() != null
            Filter.POLISHED -> row.attempts.any { it.cleaned != null }
            Filter.HEBREW -> row.language in setOf("he", "mixed") || row.latest?.raw?.let(hebrew::containsMatchIn) == true
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, { query = it; vm.searchHistory(it) }, "Search dictations", Modifier.weight(1f), tag = "history-search")
                HistoryMenu(navigate)
            }
            // Filter names stay fixed; the History tab badge carries the attention count.
            Segmented("Show", Filter.entries, filter, { it.label }, { filter = it }, tag = { "filter-${it.name.lowercase()}" })
        }
        LazyColumn(Modifier.widthIn(max = 600.dp).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 14.dp, bottom = 24.dp)) {
            if (rows.isEmpty() && (filter != Filter.ATTENTION || state.deliveries.none { d -> d.state != "delivered" && state.records.none { it.ledger?.token == d.token } })) item {
                if (filter == Filter.ATTENTION) EmptyState("Nothing needs attention", "Results that were not inserted and failed transcriptions appear here.", "check")
                else EmptyState(if (query.isBlank()) "No dictations yet" else "No matching dictations", "Record something worth keeping.", "History")
            }
            if (filter == Filter.ATTENTION) {
                // Saved results whose recording is gone stay copyable here (the old Text to recover page),
                // newest first together with the dictations that need attention.
                val orphans = state.deliveries.filter { d -> d.state != "delivered" && state.records.none { it.ledger?.token == d.token } }
                val entries = (rows.map { it.created to (it as Any) } + orphans.map { it.created to (it as Any) }).sortedByDescending { it.first }.map { it.second }
                items(entries, key = { (it as? Dictation)?.id ?: (it as SavedDelivery).token }) { entry ->
                    if (entry is Dictation) AttentionCard(vm, entry, navigate) else OrphanResult(vm, entry as SavedDelivery)
                }
            } else {
                // One panel per day, newest first; the order inside a day is the list's own.
                rows.groupBy { dayStart(it.created) }.forEach { (day, group) ->
                    item(key = "day-$day") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GroupTitle(dayTitle(day), meta = group.size.toString())
                            DictationRows(group, timeOnly = true) { row -> navigate("History/${row.id}") }
                        }
                    }
                }
            }
            if (state.historyNext != null) item {
                WButton("Load more dictations", vm::loadMoreHistory, Modifier.fillMaxWidth().padding(top = 4.dp), kind = ButtonKind.Secondary)
            }
        }
    }
}

/** ⋮ beside the search: the secondary History flows. */
@Composable private fun HistoryMenu(navigate: (String) -> Unit) {
    val c = W.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.size(48.dp).clip(CircleShape).background(c.surface).border(1.dp, c.lineStrong, CircleShape)
            .clickable(role = Role.Button) { menu = true }.testTag("history-menu").semantics { contentDescription = "More History actions" },
            contentAlignment = Alignment.Center) { LineIcon("dots", size = 22.dp, tint = c.text2) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = c.surface, shape = RoundedCornerShape(Corner.card)) {
            WMenuItem("Select and reprocess", "refresh") { menu = false; navigate("History/Select") }
            WMenuItem("Statistics", "chart") { menu = false; navigate("History/Statistics") }
            WMenuItem("Export & import", "download") { menu = false; navigate("Settings/${com.metrix.writer.ui.settings.SettingsRoutes.BACKUP}") }
            WMenuItem("Diagnostics", "info") { menu = false; navigate("Settings/${com.metrix.writer.ui.settings.SettingsRoutes.STORAGE}") }
            if (Account.available) WMenuItem("Synced text", "cloud") { menu = false; navigate("History/Synced text") }
        }
    }
}

/** A menu entry in the kit's type and icons. */
@Composable internal fun WMenuItem(text: String, icon: String, enabled: Boolean = true, danger: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = W.colors
    val tint = when { !enabled -> c.text3; danger -> c.bad; else -> c.text }
    DropdownMenuItem(text = { Text(text, style = W.type.body, color = tint) }, onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        leadingIcon = { LineIcon(icon, size = 20.dp, tint = if (danger && enabled) c.bad else c.text3) })
}

private fun dayStart(time: Long): Long = Calendar.getInstance().apply {
    timeInMillis = time; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** "Today", "Yesterday", or the date. */
private fun dayTitle(day: Long): String {
    val today = dayStart(System.currentTimeMillis())
    val yesterday = dayStart(today - 12 * 3_600_000L)
    return when (day) {
        today -> "Today"
        yesterday -> "Yesterday"
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(day))
    }
}

/** Dictations as hairline rows in one panel (History's days, Home's Earlier). */
@Composable internal fun DictationRows(rows: List<Dictation>, timeOnly: Boolean = false, click: (Dictation) -> Unit) {
    Panel {
        Rows { rows.forEach { row -> DictationRow(row, inPanel = true, timeOnly = timeOnly) { click(row) } } }
    }
}

/**
 * A History row: two lines of the text, then time · duration · version with the status chip at the
 * end of the same line. Standalone (not [inPanel]) it draws its own panel.
 */
@Composable internal fun DictationRow(row: Dictation, inPanel: Boolean = false, timeOnly: Boolean = false, click: () -> Unit) {
    val c = W.colors
    val version = row.defaultVersion()
    val (tag, status) = row.rowTag()
    val time = (if (timeOnly) DateFormat.getTimeInstance(DateFormat.SHORT) else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)).format(Date(row.created))
    val meta = listOfNotNull(formatClock(row.duration), version?.label, "Separate version".takeIf { row.historicalSource != null }).joinToString(" · ")
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click).testTag("dictation-${row.id}").semantics(mergeDescendants = true) { }
            .padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpokenText(version?.text ?: if (row.audioAvailable) "Saved audio" else "No saved text", maxLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                LeftToRight { Figures(time, style = W.type.caption, color = c.text3) }
                Text(" · $meta", style = W.type.caption, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 8.dp))
                StatusPill(tag, status)
            }
        }
    }
    if (inPanel) body() else Panel { body() }
}

/** A Needs attention notice with its one inline next action. "Check the field" offers Copy only. */
@Composable private fun AttentionCard(vm: WriterViewModel, row: Dictation, navigate: (String) -> Unit) {
    val attention = row.attention() ?: return
    val busy = vm.manager.isBusy() || row.busy
    val body = when (attention) {
        Attention.NOT_INSERTED -> deliveryReason(row.ledger?.reasonCode.orEmpty())
        Attention.UNCONFIRMED -> "$PRODUCT_NAME could not read the field back. It may already be there; check before copying."
        Attention.FAILED -> (row.view?.error?.message ?: row.note).ifBlank { "Transcription failed." } + " Audio saved. Nothing was inserted."
        Attention.INTERRUPTED -> "$PRODUCT_NAME stopped while this was in progress. Audio saved. It will not be typed anywhere."
        Attention.POLISH_INCOMPLETE -> "The original is saved. Polishing did not finish."
        Attention.NOT_TRANSCRIBED -> "Audio saved on this phone. It has not been transcribed."
    }
    Notice(attention.tag, body, if (attention == Attention.FAILED) Status.Err else Status.Warn, Modifier.testTag("attention-${row.id}")) {
        row.defaultVersion()?.let { Box(Modifier.fillMaxWidth().padding(bottom = 4.dp)) { SpokenText(it.text, maxLines = 2) } }
        when (attention) {
            Attention.NOT_INSERTED -> {
                WButton("Copy", { vm.copySaved(row.id) }, icon = "copy")
                WButton("Mark handled", { vm.markHandled(row.id) }, kind = ButtonKind.Secondary)
            }
            Attention.UNCONFIRMED -> {
                WButton("Copy", { vm.copySaved(row.id) }, icon = "copy")
                WButton("It's there", { vm.markHandled(row.id) }, kind = ButtonKind.Secondary)
            }
            Attention.FAILED, Attention.INTERRUPTED, Attention.NOT_TRANSCRIBED ->
                WButton("Transcribe again", { vm.retry(row.id) }, enabled = row.audioAvailable && !busy, icon = "refresh")
            Attention.POLISH_INCOMPLETE -> WButton("Finish polishing", { vm.resume(row.id) }, enabled = !busy, icon = "sparkle")
        }
        WButton("Open", { navigate("History/${row.id}") }, kind = ButtonKind.Ghost)
    }
}

@Composable private fun OrphanResult(vm: WriterViewModel, delivery: SavedDelivery) {
    val context = LocalContext.current
    Notice(if (delivery.fixture) "Delivery test" else if (delivery.state == "unconfirmed") "Check the field" else "Saved result",
        if (delivery.state == "unconfirmed") "Check the field you were in before copying." else deliveryReason(delivery.reasonCode), Status.Warn) {
        Box(Modifier.fillMaxWidth().padding(bottom = 4.dp)) { SpokenText(delivery.text, maxLines = 3) }
        WButton("Copy saved result", { copyToClipboard(context, "$PRODUCT_NAME saved result", delivery.text); vm.notify("Copied.") }, icon = "copy")
    }
}
