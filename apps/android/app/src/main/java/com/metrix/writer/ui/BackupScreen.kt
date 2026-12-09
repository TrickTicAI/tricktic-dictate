package com.metrix.writer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import com.metrix.writer.ui.design.*
import com.metrix.writer.ui.settings.hairlineAbove
import com.metrix.writer.PRODUCT_NAME
import com.metrix.writer.sync.Contract
import com.metrix.writer.sync.ContractException
import com.metrix.writer.sync.ImportPlan
import com.metrix.writer.sync.PortableStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Fixed text for a refused import file. The file's contents are never shown or logged. */
internal fun importProblem(error: ContractException) = when (error.reason) {
    "unsupported_version" -> "This file was made by a newer version of $PRODUCT_NAME. Update to import it. Nothing was changed."
    "too_large" -> "This file is larger than a $PRODUCT_NAME export can be. Nothing was changed."
    "duplicate_id" -> "This file lists the same entry twice. Nothing was changed."
    else -> "This isn't a valid $PRODUCT_NAME settings export. Nothing was changed."
}

/** One preview row; the same rows serve file import and account restore. [note] marks what needs attention. */
@Composable internal fun PreviewRow(title: String, detail: String, note: String?, trailing: @Composable () -> Unit = {}) {
    val c = W.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = W.type.rowTitle, color = c.text)
            Text(detail, style = W.type.small, color = c.text3)
            note?.let { Text(it, style = W.type.small, color = c.warn) }
        }
        trailing()
    }
}

/** A row with a checkbox at its end; the whole row toggles it. */
@Composable internal fun CheckRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, tag: String? = null) {
    SRow(title, Modifier.toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        titleColor = if (enabled) W.colors.text else W.colors.text3) { Check(checked) }
}

/** Two choices stacked at a preview row's end, for a difference the user resolves. */
@Composable internal fun PairChoice(first: String, firstOn: Boolean, onFirst: () -> Unit, second: String, secondOn: Boolean, onSecond: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
        FilterPill(first, firstOn, onFirst)
        FilterPill(second, secondOn, onSecond)
    }
}

