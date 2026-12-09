package com.metrix.writer.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.metrix.writer.ui.design.ButtonKind
import com.metrix.writer.ui.design.Collapsible
import com.metrix.writer.ui.design.Corner
import com.metrix.writer.ui.design.Footnote
import com.metrix.writer.ui.design.GroupTitle
import com.metrix.writer.ui.design.LineIcon
import com.metrix.writer.ui.design.Panel
import com.metrix.writer.ui.design.RowValue
import com.metrix.writer.ui.design.SRow
import com.metrix.writer.ui.design.Segmented
import com.metrix.writer.ui.design.Toggle
import com.metrix.writer.ui.design.W
import com.metrix.writer.ui.design.WButton
import com.metrix.writer.ui.design.WriterColors
import com.metrix.writer.ui.design.writerPalette
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.metrix.writer.*
import com.metrix.writer.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal val THEMES = listOf("system" to "Follow system", "light" to "Paper · warm light", "dark" to "Ink · warm dark",
    "sage" to "Sage · calm green", "ocean" to "Ocean · deep blue")

internal fun themeName(key: String) = THEMES.find { it.first == key }?.second?.substringBefore(" ·") ?: "Follow system"

/** The Settings list row for Floating control. */
internal fun floatingSummary(context: Context): String {
    val prefs = FloatingPreferences(context)
    return when {
        !prefs.enabled -> "Off"
        prefs.snoozed() -> "Hidden until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(prefs.until))}"
        else -> "On · ${if (prefs.dock) "docked to an edge" else "free placement"} · ${prefs.size} dp"
    }
}

/** What is missing for recording and insertion, in the order Permissions lists it. */
internal fun missingPermissions(context: Context): List<String> {
    val grants = PermissionStatus.read(context)
    return listOfNotNull(
        if (!grants.microphone) "Microphone" else null,
        if (!grants.overlay) "Display over other apps" else null,
        if (!(grants.enabled && AccessibilityConsent(context).accepted)) "Text insertion" else null,
        if (!grants.notifications) "Recording notifications" else null,
    )
}

/** A titled group whose search [anchor] may differ from its visible [title]. */
@Composable private fun Group(anchor: String, title: String? = anchor, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(rememberSearchReveal(anchor, RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        title?.let { GroupTitle(it) }
        Panel(content = content)
        footer?.let { Footnote(it) }
    }
}

private fun clock(ms: Long) = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(ms))

