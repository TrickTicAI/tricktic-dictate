@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.metrix.writer.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.metrix.writer.*
import com.metrix.writer.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/*
 * Entry (MW-ANDROID-02 "Entry", MW-132 layout): a hero panel with the selected version's text, the
 * delivery line that always says what was typed (D-3), and Copy / Share / ⋮ as pills; versions as a
 * segmented control; the player as a card; engine, location and timings under a closed Details.
 * Every other version and attempt is one tap away in Versions & attempts; retries appear only in
 * the notice for what failed, and say their consequence.
 */

@Composable internal fun EntryScreen(vm: WriterViewModel, state: WriterState, id: String, navigate: (String) -> Unit) {
    val row = state.records.firstOrNull { it.id == id }
    val context = LocalContext.current
    if (row == null) { EmptyState("Dictation removed", "Return to History to see your saved recordings.", "History"); return }
    val attempt = row.insertedAttempt ?: row.latest
    val versions = attempt?.textVersions().orEmpty()
    var selectedKey by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val selected = versions.firstOrNull { it.key == selectedKey } ?: row.defaultVersion()?.let { d -> versions.firstOrNull { it.key == d.key } } ?: versions.firstOrNull()
    var sheet by rememberSaveable(id) { mutableStateOf(false) }
    var compare by rememberSaveable(id) { mutableStateOf(false) }
    var confirm by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(false) }
    var exportText by rememberSaveable { mutableStateOf<String?>(null) }
    val idle = !state.processing && state.capture == "idle" && !row.busy
    val saveAudio = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.action { context.contentResolver.openOutputStream(uri, "wt")!!.use { out -> vm.manager.store.audio(vm.manager.store.load(id)).inputStream().use { it.copyTo(out) } }; vm.notify("Audio saved.") }
    }
    val saveText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = exportText
        if (uri != null && text != null) vm.action { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }; vm.notify("Text exported.") }
        exportText = null
    }
    Page {
        // Date, duration and speech language; engine, location and timings are under Details.
        Text(listOfNotNull(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(row.created)), formatClock(row.duration),
            row.language.takeIf { it.isNotEmpty() }?.let(CompanionUi::languageName)).joinToString(" · "),
            style = W.type.small, color = W.colors.text3, modifier = Modifier.padding(horizontal = 6.dp))
        row.historicalSource?.let { source ->
            Notice("Separate version", "Reprocessed from an earlier recording. Separate versions are never inserted automatically.", Status.Neutral) {
                WButton("Open source recording", { navigate("History/$source") }, kind = ButtonKind.Secondary)
            }
        }
        EntryNotices(vm, row, idle, navigate, select = { kind -> versions.of(attempt!!, kind)?.let { selectedKey = it.key } }) { confirm = it }
        if (selected != null) {
            if (versions.size > 1) Segmented("Version", versions, selected, { it.label }, { selectedKey = it.key }, tag = { "version-${it.kind.name.lowercase()}" })
            // The hero: the text on paper, what was typed, then Copy, Share and ⋮.
            Panel(padding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 16.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SelectionContainer { SpokenText(selected.text, Modifier.fillMaxWidth().testTag("entry-text"), large = true) }
                    DeliveryLine(row, selected)
                    ButtonRow {
                        WButton("Copy", { copyToClipboard(context, "$PRODUCT_NAME ${selected.label}", selected.text); vm.notify("${selected.label} copied.") },
                            Modifier.weight(1f).semantics { contentDescription = "Copy ${selected.label} text" }, icon = "copy", tag = "entry-copy")
                        WButton("Share", { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, selected.text), "Share text")) },
                            Modifier.weight(1f).semantics { contentDescription = "Share ${selected.label} text" }, kind = ButtonKind.Secondary, icon = "share")
                        Box {
                            RoundAction("dots", "More actions for this dictation", "entry-more") { more = true }
                            EntryMenu(more, { more = false }, row, selected, idle, vm, navigate, onSaveAudio = { saveAudio.launch("$PRODUCT_NAME recording.wav") },
                                onExport = { exportText = selected.text; saveText.launch("$PRODUCT_NAME ${selected.label}.txt") }) { confirm = it }
                        }
                    }
                }
            }
        } else if (!row.busy && row.attention() == null) Footnote(if (row.audioAvailable) "No text yet. The audio is saved." else "No text or audio is saved.")
        if (row.audioAvailable) AudioPlayer(id, { vm.manager.store.audio(vm.manager.store.load(id)) }, row.duration, row.capture != "capturing") { vm.notify("Playback failed. Saved audio remains available.") }
        else Footnote("Audio unavailable · saved text remains available.")
        if (selected == null) Box { // Audio-only entries still reach Share, Save and Delete.
            WButton("More actions", { more = true }, kind = ButtonKind.Secondary, icon = "dots", tag = "entry-more")
            EntryMenu(more, { more = false }, row, null, idle, vm, navigate, onSaveAudio = { saveAudio.launch("$PRODUCT_NAME recording.wav") }, onExport = {}) { confirm = it }
        }
        val allVersions = row.attempts.sumOf { it.textVersions(withEarlier = true).size } + row.attempts.count { it.state != "succeeded" }
        Panel {
            Rows {
                if (allVersions > 0) LinkRow("Versions & attempts", "$allVersions", { sheet = true }, icon = "layers", tag = "entry-versions")
                if (selected != null && versions.size > 1) LinkRow("Compare versions", null, { compare = true }, icon = "eye")
                EntryDetails(row, attempt)
            }
        }
    }
    if (sheet) VersionsSheet(vm, row, idle, { sheet = false }) { confirm = it }
    if (compare && selected != null) {
        val other = versions.firstOrNull { it.kind == TextKind.ORIGINAL && it.key != selected.key } ?: versions.firstOrNull { it.key != selected.key }
        ProtectedAlertDialog(onDismissRequest = { compare = false }, title = { Text("Compare versions", style = W.type.heading, color = W.colors.text) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(selected.label, style = W.type.label, color = W.colors.accentText); SelectionContainer { SpokenText(selected.text) }
                other?.let { HorizontalDivider(Modifier.padding(vertical = 4.dp), color = W.colors.line); Text(it.label, style = W.type.label, color = W.colors.accentText); SelectionContainer { SpokenText(it.text) } }
            } },
            confirmButton = { WButton("Close", { compare = false }, kind = ButtonKind.Secondary) })
    }
    confirm?.let { action -> EntryConfirm(vm, row, action) { confirm = null } }
}

