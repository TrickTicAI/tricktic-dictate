package com.metrix.writer.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.metrix.writer.*
import com.metrix.writer.ui.*
import com.metrix.writer.ui.design.LinkRow
import com.metrix.writer.ui.design.Panel
import com.metrix.writer.ui.design.SearchField
import com.metrix.writer.ui.design.W

/**
 * The Settings list (CRM "More"): a pill search, then groups of rows with a tinted icon tile and
 * the live state at the row end. A search replaces the list while it has a query. A row turns
 * amber when something needs attention (a key in use is missing, a permission is off).
 */
@Composable internal fun SettingsHome(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    state.revision
    val context = vm.context
    var resumed by remember { mutableIntStateOf(0) } // Permissions change outside the app.
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    resumed
    Page {
        var query by rememberSaveable { mutableStateOf("") }
        SearchField(query, { query = it }, "Search settings", tag = "settings-search")
        // Results replace the list; Back from a chosen page returns to them.
        if (query.isNotBlank()) {
            val entries = remember { SettingsSearch.index + SettingsSearch.catalog(PhoneModels(context).models().map { it.getString("id") }) }
            val results = SettingsSearch.search(query, entries)
            if (results.isEmpty()) PageIntro("No settings match “${query.trim()}”.")
            else SettingsGroup("Results") {
                results.forEach { entry ->
                    NavRow(entry.title, SettingsSearch.pageNames[entry.page] ?: entry.page, { SettingsSearch.aim(entry.anchor); navigate("Settings/${entry.page}") })
                }
            }
        } else HomeGroups(vm, state, navigate)
    }
}

@Composable private fun HomeGroups(vm: WriterViewModel, state: WriterState, navigate: (String) -> Unit) {
    val context = vm.context
    val steps = setupSteps(context, state.records.size)
    if (steps.any { !it }) SetupCard(steps, navigate)
    val choice = DictationChoice(context)
    SettingsGroup("Dictation") {
        NavRow("Speech engine", engineShort(context), { navigate("Settings/${SettingsRoutes.ENGINE}") }, icon = "wave",
            tone = if (engineReady(context)) Tone.Neutral else Tone.Attention, tag = "settings-engine")
        NavRow("Languages", CompanionUi.languageName(choice.language()), { navigate("Settings/${SettingsRoutes.LANGUAGE}") }, icon = "globe", tag = "settings-languages")
        val (polishing, polishingTone) = polishingShort(context)
        NavRow("Polishing & output", polishing, { navigate("Settings/${SettingsRoutes.POLISHING}") }, icon = "sparkle", tone = polishingTone, tag = "settings-polishing")
        NavRow("Words", wordsShort(context), { navigate("Settings/${SettingsRoutes.WORDS}") }, icon = "book", tag = "settings-words")
    }
    SettingsGroup("Phone") {
        NavRow("Floating button", floatingSummary(context).substringBefore(" ·"), { navigate("Settings/${SettingsRoutes.FLOATING}") }, icon = "mic", tag = "settings-floating")
        val missing = missingPermissions(context)
        NavRow("Permissions", when (missing.size) {
            0 -> "All allowed"
            1 -> "${when (val name = missing.first()) { "Display over other apps" -> "Overlay"; "Recording notifications" -> "Notifications"; else -> name }} is off"
            else -> "${missing.size} are off"
        },
            { navigate("Settings/${SettingsRoutes.PERMISSIONS}") }, icon = "shield",
            tone = if ("Microphone" in missing) Tone.Attention else Tone.Neutral, tag = "settings-permissions")
    }
    SettingsGroup("Account & data") {
        Account.SettingsEntry(navigate)
        val (keys, keysTone) = Keys.overview(context)
        NavRow(SettingsRoutes.KEYS, keys, { navigate("Settings/${SettingsRoutes.KEYS}") }, icon = "key", tone = keysTone, tag = "settings-keys")
        NavRow("Export & import", null, { navigate("Settings/${SettingsRoutes.BACKUP}") }, icon = "transfer")
        NavRow("Storage & diagnostics", "${state.records.size} dictation${if (state.records.size == 1) "" else "s"}",
            { navigate("Settings/${SettingsRoutes.STORAGE}") }, icon = "archive", tag = "settings-storage")
    }
    SettingsGroup("App") {
        NavRow("Appearance", themeName(vm.appearance.theme), { navigate("Settings/${SettingsRoutes.APPEARANCE}") }, icon = "palette")
        NavRow("About & legal", "Version ${BuildConfig.VERSION_NAME}", { navigate("Settings/${SettingsRoutes.ABOUT}") }, icon = "info", tag = "settings-about")
        if (steps.all { it }) NavRow("Set up $PRODUCT_NAME", null, { navigate("Settings/${SettingsRoutes.SETUP}") }, icon = "check")
    }
}

