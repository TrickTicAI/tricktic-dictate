package com.metrix.writer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.metrix.writer.ui.design.*

private val ranges = listOf(7 to "7 days", 30 to "30 days", 0 to "All history")

/*
 * Statistics (MW-132 layout): the range as a segmented control, the four totals as tiles in a
 * two-column grid of panels, the daily chart, then reliability, audio preparation and model use
 * as closed groups so the page stays near one and a half screens.
 */
@Composable fun StatisticsScreen(records: List<Dictation>) {
    var range by rememberSaveable { mutableIntStateOf(7) }
    var exact by rememberSaveable { mutableStateOf(false) }
    var exactModels by rememberSaveable { mutableStateOf(false) }
    val stats = remember(records, range) { WriterStatistics.compute(records, range) }
    val c = W.colors
    Page {
        Column(Modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Your words, in perspective.", style = W.type.heading, color = c.text)
            Text("Based on dictations saved on this phone.", style = W.type.small, color = c.text3)
        }
        Segmented("Range", ranges, ranges.first { it.first == range }, { it.second }, { range = it.first })
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric("Words dictated", stats.words.toString(), "wave", Modifier.weight(1f))
                Metric("Dictation time", formatSpan(stats.duration), "clock", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric("Dictations", stats.sessions.toString(), "history", Modifier.weight(1f))
                Metric("Speaking pace", stats.pace?.let { "$it wpm" } ?: "—", "bolt", Modifier.weight(1f))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("Daily activity", action = { WButton(if (exact) "Hide daily totals" else "Show daily totals", { exact = !exact }, kind = ButtonKind.Ghost, small = true) })
            Panel(padding = PaddingValues(16.dp)) {
                Text(if (range == 0) "Latest 30 days · totals above use all retained history" else "Words from successful original transcripts", style = W.type.caption, color = c.text3)
                Spacer(Modifier.height(12.dp))
                val maximum = stats.days.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
                Row(Modifier.fillMaxWidth().height(110.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    stats.days.forEach { (date, words) ->
                        Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "$date: $words words" }, contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth().height((if (words == 0) 2f else words * 105f / maximum).dp)
                                .background(if (words == 0) c.line else c.accent, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                DateAxis(stats.days.first().first.toString(), stats.days.last().first.toString())
                if (exact) Rows(Modifier.padding(top = 8.dp)) { stats.days.forEach { (day, words) -> ValueRow(day.toString(), "$words words") } }
            }
        }
        Panel {
            Rows {
                Collapsible("Reliability", run { val finished = stats.successes + stats.failures; if (finished == 0) "No finished attempts yet" else "${stats.successes} of $finished attempts succeeded" }) {
                    val finished = stats.successes + stats.failures
                    Rows {
                        ValueRow("Successful attempts", if (finished == 0) "—" else "${stats.successes} / $finished")
                        ValueRow("Retries", stats.retries.toString())
                        ValueRow("Original used after polishing", stats.originalsUsed.toString())
                        ValueRow("Original inserted", stats.originalsInserted.toString())
                        ValueRow("Median stop-to-result", stats.medianLatency?.let { "${it / 1000.0}s" } ?: "—")
                    }
                    Note("Timing includes work after Stop until a saved result. It does not measure insertion. Older records without timing are excluded.")
                }
                val series = stats.speechModels + stats.textModels
                if (stats.audioPreparation.isNotEmpty()) Collapsible("Audio preparation", "Measured transcription attempts, including retries") {
                    Rows {
                        ValueRow("Silence shortened", formatSpan(stats.audioPreparation.sumOf { it.removedMs }))
                        val before = stats.audioPreparation.sumOf { it.inputBytes } / 1_000_000.0
                        val after = stats.audioPreparation.sumOf { it.outputBytes } / 1_000_000.0
                        ValueRow("Audio size before / after", "${"%.2f".format(before)} / ${"%.2f".format(after)} MB")
                        ValueRow("Typical preparation", formatTiming(WriterStatistics.percentile(stats.audioPreparation.map { it.preparationMs }, 0.5)))
                    }
                    Note("Saved recordings and playback keep every original frame. Only the audio sent to the model is shortened.")
                }
                Collapsible("Your speech models", "Transcription attempts, including retries") {
                    if (stats.speechModels.isEmpty()) Note("Model usage will appear after your first attempt.")
                    Rows { stats.speechModels.forEach { ModelRow(it, "attempt", seriesColor(series, it.key)) } }
                    if (stats.speechModels.any { it.timings.isEmpty() }) Note("Typical and 90% cover successful attempts that saved a stop-to-result measurement. Attempts without one are excluded, never counted as zero.")
                }
                Collapsible("Your text models", "Cleanup and polishing edits by model") {
                    if (stats.textModels.isEmpty()) Note("Text model use appears after your first cleanup with a model selected.")
                    Rows { stats.textModels.forEach { ModelRow(it, "attempt", seriesColor(series, it.key)) } }
                    if (stats.textModels.isNotEmpty()) Note("Primary and fallback attempts count under the model that ran. Using the original does not count as successful polishing. Each attempt counts on its recording's date; missing times and abandoned requests are excluded from successful timing.")
                }
                Collapsible("Daily model use", if (range == 0) "Latest 30 days · attempts and edits by model" else "Last $range days · attempts and edits by model") {
                    val maximum = stats.modelDays.maxOfOrNull { day -> day.second.values.sum() }?.coerceAtLeast(1) ?: 1
                    if (series.isEmpty()) Note("No model attempts in this period.")
                    else {
                        Row(Modifier.fillMaxWidth().height(110.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            stats.modelDays.forEach { (date, counts) ->
                                val total = counts.values.sum()
                                Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "$date: ${describe(series, counts)}" }, contentAlignment = Alignment.BottomCenter) {
                                    Column(Modifier.fillMaxWidth().height((if (total == 0) 2f else total * 105f / maximum).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))) {
                                        if (total == 0) Box(Modifier.fillMaxSize().background(c.line))
                                        else series.filter { counts.containsKey(it.key) }.forEach { model ->
                                            Box(Modifier.fillMaxWidth().weight(counts.getValue(model.key).toFloat()).background(seriesColor(series, model.key)))
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        DateAxis(stats.modelDays.first().first.toString(), stats.modelDays.last().first.toString())
                        WButton(if (exactModels) "Hide daily model use" else "Show daily model use", { exactModels = !exactModels }, Modifier.padding(top = 4.dp), kind = ButtonKind.Ghost, small = true)
                        if (exactModels) {
                            val used = stats.modelDays.filter { it.second.values.sum() > 0 }
                            if (used.isEmpty()) Note("No attempts or edits in the chart's days.")
                            Rows { used.forEach { (date, counts) -> ValueRow(date.toString(), describe(series, counts)) } }
                        }
                    }
                }
            }
        }
        Footnote("Words count once per dictation. Speaking pace includes pauses. Deleting history changes these totals.")
    }
}

/** A stat tile (CRM home tiles): a tinted icon, the figure, and its caption. */
@Composable private fun Metric(label: String, value: String, icon: String, modifier: Modifier) {
    val c = W.colors
    Panel(modifier, padding = PaddingValues(16.dp)) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(c.accentSoft), contentAlignment = Alignment.Center) {
            LineIcon(icon, size = 19.dp, tint = c.accentText)
        }
        Spacer(Modifier.height(12.dp))
        Stat(value, label)
    }
}

@Composable private fun DateAxis(first: String, last: String) {
    LeftToRight {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(first, style = W.type.caption, color = W.colors.text3); Text(last, style = W.type.caption, color = W.colors.text3)
        }
    }
}

/** A label at the start and its value at the end of the same line. */
@Composable private fun ValueRow(label: String, value: String) {
    SRow(label, Modifier.heightIn(min = 48.dp)) { RowValue(value, modifier = Modifier.weight(1f, fill = false)) }
}

@Composable private fun Note(text: String) {
    Text(text, style = W.type.small, color = W.colors.text3, modifier = Modifier.padding(vertical = 6.dp))
}

/** Stable colour per model row, so a bar segment and its row read as the same series. */
@Composable private fun seriesColor(series: List<ModelUse>, key: String): Color {
    val c = W.colors
    val palette = listOf(c.accent, c.ok, c.warn, c.text2, c.accentText.copy(alpha = .55f), c.ok.copy(alpha = .5f))
    return palette[series.indexOfFirst { it.key == key }.coerceAtLeast(0) % palette.size]
}
private fun describe(series: List<ModelUse>, counts: Map<String, Int>): String {
    val named = series.filter { counts.containsKey(it.key) }.joinToString(" · ") { model ->
        // Two providers can offer the same model name; only then is the qualifier needed.
        val name = if (series.count { it.label == model.label } > 1) "${model.label} · ${model.detail}" else model.label
        "$name ${counts.getValue(model.key)}"
    }
    return if (named.isEmpty()) "no attempts" else named
}
/** A total amount of time in minutes and hours ("45 min", "2 h 5 min"), never a clock-like "45:12". */
internal fun formatSpan(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / 60000
    return when {
        ms <= 0 -> "0 min"
        minutes == 0L -> "${(ms / 1000).coerceAtLeast(1)} s"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h${if (minutes % 60 == 0L) "" else " ${minutes % 60} min"}"
    }
}
/** Millisecond-scale timing; an unmeasured value stays "—" and is never shown as zero. */
private fun formatTiming(ms: Long?) = when {
    ms == null -> "—"
    ms < 1000 -> "$ms ms"
    ms < 60000 -> "${"%.1f".format(ms / 1000.0)} s"
    else -> "${ms / 60000} min ${(ms % 60000) / 1000} s"
}
@Composable private fun ModelRow(model: ModelUse, noun: String, color: Color) {
    val c = W.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
            Text(model.label, style = W.type.rowTitle, color = c.text, modifier = Modifier.weight(1f, fill = false))
            Text(model.detail, style = W.type.caption, color = c.text3, maxLines = 1)
        }
        Text("${model.successes} successful / ${model.attempts} ${noun}${if (model.attempts == 1) "" else "s"}" +
            (model.rate?.let { " · $it% of ${model.finished} finished" } ?: " · none finished yet"),
            style = W.type.small, color = c.text2)
        if (model.timings.isEmpty()) Text("Timing unavailable for this model in this period.", style = W.type.small, color = c.text3)
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Typical ${formatTiming(model.median)}", Modifier.weight(1f), style = W.type.label, color = c.text)
            Text("90% within ${formatTiming(model.p90)}", style = W.type.label, color = c.text)
            Text("${model.timings.size} measured", style = W.type.caption, color = c.text3)
        }
    }
}
