package com.metrix.writer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.metrix.writer.ui.design.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import com.metrix.writer.CompanionPreferences
import org.json.JSONObject

// Both sides of a pair are searched, the way the desktop snippet search does it:
// you rarely remember the spoken trigger, you remember the text it inserts.
private fun searchable(kind: String, entry: JSONObject): String = when (kind) {
    "corrections" -> entry.optString("from") + "\n" + entry.optString("to")
    "snippets" -> entry.optString("phrase") + "\n" + entry.optString("text")
    else -> entry.optString("text")
}

@Composable fun DictionaryScreen(vm: WriterViewModel, revision: Int) {
    val prefs = remember { CompanionPreferences(vm.context) }
    var kind by rememberSaveable { mutableStateOf("hints") }
    val document = remember(revision) { prefs.document() }
    val array = document.getJSONArray(kind)
    val entries = (0 until array.length()).map { array.getJSONObject(it) }
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    // Keep each entry's own position in the saved document: editing, enabling and
    // deleting address the stored array, never the filtered view.
    val matches = entries.withIndex().filter { (_, entry) -> term.isEmpty() || searchable(kind, entry).contains(term, ignoreCase = true) }
    val noun = if (kind == "hints") "word" else if (kind == "snippets") "snippet" else "correction"
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var delete by rememberSaveable { mutableStateOf<Int?>(null) }
    val kinds = listOf("hints" to "Words", "corrections" to "Corrections", "snippets" to "Snippets")
    val c = W.colors
    // One list: the header scrolls away, so entries keep room at 360 x 640 dp and 150 % text.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    LazyColumn(Modifier.widthIn(max = 600.dp).fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                Segmented("Dictionary list", kinds, kinds.first { it.first == kind }, { it.second }, { kind = it.first })
                Footnote(when(kind) { "hints" -> "Names and terms to help recognition."; "corrections" -> "Replace a recurring spelling with your preferred text."; else -> "Say a short trigger to insert exact text." })
                SearchField(query, { query = it }, "Search ${noun}s", tag = "dictionary-search")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entries.isNotEmpty()) Text("${matches.size} of ${entries.size} ${noun}${if (entries.size == 1) "" else "s"}", Modifier.weight(1f).padding(start = 6.dp), style = W.type.label, color = c.text3)
                    else Spacer(Modifier.weight(1f))
                    WButton("Add entry", { editing = -1 }, icon = "plus", small = true)
                }
            }
        }
        if (matches.isEmpty()) item {
            if (term.isEmpty()) EmptyState("Make it yours", "Add your first $noun.", "Dictionary")
            else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyState("No matching entries", "No $noun here matches “$term”. The other half of a saved pair is searched too.", "Dictionary")
                WButton("Clear search", { query = "" }, kind = ButtonKind.Secondary, small = true)
            }
        }
        itemsIndexed(matches) { position, (index, entry) ->
            val name = entry.optString(if (kind == "corrections") "from" else if (kind == "snippets") "phrase" else "text")
            val enabled = entry.optBoolean("enabled", true)
            // The entries read as one panel: each row is a slice of it, rounded at the ends, hairlines between.
            Row(Modifier.fillMaxWidth().panelSlice(position == 0, position == matches.lastIndex).heightIn(min = 64.dp).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, style = W.type.rowTitle, color = if (enabled) c.text else c.text3)
                    if (kind != "hints") Text(entry.getString(if(kind == "corrections") "to" else "text"), style = W.type.small, color = c.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                EntryAction("pen", "Edit") { editing = index }
                EntryAction("trash", "Delete") { delete = index }
                Box(Modifier.size(56.dp, 48.dp).toggleable(enabled, role = Role.Switch) { on -> vm.action { val fresh = prefs.document(); fresh.getJSONArray(kind).getJSONObject(index).put("enabled", on); prefs.saveDocument(fresh) } }
                    .semantics { contentDescription = "Enable $name" }, contentAlignment = Alignment.Center) { Toggle(enabled) }
            }
        }
    }
    }
    editing?.let { index ->
        val entry = if (index < 0) JSONObject() else entries[index]
        val keys = when (kind) { "hints" -> listOf("text"); "corrections" -> listOf("from", "to"); else -> listOf("phrase", "text") }
        var first by rememberSaveable(kind,index) { mutableStateOf(entry.optString(keys[0])) }
        var second by rememberSaveable(kind,index) { mutableStateOf(if (keys.size == 2) entry.optString(keys[1]) else "") }
        var error by remember { mutableStateOf<String?>(null) }
        ProtectedAlertDialog(onDismissRequest = { editing = null }, title = { Text(if(index < 0) "Add entry" else "Edit entry") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(first, { first = it }, label = { Text(when(kind) { "hints" -> "Word or name"; "corrections" -> "Spoken text"; else -> "Spoken trigger" }) },
                    shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(), textStyle = W.type.body, modifier = Modifier.fillMaxWidth())
                if (keys.size == 2) OutlinedTextField(second, { second = it }, label = { Text(if(kind == "corrections") "Replacement" else "Exact inserted text") }, minLines = if(kind == "snippets") 3 else 1,
                    shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(), textStyle = W.type.body, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, style = W.type.small, color = W.colors.bad) }
            }
        }, confirmButton = { WButton("Save", {
            try {
                val fresh = prefs.document(); val values = fresh.getJSONArray(kind)
                val value = JSONObject().put(keys[0], first).put("enabled", entry.optBoolean("enabled", true))
                if(keys.size == 2) value.put(keys[1], second)
                // An edit keeps the entry's identity, so sync treats it as the same entry.
                if(index >= 0) value.put("id", entry.getString("id")).put("origin", entry.getString("origin"))
                if(index < 0) values.put(value) else values.put(index,value)
                prefs.saveDocument(fresh); editing = null; vm.notify("Dictionary saved.")
            } catch (e: Exception) { error = e.message }
        }) }, dismissButton = { WButton("Cancel", { editing = null }, kind = ButtonKind.Ghost) })
    }
    delete?.let { index -> ProtectedAlertDialog(onDismissRequest = { delete = null }, title = { Text("Delete this entry?") }, text = { Text("Saved dictations keep their original dictionary snapshot.") },
        confirmButton = { WButton("Delete", { vm.action { val fresh=prefs.document();fresh.getJSONArray(kind).remove(index);prefs.saveDocument(fresh) };delete=null }, kind = ButtonKind.Danger) },
        dismissButton = { WButton("Cancel", { delete = null }, kind = ButtonKind.Ghost) }) }
}

