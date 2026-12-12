package com.metrix.writer.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.metrix.writer.*
import com.metrix.writer.ui.*
import com.metrix.writer.ui.design.ButtonKind
import com.metrix.writer.ui.design.ButtonRow
import com.metrix.writer.ui.design.Corner
import com.metrix.writer.ui.design.Footnote
import com.metrix.writer.ui.design.GroupTitle
import com.metrix.writer.ui.design.LineIcon
import com.metrix.writer.ui.design.LinkRow
import com.metrix.writer.ui.design.Panel
import com.metrix.writer.ui.design.Rows
import com.metrix.writer.ui.design.W
import com.metrix.writer.ui.design.WButton

/**
 * Storage and content-free diagnostics. The timing report is the allowlisted latency export:
 * ids, provider, a hash of the model id, mode, warm/cold, outcomes and stage durations; never
 * audio, transcripts, keys or editor contents.
 */
@Composable internal fun StoragePage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    var eraseAll by rememberSaveable { mutableStateOf(false) }
    val context = vm.context
    val saveReport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.action {
            val report = LatencyMeasurements.read(java.io.File(context.filesDir, "recordings")).toString(2)
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(report.toByteArray()) }
            vm.notify("Timing report exported. It holds stage timings and outcome codes only.")
        }
    }
    Page {
        SettingsGroup("Your data", footer = "Phone models work offline; cloud engines receive audio or text. Uninstalling removes local recordings and keys.") {
            InfoRow("Saved on this phone", "${state.records.size} dictation${if (state.records.size == 1) "" else "s"}")
            ActionRow("Delete all audio and transcripts…", { eraseAll = true }, danger = true,
                enabled = !state.actionBusy && !state.processing && state.capture == "idle" && state.records.isNotEmpty())
        }
        SettingsGroup("Diagnostics", footer = "Never contains audio, transcripts, keys or other apps' text.") {
            ActionRow("Export timing report", { saveReport.launch("$PRODUCT_NAME timing report.json") }, value = "Stage timings and outcome codes, as JSON",
                enabled = !state.actionBusy, tag = "export-timing")
            val latest = state.records.maxByOrNull { it.created }?.view
            InfoRow("Latest dictation", latest?.timingsMs?.takeIf { it.isNotEmpty() }?.let { timings ->
                timingOrder.filter { it in timings }.joinToString(" · ") { "${timingNames[it]} ${formatStage(timings.getValue(it))}" } +
                    (if (latest.warm != "unknown") " · ${latest.warm} start" else "")
            } ?: "No timings yet", tag = "latest-timing")
        }
        SettingsGroup("Advanced") {
            NavRow("Legacy server connection", "Earlier versions", { navigate("Settings/${SettingsRoutes.LEGACY}") })
        }
    }
    if (eraseAll) ProtectedAlertDialog(onDismissRequest = { eraseAll = false }, title = { Text("Delete all audio and transcripts?") },
        text = { Text("Every saved dictation on this phone is deleted, including its audio, transcripts, polished text and $PRODUCT_NAME’s cached shares. This cannot be undone. Phone models, your dictionary, settings and saved keys are kept. A dictation that is still recording or waiting for a result is kept and reported. Recipient copies, files exported elsewhere, cloud provider retention and OS backups are outside this deletion. Already-open shares may remain readable. This is not secure storage erasure.") },
        confirmButton = { WButton("Delete everything", { eraseAll = false; vm.deleteAllDictations() }, kind = ButtonKind.Danger) },
        dismissButton = { WButton("Cancel", { eraseAll = false }, kind = ButtonKind.Ghost) })
}

/** The latency export's stage names in reading order, with the words this page uses for them. */
private val timingOrder = listOf("capture_readiness", "queue", "preparation", "upload", "model_load", "asr", "cloud_request", "raw_availability", "cleanup", "insertion", "stop_to_insertion")
private val timingNames = mapOf("capture_readiness" to "mic start", "queue" to "queue", "preparation" to "audio prep", "upload" to "upload",
    "model_load" to "model load", "asr" to "speech", "cloud_request" to "cloud request", "raw_availability" to "original ready",
    "cleanup" to "polishing", "insertion" to "insertion", "stop_to_insertion" to "stop to inserted")
private fun formatStage(ms: Long) = if (ms < 1000) "$ms ms" else if (ms < 60000) "${"%.1f".format(ms / 1000.0)} s" else "${ms / 60000} min ${(ms % 60000) / 1000} s"

