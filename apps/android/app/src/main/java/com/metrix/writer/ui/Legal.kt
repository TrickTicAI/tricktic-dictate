package com.metrix.writer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.metrix.writer.PhoneModels
import com.metrix.writer.R
import com.metrix.writer.ui.design.*

/**
 * The public legal pages compiled into the app. These URLs are permanent once shipped.
 * Earlier builds carry https://tricktic.com/automation/legal/tricktic-dictate/..., which
 * answers a permanent redirect to the same page here.
 */
object LegalLinks {
    const val BASE = "https://legal.tricktic.com/tricktic-dictate"
    const val PRIVACY = "$BASE/privacy"
    const val TERMS = "$BASE/terms"
}

internal fun openLink(context: Context, url: String, notify: (String) -> Unit) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: ActivityNotFoundException) { notify("No browser is available. The page is at $url") }
}

/** Privacy policy and Terms of use as link rows, for a [Rows] block inside a panel. */
@Composable internal fun LegalLinkRows(notify: (String) -> Unit) {
    val context = LocalContext.current
    LinkRow("Privacy policy", null, { openLink(context, LegalLinks.PRIVACY, notify) }, icon = "shield", tag = "privacy-link")
    LinkRow("Terms of use", null, { openLink(context, LegalLinks.TERMS, notify) }, icon = "note", tag = "terms-link")
}

/** The two legal links on their own (welcome dialog, setup). */
@Composable internal fun LegalLinkRow(notify: (String) -> Unit) {
    Rows { LegalLinkRows(notify) }
}

/** A numbered step: a round number at the start and its text beside it. */
@Composable internal fun NumberedStep(number: Int, text: String, done: Boolean = false, current: Boolean = false) {
    val c = W.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(when { done -> c.okSoft; current -> c.accent; else -> c.accentSoft }),
            contentAlignment = Alignment.Center) {
            if (done) LineIcon("check", size = 16.dp, tint = c.ok, stroke = 2.4f)
            else Text("$number", style = W.type.label, color = if (current) c.onAccent else c.accentText)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, style = W.type.body, color = c.text, modifier = Modifier.weight(1f))
    }
}

/**
 * Prominent disclosure shown before Writer opens Android's Accessibility settings. Each claim
 * matches WriterInputService and editor_accessibility.xml; update both together.
 */
@Composable internal fun AccessibilityDisclosure(onAccept: () -> Unit, onDecline: () -> Unit, onDismiss: () -> Unit) {
    val app = stringResource(R.string.app_name)
    val service = stringResource(R.string.editor_service_label)
    val c = W.colors
    WriterDialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false), protect = false,
        modifier = Modifier.testTag("accessibility-disclosure"),
        icon = { LineIcon("keyboard", size = 28.dp, tint = c.accentText) },
        title = { Text("Accessibility access for voice typing") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$app uses the Android AccessibilityService API (\"$service\") to insert your dictation into the focused text field and show the floating microphone beside your keyboard.")
            DisclosurePart("eye", "What it accesses", "It reads the focused field's text, cursor position and view ID, and receives focus, text and window-change events. It checks the foreground app window and keyboard position to place the microphone, insert your words in the right place and verify insertion.")
            DisclosurePart("lock", "Where the data goes", "The text and window information it reads are used only on this phone. They are not saved, collected by us, or sent to anyone.")
            Text("It skips password, number and private fields, and never presses Send. $app is not an accessibility tool.")
            Text("You can turn the service off at any time in Android Settings. If you decline, you can still record in $app and copy your text from History.")
        } },
        confirmButton = { WButton("Accept", onAccept, tag = "accessibility-accept") },
        dismissButton = { WButton("Decline", onDecline, kind = ButtonKind.Secondary, tag = "accessibility-decline") })
}

/** One titled part of the disclosure, on a soft card with its icon. */
@Composable private fun DisclosurePart(icon: String, title: String, text: String) {
    val c = W.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.card)).background(c.surface3).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LineIcon(icon, size = 18.dp, tint = c.accentText)
            Spacer(Modifier.width(8.dp))
            Text(title, style = W.type.bodyStrong, color = c.text)
        }
        Text(text, style = W.type.small, color = c.text2)
    }
}

/**
 * Asks the app to show its one Accessibility consent flow; [onClosed] runs when it closes. WriterApp
 * hosts the only [AccessibilitySetupFlow], so first launch, Home, Permissions and setup can never
 * stack a second disclosure (the duplicate-Accept regression). Asking while it is open keeps it open.
 */
val LocalInsertionReview = staticCompositionLocalOf<(onClosed: () -> Unit) -> Unit> { { } }

/** One consent flow used by first launch, Home and Settings. Only Accept can open OS settings. */
@Composable internal fun AccessibilitySetupFlow(vm: WriterViewModel, onClose: () -> Unit) {
    val context = vm.context
    val consent = remember { com.metrix.writer.AccessibilityConsent(context) }
    var explain by rememberSaveable { mutableStateOf(false) }
    if (!explain) AccessibilityDisclosure(
        onAccept = {
            consent.record(true)
            if (com.metrix.writer.PermissionStatus.read(context).enabled) {
                vm.notify("Text insertion is on.")
                onClose()
            } else explain = true
        },
        onDecline = {
            consent.record(false)
            vm.notify("Text insertion stays off. You can still record and copy your text from History.")
            onClose()
        },
        onDismiss = onClose)
    else ProtectedAlertDialog(onDismissRequest = onClose,
        title = { Text("Enable ${stringResource(R.string.app_name)} · voice insertion") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("In Android Settings:")
            NumberedStep(1, "Open Installed apps (or Downloaded apps).", current = true)
            NumberedStep(2, "Choose ${stringResource(R.string.editor_service_label)}.")
            NumberedStep(3, "Turn on the service switch and confirm.")
            Text("Leave the optional accessibility shortcut off. You can return here and record even if you leave the service off.", style = W.type.small, color = W.colors.text3)
        } },
        confirmButton = { WButton("Continue", {
            onClose()
            context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) },
        dismissButton = { WButton("Cancel", onClose, kind = ButtonKind.Ghost) })
}

