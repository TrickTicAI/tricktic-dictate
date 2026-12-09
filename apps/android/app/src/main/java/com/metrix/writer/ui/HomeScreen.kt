package com.metrix.writer.ui

import android.os.SystemClock
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.metrix.writer.*
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import com.metrix.writer.ui.design.*

/*
 * Home (MW-ANDROID-02 "Home"): one primary action, the engine and output in words, the live
 * dictation with its stage and elapsed time, the original as soon as it exists, and a saved-but-
 * not-inserted banner that stays until it is handled.
 */

@Composable internal fun HomeScreen(vm: WriterViewModel, state: WriterState, start: () -> Unit, navigate: (String) -> Unit) {
    val context = LocalContext.current
    val choice = DictationChoice(context)
    val review = LocalInsertionReview.current
    val latest = state.records.firstOrNull()
    Page {
        // Recovery first: it stays until copied, inserted, dismissed or marked handled (D-4).
        state.records.firstOrNull { it.attention() == Attention.NOT_INSERTED || it.attention() == Attention.UNCONFIRMED }?.let { row ->
            RecoveryBanner(vm, row, navigate)
        }
        state.records.firstOrNull { it.attention() == Attention.INTERRUPTED }?.let { row ->
            Notice("Recording recovered", "Writer stopped while this recording was in progress. The audio is saved. It will not be typed anywhere.", Status.Warn,
                Modifier.testTag("home-recovered")) {
                WButton("Open", { navigate("History/${row.id}") }, kind = ButtonKind.Secondary, small = true)
            }
        }
        DictationCard(vm, state, latest, start, choice, navigate)
        // Setup that is still open, as one group of rows (H2: one message for one state).
        val needsModel = (!choice.isPhone() && !DirectCloud(context).configured()) || (choice.isPhone() && !runCatching { PhoneModels(context).file(choice.model()).exists() }.getOrDefault(false))
        val insertion = PermissionStatus.read(context)
        val insertionOff = !insertion.enabled || !AccessibilityConsent(context).accepted
        val overlay = FloatingPreferences(context)
        if (needsModel || insertionOff || overlay.snoozed()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("To do")
            Panel {
                Rows {
                    if (needsModel) LinkRow("Choose a speech model", null, { navigate("Settings/Setup") }, icon = "wave", description = "Nothing can be transcribed until one is available")
                    if (insertionOff) LinkRow(if (insertion.enabled) "Text insertion is paused" else "Type into other apps", "Optional", { review { } }, icon = "keyboard")
                    if (overlay.snoozed()) LinkRow("Floating control is hidden", "Show", { overlay.showNow(); vm.notify("Floating control restored beside supported text fields.") }, icon = "eyeOff")
                }
            }
        }
        if (latest != null && !latest.busy) {
            GroupTitle("Last dictation")
            LastDictation(latest, { vm.notify("Copied.") }) { navigate("History/${latest.id}") }
        }
        val earlier = state.records.drop(1).take(3)
        if (earlier.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("Earlier") { WButton("View all", { navigate("History") }, kind = ButtonKind.Ghost, small = true) }
            DictationRows(earlier) { row -> navigate("History/${row.id}") }
        }
        if (state.records.isEmpty()) EmptyState("A fresh page", "Your first dictation will appear here.", "History")
    }
}