/** Version, updates (dev build), legal links and licenses. */
@Composable internal fun AboutPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    val c = W.colors
    Page {
        Column(rememberSearchReveal(PRODUCT_NAME, RoundedCornerShape(Corner.panel))) {
            Panel {
                Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(Corner.card)).background(c.accentSoft), contentAlignment = Alignment.Center) {
                        LineIcon("wave", size = 28.dp, tint = c.accentText)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(PRODUCT_NAME, style = W.type.heading, color = c.text)
                        Text("Your voice. Your words.", style = W.type.small, color = c.text3)
                    }
                }
                Distribution.VersionRows(vm, state)
            }
        }
        Column(rememberSearchReveal("Legal", RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("Legal")
            Panel {
                Rows {
                    LegalLinkRows(vm::notify)
                    LinkRow("Open-source licenses", null, { navigate("Settings/${SettingsRoutes.LICENSES}") }, icon = "book", tag = "licenses-link")
                }
            }
            Footnote("Phone inference uses whisper.cpp (MIT).")
        }
    }
}

@Composable internal fun LegacyConnectionPage(vm: WriterViewModel) {
    SecureScreen()
    val client = remember { MobileConnection(vm.context) }
    var endpoint by rememberSaveable { mutableStateOf(client.endpoint()) }
    var token by remember { mutableStateOf("") }
    Page {
        SettingsSection("Recover an older server request", "Only for recordings from earlier $PRODUCT_NAME versions; they keep their saved model and endpoint.") {
            OutlinedTextField(endpoint, { endpoint = it }, label = { Text("HTTPS endpoint") }, shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(),
                textStyle = W.type.body, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Device credential") }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(),
                textStyle = W.type.body, singleLine = true, modifier = Modifier.fillMaxWidth())
            WButton("Check connection", { val candidate = token; token = ""; vm.action { client.check(endpoint, candidate); vm.notify("Legacy server connection checked.") } },
                Modifier.fillMaxWidth())
        }
    }
}

/** Setup steps with their live state; the Settings list shows this only while a step is open. */
internal fun setupSteps(context: android.content.Context, records: Int): List<Boolean> =
    listOf(PermissionStatus.read(context).microphone, engineReady(context), records > 0)

/**
 * First run: permissions with their reasons, then speech and optional polishing choices, then a test dictation
 * into a practice field inside $PRODUCT_NAME. The test proves the microphone and the engine; typing
 * into other apps is checked separately with the floating button.
 */
@Composable internal fun SetupPage(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    val context = vm.context
    val (microphone, engine, dictated) = setupSteps(context, state.records.size)
    var step by rememberSaveable { mutableIntStateOf(if (!microphone) 0 else if (!engine) 1 else 2) }
    val titles = listOf("Allow what you want to use", "Choose where speech runs", "Try a test dictation")
    val c = W.colors
    Page {
        Panel {
            Rows {
                listOf(microphone, engine, dictated).forEachIndexed { index, done ->
                    val current = index == step
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { step = index }.testTag("setup-step-$index").padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { NumberedStep(index + 1, titles[index], done = done, current = current && !done) }
                        Spacer(Modifier.width(8.dp))
                        StatusChip(if (done) "Done" else if (current) "In progress" else "Not done yet", if (done) Tone.Ok else if (current) Tone.Neutral else Tone.Attention)
                    }
                }
            }
        }
        when (step) {
            0 -> SetupPermissions(vm)
            1 -> SetupEngine(vm, state, navigate)
            else -> SetupTest(vm, state)
        }
        ButtonRow {
            if (step > 0) WButton("Back", { step-- }, Modifier.weight(1f), kind = ButtonKind.Secondary, tag = "setup-back")
            if (step < 2) WButton("Next", { step++ }, Modifier.weight(1f), tag = "setup-next")
            else WButton("Done", { navigate("Home") }, Modifier.weight(1f), tag = "setup-done")
        }
        Footnote("The floating control appears beside text fields once overlay and insertion are on. Keep using your usual keyboard.")
        Panel { LegalLinkRow(vm::notify) }
    }
}

