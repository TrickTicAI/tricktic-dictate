package com.metrix.writer.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.metrix.writer.*
import com.metrix.writer.ui.Page
import com.metrix.writer.ui.ProtectedAlertDialog
import com.metrix.writer.ui.WriterState
import com.metrix.writer.ui.WriterViewModel
import com.metrix.writer.ui.rememberSearchReveal
import com.metrix.writer.ui.design.Banner
import com.metrix.writer.ui.design.ButtonKind
import com.metrix.writer.ui.design.ButtonRow
import com.metrix.writer.ui.design.Corner
import com.metrix.writer.ui.design.Footnote
import com.metrix.writer.ui.design.GroupTitle
import com.metrix.writer.ui.design.SRow
import com.metrix.writer.ui.design.Segmented
import com.metrix.writer.ui.design.W
import com.metrix.writer.ui.design.WButton
import com.metrix.writer.ui.design.Tone as DTone

/** Phone models on disk that pass a quick file check; the selected engine may still verify them again. */
internal fun installedPhoneModels(models: PhoneModels): List<String> =
    models.models().map { it.getString("id") }.filter { runCatching { models.file(it).isFile }.getOrDefault(false) }

/** Whether new dictations can run: a cloud engine needs a key, a phone engine an installed model. */
internal fun engineReady(context: android.content.Context): Boolean {
    val choice = DictationChoice(context)
    return if (choice.isPhone()) runCatching { PhoneModels(context).file(choice.model()).exists() }.getOrDefault(false)
    else DirectCloud(context).configured()
}

/**
 * Where speech is recognised. Location comes first, in words; models follow. Moving from the phone
 * to the cloud is always confirmed, because audio then leaves the phone; a cancelled confirmation
 * changes nothing. Saved settings are read as they are, so existing choices and keys stay unchanged.
 */
@Composable internal fun SpeechEnginePage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    state.revision
    val context = vm.context
    val choice = DictationChoice(context)
    val phone = choice.isPhone()
    val selected = DirectCloud.selectedProvider(context)
    val models = remember { PhoneModels(context) }
    val installed = installedPhoneModels(models)
    var confirmCloud by rememberSaveable { mutableStateOf<String?>(null) } // provider id awaiting confirmation
    fun useCloud(id: String) {
        if (state.actionBusy) return
        val cloud = DirectCloud(context, id)
        if (cloud.configured()) vm.useCloudEngine(id)
        else { PendingChoice.engine = id; navigate("Settings/${SettingsRoutes.keyPage(CloudProviders.get(id))}") }
    }
    fun chooseCloud(id: String) { if (phone) confirmCloud = id else useCloud(id) }
    fun choosePhone() {
        if (state.actionBusy || state.transfer != null) return
        val model = choice.model().takeIf { it in installed } ?: installed.firstOrNull()
        if (model == null) navigate("Settings/${SettingsRoutes.MODELS}") else vm.usePhoneEngine(model)
    }
    Page {
        val ready = engineReady(context)
        SettingsGroup("Active") {
            val provider = CloudProviders.get(selected)
            SRow(if (phone) "On this phone" else "Cloud · ${provider.name}", Modifier.testTag("active-engine"),
                description = if (phone) "${choice.model()} · offline" else CloudProviders.modelName(selected, DirectCloud(context, selected).model()),
                icon = if (phone) "phoneDev" else "cloud") {
                StatusChip(when { ready -> "Ready"; phone -> "Model needed"; else -> "Key needed" }, if (ready) Tone.Ok else Tone.Attention)
            }
        }
        Column(rememberSearchReveal("Where speech runs", RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("Where speech runs")
            Segmented("Where speech runs", listOf(true, false), phone, { if (it) "On this phone" else "Cloud" },
                { if (it) { if (!phone) choosePhone() } else if (phone) chooseCloud(selected) },
                tag = { if (it) "location-phone" else "location-cloud" })
            Footnote(when {
                !phone -> "Audio goes to the provider with your own key. Charges may apply."
                installed.isEmpty() -> "Audio stays on this phone. Download a model first."
                else -> "Audio stays on this phone and works offline. No key needed."
            })
        }
        if (!phone) SettingsGroup("Cloud providers", choices = true, footer = CloudProviders.transcribers.map { it.note }.filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { null }) {
            CloudProviders.transcribers.forEach { provider ->
                val cloud = DirectCloud(context, provider.id)
                val active = selected == provider.id
                RadioRow(provider.name, if (cloud.configured()) CloudProviders.modelName(provider.id, cloud.model()) else "No key · tap to add one", active,
                    { chooseCloud(provider.id) }, tone = if (!cloud.configured() && active) Tone.Attention else Tone.Neutral, tag = "engine-${provider.id}")
            }
            CloudProviders.transcribers.find { it.id == selected }?.let { provider ->
                NavRow("Speech model", CloudProviders.modelName(provider.id, DirectCloud(context, provider.id).model()),
                    { navigate("Settings/${SettingsRoutes.SPEECH_MODEL}") })
            }
        }
        if (phone) SettingsGroup("Phone models", choices = true, footer = "Speed and accuracy vary by model and language.") {
            installed.forEach { id ->
                RadioRow(id, null, choice.model() == id, {
                    if (!state.actionBusy && state.transfer == null) vm.usePhoneEngine(id)
                }, tag = "engine-phone-$id")
            }
            if (installed.isEmpty()) InfoRow("No phone model yet", "Download one")
            NavRow("Manage phone models", if (installed.isEmpty()) null else "${installed.size} installed", { navigate("Settings/${SettingsRoutes.MODELS}") })
        }
        Footnote("Saved dictations keep the engine they used. $PRODUCT_NAME never switches between phone and cloud by itself.")
    }
    confirmCloud?.let { id ->
        val provider = CloudProviders.get(id)
        ProtectedAlertDialog(onDismissRequest = { confirmCloud = null },
            title = { Text("Use ${provider.name} for speech?") },
            text = { Text("For each new dictation, $PRODUCT_NAME sends your recorded audio from this phone directly to ${provider.name}, using your own API key. " +
                "${provider.name} may charge your account and keeps data under its own terms. Saved dictations keep the engine they used, and $PRODUCT_NAME never switches back to the phone by itself.") },
            confirmButton = { WButton("Use ${provider.name}", { confirmCloud = null; useCloud(id) }, small = true, tag = "cloud-consent-accept") },
            dismissButton = { WButton("Cancel", { confirmCloud = null }, kind = ButtonKind.Ghost, small = true, tag = "cloud-consent-cancel") })
    }
}

