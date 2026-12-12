@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.metrix.writer.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.metrix.writer.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val tabs = listOf("Home", "History", "Words", "Settings")

/** The back stack an entry route opens: its tab, then the page. Old routes keep working (U-1: Words and Stats moved down). */
internal fun initialStack(route: String): List<String> {
    val mapped = when (route) {
        "Dictionary", "Settings/Words", "Settings/Dictionary" -> "Words"
        "Statistics" -> "History/Statistics"
        "History/Text to recover" -> "History/Needs attention"
        else -> route
    }
    val tab = mapped.substringBefore('/').takeIf { it in tabs } ?: "Home"
    return if ('/' in mapped && mapped.substringBefore('/') in tabs) listOf(tab, mapped) else listOf(tab)
}

/** The header title of a tab's first page. */
private fun tabTitle(tab: String): String = when (tab) { "Home" -> PRODUCT_NAME; else -> tab }

/** Top-bar title for a pushed route. */
private fun routeTitle(route: String): String = com.metrix.writer.ui.settings.SettingsRoutes.title(route) ?: when (val page = route.substringAfter('/')) {
    "Statistics", "Needs attention", "Synced text" -> page
    "Select" -> "Select and reprocess"
    else -> if (route.startsWith("History/")) "Dictation" else page
}

/**
 * The app shell. [request] carries a notification's route or Copy request (MainActivity extras);
 * it is handled once per new intent.
 */
@Composable fun WriterApp(vm: WriterViewModel, initial: String, request: AppRequest? = null) {
    val state by vm.state.collectAsStateWithLifecycle()
    val stack = rememberSaveable(saver = listSaver<SnapshotStateList<String>, String>(save = { it.toList() }, restore = { it.toMutableStateList() })) { initialStack(initial).toMutableStateList() }
    LaunchedEffect(stack.lastOrNull()) { vm.clearScreenMessage(); vm.historyRoute(stack.lastOrNull() ?: "Home") }
    val navigate: (String) -> Unit = { route ->
        if (route in tabs) { stack.clear(); stack.add(route) }
        else if (stack.lastOrNull() != route) {
            // A page from another tab opens on that tab, so Back returns within it.
            val tab = route.substringBefore('/')
            if (tab in tabs && stack.first() != tab) { stack.clear(); stack.add(tab) }
            stack.add(route)
        }
    }
    LaunchedEffect(request) {
        request ?: return@LaunchedEffect
        request.route?.let { route -> stack.clear(); stack.addAll(initialStack(route)) }
        request.copySession?.let { vm.copySaved(it) }
    }
    var theme by remember { mutableStateOf(vm.appearance.theme) }
    var welcome by rememberSaveable { mutableStateOf(!vm.appearance.onboarding && initial == "Home") }
    // Separate from the welcome/legal dialog: both setup and exploring encounter the disclosure.
    // This is the app's only consent flow; every screen asks for it through LocalInsertionReview.
    var discloseInsertion by rememberSaveable { mutableStateOf(initial == "Home" && AccessibilityConsent(vm.context).choice == "unset") }
    var onDisclosureClosed by remember { mutableStateOf<(() -> Unit)?>(null) }
    val reviewInsertion: (() -> Unit) -> Unit = { closed -> onDisclosureClosed = closed; discloseInsertion = true }
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    // A recording keeps the screen awake while Writer is in front; screen-off no longer ends it either.
    val recording = state.capture in listOf("starting", "recording")
    DisposableEffect(activity, recording) {
        if (recording) activity?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.start() else vm.notify("Microphone access is needed to record. Enable it in Settings → Permissions.", true) }
    val start: () -> Unit = { if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.start() else permission.launch(Manifest.permission.RECORD_AUDIO) }
    LifecycleResumeEffect(Unit) { vm.observe(true); theme = vm.appearance.theme; onPauseOrDispose { vm.observe(false) } }
    WriterTheme(theme) {
        val dark = MaterialTheme.colorScheme.background.red < .5f
        SideEffect {
            val window = activity?.window ?: return@SideEffect
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        val attention = state.records.count { it.attention() != null }
        CompositionLocalProvider(LocalInsertionReview provides reviewInsertion) {
        val c = com.metrix.writer.ui.design.W.colors
        Scaffold(
            containerColor = c.canvas,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                Box(Modifier.fillMaxWidth().background(c.canvas)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                    com.metrix.writer.ui.design.PageHeader(
                        title = if (stack.size > 1) routeTitle(stack.last()) else tabTitle(stack.first()),
                        onBack = if (stack.size > 1) ({ stack.removeAt(stack.lastIndex) }) else null,
                    )
                }
            },
            bottomBar = {
                fun tab(key: String, label: String, icon: String, badge: Int = 0) = com.metrix.writer.ui.design.TabItem(key, label, icon, badge, "nav-$key")
                com.metrix.writer.ui.design.FloatingTabBar(
                    start = listOf(tab("Home", "Home", "home"), tab("History", "History", "history", attention)),
                    end = listOf(tab("Words", "Words", "book"), tab("Settings", "Settings", "settings")),
                    selected = stack.first(), onSelect = { navigate(it) },
                    centerLabel = if (recording) "Stop and transcribe" else "Start dictation",
                    centerIcon = if (recording) "stop" else "mic", centerActive = recording,
                    onCenter = { if (recording) vm.finish() else { if (stack.first() != "Home" || stack.size > 1) navigate("Home"); start() } },
                    modifier = Modifier.windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    ),
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                state.message?.let { message ->
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.text)
                        .padding(start = 16.dp, end = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f).padding(vertical = 12.dp), style = com.metrix.writer.ui.design.W.type.small, color = c.surface)
                        com.metrix.writer.ui.design.IconCircle("x", "Dismiss message", { vm.notify(null) }, tint = c.surface)
                    }
                }
                if (state.actionBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                NavDisplay(backStack = stack, onBack = { if (stack.size > 1) stack.removeAt(stack.lastIndex) }, entryProvider = { route ->
                    NavEntry(route) { when {
                        route == "Home" -> HomeScreen(vm, state, start, navigate)
                        route == "Words" -> DictionaryScreen(vm, state.revision)
                        route == "History" -> HistoryScreen(vm, state, navigate, attentionOnly = false)
                        route == "History/Needs attention" -> HistoryScreen(vm, state, navigate, attentionOnly = true)
                        route == "History/Synced text" -> Account.TranscriptPage()
                        route == "History/Statistics" -> StatisticsScreen(state.statisticsRecords)
                        route == "History/Select" -> ReprocessPage(vm, state, navigate) { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
                        route.startsWith("History/") -> EntryScreen(vm, state, route.substringAfter('/'), navigate)
                        else -> SettingsScreen(vm, state, route, navigate) { mode -> vm.appearance.theme = mode; theme = mode }
                    } }
                })
            }
        }
        if (welcome) ProtectedAlertDialog(onDismissRequest = { welcome = false; vm.appearance.onboarding = true },
            icon = { WriterIcon("wave", Modifier.size(40.dp), MaterialTheme.colorScheme.primary) }, title = { Text("Your voice. Your words.") },
            text = { Column {
                Text("Welcome to $PRODUCT_NAME. Record here, or use the floating control beside your usual keyboard. Choose online or offline speech recognition, then try your first dictation.")
                LegalLinkRow(vm::notify)
            } },
            confirmButton = { TextButton(onClick = { welcome = false; vm.appearance.onboarding = true; stack.clear(); stack.add("Settings"); navigate("Settings/Setup") }) { Text("Set up $PRODUCT_NAME") } },
            dismissButton = { TextButton(onClick = { welcome = false; vm.appearance.onboarding = true }) { Text("Explore first") } })
        if (!welcome && discloseInsertion) AccessibilitySetupFlow(vm) { discloseInsertion = false; onDisclosureClosed?.invoke(); onDisclosureClosed = null }
        }
    }
}