/**
 * Shown only while setup is unfinished. It names the first open step in the same words as Home's
 * "To do", so the two never disagree, and shows how far setup has come.
 */
@Composable private fun SetupCard(steps: List<Boolean>, navigate: (String) -> Unit) {
    val (microphone, engine, _) = steps
    val next = when {
        !microphone -> "Allow the microphone"
        !engine -> "Choose a speech model"
        else -> "Try a test dictation"
    }
    val done = steps.count { it }
    Panel {
        LinkRow("Finish setting up", "$done of ${steps.size}", { navigate("Settings/${SettingsRoutes.SETUP}") }, icon = "zap",
            description = next, valueColor = W.colors.warn, tag = "settings-setup")
        Box(Modifier.padding(bottom = 14.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(W.colors.surface3)) {
            Box(Modifier.fillMaxWidth(done / steps.size.toFloat()).fillMaxHeight().clip(CircleShape).background(W.colors.accent))
        }
    }
}

/** Short enough for a row end: "Phone · base", "Cloud · Gemini", or "Gemini · key needed". */
private fun engineShort(context: android.content.Context): String {
    val choice = DictationChoice(context)
    if (choice.isPhone()) return "Phone · ${choice.model()}"
    val provider = DirectCloud.selectedProvider(context)
    val name = CloudProviders.get(provider).name
    return if (DirectCloud(context, provider).configured()) "Cloud · $name" else "$name · key needed"
}

/** The wording that is typed, and a warning when Polished has no usable key. */
private fun polishingShort(context: android.content.Context): Pair<String, Tone> {
    val prefs = CompanionPreferences(context)
    val wording = Wording.of(prefs)
    return if (wording == Wording.Polished && !Polishing.usable(context, prefs.cleanup())) "Polished · key needed" to Tone.Attention
    else wording.title to Tone.Neutral
}

/** All dictionary entries in one count. */
private fun wordsShort(context: android.content.Context): String = runCatching {
    val document = CompanionPreferences(context).document()
    val total = listOf("hints", "corrections", "snippets").sumOf { document.optJSONArray(it)?.length() ?: 0 }
    if (total == 1) "1 entry" else "$total entries"
}.getOrDefault("")

/** Location first, in words: "On this phone · base" or "Cloud · Gemini · key needed". */
internal fun engineSummary(context: android.content.Context): String {
    val choice = DictationChoice(context)
    if (choice.isPhone()) return "On this phone · ${choice.model()}"
    val provider = DirectCloud.selectedProvider(context)
    val cloud = DirectCloud(context, provider)
    return "Cloud · ${CloudProviders.get(provider).name} · ${CloudProviders.modelName(provider, cloud.model())}${if (cloud.configured()) "" else " · key needed"}"
}

/** Counts of saved words, corrections and snippets. */
internal fun wordsSummary(context: android.content.Context): String = runCatching {
    val document = CompanionPreferences(context).document()
    fun count(key: String) = document.optJSONArray(key)?.length() ?: 0
    "${count("hints")} words · ${count("corrections")} corrections · ${count("snippets")} snippets"
}.getOrDefault("Words, corrections and snippets")
