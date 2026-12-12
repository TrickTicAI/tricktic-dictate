package com.metrix.writer.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrix.writer.*
import com.metrix.writer.ui.Page
import com.metrix.writer.ui.ProtectedAlertDialog
import com.metrix.writer.ui.WriterState
import com.metrix.writer.ui.WriterViewModel
import com.metrix.writer.ui.SettingsSearch
import com.metrix.writer.ui.rememberSearchReveal
import com.metrix.writer.ui.design.Banner
import com.metrix.writer.ui.design.ButtonKind
import com.metrix.writer.ui.design.Collapsible
import com.metrix.writer.ui.design.Corner
import com.metrix.writer.ui.design.Footnote
import com.metrix.writer.ui.design.LineIcon
import com.metrix.writer.ui.design.Panel
import com.metrix.writer.ui.design.RowValue
import com.metrix.writer.ui.design.SRow
import com.metrix.writer.ui.design.Segmented
import com.metrix.writer.ui.design.W
import com.metrix.writer.ui.design.WButton
import com.metrix.writer.ui.design.Tone as DTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What gets inserted, as one choice. It maps exactly onto the stored
 * preferences: As spoken = `raw`, With my corrections = `dictionary`,
 * Polished = `cleaned` with a polishing model. Polished text falls back to the
 * corrected, then the spoken, wording, so corrections and snippets are kept.
 */
internal enum class Wording(val delivery: String, val title: String) {
    Spoken("raw", "As spoken"), Corrected("dictionary", "With my corrections"), Polished("cleaned", "Polished");

    companion object {
        fun of(prefs: CompanionPreferences): Wording = when (prefs.delivery()) {
            "raw" -> Spoken
            "dictionary" -> Corrected
            else -> if (prefs.cleanup() != "off") Polished else Corrected // cleaned without a model inserts the corrected text
        }
    }
}

/** "3 seconds", "2.5 seconds". */
private fun seconds(ms: Long): String = (ms / 1000.0).let { if (it == Math.floor(it)) "${it.toLong()} seconds" else "$it seconds" }

internal object Polishing {
    /** The model Polished uses, or would use when turned on: current, else last chosen, else none. */
    fun target(context: Context): String? {
        val prefs = CompanionPreferences(context)
        return prefs.cleanup().takeIf { it != "off" } ?: prefs.lastCleanup()?.takeIf {
            runCatching { CloudProviders.cleanupAllowed(context, it.substringBefore('/'), it.substringAfter('/')) }.getOrDefault(false)
        }
    }

    fun modelLabel(choice: String) = "${CloudProviders.modelName(choice.substringBefore('/'), choice.substringAfter('/'))} · ${CloudProviders.get(choice.substringBefore('/')).name}"

    fun usable(context: Context, choice: String?) = choice != null && DirectCloud(context, choice.substringBefore('/')).configured()

    /** The Settings list row. */
    fun summary(context: Context): Pair<String, Tone> {
        val prefs = CompanionPreferences(context)
        return when (Wording.of(prefs)) {
            Wording.Spoken -> "As spoken" to Tone.Neutral
            Wording.Corrected -> "With my corrections" to Tone.Neutral
            Wording.Polished -> {
                val choice = prefs.cleanup()
                if (usable(context, choice)) "Polished · ${CloudProviders.modelName(choice.substringBefore('/'), choice.substringAfter('/'))} · wait ${(prefs.polishTimeoutMs() / 1000.0).let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }} s" to Tone.Neutral
                else "Polished · ${CloudProviders.get(choice.substringBefore('/')).name} key needed" to Tone.Attention
            }
        }
    }

    fun sample(language: String) = if (language == "he") "שלום מה שלומך רציתי לשאול על הפגישה מחר בשלוש אם זה עדיין מתאים"
        else "hi how are you i wanted to ask about the meeting tomorrow at three is that still ok"

    fun instructionsSummary(context: Context): String {
        val prefs = CompanionPreferences(context)
        return if (prefs.polishStyle() == "light") "Light · punctuation only"
        else if (prefs.isPolishDefault()) "Like the computer"
        else "Like the computer · edited"
    }
}