/** A 44 dp icon action at a row's end; [label] is its accessible name and text. */
@Composable private fun EntryAction(icon: String, label: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp, 48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { text = AnnotatedString(label) },
        contentAlignment = Alignment.Center) {
        LineIcon(icon, size = 20.dp, tint = W.colors.text2)
    }
}

/**
 * Draws one slice of a panel behind a lazy-list row: the paper fill, the hairline ring with 20 dp
 * corners at the [first] and [last] rows, and a hairline between rows.
 */
@Composable internal fun Modifier.panelSlice(first: Boolean, last: Boolean): Modifier {
    val c = W.colors
    val radius = with(LocalDensity.current) { Corner.panel.toPx() }
    val stroke = with(LocalDensity.current) { 1.dp.toPx() }
    return drawWithContent {
        // Extend the shape past the row's open edges and clip, so only the closed ends are rounded.
        val top = if (first) 0f else -radius * 2
        val bottom = if (last) size.height else size.height + radius * 2
        clipRect {
            drawRoundRect(c.surface, Offset(0f, top), Size(size.width, bottom - top), CornerRadius(radius))
            drawRoundRect(c.line, Offset(stroke / 2, top + stroke / 2), Size(size.width - stroke, bottom - top - stroke), CornerRadius(radius), style = Stroke(stroke))
            if (!first) drawLine(c.line, Offset(16.dp.toPx(), 0f), Offset(size.width - 16.dp.toPx(), 0f), stroke)
        }
        drawContent()
    }
}

@Composable internal fun writerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = W.colors.accent, unfocusedBorderColor = W.colors.lineStrong,
    focusedContainerColor = W.colors.surface, unfocusedContainerColor = W.colors.surface,
    focusedLabelColor = W.colors.accentText, cursorColor = W.colors.accent,
)