@Composable private fun SetupPermissions(vm: WriterViewModel) {
    val context = vm.context
    var grants by remember { mutableStateOf(PermissionStatus.read(context)) }
    val consent = remember { AccessibilityConsent(context) }
    var choice by remember { mutableStateOf(consent.choice) }
    val review = LocalInsertionReview.current
    val scope = rememberCoroutineScope()
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { grants = PermissionStatus.read(context) }
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { while (isActive) { grants = PermissionStatus.read(context); choice = consent.choice; delay(300) } }
        onPauseOrDispose { job.cancel() }
    }
    PermissionRows(grants, choice, { grant.launch(it) }, { context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }, { review { choice = consent.choice } })
}

@Composable private fun SetupEngine(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    val context = vm.context
    val choice = DictationChoice(context)
    val models = remember { PhoneModels(context) }
    val installed = installedPhoneModels(models)
    SettingsGroup("Where speech runs", choices = true, footer = "Change it any time in Speech engine. $PRODUCT_NAME never switches by itself.") {
        RadioRow("Online · recommended for speed", "Gemini Live can transcribe as you speak. It sends audio to Google using your own key. Charges may apply.", !choice.isPhone(),
            { navigate("Settings/${SettingsRoutes.ENGINE}") }, tag = "setup-engine-cloud")
        RadioRow("On this phone", if (installed.isEmpty()) "Offline, no key. Download a model first (about ${models.models().firstOrNull()?.optLong("bytes")?.div(1048576) ?: 0} MB)."
            else "Offline, no key. Audio stays on this phone.", choice.isPhone(), {
                val model = choice.model().takeIf { it in installed } ?: installed.firstOrNull()
                if (model != null) vm.usePhoneEngine(model) else navigate("Settings/${SettingsRoutes.MODELS}")
            }, tag = "setup-engine-phone")
    }
    SettingsGroup("Optional text polishing", footer = "Polishing sends the transcript through OpenRouter using your own key.") {
        NavRow("Choose a polishing model", "We recommend ${CloudProviders.recommendedPolish.name} on OpenRouter.",
            { navigate("Settings/${SettingsRoutes.POLISHING_MODEL}") })
    }
    state.transfer?.let { SettingsGroup("Model transfer") { GroupBlock {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = W.colors.accent, trackColor = W.colors.surface3)
        Text(it, style = W.type.small, color = W.colors.text2)
    } } }
    SettingsGroup {
        InfoRow("New dictations use", engineSummary(context), if (engineReady(context)) Tone.Ok else Tone.Attention)
    }
}

/** A practice field inside $PRODUCT_NAME: records here and shows the transcript; no other app is touched. */
@Composable private fun SetupTest(vm: WriterViewModel, state: WriterState) {
    var startedAt by rememberSaveable { mutableLongStateOf(0L) }
    var practice by rememberSaveable { mutableStateOf("") }
    val result = state.records.filter { startedAt > 0 && it.created >= startedAt }.maxByOrNull { it.created }
    LaunchedEffect(result?.latest?.raw) { result?.latest?.let { practice = it.selectedText } }
    val recording = state.capture in listOf("starting", "recording")
    val status = when {
        startedAt == 0L -> "Tap Start test, say a sentence, then tap Stop."
        recording -> "Recording · tap Stop when you are done"
        state.capture == "saving" -> "Saving your recording…"
        result?.latest != null -> "Your words arrived. The microphone and speech engine work."
        result?.view?.error != null -> "Transcription did not finish: ${result.view.error.message}. Your audio is saved in History."
        result?.busy == true -> stageWords(result.view!!.stage) + "…"
        else -> "Waiting for the result…"
    }
    SettingsSection("Test dictation", "Proves the microphone and speech engine. Typing into other apps is checked with the floating button.") {
        Text(status, style = W.type.body, color = W.colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("setup-test-status"))
        OutlinedTextField(practice, { practice = it }, label = { Text("Practice field") }, minLines = 3, shape = RoundedCornerShape(Corner.field), colors = writerFieldColors(),
            textStyle = W.type.body, modifier = Modifier.fillMaxWidth().testTag("setup-practice"))
        if (recording) WButton("Stop", vm::finish, Modifier.fillMaxWidth(), kind = ButtonKind.Danger, icon = "stop", tag = "setup-test-stop")
        else WButton(if (startedAt == 0L) "Start test" else "Test again", { startedAt = System.currentTimeMillis(); practice = ""; vm.start() }, Modifier.fillMaxWidth(),
            kind = ButtonKind.Secondary, icon = "mic", enabled = !state.processing && state.capture == "idle" && PermissionStatus.read(vm.context).microphone, tag = "setup-test-start")
    }
}