/** A 48 dp round icon action with a hairline ring, for ⋮ beside pill buttons. */
@Composable internal fun RoundAction(icon: String, label: String, tag: String? = null, onClick: () -> Unit) {
    val c = W.colors
    Box(Modifier.size(48.dp).clip(CircleShape).background(c.surface).border(1.dp, c.text.copy(alpha = if (c.dark) .22f else .15f), CircleShape)
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }.then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        contentAlignment = Alignment.Center) { LineIcon(icon, size = 22.dp, tint = c.text2) }
}

private val stepNames = linkedMapOf("queue" to "Waited to start", "preparation" to "Audio prepared", "model_load" to "Model loaded", "upload" to "Uploaded",
    "asr" to "Transcribed", "cloud_request" to "Cloud request", "raw_availability" to "Original ready", "cleanup" to "Polished")

/** Engine, where it ran and measured timings, as label/value rows, closed by default. */
@Composable private fun EntryDetails(row: Dictation, attempt: Attempt?) {
    val latency = attempt?.latency ?: row.latency
    val polish = attempt?.edits?.lastOrNull()
    val details = buildList {
        attempt?.let { add("Speech model" to it.model); add("Processed" to it.whereLabel()) } ?: row.pendingWhere?.let { add("Processing" to it) }
        polish?.let { add("Polishing model" to "${runCatching { CloudProviders.get(it.provider).name }.getOrDefault(it.provider)} · ${it.model}") }
        latency?.let { add("Stop to result" to seconds(it)) }
        add("Duration" to formatClock(row.duration))
        row.language.takeIf { it.isNotEmpty() }?.let { add("Language" to CompanionUi.languageName(it)) }
        row.view?.timingsMs?.let { timings -> stepNames.forEach { (key, name) -> timings[key]?.let { add(name to seconds(it)) } } }
    }
    val summary = listOfNotNull(attempt?.whereLabel() ?: row.pendingWhere, latency?.let(::seconds)).joinToString(" · ").ifEmpty { null }
    Collapsible("Details", summary, tag = "entry-details") {
        Rows {
            details.forEach { (label, value) ->
                SRow(label, Modifier.heightIn(min = 48.dp)) { RowValue(value, modifier = Modifier.weight(1f, fill = false)) }
            }
        }
    }
}

