package com.metrix.writer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.metrix.writer.*
import com.metrix.writer.ui.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The visible plan is the exact saved choice the queue executes. */
@Composable internal fun ReprocessHistory(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit, batchQueue: ReprocessBatch? = null,
                                          startOpen: Boolean = false, onClose: () -> Unit = {}) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(startOpen) }
    LaunchedEffect(open) { if (!open && startOpen) onClose() }
    var operation by remember { mutableStateOf("transcribe") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var batches by remember { mutableStateOf(emptyList<JSONObject>()) }
    var paid by remember { mutableStateOf(setOf<String>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var compare by remember { mutableStateOf<Pair<String,String>?>(null) }
    val queue = remember(context, batchQueue) { batchQueue ?: ReprocessBatch.get(context) }
    LaunchedEffect(open) {
        while (open) {
            try { batches = withContext(Dispatchers.IO) { queue.list() } }
            catch (failure: Exception) { error = failure.message }
            delay(650)
        }
    }
    val c = W.colors
    WButton("Reprocess selected recordings", { open = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "refresh")
    if (open) ProtectedAlertDialog(onDismissRequest = { open = false }, title = { Text("Reprocess saved recordings", style = W.type.heading, color = c.text) },
        confirmButton = { WButton("Close", { open = false }, kind = ButtonKind.Secondary) },
        text = { Column(Modifier.fillMaxWidth().heightIn(max=560.dp).verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("Select up to 32 saved items and review the model and possible charges before starting. Results become separate linked versions, never inserted automatically. Interrupted batches wait for explicit resume.",
                style = W.type.small, color = c.text2)
            Segmented("Reprocess", listOf("transcribe", "cleanup"), operation, { if (it == "transcribe") "Saved audio" else "Saved raw text" }, { operation = it })
            Text(if(operation=="transcribe") "Transcribe saved audio using current speech settings" else "Clean up saved raw text using current dictionary, snippets and polishing settings",
                style = W.type.small, color = c.text3)
            Panel(padding = PaddingValues(horizontal = 14.dp)) {
                Rows {
                    state.records.forEach { row ->
                        val on = row.id in selected
                        SRow(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.created)),
                            Modifier.toggleable(on, enabled = on || selected.size < ReprocessBatch.MAX_ITEMS, role = Role.Checkbox) { checked -> selected = if (checked) selected + row.id else selected - row.id },
                            description = "${row.latest?.model ?: "No saved text"} · ${row.capture}" + if (!row.audioAvailable) "\nAudio unavailable · saved-text cleanup remains possible" else "") {
                            Check(on)
                        }
                    }
                }
            }
            Text("Audio availability is checked per item in the plan. Missing audio does not prevent cleanup of saved raw text.", style = W.type.caption, color = c.text3)
            if (state.historyNext != null) WButton("Load more saved items", vm::loadMoreHistory, kind = ButtonKind.Ghost)
            WButton("Review batch plan (${selected.size})", { vm.action { queue.plan(selected.toList(), operation) } }, Modifier.fillMaxWidth(), enabled = selected.isNotEmpty() && !state.actionBusy)
            error?.let { Text(it, style = W.type.small, color = c.bad) }
            batches.forEach { batch ->
                val id=batch.getString("id"); val rows=batch.getJSONArray("items"); val status=batch.getString("state")
                Panel(padding = PaddingValues(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${batch.getString("operation")} · $status", style = W.type.bodyStrong, color = c.text, modifier = Modifier.weight(1f))
                        }
                        Text(batch.getString("provider_model"), style = W.type.small, color = c.text2)
                        val choice=batch.getJSONObject("choice"); val options=choice.getJSONObject("options")
                        Text("Language: ${options.getString("input_language")} · ${options.getJSONObject("output_language").getString("mode")}", style = W.type.small, color = c.text2)
                        val policy=choice.optJSONObject("policy")
                        policy?.optJSONObject("fallback")?.let { Text("Fallback: ${it.getString("provider")} / ${it.getString("model")}", style = W.type.small, color = c.text2) }
                        if(batch.getBoolean("paid_work")) Text("${batch.getInt("likely_paid_items")} likely paid items; up to ${rows.length()} selected items may use cloud models. Fallbacks can add requests. Provider rates apply; interrupted requests may already be billed.",
                            style = W.type.small, color = c.warn)
                        if(status in setOf("planned","paused")) {
                            if(batch.getBoolean("paid_work")) SRow("I understand this batch may incur cloud charges",
                                Modifier.toggleable(id in paid, role = Role.Checkbox) { paid = if (it) paid + id else paid - id }) { Check(id in paid) }
                            WButton(if(status=="paused") "Resume batch explicitly" else "Start reviewed batch", { vm.action { queue.start(id, id in paid) } }, Modifier.fillMaxWidth(),
                                enabled = !state.actionBusy && (id in paid || !batch.getBoolean("paid_work")))
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if(status in setOf("planned","paused","running")) WButton("Cancel batch", { vm.action { queue.cancel(id) } }, kind = ButtonKind.Secondary)
                            if(status!="running") WButton("Delete batch plan", { vm.action { queue.delete(id) } }, kind = ButtonKind.DangerSoft)
                        }
                        (0 until rows.length()).forEach { index ->
                            val item=rows.getJSONObject(index)
                            Text("Item ${index+1} · ${item.getString("state")}${if(item.optBoolean("reuse_available")) " · matching stage available" else ""}", style = W.type.rowTitle, color = c.text)
                            item.optString("error").takeIf{it.isNotEmpty()}?.let{ Text(it, style = W.type.small, color = c.bad) }
                            if(item.getString("state")=="succeeded") FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                WButton("Compare version${if(item.has("reused_from")) " · reused successful stage" else ""}", {
                                    vm.action {
                                        val original = runCatching { CompanionProcessing.find(vm.manager.store.load(item.getString("source_session_id")),item.getString("source_job_id")) }.getOrNull()
                                        val jobs=vm.manager.store.load(item.getString("version_session_id")).getJSONArray("attempts")
                                        val version=jobs.getJSONObject(jobs.length()-1)
                                        val text=version.optString("cleaned_text",version.optString("dictionary_text",CompanionProcessing.raw(version)))
                                        withContext(Dispatchers.Main) { compare=(original?.let(CompanionProcessing::deliveryText) ?: "No earlier saved text") to ("Raw text:\n${CompanionProcessing.raw(version)}\n\nNew result:\n$text") }
                                    }
                                }, kind = ButtonKind.Secondary)
                                WButton("Open separate version", { open=false; navigate("History/${item.getString("version_session_id")}") }, kind = ButtonKind.Ghost)
                            }
                        }
                    }
                }
            }
        } })
    compare?.let { texts -> ProtectedAlertDialog(onDismissRequest={compare=null}, title={ Text("Compare historical version", style = W.type.heading, color = c.text) },
        confirmButton={ WButton("Close", { compare=null }, kind = ButtonKind.Secondary) },
        text={ Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Earlier result", style = W.type.label, color = c.accentText); Text(texts.first, style = W.type.body, color = c.text)
            HorizontalDivider(color = c.line); Text(texts.second, style = W.type.body, color = c.text)
        } }) }
}

/** History → ⋮ → Select and reprocess: the same reviewed batch flow, opened directly. */
@Composable internal fun ReprocessPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit, close: () -> Unit) {
    Page {
        Footnote("Reprocess saved recordings as separate versions. Nothing is inserted automatically, and paid work is confirmed first.")
        ReprocessHistory(vm, state, navigate, startOpen = true, onClose = close)
    }
}