/** Text field colours from the design tokens, for the few multi-line and ID fields. */
@Composable internal fun writerFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = W.colors.accent, unfocusedBorderColor = W.colors.lineStrong, focusedLabelColor = W.colors.accentText,
    unfocusedLabelColor = W.colors.text3, cursorColor = W.colors.accent, focusedContainerColor = W.colors.surface, unfocusedContainerColor = W.colors.surface,
    disabledContainerColor = W.colors.surface2, errorBorderColor = W.colors.bad, errorLabelColor = W.colors.bad, errorSupportingTextColor = W.colors.bad,
    focusedTextColor = W.colors.text, unfocusedTextColor = W.colors.text, focusedSupportingTextColor = W.colors.text3, unfocusedSupportingTextColor = W.colors.text3,
)

@Composable internal fun PolishingPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    state.revision
    val context = vm.context
    val prefs = remember { CompanionPreferences(context) }
    val wording = Wording.of(prefs)
    val cleanup = prefs.cleanup()
    var trial by rememberSaveable { mutableStateOf<List<String>?>(null) } // sample, result
    var backupPicker by rememberSaveable { mutableStateOf(false) }
    fun choose(next: Wording) {
        if (state.actionBusy) return
        when (next) {
            Wording.Spoken, Wording.Corrected -> vm.action {
                prefs.save("off", next.delivery, prefs.cleanupReasoning()); vm.notify("${next.title}: saved.")
            }
            Wording.Polished -> {
                val target = Polishing.target(context)
                if (target != null && Polishing.usable(context, target)) vm.action {
                    prefs.save(target, "cleaned", prefs.cleanupReasoning()); vm.notify("Polished with ${Polishing.modelLabel(target)}.")
                } else navigate("Settings/${SettingsRoutes.POLISHING_MODEL}")
            }
        }
    }
    Page {
        SettingsGroup("What gets typed", choices = true, footer = "Your spoken words are always kept in History.") {
            RadioRow(Wording.Spoken.title, "Exactly the words you said", wording == Wording.Spoken, { choose(Wording.Spoken) }, tag = "wording-raw")
            RadioRow(Wording.Corrected.title, "Your corrections and snippets applied", wording == Wording.Corrected, { choose(Wording.Corrected) }, tag = "wording-dictionary")
            RadioRow(Wording.Polished.title, "Grammar and punctuation fixed online", wording == Wording.Polished, { choose(Wording.Polished) }, tag = "wording-cleaned")
        }
        if (cleanup != "off" && wording != Wording.Polished) Banner("Polishing still runs in the background",
            "${Polishing.modelLabel(cleanup)} polishes each dictation; the result is kept in History but not typed.", DTone.Warn, icon = "alertTri") {
            WButton("Stop background polishing", { vm.action { prefs.save("off", prefs.delivery(), prefs.cleanupReasoning()); vm.notify("Background polishing stopped.") } },
                kind = ButtonKind.Secondary, small = true, enabled = !state.actionBusy)
        }
        if (wording == Wording.Polished) {
            val provider = CloudProviders.get(cleanup.substringBefore('/'))
            val model = cleanup.substringAfter('/')
            val usable = Polishing.usable(context, cleanup)
            SettingsGroup("Polishing", footer = "Only text is sent for polishing, never audio, also for dictations transcribed offline.") {
                NavRow("Model", CloudProviders.modelName(provider.id, model), { navigate("Settings/${SettingsRoutes.POLISHING_MODEL}") }, tag = "polishing-model")
                NavRow("Instructions", Polishing.instructionsSummary(context), { navigate("Settings/${SettingsRoutes.POLISHING_INSTRUCTIONS}") }, tag = "polishing-instructions")
                val keyState = Keys.state(context, provider)
                NavRow(SettingsRoutes.keyPage(provider), null, { navigate("Settings/${SettingsRoutes.keyPage(provider)}") },
                    trailing = { StatusChip(Keys.label(keyState), if (usable) Keys.tone(keyState) else Tone.Attention) })
                NavRow("Polishing options", "Effort: ${CustomTextModels.reasoningLabel(prefs.cleanupReasoning())}",
                    { navigate("Settings/${SettingsRoutes.POLISHING_OPTIONS}") })
                GroupBlock {
                    WButton("Try polishing", {
                        val sample = Polishing.sample(DictationChoice(context).language())
                        vm.action {
                            val result = DirectCloud(context, provider.id).tryPolishing(model, sample, prefs.cleanupReasoning())
                            withContext(Dispatchers.Main) { trial = listOf(sample, result) }
                            vm.notify("Polishing works with ${Polishing.modelLabel(cleanup)}.")
                        }
                    }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "sparkle", enabled = usable && !state.actionBusy, tag = "polishing-try")
                    Footnote("Sends one sample sentence to ${provider.name}. Costs a tiny amount.")
                    trial?.let { (before, after) -> TrialResult(before, after) }
                }
            }
            val backup = prefs.fallbackCleanup()
            SettingsGroup("When polishing fails or is slow", footer = "Then your original with corrections is typed. A later answer is kept in History, never typed.") {
                val backupLabel = if (backup == "off") "None" else CloudProviders.modelName(backup.substringBefore('/'), backup.substringAfter('/'))
                SRow("Fallback model", Modifier.hairlineAbove().clickable(role = Role.Button) { backupPicker = !backupPicker }.testTag("polishing-fallback")) {
                    RowValue(backupLabel, modifier = Modifier.weight(1f, fill = false))
                    LineIcon("chevD", size = 18.dp, tint = W.colors.text3, modifier = Modifier.rotate(if (backupPicker) 180f else 0f))
                }
                if (backupPicker) {
                    RadioRow("No fallback", null, backup == "off", { vm.action { prefs.saveReliability("off"); backupPicker = false; vm.notify("Fallback off.") } })
                    CloudProviders.all.filter { it.text }.forEach { option ->
                        CloudProviders.cleanupModels(context, option.id).forEach { candidate ->
                            val choice = "${option.id}/${candidate.id}"
                            if (choice != cleanup) RadioRow(candidate.name, "${option.name} · ${if (DirectCloud(context, option.id).configured()) "key saved" else "key needed"}", backup == choice, {
                                vm.action { prefs.saveReliability(choice); backupPicker = false; vm.notify("Fallback saved. Check a sample to verify it.") }
                            }, tag = "fallback-${option.id}-${candidate.id}")
                        }
                    }
                }
                if (backup != "off") {
                    val backupProvider = CloudProviders.get(backup.substringBefore('/'))
                    val backupKey = Keys.state(context, backupProvider)
                    NavRow(SettingsRoutes.keyPage(backupProvider), null, { navigate("Settings/${SettingsRoutes.keyPage(backupProvider)}") },
                        trailing = { StatusChip(Keys.label(backupKey), Keys.tone(backupKey)) })
                    if (backupProvider.id == provider.id) InfoRow("Shared provider", "A quota or outage at ${provider.name} can affect both models.", Tone.Attention)
                    GroupBlock {
                        WButton("Check fallback", {
                            vm.action {
                                val sample = Polishing.sample(DictationChoice(context).language())
                                val result = DirectCloud(context, backupProvider.id).tryPolishing(backup.substringAfter('/'), sample, "provider_default")
                                withContext(Dispatchers.Main) { trial = listOf(sample, result) }
                                vm.notify("Fallback sample succeeded with ${Polishing.modelLabel(backup)}.")
                            }
                        }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, enabled = DirectCloud(context, backupProvider.id).configured() && !state.actionBusy,
                            tag = "polishing-check-fallback")
                        Footnote("A saved key alone does not prove the model answers.")
                    }
                }
                val wait = prefs.polishTimeoutMs()
                val waits = listOf(3000L, 5000L, 10000L)
                SRow("Wait up to", rememberSearchReveal("If polishing is slow", RoundedCornerShape(Corner.field)).hairlineAbove().testTag("polishing-wait"),
                    description = if (wait !in waits) "Custom: ${seconds(wait)}" else null) {
                    Segmented("Polishing wait limit", waits, wait, { "${it / 1000}s" }, { choice ->
                        if (choice != wait) vm.action { prefs.saveReliability(backup, prefs.fallbackAfterMs(), choice); vm.notify("Polishing wait saved.") }
                    }, Modifier.width(190.dp))
                }
            }
            Panel {
                Collapsible("Advanced", if (prefs.polishStyle() == "super") "Polish check: ${POLISH_CHECKS.find { it.first == prefs.polishCheck() }?.second ?: prefs.polishCheck()}"
                    else "Wait and backup timing", initiallyOpen = SettingsSearch.pending("Polish check")) {
                    if (prefs.polishStyle() == "super") Column(rememberSearchReveal("Polish check", RoundedCornerShape(Corner.field)).selectableGroup()) {
                        Text("Polish check", style = W.type.label, color = W.colors.text2, modifier = Modifier.padding(top = 4.dp, bottom = 2.dp))
                        val current = prefs.polishCheck()
                        POLISH_CHECKS.forEach { (id, title, detail) ->
                            RadioRow(title, detail, current == id, {
                                if (!state.actionBusy) vm.action { prefs.savePolishCheck(id); vm.notify("Polish check: $title.") }
                            }, tag = "polish-check-$id")
                        }
                        Footnote("A refused sentence stays as you said it; the rest stays polished.", Modifier.padding(vertical = 6.dp))
                    }
                    InfoRow("Wait timing", "Measured after transcription." + (if (backup != "off") " The backup gets at least two seconds." else ""))
                    if (backup != "off") InfoRow("Backup starts after ${prefs.fallbackAfterMs() / 1000.0} seconds", "A failure or invalid response starts it immediately. Both requests can be charged.")
                }
            }
        }
    }
}