/** The live card: start, record, save, process, with the original shown as soon as it exists. */
@Composable private fun DictationCard(vm: WriterViewModel, state: WriterState, latest: Dictation?, start: () -> Unit, choice: DictationChoice, navigate: (String) -> Unit) {
    var cancel by rememberSaveable { mutableStateOf(false) }
    val working = latest?.takeIf { it.busy && it.view?.stage != ProcessingStage.RECORDING }
    val c = W.colors
    val shape = RoundedCornerShape(Corner.panel)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface)
        .background(Brush.verticalGradient(0f to c.accentSoft, .75f to c.surface)).border(1.dp, c.line, shape)
        .animateContentSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when {
            state.capture == "starting" -> {
                Text("Starting microphone…", style = W.type.heading, color = c.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
            }
            state.capture == "recording" -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(c.bad))
                    Spacer(Modifier.width(8.dp))
                    Text("Recording", Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = W.type.section, color = c.text)
                }
                Figures(formatClock(state.elapsed), Modifier.semantics { contentDescription = "Recording time ${formatClock(state.elapsed)}" },
                    W.type.figure.copy(fontSize = 44.sp, lineHeight = 48.sp), color = c.text)
                LeftToRight { HomeLevel({ vm.manager.capture.level }) }
                LaunchedEffect(Unit) { CaptureService.visibleRecording(CaptureService.activeSessionId, false) }
                ButtonRow {
                    WButton("Stop", vm::finish, Modifier.weight(1f).semantics { contentDescription = "Stop and transcribe" }, icon = "stop", tag = "stop-recording")
                    WButton("Cancel", { cancel = true }, Modifier.weight(1f).semantics { contentDescription = "Cancel: continue, stop, keep or discard" }, kind = ButtonKind.Secondary)
                }
                Text("No time limit. Audio is saved as you speak.", style = W.type.small, color = c.text3)
            }
            state.capture == "saving" -> {
                Text("Saving recording…", style = W.type.heading, color = c.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
            }
            working != null -> ProcessingCard(vm, working)
            state.processing -> {
                Text("Working on a saved recording", style = W.type.heading, color = c.text)
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
                WButton("Stop processing · keep audio", vm::stopProcessing, kind = ButtonKind.Secondary, small = true)
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ready when you are", style = W.type.heading, color = c.text)
                        Text("Speak, then copy or insert the text.", style = W.type.small, color = c.text3)
                    }
                    Box(Modifier.size(52.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) { LineIcon("wave", size = 26.dp, tint = c.accentText) }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.card)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(Corner.card)).padding(horizontal = 14.dp)) {
                    Rows {
                        EngineRow(choice) { navigate("Settings/Engine") }
                        OutputRow { navigate("Settings/Polishing") }
                    }
                }
                WButton("Start dictation", start, Modifier.fillMaxWidth().heightIn(min = 52.dp), icon = "mic", tag = "start-recording")
            }
        }
    }
    if (cancel) ProtectedAlertDialog(onDismissRequest = { cancel = false },
        title = { Text("Stop this recording?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Recording continues until you choose.", style = W.type.body, color = c.text2)
            WButton("Stop & transcribe", { cancel = false; vm.finish() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            WButton("Keep audio, insert nothing", { cancel = false; vm.keepRecording() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, tag = "keep-recording")
            WButton("Discard recording", { cancel = false; vm.cancelRecording() }, Modifier.fillMaxWidth(), kind = ButtonKind.DangerSoft, tag = "discard-recording")
        } },
        confirmButton = { WButton("Continue recording", { cancel = false }) })
    // The dialog closes by itself if the recording ends meanwhile.
    if (cancel && state.capture != "recording") cancel = false
}

/** Stage, elapsed time and location; the original appears, copyable, as soon as it is saved. */
@Composable private fun ProcessingCard(vm: WriterViewModel, row: Dictation) {
    val view = row.view!!
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(row.id) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    val elapsed = view.elapsedNow(row.projectedAt, now)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stageWords(view.stage), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = W.type.heading, color = W.colors.text)
        elapsed?.let { Figures(formatClock(it), style = W.type.section, color = W.colors.text2) }
    }
    // Only a measured fraction is drawn as progress; otherwise the bar is indeterminate (D-8).
    view.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = W.colors.accent, trackColor = W.colors.surface3) } ?: LinearProgressIndicator(Modifier.fillMaxWidth(), color = W.colors.accent, trackColor = W.colors.surface3)
    Text(listOfNotNull(row.pendingWhere ?: row.latest?.whereLabel(), "Your audio is saved on this phone").joinToString(" · "), style = W.type.small, color = W.colors.text2)
    StepList(view)
    val original = row.latest?.takeIf { view.stage == ProcessingStage.POLISHING }
    if (original != null) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.card)).background(W.colors.surface).border(1.dp, W.colors.line, RoundedCornerShape(Corner.card)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("Original · ready now", com.metrix.writer.ui.design.Tone.Accent)
            SpokenText(original.dictionary ?: original.raw, maxLines = 6)
            WButton("Copy original", { copyToClipboard(context, "$PRODUCT_NAME original", original.dictionary ?: original.raw); vm.notify("Original copied.") },
                Modifier.fillMaxWidth(), icon = "copy", tag = "copy-original-now")
            WButton("Stop polishing · keep original", vm::stopProcessing, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "stop")
        }
    } else WButton("Stop processing · keep audio", vm::stopProcessing, Modifier.semantics { contentDescription = "Stop processing, keep audio" }, kind = ButtonKind.Secondary, small = true)
}

private val stepNames = linkedMapOf("queue" to "Waited to start", "preparation" to "Audio prepared", "model_load" to "Model loaded", "upload" to "Uploaded",
    "asr" to "Transcribed", "cloud_request" to "Transcribed in the cloud", "raw_availability" to "Original ready", "cleanup" to "Polished")

