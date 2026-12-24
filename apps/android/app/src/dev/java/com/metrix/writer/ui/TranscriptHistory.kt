package com.metrix.writer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrix.writer.ui.design.*
import com.metrix.writer.account.AuthState
import com.metrix.writer.sync.TranscriptStore
import com.metrix.writer.sync.TranscriptSync
import com.metrix.writer.sync.objects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable internal fun TranscriptConsent(engineOverride: TranscriptSync? = null) {
    val context = LocalContext.current
    val engine = remember { engineOverride ?: WriterAccounts.transcripts(context) }
    val status by engine.status.collectAsState()
    val scope = rememberCoroutineScope()
    var mode by rememberSaveable { mutableStateOf("future_only") }
    var understood by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val c = W.colors
    Section("Transcript sync", "Separate from settings and dictionary. Signing in never uploads History.") {
        Text("Text only: original wording, corrections, polishing and your edits. Audio, saved keys and retry requests stay on this phone.", style = W.type.small, color = c.text2)
        Text("Firebase storage is encrypted in transit and at rest, but service administrators can read it. It is not end-to-end encrypted.", style = W.type.small, color = c.text2)
        if (!engine.uploadsAllowed) Text("Transcript uploads are disabled in this build.", style = W.type.small, color = c.warn, modifier = Modifier.testTag("transcripts-privacy-hold"))
        if (!status.enabled) {
            Segmented("History to sync", listOf("future_only", "include_existing"), mode,
                { if (it == "future_only") "Only future recordings" else "Include existing history on this phone" }, { mode = it })
            SRow("I agree to store transcript text with my account.",
                Modifier.toggleable(understood, role = Role.Checkbox) { understood = it }.testTag("transcripts-consent")) { Check(understood) }
        }
        fun act(block: suspend () -> Unit) {
            busy = true; message = null
            scope.launch {
                message = try { withContext(Dispatchers.IO) { block() }; null } catch (_: Exception) { "Could not complete this change. Your saved text remains on this phone." }
                busy = false
            }
        }
        if (status.enabled) {
            SRow("Transcript sync is on", description = "${status.pending} changes waiting") { StatusPill("On", Status.Ok) }
            ButtonRow {
                WButton("Sync text now", { act { engine.runOnce() } }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = "refresh", enabled = !busy)
                WButton("Turn off", { act { engine.disable(); engine.runOnce() } }, Modifier.weight(1f).semantics { contentDescription = "Turn off transcript sync" },
                    kind = ButtonKind.DangerSoft, enabled = !busy)
            }
        } else WButton("Turn on transcript sync", { act { engine.enable(mode); engine.runOnce() } }, Modifier.fillMaxWidth(),
            enabled = understood && engine.uploadsAllowed && !busy, tag = "transcripts-enable")
        Text("Turning off stops new transfers. Uploaded text stays in your account until you use Delete cloud data.", style = W.type.caption, color = c.text3)
        (message ?: status.problem?.let(::transcriptProblem))?.let { Notice(it, null, Status.Warn) }
    }
}

private fun transcriptProblem(kind: String) = when (kind) {
    "offline" -> "Offline. Text changes are saved and retry when this phone reconnects."
    "not_set_up" -> "Cloud storage is not set up for this build."
    "turned_off" -> "Transcript consent changed or cloud data was deleted. Review consent before syncing again."
    "retained" -> "Some versions could not upload. They are retained on this phone."
    "privacy_hold" -> "Transcript uploads are disabled in this build."
    "quota" -> "Cloud storage is full or busy. Saved text will retry later."
    else -> "Text sync needs attention. Saved text remains on this phone; check your sign-in and try again."
}