/** What was typed, separate from what is shown: "Showing: Original · Inserted: Polished". */
@Composable private fun DeliveryLine(row: Dictation, selected: TextVersion) {
    val inserted = row.insertedKind
    val (line, status) = row.deliveryLine()
    val text = if (inserted != null && row.insertedAttempt?.textOf(inserted) != selected.text) "Showing: ${selected.label} · Inserted: ${inserted.label} · verified" else line
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("delivery-line").semantics(mergeDescendants = true) { }) {
        LineIcon(if (inserted != null) "okCircle" else if (status == Status.Warn) "alertTri" else "info", size = 18.dp, tint = status.textColor())
        Text("$text · ${selected.attempt.whereLabel()}", style = W.type.small, color = status.textColor())
    }
}

/** The current engine in words, so a retry says where it will run. */
@Composable private fun retryLabel(): String {
    val choice = DictationChoice(LocalContext.current)
    return if (choice.isPhone()) "On this phone · ${choice.model()}" else DirectCloud.selectedProvider(LocalContext.current).let { "Cloud · ${CloudProviders.get(it).name}" }
}

/** Contextual notices: each failure states its consequence and offers only its own next action. */
@Composable private fun EntryNotices(vm: WriterViewModel, row: Dictation, idle: Boolean, navigate: (String) -> Unit, select: (TextKind) -> Unit, confirm: (String) -> Unit) {
    val view = row.view
    val engine = retryLabel()
    if (row.busy && view != null) {
        Notice(stageWords(view.stage), listOfNotNull(row.pendingWhere, "Your audio is saved.").joinToString(" · "), Status.Neutral) {
            WButton(if (view.stage == ProcessingStage.POLISHING) "Stop polishing · keep original" else "Stop processing · keep audio", vm::stopProcessing, kind = ButtonKind.Secondary, icon = "stop")
        }
    }
    when (row.attention()) {
        Attention.NOT_INSERTED -> Notice("Saved, not inserted", deliveryReason(row.ledger?.reasonCode.orEmpty()) + " Nothing was typed. To type it into a field, focus the field and use Insert here on the floating button.", Status.Warn, Modifier.testTag("entry-recovery")) {
            WButton("Copy", { vm.copySaved(row.id) }, icon = "copy")
            WButton("Mark handled", { vm.markHandled(row.id) }, kind = ButtonKind.Secondary)
        }
        Attention.UNCONFIRMED -> Notice("Check the field", "$PRODUCT_NAME typed into the field but could not read it back. It may already be there, so check before copying. Nothing will be typed again automatically.", Status.Warn, Modifier.testTag("entry-recovery")) {
            WButton("Copy", { vm.copySaved(row.id) }, icon = "copy")
            WButton("It's there", { vm.markHandled(row.id) }, kind = ButtonKind.Secondary)
        }
        Attention.FAILED -> Notice("Transcription failed · audio saved", ((view?.error?.message ?: row.note).ifBlank { "The engine did not return text." }) + " Nothing was inserted.", Status.Err, Modifier.testTag("entry-failed")) {
            WButton("Retry · $engine", { vm.retry(row.id) }, enabled = idle && row.audioAvailable, icon = "refresh")
            when (view?.error?.action) {
                ProcessingAction.OPEN_CLOUD_SETTINGS -> WButton("Check API key", { navigate("Settings/${com.metrix.writer.ui.settings.SettingsRoutes.KEYS}") }, kind = ButtonKind.Secondary)
                ProcessingAction.OPEN_MODELS, ProcessingAction.CHOOSE_SMALLER_MODEL -> WButton("Phone models", { navigate("Settings/${com.metrix.writer.ui.settings.SettingsRoutes.MODELS}") }, kind = ButtonKind.Secondary)
                else -> {}
            }
            if (row.pending) WButton("New cloud attempt with current settings", { confirm("replace") }, enabled = idle, kind = ButtonKind.Secondary)
        }
        Attention.INTERRUPTED -> Notice("Recording recovered", "Writer stopped while this was in progress. The audio is saved. It will not be typed anywhere.", Status.Warn) {
            WButton("Transcribe again · $engine", { vm.retry(row.id) }, enabled = idle && row.audioAvailable, icon = "refresh")
            if (row.pending) WButton("New cloud attempt with current settings", { confirm("replace") }, enabled = idle, kind = ButtonKind.Secondary)
        }
        Attention.NOT_TRANSCRIBED -> Notice("Not transcribed", "Audio saved on this phone.", Status.Warn) {
            WButton("Transcribe now · $engine", { vm.retry(row.id) }, enabled = idle && row.audioAvailable, icon = "wave")
        }
        Attention.POLISH_INCOMPLETE -> Notice("Polishing did not finish", "Your original and corrections are saved. Finishing keeps the request's saved settings.", Status.Warn) {
            WButton("Finish polishing", { vm.resume(row.id) }, enabled = idle, icon = "sparkle")
            WButton("Use current polishing settings", { confirm("cleanup") }, enabled = idle, kind = ButtonKind.Secondary)
        }
        null -> {}
    }
    if (row.stoppedWithAudio && row.audioAvailable)
        Notice("Stopped without transcribing", "Audio saved on this phone. Nothing was inserted.", Status.Neutral) {
            WButton("Transcribe now · $engine", { vm.retry(row.id) }, enabled = idle, icon = "wave")
        }
    val attempt = row.insertedAttempt ?: row.latest ?: return
    if (attempt.latePolish) Notice("Polished version ready · not typed anywhere", "The original was typed. This polished version arrived later and is only saved here.", Status.Neutral) {
        WButton("View polished", { select(TextKind.POLISHED) }, kind = ButtonKind.Secondary)
    }
    attempt.polishNotice()?.let { (title, body) ->
        Notice(title, body, if (attempt.polishReason == "user_skipped" || attempt.polishReason == null) Status.Neutral else Status.Warn, Modifier.testTag("entry-polish-notice")) {
            if (CompanionPreferences(LocalContext.current).cleanup() != "off")
                WButton("Polish again", { confirm("process:${attempt.id}") }, enabled = idle && !row.pending && !row.postprocessing, kind = ButtonKind.Secondary)
        }
    }
}