/** A group: a title that also anchors settings search, a panel, and an optional footnote. */
@Composable private fun BackupGroup(title: String, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(rememberSearchReveal(title, RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GroupTitle(title)
        Panel(content = content)
        footer?.let { Footnote(it) }
    }
}

/** Settings → Export & import: move settings and the dictionary between devices without an account. */
@Composable internal fun BackupPage(vm: WriterViewModel) {
    val context = vm.context
    val store = remember { PortableStore(context) }
    val scope = rememberCoroutineScope()
    var settings by rememberSaveable { mutableStateOf(true) }
    var dictionary by rememberSaveable { mutableStateOf(true) }
    var replace by rememberSaveable { mutableStateOf(false) }
    var file by remember { mutableStateOf<ByteArray?>(null) }
    var plan by remember { mutableStateOf<ImportPlan?>(null) }
    var keepLocal by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<Triple<String, String, Long>?>(null) }
    LaunchedEffect(Unit) { undo = withContext(Dispatchers.IO) { store.undoAvailable() } }

    fun run(block: suspend () -> String?) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            message = try { withContext(Dispatchers.IO) { block() } } catch (error: ContractException) { importProblem(error) }
                catch (error: Exception) { error.message?.takeIf { error is IllegalStateException } ?: "That didn't work. Nothing was changed." }
            undo = withContext(Dispatchers.IO) { store.undoAvailable() }
            busy = false
        }
    }
    fun previewAgain() {
        val bytes = file ?: return
        val categories = setOfNotNull("settings".takeIf { settings }, "dictionary".takeIf { dictionary })
        if (categories.isEmpty()) { plan = null; return }
        run { plan = store.previewFile(bytes, categories, if (replace) "replace_selected" else "merge"); keepLocal = emptyMap(); null }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run {
            val backup = store.exportBackup()
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(backup.toString(2).toByteArray(Charsets.UTF_8)) }
            "Exported ${backup.getJSONArray("settings").length()} settings and ${backup.getJSONArray("dictionary").length()} dictionary entries. No keys, recordings, history or account are in the file."
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readNBytes(Contract.MAX_FILE_BYTES + 1) }
            if (bytes.size > Contract.MAX_FILE_BYTES) throw ContractException("too_large")
            val categories = setOfNotNull("settings".takeIf { settings }, "dictionary".takeIf { dictionary })
            check(categories.isNotEmpty()) { "Choose settings, dictionary or both first." }
            plan = store.previewFile(bytes, categories, if (replace) "replace_selected" else "merge")
            file = bytes; keepLocal = emptyMap()
            null
        }
    }

    val c = W.colors
    Page {
        BackupGroup("Export", "Snippets are saved as written. Keep the file somewhere private.") {
            Collapsible("What's included", "Settings and dictionary · never keys or recordings") {
                Text("Included: speech language, dictation engine, polishing and wording choices, polishing instructions, theme, and every dictionary word, correction and snippet.", style = W.type.small, color = c.text2)
                Spacer(Modifier.height(6.dp))
                Text("Never included: API keys, recordings, transcripts, microphone, floating control, permissions and downloaded models.", style = W.type.small, color = c.text3)
            }
            Box(Modifier.hairlineAbove().padding(vertical = 16.dp)) {
                WButton("Export to a file…", { exporter.launch("tricktic-dictate-settings.json") }, Modifier.fillMaxWidth(), icon = "upload", enabled = !busy, tag = "backup-export")
            }
        }
        BackupGroup("Import", "Nothing changes until you review the preview and tap Apply.") {
            Rows {
                CheckRow("Settings", settings, { settings = it; previewAgain() }, enabled = !busy)
                CheckRow("Dictionary", dictionary, { dictionary = it; previewAgain() }, enabled = !busy)
                ToggleRow("Replace the dictionary", replace, { replace = it; previewAgain() }, enabled = !busy && dictionary, tag = "backup-replace",
                    description = if (replace) "Replace: remove dictionary entries that aren't in the file" else "Merge: add to what's on this phone")
                Box(Modifier.padding(vertical = 16.dp)) {
                    WButton("Choose a file…", { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, Modifier.fillMaxWidth(),
                        kind = ButtonKind.Secondary, icon = "download", enabled = !busy && (settings || dictionary), tag = "backup-import")
                }
            }
        }
        plan?.let { current ->
            BackupGroup("Preview", "Applying never downloads a model, adds a key, or starts a recording or cloud request.") {
                val shown = current.items.filter { it.action != "unchanged" }
                val same = current.items.count { it.action == "unchanged" }
                Rows {
                    if (shown.isEmpty()) SRow("Everything in this file is already on this phone.")
                    shown.forEach { item ->
                        when (item.action) {
                            "conflict" -> PreviewRow(item.title, item.detail, "Different on this phone. Choose which to keep.") {
                                PairChoice("This phone", keepLocal[item.id] == true, { keepLocal = keepLocal + (item.id to true) },
                                    "File", keepLocal[item.id] == false, { keepLocal = keepLocal + (item.id to false) })
                            }
                            "preserve" -> PreviewRow(item.title, item.detail, "Kept for export, not applied: ${item.reason}")
                            "remove" -> PreviewRow(item.title, item.detail, null)
                            else -> PreviewRow(item.title, item.detail, null)
                        }
                    }
                    Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (same > 0) Text("$same already the same on this phone.", style = W.type.small, color = c.text3)
                        ButtonRow {
                            WButton("Apply", { run {
                                val receipt = store.apply(current.importId, keepLocal)
                                if (receipt.getString("state") == "applied") { plan = null; file = null; "Imported. You can undo this import below." }
                                else when (receipt.getString("reason")) {
                                    "stale_preview" -> { plan = null; "Settings or the dictionary changed since this preview. Choose the file again. Nothing was changed." }
                                    "conflict" -> "Choose which version to keep for each difference first."
                                    else -> "Could not save the import. Nothing was changed."
                                }
                            } }, Modifier.weight(1f), enabled = !busy && current.conflicts.all { it.id in keepLocal }, tag = "backup-apply")
                            WButton("Cancel", { plan = null; file = null }, Modifier.weight(1f), kind = ButtonKind.Secondary, enabled = !busy)
                        }
                    }
                }
            }
        }
        undo?.let { (snapshot, importId, revision) ->
            BackupGroup("Undo", "Available until you discard it or import again.") {
                Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Put back the settings and dictionary from before the last import or restore.", style = W.type.body, color = c.text2)
                    ButtonRow {
                        WButton("Undo last import", { run {
                            val receipt = store.rollback(importId, snapshot, revision)
                            if (receipt.getString("state") == "applied") "Undone. Your earlier settings and dictionary are back." else "Something changed after that import, so it can't be undone safely. Nothing was changed."
                        } }, Modifier.weight(1f), kind = ButtonKind.Secondary, icon = "undo", enabled = !busy, tag = "backup-undo")
                        WButton("Discard", { run { store.discardUndo(); null } }, Modifier.weight(1f), kind = ButtonKind.Ghost, enabled = !busy)
                    }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surface3)
        message?.let { Text(it, style = W.type.body, color = c.text, modifier = Modifier.padding(horizontal = 6.dp).testTag("backup-message")) }
    }
}