@Composable internal fun FloatingPage(vm: WriterViewModel, state: WriterState) {
    val prefs = remember { FloatingPreferences(vm.context) }
    var size by remember { mutableIntStateOf(prefs.size) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var dock by remember { mutableStateOf(prefs.dock) }
    var minutes by remember { mutableIntStateOf(prefs.minutes) }
    var preview by remember { mutableStateOf("idle") }
    var snoozed by remember { mutableStateOf(prefs.snoozed()) }
    val feedback = remember { FeedbackPreferences(vm.context) }
    var haptic by remember { mutableStateOf(feedback.haptic) }
    var sound by remember { mutableStateOf(feedback.sound) }
    var timer by remember { mutableStateOf(feedback.timer) }
    Page {
        // The main switch and the size: what most people change here.
        Group("Control size", title = null, footer = "The touch target stays at least 48 dp.") {
            SRow("Show the floating control", Modifier.toggleable(enabled, role = Role.Switch) { enabled = it; prefs.enabled = it }
                .semantics { contentDescription = "Enable floating control" },
                description = if (enabled) "Beside supported text fields" else "Hidden everywhere", icon = "mic") {
                Toggle(enabled)
            }
            Column(Modifier.hairlineAbove().padding(top = 12.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Size", style = W.type.rowTitle, color = W.colors.text, modifier = Modifier.weight(1f))
                    RowValue("$size dp")
                }
                Segmented("Floating control size", listOf(32, 40, 48, 56), size, { "$it dp" }, { size = it; prefs.size = it })
            }
        }
        Column(rememberSearchReveal("A small space for your voice", RoundedCornerShape(Corner.panel))) {
            Panel {
                Collapsible("Preview", "Idle, recording and processing", initiallyOpen = true) {
                    Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) {
                        if (preview == "idle") IdleControl(size, { preview = "recording" })
                        else RecordingPanel(preview, { 0f }, { preview = "processing" }, { preview = "idle" }, preview = true)
                    }
                    Segmented("Preview state", listOf("idle", "recording", "processing"), preview, { it.replaceFirstChar(Char::uppercase) }, { preview = it })
                    Footnote("The preview is silent. Real capture follows your microphone.", Modifier.padding(top = 8.dp))
                }
            }
        }
        SettingsGroup("Placement", choices = true) {
            RadioRow("Free placement · keep where I drag", "Remembered, and moved above the keyboard when needed", !dock,
                { dock = false; prefs.dock = false })
            RadioRow("Dock to nearest edge", "Snaps to the nearest side after dragging", dock, { dock = true; prefs.dock = true })
            ActionRow("Reset position", { prefs.resetPosition(); vm.notify("Position reset.") })
        }
        Group("Temporary hiding", footer = "Or drag the idle control to Hide at the bottom. Hiding never discards audio.") {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Segmented("Hide for", listOf(10, 30, 60), minutes, { "$it minutes" }, { minutes = it; prefs.minutes = it })
                // One action at a time: Show now while hidden, Hide now while showing.
                if (snoozed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hidden now", style = W.type.rowTitle, color = W.colors.text, modifier = Modifier.weight(1f))
                        StatusChip("Until ${clock(prefs.until)}", Tone.Attention)
                    }
                    WButton("Show now", { prefs.showNow(); enabled = true; snoozed = false; vm.notify("Floating control restored.") },
                        Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "eye")
                } else if (enabled) WButton("Hide now", { prefs.snooze(); snoozed = true; vm.notify("Floating control hidden for $minutes minutes.") },
                    Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "eyeOff", enabled = state.capture == "idle" && !state.processing)
            }
        }
        Column(rememberSearchReveal("Feedback", RoundedCornerShape(Corner.panel))) {
            Panel {
                Collapsible("Feedback", listOf("Vibrate" to haptic, "Sound" to sound, "Timer" to timer).joinToString(" · ") { (name, on) -> "$name ${if (on) "on" else "off"}" }) {
                    SwitchRow("Vibrate on start and stop", null, haptic, { haptic = it; feedback.haptic = it }, tag = "feedback-haptic")
                    SwitchRow("Sound on start and stop", "Off in silent mode", sound, { sound = it; feedback.sound = it }, tag = "feedback-sound")
                    SwitchRow("Show timer", "Elapsed time while recording", timer, { timer = it; feedback.timer = it }, tag = "feedback-timer")
                }
            }
        }
    }
}

/**
 * Each permission with why it is asked for and its live state. Text insertion opens the app's one
 * consent flow through [LocalInsertionReview]; this page never hosts a disclosure of its own.
 */
@Composable internal fun PermissionsPage(vm: WriterViewModel) {
    val context = vm.context
    var grants by remember { mutableStateOf(PermissionStatus.read(context)) }
    val scope = rememberCoroutineScope()
    val consent = remember { AccessibilityConsent(context) }
    var choice by remember { mutableStateOf(consent.choice) }
    val review = LocalInsertionReview.current
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { grants = PermissionStatus.read(context) }
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { while (isActive) { grants = PermissionStatus.read(context); choice = consent.choice; delay(300) } }
        onPauseOrDispose { job.cancel() }
    }
    fun open(intent: Intent) { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    Page {
        PermissionRows(grants, choice, { grant.launch(it) }, ::open, { review { choice = consent.choice } }) { Distribution.InstallationHelp(::open) }
    }
}

/** One permission: icon tile, title, a one-line reason, and its state as a chip at the end. */
@Composable private fun PermissionRow(title: String, description: String, icon: String, state: String, ok: Boolean, tag: String, onClick: () -> Unit) {
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().clickable(role = Role.Button, onClick = onClick).testTag(tag),
        description = description, icon = icon, iconTint = if (ok) W.colors.ok else W.colors.warn) {
        StatusChip(state, if (ok) Tone.Ok else Tone.Attention)
    }
}