/** The sample sentence before and after polishing. */
@Composable private fun TrialResult(before: String, after: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.field)).background(W.colors.surface2).padding(14.dp).testTag("polishing-trial"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Before", style = W.type.caption, color = W.colors.text3)
        Text(before, style = W.type.small, color = W.colors.text2)
        Spacer(Modifier.height(4.dp))
        Text("After", style = W.type.caption, color = W.colors.accentText)
        Text(after, style = W.type.body, color = W.colors.text)
    }
}

/** What each polish check refuses, as the computer's Super mode describes it. */
private val POLISH_CHECKS = listOf(
    Triple("strict", "Strict", "Refuses any answer that drops or changes a number, date, negation, hedge such as “maybe”, or the speaker."),
    Triple("balanced", "Balanced", "Refuses answers that change numbers, dates or names, lose or move a negation, or answer instead of rewriting. Dropping “maybe” or rewording a negation is allowed."),
    Triple("off", "Off", "Uses whatever the model returns, as long as it keeps your languages. Check consequential text yourself: numbers and negations are not verified."),
)

/** Polishing models grouped by provider. A provider without a key offers to add one, then selects the tapped model. */
@Composable internal fun PolishingModelPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    state.revision
    val context = vm.context
    val prefs = remember { CompanionPreferences(context) }
    val current = if (Wording.of(prefs) == Wording.Polished) prefs.cleanup() else null
    Page {
        CloudProviders.all.filter { it.text }.forEach { provider ->
            val configured = DirectCloud(context, provider.id).configured()
            val added = CustomTextModels(context).forProvider(provider.id).map { it.model }.toSet()
            SettingsGroup(provider.name, footer = provider.note.takeIf { !provider.transcribes && it.isNotEmpty() }) {
                if (!configured) NavRow("Add ${provider.name} key", null, {
                    PendingChoice.polishing = null; navigate("Settings/${SettingsRoutes.keyPage(provider)}")
                }, icon = "key", trailing = { StatusChip("Needed", Tone.Attention) })
                CloudProviders.cleanupModels(context, provider.id).forEach { model ->
                    val id = "${provider.id}/${model.id}"
                    val detail = when {
                        model == CloudProviders.recommendedPolish -> "Recommended for polishing dictation"
                        model.id in added -> "Added by you"
                        else -> null
                    }
                    RadioRow(model.name, detail, current == id, {
                        if (state.actionBusy) return@RadioRow
                        if (configured) vm.action {
                            prefs.save(id, "cleaned", prefs.cleanupReasoning()); vm.notify("Polished with ${Polishing.modelLabel(id)}.")
                        } else { PendingChoice.polishing = id; navigate("Settings/${SettingsRoutes.keyPage(provider)}") }
                    }, enabled = true, tone = Tone.Neutral, tag = "polish-${provider.id}-${model.id}")
                }
            }
        }
        SettingsGroup(footer = "Only the text of a dictation is sent, never audio.") {
            NavRow("Your own models", "Add by ID", { navigate("Settings/${SettingsRoutes.POLISHING_OPTIONS}") })
        }
    }
}