/** The selected cloud provider's speech models. */
@Composable internal fun SpeechModelPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    state.revision
    val context = vm.context
    val provider = CloudProviders.get(DirectCloud.selectedProvider(context))
    val cloud = DirectCloud(context, provider.id)
    val current = cloud.model()
    Page {
        SettingsGroup(provider.name, choices = true, footer = listOfNotNull(provider.note.ifEmpty { null },
            if (provider.id != "gemini") "Audio upload: up to 25 MB per file. Longer recordings stay saved for export or another engine." else null).joinToString(" ").ifEmpty { null }) {
            provider.speech.forEach { model ->
                RadioRow(model.name, null, model.id == current, {
                    if (!state.actionBusy) vm.action {
                        cloud.saveSelection(model.id, DictationChoice(context).language())
                        if (cloud.configured()) DictationChoice(context).useCloud(provider.id)
                        vm.notify("New dictations use ${model.name}.")
                    }
                })
            }
            if (provider.speech.none { it.id == current }) InfoRow("Previously selected", "$current. Choose a supported model for new dictations; saved attempts keep their settings.", Tone.Attention)
        }
        SettingsGroup("Access", footer = "Saved dictations keep the model they used.") {
            val key = Keys.state(context, provider)
            NavRow(SettingsRoutes.keyPage(provider), null, { navigate("Settings/${SettingsRoutes.keyPage(provider)}") },
                trailing = { StatusChip(Keys.label(key), Keys.tone(key)) })
            InfoRow("Model access", cloud.accessStatus())
            GroupBlock {
                WButton("Check model access", {
                    vm.action { cloud.checkAccess(current); vm.notify("Model access checked. A dictation is the final test.") }
                }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "check",
                    enabled = cloud.configured() && !state.actionBusy && provider.speech.any { it.id == current })
            }
        }
    }
}

/**
 * Three separate settings (MW-ANDROID-02): the language spoken, how it is written, and the app's
 * language. Changing one never changes another. Translation is not offered yet (U-4): it is shown
 * as coming later and nothing is stored for it.
 */