@Composable internal fun TranscriptHistory(engineOverride: TranscriptSync? = null) {
    val context = LocalContext.current
    val engine = remember { engineOverride ?: WriterAccounts.transcripts(context) }
    val status by engine.status.collectAsState()
    LaunchedEffect(engine) { engine.refresh() }
    val snapshot by WriterAccounts.get(context).snapshots.collectAsState()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var kept by remember(snapshot.generation) { mutableStateOf(TranscriptStore.read(AtomicFile(File(context.filesDir, "kept-transcripts.json")))?.objects()?.values.orEmpty().toList()) }
    var deleteKept by remember { mutableStateOf<String?>(null) }
    val accountRows = if (status.account == snapshot.account) status.records else emptyList()
    val rows = (accountRows + kept).distinctBy { it.getString("id") }
    val c = W.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Footnote("Text-only copies. Audio is not downloaded; playback, transcription retry and automatic insertion are unavailable.", Modifier.testTag("transcripts-no-audio"))
        if (snapshot.state == AuthState.GUEST && kept.isEmpty()) Footnote("Sign in to see this account’s copies. Your local recordings remain in History.")
        SearchField(query, { query = it }, "Search synced text")
        notice?.let { Notice(it, null, Status.Warn) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (status.next != null) item { WButton("Load more text copies", { scope.launch { withContext(Dispatchers.IO) { engine.loadMore() } } }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary) }
            if (rows.isEmpty()) item { EmptyState("No synced text yet", "Text copies from your account appear here.", "cloud") }
            items(rows.filter { it.getJSONObject("content").getJSONObject("data").getString("text").contains(query, true) }, key = { it.getString("id") }) { record ->
                val id = record.getString("id"); val data = record.getJSONObject("content").getJSONObject("data")
                val value = data.getString("text")
                Panel(padding = PaddingValues(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Chip(when(data.getString("kind")) { "original" -> "Original wording"; "corrected" -> "Corrected wording"; "cleaned" -> "Polished wording"; else -> "Edited version" }, Tone.Accent)
                    SpokenText(value)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        WButton("Copy", { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Transcript", value)) }, icon = "copy")
                        if (accountRows.any { it.getString("id") == id }) {
                            WButton("Save an edit", { editing = id; text = value }, kind = ButtonKind.Secondary)
                            WButton("Delete", { deleting = id }, kind = ButtonKind.DangerSoft)
                        } else WButton("Delete local copy", { deleteKept = id }, kind = ButtonKind.DangerSoft)
                    }
                } }
            }
        }
    }
    deleteKept?.let { id -> ProtectedAlertDialog(onDismissRequest = { deleteKept = null }, title = { Text("Delete the kept copy?", style = W.type.heading, color = c.text) },
        text = { Text("Removes this text and its versions from this phone. Your account and recorded audio are unchanged.", style = W.type.body, color = c.text2) },
        confirmButton = { WButton("Delete local copy", {
            synchronized(TranscriptStore.LOCK) {
                val file = AtomicFile(File(context.filesDir, "kept-transcripts.json"))
                val all = TranscriptStore.read(file) ?: org.json.JSONObject()
                all.objects().filter { (key, value) -> key == id || value.getJSONObject("content").getJSONObject("data").optString("original_record_id") == id }
                    .keys.forEach(all::remove)
                TranscriptStore.write(file, all); kept = all.objects().values.toList()
            }
            deleteKept = null
        }, kind = ButtonKind.Danger) }, dismissButton = { WButton("Cancel", { deleteKept = null }, kind = ButtonKind.Ghost) }) }
    editing?.let { id -> ProtectedAlertDialog(onDismissRequest = { editing = null }, title = { Text("Save a separate edited version", style = W.type.heading, color = c.text) },
        text = { OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(Corner.field), textStyle = W.type.body,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.lineStrong, focusedContainerColor = c.surface,
                unfocusedContainerColor = c.surface, focusedTextColor = c.text, unfocusedTextColor = c.text, cursorColor = c.accent)) },
        confirmButton = { WButton("Save version", { scope.launch { try { withContext(Dispatchers.IO) { engine.edit(id, text); engine.runOnce() }; editing = null } catch (_: Exception) { notice = "Could not save this edit." } } }) },
        dismissButton = { WButton("Cancel", { editing = null }, kind = ButtonKind.Ghost) }) }
    deleting?.let { id -> ProtectedAlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this text?", style = W.type.heading, color = c.text) },
        text = { Text("When sync is on, deletion also reaches your account. Deleting an original removes all its synced versions. Local recorded audio is kept.", style = W.type.body, color = c.text2) },
        confirmButton = { WButton("Delete text", { scope.launch { try { withContext(Dispatchers.IO) { engine.delete(id); engine.runOnce() }; deleting = null } catch (_: Exception) { notice = "Could not save this deletion." } } }, kind = ButtonKind.Danger) },
        dismissButton = { WButton("Cancel", { deleting = null }, kind = ButtonKind.Ghost) }) }
}