/** The advanced part of polishing: thinking effort and models added by ID. */
@Composable internal fun PolishingOptionsPage(vm: WriterViewModel, state: WriterState) {
    state.revision
    val context = vm.context
    val prefs = remember { CompanionPreferences(context) }
    val store = remember { CustomTextModels(context) }
    val textProviders = CloudProviders.all.filter { it.text }
    var provider by rememberSaveable { mutableStateOf(prefs.cleanup().takeIf { it != "off" }?.substringBefore('/') ?: textProviders.first().id) }
    var custom by rememberSaveable { mutableStateOf("") }
    var customError by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<CustomTextModel?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val reasoning = prefs.cleanupReasoning()
    Page {
        SettingsGroup("Thinking effort", footer = "A model that does not accept the chosen level fails that polishing request; the saved transcript is kept.") {
            CustomTextModels.REASONING.forEach { level ->
                RadioRow(CustomTextModels.reasoningLabel(level), when (level) {
                    "provider_default" -> "Sends nothing; the provider decides"
                    "off" -> "Asks the model not to think"
                    else -> null
                }, reasoning == level, {
                    if (!state.actionBusy) vm.action { prefs.save(prefs.cleanup(), prefs.delivery(), level); vm.notify("Thinking effort: ${CustomTextModels.reasoningLabel(level)}.") }
                })
            }
        }
        key(revision) {
            SettingsGroup("Your own models", footer = "Add a model by the ID its provider publishes. $PRODUCT_NAME cannot check it in advance; use Try polishing after choosing it.") {
                val entries = store.list()
                entries.forEach { entry ->
                    SRow(entry.model, Modifier.hairlineAbove(), description = CloudProviders.get(entry.provider).name) {
                        WButton("Remove", { removing = entry }, kind = ButtonKind.DangerSoft, small = true)
                    }
                }
                if (entries.isEmpty()) InfoRow("None added", "See Polishing model")
                GroupBlock {
                    Segmented("Provider", textProviders.map { it.id }, provider, { CloudProviders.get(it).name }, { provider = it; customError = null })
                    OutlinedTextField(custom, { custom = it; customError = null }, label = { Text("Model ID") },
                        placeholder = { Text(if (provider == "openrouter") "publisher/model" else "model-id") },
                        singleLine = true, isError = customError != null, shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(),
                        modifier = Modifier.fillMaxWidth().testTag("custom-model-id"))
                    customError?.let { Text(it, color = W.colors.bad, style = W.type.small) }
                    WButton("Add model", {
                        val entry = custom.trim()
                        val problem = CustomTextModels.validate(store.list() + CustomTextModel(provider, entry))
                        if (problem != null) customError = problem else {
                            store.add(provider, entry); custom = ""; revision++
                            vm.notify("Added $entry for ${CloudProviders.get(provider).name}. Choose it on Polishing model, then try polishing.")
                        }
                    }, Modifier.fillMaxWidth(), icon = "plus", enabled = custom.isNotBlank())
                }
            }
        }
    }
    removing?.let { entry -> ProtectedAlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove ${entry.model}?") },
        text = { Text("Saved transcripts and history are unchanged. Polishing requests naming this model need it added again.") },
        confirmButton = { WButton("Remove", {
            store.remove(entry.provider, entry.model)
            if (prefs.cleanup() == "${entry.provider}/${entry.model}") prefs.save("${entry.provider}/${CloudProviders.get(entry.provider).cleanup.first().id}", prefs.delivery(), prefs.cleanupReasoning())
            removing = null; revision++
        }, kind = ButtonKind.Danger, small = true) },
        dismissButton = { WButton("Cancel", { removing = null }, kind = ButtonKind.Ghost, small = true) }) }
}