@Composable private fun EntryMenu(open: Boolean, close: () -> Unit, row: Dictation, selected: TextVersion?, idle: Boolean, vm: WriterViewModel, navigate: (String) -> Unit,
                                  onSaveAudio: () -> Unit, onExport: () -> Unit, confirm: (String) -> Unit) {
    val context = LocalContext.current
    val audio = row.audioAvailable && row.capture != "capturing"
    DropdownMenu(expanded = open, onDismissRequest = close, containerColor = W.colors.surface, shape = RoundedCornerShape(Corner.card)) {
        if (selected != null) {
            WMenuItem("Export text", "download") { close(); onExport() }
            WMenuItem("Add a correction", "book") { close(); navigate("Settings/Words") }
        }
        WMenuItem("Share audio", "share", enabled = audio) { close(); vm.action {
            val uri = AudioExportProvider.snapshot(context, vm.manager.store, row.id)
            withContext(Dispatchers.Main) { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/wav").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share audio")) }
        } }
        WMenuItem("Save audio as…", "download", enabled = audio) { close(); onSaveAudio() }
        WMenuItem(if (row.pending) "Resume transcription" else "Transcribe again", "refresh", enabled = audio && idle && !row.postprocessing) { close(); vm.retry(row.id) }
        WMenuItem("Delete dictation", "trash", enabled = idle && !row.pending && !row.postprocessing, danger = true, modifier = Modifier.testTag("entry-delete")) { close(); confirm("delete") }
    }
}