/** A notification's request: open [route], or copy [copySession]'s saved result. */
data class AppRequest(val route: String?, val copySession: String?, val serial: Long)

/** A scrolling page: 16 dp gutters, one column capped at 600 dp and centred on large screens. */
@Composable internal fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
    }
}
/**
 * Scrolls to and briefly outlines the element titled [title] when Settings
 * search opened its page for it (see [SettingsSearch]). Otherwise it does nothing.
 */
@Composable internal fun rememberSearchReveal(title: String, shape: androidx.compose.ui.graphics.Shape): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val mark = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!SettingsSearch.consume(title)) return@LaunchedEffect
        kotlinx.coroutines.delay(250) // Let the page lay out and its transition settle.
        requester.bringIntoView()
        mark.snapTo(1f); kotlinx.coroutines.delay(1200)
        mark.animateTo(0f, androidx.compose.animation.core.tween(1200))
    }
    val color = MaterialTheme.colorScheme.primary
    return Modifier.bringIntoViewRequester(requester)
        .then(if (mark.value > 0f) Modifier.border(2.dp, color.copy(alpha = mark.value), shape) else Modifier)
}
@Composable internal fun Section(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(rememberSearchReveal(title, RoundedCornerShape(20.dp)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.metrix.writer.ui.design.GroupTitle(title)
        subtitle?.let { com.metrix.writer.ui.design.Footnote(it) }
        com.metrix.writer.ui.design.Panel(padding = PaddingValues(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
    }
}
@Composable internal fun SettingRow(title: String, subtitle: String, onClick: () -> Unit, icon: String = "Settings") {
    com.metrix.writer.ui.design.Panel(rememberSearchReveal(title, RoundedCornerShape(20.dp))) {
        com.metrix.writer.ui.design.LinkRow(title, null, onClick, icon = com.metrix.writer.ui.design.crmIconName(icon), description = subtitle)
    }
}
@Composable internal fun EmptyState(title: String, text: String, icon: String) {
    val c = com.metrix.writer.ui.design.W.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(64.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            com.metrix.writer.ui.design.LineIcon(com.metrix.writer.ui.design.crmIconName(icon), size = 28.dp, tint = c.accentText)
        }
        Text(title, style = com.metrix.writer.ui.design.W.type.section, color = c.text)
        Text(text, style = com.metrix.writer.ui.design.W.type.small, color = c.text3)
    }
}