/** The instructions the polishing model follows: Super like the computer, or Light punctuation-only. */
@Composable internal fun PolishingInstructionsPage(vm: WriterViewModel, state: WriterState) {
    state.revision
    val context = vm.context
    val prefs = remember { CompanionPreferences(context) }
    val style = prefs.polishStyle()
    val formatting = prefs.polish().formatting
    val stored = prefs.polish().instructions
    var draft by rememberSaveable { mutableStateOf(stored) }
    var lastStored by rememberSaveable { mutableStateOf(stored) }
    if (stored != lastStored) {
        if (draft == lastStored) draft = stored // Unedited: follow the synced value.
        lastStored = stored
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    fun update(next: PolishFormatting) {
        if (!state.actionBusy) vm.action { prefs.savePolish(style, prefs.polish().instructions, next); vm.notify("Writing style saved.") }
    }
    Page {
        SettingsGroup("Style", choices = true, footer = "The style stays on this phone; the instructions sync with your computer.") {
            RadioRow("Like the computer", "Full polish: grammar, sentences and paragraphs", style == "super", {
                if (!state.actionBusy) vm.action { prefs.savePolish("super", prefs.polish().instructions, prefs.polish().formatting); vm.notify("Polishes like the computer.") }
            }, tag = "polish-style-super")
            RadioRow("Light", "Punctuation, capitals and spacing only", style == "light", {
                if (!state.actionBusy) vm.action { prefs.savePolish("light", prefs.polish().instructions, prefs.polish().formatting); vm.notify("Light polishing.") }
            }, tag = "polish-style-light")
        }
        SettingsGroup("Instructions", footer = "Changes apply to the next dictation and sync to your computer.") {
            GroupBlock {
                OutlinedTextField(draft, { next ->
                    draft = next
                    val problem = PolishPrompts.validate(next)
                    error = problem
                    if (problem == null) prefs.savePolish(style, next, formatting)
                }, label = { Text("Polishing instructions") }, minLines = 4, maxLines = 12, isError = error != null,
                    supportingText = { Text(error ?: "${draft.toByteArray(Charsets.UTF_8).size} / 16,384 bytes") },
                    shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(), textStyle = W.type.body,
                    modifier = Modifier.fillMaxWidth().testTag("polish-instructions"))
                WButton("Reset to default", {
                    if (!state.actionBusy) vm.action { prefs.resetPolish(); draft = PolishPrompts.SUPER; error = null; vm.notify("Polishing instructions reset.") }
                }, kind = ButtonKind.Secondary, small = true, icon = "rotateCcw",
                    enabled = (style != "super" || draft != PolishPrompts.SUPER || formatting != PolishFormatting()) && !state.actionBusy, tag = "polish-reset")
            }
        }
        if (style == "super") SettingsGroup("Writing style", footer = "The same preferences as the computer's Super mode.") {
            GroupBlock {
                val rewrites = listOf("light" to "Light", "polished" to "Polished", "concise" to "Concise")
                Text("Rewrite strength", style = W.type.label, color = W.colors.text2)
                Segmented("Rewrite strength", rewrites.map { it.first }, formatting.rewrite, { id -> rewrites.first { it.first == id }.second },
                    { if (!state.actionBusy) update(formatting.copy(rewrite = it)) }, tag = { "polish-rewrite-$it" })
                val layouts = listOf("automatic" to "Natural paragraphs", "single_line" to "One line")
                Text("Layout", style = W.type.label, color = W.colors.text2)
                Segmented("Layout", layouts.map { it.first }, formatting.layout, { id -> layouts.first { it.first == id }.second },
                    { if (!state.actionBusy) update(formatting.copy(layout = it)) }, tag = { "polish-layout-$it" })
            }
            SwitchRow("Remove fillers and false starts", null, formatting.removeFillers, { update(formatting.copy(removeFillers = it)) },
                enabled = !state.actionBusy, tag = "polish-fillers")
            SwitchRow("Resolve spoken corrections", null, formatting.selfCorrections, { update(formatting.copy(selfCorrections = it)) },
                enabled = !state.actionBusy, tag = "polish-corrections")
            SwitchRow("Format lists automatically", if (formatting.layout == "single_line") "One line keeps lists inline" else null, formatting.lists,
                { update(formatting.copy(lists = it)) }, enabled = formatting.layout != "single_line" && !state.actionBusy, tag = "polish-lists")
            SwitchRow("Recognize spoken punctuation", null, formatting.spokenPunctuation, { update(formatting.copy(spokenPunctuation = it)) },
                enabled = !state.actionBusy, tag = "polish-punctuation")
        }
    }
}