/** The permission checklist shared by Permissions and setup: reason, live state, and what still works without each. */
@Composable internal fun PermissionRows(grants: PermissionStatus, choice: String, request: (String) -> Unit, open: (Intent) -> Unit, reviewInsertion: () -> Unit,
                                        extra: @Composable ColumnScope.() -> Unit = {}) {
    val context = LocalContext.current
    SettingsGroup("Access", footer = "Only the microphone is required. Without insertion, copy from History; without the overlay, record on Home.") {
        PermissionRow("Microphone", if (grants.microphone) "Record your voice" else "Tap to let $PRODUCT_NAME record your voice", "mic",
            if (grants.microphone) "Allowed" else "Off", grants.microphone, "permission-microphone") { request(Manifest.permission.RECORD_AUDIO) }
        PermissionRow("Display over other apps", if (grants.overlay) "Floating control beside your keyboard" else "Needed to show the microphone beside your keyboard", "layers",
            if (grants.overlay) "Allowed" else "Off", grants.overlay, "permission-overlay") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        }
        val (insertion, insertionState) = when {
            grants.enabled && choice != "accepted" -> "On in Android Settings · paused until you accept. Tap to review." to "Paused"
            grants.bound -> "Connected · inserts into your editor" to "Allowed"
            grants.enabled -> "Enabled · waiting to connect. Reopen the service if this persists." to "Waiting"
            choice == "declined" -> "Declined · record in $PRODUCT_NAME and copy from History. Tap to review." to "Declined"
            else -> "Off · enable $PRODUCT_NAME · voice insertion" to "Off"
        }
        PermissionRow("Text insertion", insertion, "keyboard", insertionState, grants.bound && choice == "accepted", "permission-insertion", reviewInsertion)
        PermissionRow("Recording notifications", if (grants.notifications) "Stop and Discard in the notification shade" else "Show Stop and Discard outside $PRODUCT_NAME", "bell",
            if (grants.notifications) "Allowed" else "Off", grants.notifications, "permission-notifications") {
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) request(Manifest.permission.POST_NOTIFICATIONS)
            else open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
        extra()
    }
}

@Composable internal fun AppearancePage(vm: WriterViewModel, setTheme: (String) -> Unit) {
    var theme by remember { mutableStateOf(vm.appearance.theme) }
    val dark = isSystemInDarkTheme()
    Page {
        Column(rememberSearchReveal("Theme", RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GroupTitle("Theme")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                THEMES.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEach { (key, label) ->
                            ThemeCard(key, label, theme == key, dark, Modifier.weight(1f)) { theme = key; setTheme(key) }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Footnote("The floating control follows the same theme.")
        }
        Column(rememberSearchReveal("Text size", RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Panel {
                SRow("Text size", icon = "sliders") { RowValue("Follows Android") }
            }
            Footnote("Change it in Android's font settings. Hebrew and mixed text keep their own direction.")
        }
    }
}

/** A theme as a swatch card: a miniature page in its colours; Follow system is split light and dark. */
@Composable private fun ThemeCard(key: String, label: String, selected: Boolean, systemDark: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = W.colors
    val shape = RoundedCornerShape(Corner.card)
    Column(modifier.clip(shape).background(c.surface).border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.line, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(Corner.field)).border(1.dp, c.line, RoundedCornerShape(Corner.field))) {
            if (key == "system") {
                Swatch(writerPalette("light", systemDark), Modifier.weight(1f))
                Swatch(writerPalette("dark", systemDark), Modifier.weight(1f))
            } else Swatch(writerPalette(key, systemDark), Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = W.type.label, color = if (selected) c.accentText else c.text, maxLines = 2, modifier = Modifier.weight(1f))
            if (selected) LineIcon("okCircle", size = 18.dp, tint = c.accent)
        }
    }
}

/** A miniature of a palette: canvas, a paper card with two text lines and an accent pill. */
@Composable private fun Swatch(p: WriterColors, modifier: Modifier) {
    Box(modifier.fillMaxHeight().background(p.canvas).padding(8.dp)) {
        Column(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(p.surface).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.fillMaxWidth(.7f).height(5.dp).clip(CircleShape).background(p.text))
            Box(Modifier.fillMaxWidth(.5f).height(5.dp).clip(CircleShape).background(p.text3))
            Spacer(Modifier.weight(1f))
            Box(Modifier.width(28.dp).height(10.dp).clip(CircleShape).background(p.accent))
        }
    }
}