/** Completed stage timings, measured only. */
@Composable private fun StepList(view: ProcessingView) {
    val steps = stepNames.mapNotNull { (key, name) -> view.timingsMs[key]?.let { name to it } }
    if (steps.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.semantics(mergeDescendants = true) { }) {
        steps.forEach { (name, ms) ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LineIcon("check", size = 16.dp, tint = W.colors.ok, stroke = 2.2f)
                Text(name, Modifier.weight(1f), style = W.type.small, color = W.colors.text2)
                Figures(seconds(ms), style = W.type.small, color = W.colors.text3)
            }
        }
    }
}

internal fun seconds(ms: Long) = if (ms < 60_000) "%.1f s".format(java.util.Locale.ROOT, ms / 1000.0) else formatClock(ms)

@Composable private fun HomeLevel(level: () -> Float) {
    var samples by remember { mutableStateOf(List(28) { 0f }) }
    LaunchedEffect(Unit) { while (true) { samples = samples.drop(1) + (level() * 5f).coerceIn(0f, 1f); delay(60) } }
    val color = W.colors.accent
    Canvas(Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = "Live microphone level" }) {
        val step = size.width / samples.size
        samples.forEachIndexed { i, value ->
            val h = 3.dp.toPx() + value * (size.height - 3.dp.toPx()); val x = step * (i + .5f)
            drawLine(color, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** "On this phone · base · English" or "Cloud · Gemini · English", as a row: label start, value end (D-10). */
@Composable private fun EngineRow(choice: DictationChoice, open: () -> Unit) {
    val language = CompanionUi.languageName(choice.language())
    val (where, detail) = if (choice.isPhone()) "On this phone" to "${choice.model()} · $language"
        else DirectCloud.selectedProvider(LocalContext.current).let { "Cloud" to "${CloudProviders.get(it).name} · $language" }
    LinkRow("Speech", "$where · $detail", open, Modifier.semantics { contentDescription = "Speech: $where, $detail. Change engine" }, tag = "home-engine")
}

/** What gets typed: "As spoken", "With my corrections" or "Polished · wait 3 s". */
@Composable private fun OutputRow(open: () -> Unit) {
    val prefs = CompanionPreferences(LocalContext.current)
    val label = when (prefs.delivery()) {
        "cleaned" -> if (prefs.cleanup() == "off") "Polished · choose a model" else "Polished · wait ${prefs.polishTimeoutMs() / 1000} s"
        "dictionary" -> "With my corrections"
        else -> "As spoken"
    }
    LinkRow("Typed text", label, open, Modifier.semantics { contentDescription = "Typed text: $label. Change polishing" }, tag = "home-output")
}

/** Saved, not inserted (or unconfirmed): reason, preview and the next action, until handled. */
@Composable private fun RecoveryBanner(vm: WriterViewModel, row: Dictation, navigate: (String) -> Unit) {
    val unconfirmed = row.attention() == Attention.UNCONFIRMED
    val preview = row.defaultVersion()?.text
    Notice(if (unconfirmed) "Check the field" else "Saved, not inserted",
        if (unconfirmed) "Writer typed into a field but could not read it back. It may already be there, so check before copying."
        else deliveryReason(row.ledger?.reasonCode.orEmpty()) + " Nothing was typed.", Status.Warn, Modifier.testTag("home-attention")) {
        preview?.let { Box(Modifier.fillMaxWidth()) { SpokenText(it, maxLines = 2) } }
        WButton("Copy", { vm.copySaved(row.id) }, icon = "copy", small = true)
        WButton(if (unconfirmed) "It's there" else "Mark handled", { vm.markHandled(row.id) }, kind = ButtonKind.Secondary, small = true)
        WButton("Open", { navigate("History/${row.id}") }, kind = ButtonKind.Ghost, small = true)
    }
}

/** The last result, text first, with its delivery line and one Copy. */
@Composable private fun LastDictation(row: Dictation, copied: () -> Unit, open: () -> Unit) {
    val context = LocalContext.current
    val version = row.defaultVersion()
    val c = W.colors
    Panel(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = open).testTag("dictation-${row.id}"), padding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SpokenText(version?.text ?: row.rowTag().first, maxLines = 4)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (line, status) = row.deliveryLine()
                Text(line, style = W.type.caption, color = status.textColor(), modifier = Modifier.weight(1f), maxLines = 2)
                if (version != null) WButton("Copy", { copyToClipboard(context, "$PRODUCT_NAME ${version.label}", version.text); copied() },
                    Modifier.semantics { contentDescription = "Copy ${version.label} text" }, icon = "copy", small = true)
            }
        }
    }
}