private data class LicenseText(val id: String, val title: String, val asset: String)
private val licenseTexts = listOf(
    LicenseText("Apache-2.0", "Apache License 2.0", "licenses/Apache-2.0.txt"),
    LicenseText("LLVM-exception", "LLVM exceptions to the Apache License 2.0", "licenses/LLVM-exception.txt"),
    LicenseText("whisper.cpp", "whisper.cpp and ggml · MIT License", "whisper-LICENSE.txt"),
    LicenseText("libfvad", "libfvad / WebRTC VAD · BSD 3-Clause License", "licenses/libfvad-BSD-3-Clause.txt"),
    LicenseText("libfvad-patents", "WebRTC patent grant", "licenses/libfvad-PATENTS.txt"),
    LicenseText("Whisper-models", "OpenAI Whisper models · MIT License", "licenses/openai-whisper-MIT.txt"),
    LicenseText("Rubik", "Rubik typeface · SIL Open Font License 1.1", "licenses/Rubik-OFL.txt"),
    LicenseText("Lucide", "Lucide icons · ISC License", "licenses/Lucide-ISC.txt"),
    // Only builds that bundle Google's sign-in libraries show this; see [googleTerms].
    LicenseText("Google-SDK-terms", "Google SDK terms", "licenses/google-sdk-terms.txt"),
)
/** Dependency license ids that are Google's SDK terms rather than an open-source license. */
private val googleTerms = mapOf("Android-SDK-License" to "Android SDK License", "Play-Core-Terms" to "Play Core SDK Terms", "Play-Integrity-Terms" to "Play Integrity API Terms")

/** Offline notices: every text is packaged in the APK's assets. */
@Composable internal fun LicensesScreen() {
    val context = LocalContext.current
    val dependencies = remember { context.assets.open("licenses/dependencies.tsv").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }.map { it.substringBefore('\t') to it.substringAfter('\t') } }
    val google = dependencies.any { it.second in googleTerms }
    val phone = remember { PhoneModels(context) }
    val runtime = phone.catalog.getJSONObject("runtime")
    val models = phone.models()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val c = W.colors
    Page {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 6.dp)) {
            Text("Built with open source.", style = W.type.heading, color = c.text)
            Text("Every license text is part of ${stringResource(R.string.app_name)}, so this page works offline.", style = W.type.small, color = c.text3)
        }
        Section("Phone speech runtime", "Included in the app") {
            Text("whisper.cpp ${runtime.getString("tag")}, including ggml · ${runtime.getString("license")}", style = W.type.body, color = c.text)
            Text(runtime.getString("repository"), style = W.type.small, color = c.text3)
            Text("LLVM libc++ from the Android NDK, linked into the runtime · Apache-2.0 with LLVM exceptions", style = W.type.body, color = c.text)
            Text("libfvad / WebRTC voice activity detection · BSD 3-Clause · github.com/dpirch/libfvad", style = W.type.body, color = c.text)
        }
        Section("Phone models", "Downloaded only when you choose one in Phone models") {
            models.forEach { model ->
                Text("${model.getString("id")} · ${model.getString("filename")} from huggingface.co/${model.getString("repository")} · ${model.optString("license", "See model source")}", style = W.type.body, color = c.text)
            }
            Text("OpenAI Whisper model weights, converted to ggml by the whisper.cpp project.", style = W.type.small, color = c.text3)
        }
        Section("App libraries", if (google) "${dependencies.size} AndroidX, Jetpack Compose, Kotlin, Firebase, Google Play services and supporting libraries · Apache-2.0 unless marked with Google SDK terms"
            else "${dependencies.size} AndroidX, Jetpack Compose, Kotlin and supporting libraries · Apache-2.0") {
            SelectionContainer { Text(dependencies.joinToString("\n") { (coordinate, license) -> googleTerms[license]?.let { "$coordinate · $it" } ?: coordinate }, style = W.type.caption, color = c.text2, modifier = Modifier.testTag("license-dependencies")) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("License texts")
            Panel {
                Rows {
                    licenseTexts.filter { google || it.id != "Google-SDK-terms" }.forEach { license ->
                        val shown = open == license.id
                        Column {
                            SRow(license.title, Modifier.clickable(role = Role.Button, onClickLabel = if (shown) "Hide" else "Show") { open = if (shown) null else license.id }
                                .testTag("license-${license.id}")) {
                                LineIcon(if (shown) "chevU" else "chevD", size = 18.dp, tint = c.text3)
                            }
                            if (shown) {
                                val text = remember(license.asset) { context.assets.open(license.asset).bufferedReader().use { it.readText() } }
                                SelectionContainer { Text(text.trim(), style = W.type.caption.copy(fontFamily = FontFamily.Monospace), color = c.text2,
                                    modifier = Modifier.padding(bottom = 14.dp).testTag("license-text-${license.id}")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