@Composable internal fun LanguagesPage(vm: WriterViewModel) {
    val choice = DictationChoice(vm.context)
    var language by rememberSaveable { mutableStateOf(choice.language()) }
    val choices = if (choice.isPhone()) PhoneModels(vm.context).languages(choice.model()) else listOf("en", "he", "mixed")
    Page {
        Column(rememberSearchReveal("I speak", RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("I speak")
            Segmented("I speak", choices, language, { CompanionUi.languageName(it) }, { code ->
                if (code != language) {
                    language = code
                    vm.action { if (choice.isPhone()) choice.save(true, choice.model(), code) else choice.saveLanguage(code) }
                }
            }, tag = { "speak-$it" })
            Footnote("For new dictations. Mixed keeps both Hebrew and English; choices depend on your model.")
        }
        SettingsGroup(footer = "$PRODUCT_NAME keeps the language you speak; it does not translate. Hebrew reads right to left on its own.") {
            InfoRow("Write it as", "As spoken", tag = "write-as-spoken")
            InfoRow("App language", "English", tag = "app-language")
        }
    }
}

/** Download, import, verify and remove phone models; choosing the engine lives on Speech engine. */
@Composable internal fun PhoneModelsPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    val models = remember { PhoneModels(vm.context) }
    val choice = DictationChoice(vm.context)
    var imported by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> val id = imported; imported = null; if (uri != null && id != null) vm.transfer(id, uri) }
    val idle = state.transfer == null && !state.processing && state.capture == "idle"
    Page {
        state.transfer?.let {
            SettingsGroup("Model transfer") {
                GroupBlock {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = W.colors.accent, trackColor = W.colors.surface3)
                    Text(it, style = W.type.small, color = W.colors.text2)
                    WButton("Pause transfer", vm::pauseTransfer, kind = ButtonKind.Secondary, small = true, icon = "pause")
                }
            }
        }
        if (choice.isPhone() && models.models().none { it.getString("id") == choice.model() })
            Banner("The selected model was removed", "Choose another engine. Your saved audio and transcripts are kept.", DTone.Warn, icon = "alertTri")
        models.models().forEach { model ->
            val id = model.getString("id"); val installed = models.file(id).isFile
            val inUse = choice.isPhone() && choice.model() == id
            val partial = models.partial(id).exists()
            SettingsGroup(id, footer = models.limits(id)) {
                SRow("${model.getLong("bytes") / 1048576} MB", description = model.optString("license", "See model source") + (if (installed) " · verified again before use" else "")) {
                    StatusChip(when { inUse -> "In use"; installed -> "Installed"; partial -> "Partial"; else -> "Not installed" },
                        when { inUse -> Tone.Ok; partial -> Tone.Attention; else -> Tone.Neutral })
                }
                GroupBlock {
                    ButtonRow {
                        if (installed) {
                            if (!inUse) WButton("Use", { vm.usePhoneEngine(id) }, Modifier.weight(1f), small = true,
                                enabled = !state.actionBusy && state.transfer == null)
                            WButton("Verify", { vm.action { models.verify(id); vm.notify("SHA-256 verified: $id") } }, Modifier.weight(1f),
                                kind = ButtonKind.Secondary, small = true, enabled = !state.actionBusy && state.transfer == null)
                            WButton("Remove…", { removing = id }, Modifier.weight(1f), kind = ButtonKind.DangerSoft, small = true, enabled = idle)
                        } else {
                            WButton(if (partial) "Resume" else "Download", { vm.transfer(id) }, Modifier.weight(1f), small = true, icon = "download",
                                enabled = state.transfer == null, tag = "download-$id")
                            WButton("Import file…", { imported = id; picker.launch(arrayOf("application/octet-stream", "*/*")) }, Modifier.weight(1f),
                                kind = ButtonKind.Secondary, small = true, enabled = idle)
                        }
                    }
                    if (installed) WButton("Import file…", { imported = id; picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        kind = ButtonKind.Ghost, small = true, enabled = idle)
                }
            }
        }
        SettingsGroup(footer = "Runs offline without uploading audio. Phone inference is experimental.") {
            NavRow("Speech engine", choice.engineLabel(), { navigate("Settings/${SettingsRoutes.ENGINE}") }, tone = if (engineReady(vm.context)) Tone.Neutral else Tone.Attention)
        }
    }
    removing?.let { id -> ProtectedAlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove $id?") },
        text = { Text("Recordings and transcripts stay saved. Requests using this model need it reinstalled before retrying.") },
        confirmButton = { WButton("Remove", { vm.action { models.delete(id) }; removing = null }, kind = ButtonKind.Danger, small = true) },
        dismissButton = { WButton("Cancel", { removing = null }, kind = ButtonKind.Ghost, small = true) }) }
}