/** Every version and attempt, one panel per attempt: model, location, status, and each text with its Copy. Failed attempts keep their error. */
@Composable private fun VersionsSheet(vm: WriterViewModel, row: Dictation, idle: Boolean, close: () -> Unit, confirm: (String) -> Unit) {
    val context = LocalContext.current
    val inserted = row.insertedAttempt
    val c = W.colors
    ModalBottomSheet(onDismissRequest = close, modifier = Modifier.testTag("versions-sheet"), containerColor = c.canvas,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), scrimColor = c.scrim) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Versions & attempts", style = W.type.heading, color = c.text, modifier = Modifier.padding(horizontal = 6.dp).semantics { heading() })
            row.attempts.asReversed().forEachIndexed { index, attempt ->
                GroupTitle("Attempt ${row.attempts.size - index}", Modifier.padding(top = 8.dp),
                    meta = listOfNotNull(attempt.model, attempt.whereLabel(), attempt.latency?.let(::seconds)).joinToString(" · "))
                Panel {
                    Rows {
                        if (attempt.state != "succeeded") SRow(if (attempt.state == "failed") "Failed" else attempt.state.replaceFirstChar(Char::uppercase),
                            description = attempt.error, titleColor = c.bad, icon = "xCircle", iconTint = c.bad)
                        attempt.textVersions(withEarlier = true).forEach { version ->
                            val typed = inserted == attempt && !version.earlier && attempt.textOf(attempt.typedKind()) == version.text
                            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(version.label, style = W.type.label, color = c.text2)
                                        if (typed) StatusPill("Inserted", Status.Ok)
                                    }
                                    SpokenText(version.text, maxLines = 1)
                                }
                                RoundAction("copy", "Copy ${version.label} from attempt ${row.attempts.size - index}") {
                                    copyToClipboard(context, "$PRODUCT_NAME ${version.label}", version.text); vm.notify("${version.label} copied.")
                                }
                            }
                        }
                        if (attempt.state == "succeeded" && CompanionPreferences(context).cleanup() != "off")
                            CommandRow("Polish this attempt again…", { close(); confirm("process:${attempt.id}") }, enabled = idle && !row.pending && !row.postprocessing, icon = "sparkle")
                    }
                }
            }
        }
    }
}

/** Confirms actions with a consequence: delete, a new paid request, or a new polish. */
@Composable private fun EntryConfirm(vm: WriterViewModel, row: Dictation, action: String, close: () -> Unit) {
    val context = LocalContext.current
    val polish = action.startsWith("process")
    val prefs = CompanionPreferences(context)
    val model = prefs.cleanup().let { if (it == "off") null else runCatching { "${CloudProviders.get(it.substringBefore('/')).name} · ${it.substringAfter('/')}" }.getOrDefault(it) }
    ProtectedAlertDialog(onDismissRequest = close,
        title = { Text(when { action == "delete" -> "Delete this dictation?"; polish -> "Polish again?"; else -> "Use current settings?" }, style = W.type.heading, color = W.colors.text) },
        text = { Text(when {
            action == "delete" -> "This removes the audio, transcripts, insertion record and $PRODUCT_NAME’s cached shares on this phone. Recipient copies, files you exported elsewhere, cloud provider retention and OS backups are outside this deletion. Already-open shares may remain readable. This is not secure storage erasure."
            polish -> "Sends the transcript text (not audio) to ${model ?: "your polishing provider"} in the cloud. This may cost money. The result is saved as a new version and is not typed anywhere. The original stays available."
            else -> "The previous outcome may be unknown. A new cloud request can incur another charge. Earlier audio and text stay saved."
        }, style = W.type.body, color = W.colors.text2) },
        confirmButton = { WButton(if (action == "delete") "Delete" else "Continue", {
            when { action == "delete" -> vm.delete(row.id); action == "replace" -> vm.replacePending(row.id); action == "cleanup" -> vm.replaceCleanup(row.id); else -> vm.cleanup(row.id, action.substringAfter(':')) }
            close()
        }, kind = if (action == "delete") ButtonKind.Danger else ButtonKind.Primary, tag = "confirm-$action".substringBefore(':')) },
        dismissButton = { WButton("Cancel", close, kind = ButtonKind.Ghost) })
}
