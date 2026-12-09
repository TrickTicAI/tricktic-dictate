package com.metrix.writer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.metrix.writer.*
import com.metrix.writer.ui.design.*
import com.metrix.writer.ui.settings.hairlineAbove

/** The maintainer's private build: signed APK self-updates from the private feed and sideload guidance. */
internal object Distribution {
    /** Settings search entries for what only this build shows. */
    val searchEntries = listOf(
        SettingEntry("Permissions", "Android won't let me enable insertion", "Text insertion", "Allow a private installation. Restricted setting. Allow restricted settings. Open App info. Samsung permission"),
        SettingEntry("About", "$PRODUCT_NAME updates", "$PRODUCT_NAME updates", "Installed version. Last checked. Updates check automatically on launch. $PRODUCT_NAME is up to date. Check for updates. Download update. Check again. Release notes. Download size. Cancel download. Install update. $PRODUCT_NAME needs permission to install updates on this phone. Allow update installation. Finish or stop recording before updating. Retry download. Private installation. Updates arrive as signed $PRODUCT_NAME APKs directly from $PRODUCT_NAME without Google Play. apk upgrade"),
    )

    fun onVisible(context: Context) = AndroidUpdater.getInstance(context).checkOnLaunch()

    /** A row inside the Permissions panel that explains Android's restricted-setting block. */
    @Composable fun InstallationHelp(open: (Intent) -> Unit) {
        val context = LocalContext.current
        var restricted by rememberSaveable { mutableStateOf(false) }
        SRow("Android won't let me enable insertion", Modifier.hairlineAbove().clickable(role = Role.Button) { restricted = true }, icon = "help", iconTint = W.colors.text2) { Chevron() }
        if (restricted) ProtectedAlertDialog(onDismissRequest = { restricted = false }, title = { Text("Allow a private installation") },
            text = { Text("If Samsung says Restricted setting, open $PRODUCT_NAME App info → ⋮ → Allow restricted settings. Return here and enable $PRODUCT_NAME · voice insertion. Only do this for the $PRODUCT_NAME app you installed and trust.") },
            confirmButton = { WButton("Open App info", { restricted = false; open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) },
            dismissButton = { WButton("Cancel", { restricted = false }, kind = ButtonKind.Ghost) })
    }

    /**
     * About's version row with the update state at its end, then the one update action that fits the
     * state. Updates arrive as signed $PRODUCT_NAME APKs directly, without Google Play.
     */
    @Composable fun VersionRows(vm: WriterViewModel, state: WriterState) {
        val context = LocalContext.current
        val c = W.colors
        val updater = remember { AndroidUpdater.getInstance(vm.context) }
        val updateState by updater.state.collectAsState()
        val lastChecked = updateState.lastCheckedMs
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        val lastCheckedText = if (lastChecked != null && lastChecked > 0) "Last checked: ${java.text.SimpleDateFormat("MMM d, HH:mm", locale).format(java.util.Date(lastChecked))}"
            else "Updates check automatically on launch."
        val (status, tone) = when (val current = updateState) {
            is UpdateState.Idle -> (if (current.message != null) "Checked" else "Up to date") to Tone.Ok
            is UpdateState.Checking -> "Checking…" to Tone.Neutral
            is UpdateState.Available -> "Update available" to Tone.Accent
            is UpdateState.Downloading -> "Downloading" to Tone.Accent
            is UpdateState.Downloaded -> "Ready to install" to Tone.Accent
            is UpdateState.Installing -> "Installing" to Tone.Accent
            is UpdateState.Error -> "Update failed" to Tone.Bad
        }
        Column(rememberSearchReveal("$PRODUCT_NAME updates", RoundedCornerShape(Corner.panel)).hairlineAbove().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SRow("Version", description = lastCheckedText) {
                RowValue("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", modifier = Modifier.weight(1f, fill = false))
                Chip(status, tone, dot = true)
            }
            when (val current = updateState) {
                is UpdateState.Idle -> {
                    current.message?.let { Text(it, style = W.type.small, color = c.text2) }
                    WButton("Check for updates", { updater.checkForUpdate(isAutomatic = false) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = "refresh")
                }
                is UpdateState.Checking -> Busy("Checking for updates…")
                is UpdateState.Available -> {
                    Text("Version ${current.info.version} (${current.info.versionCode}) is available", style = W.type.bodyStrong, color = c.accentText)
                    Text("Download size: ${(current.info.bytes + 1048575) / 1048576} MB", style = W.type.small, color = c.text3)
                    if (current.info.notes.isNotBlank()) Notes(current.info.notes)
                    ButtonRow {
                        WButton("Download update", { updater.downloadUpdate(current.info) }, Modifier.weight(1f), icon = "download")
                        WButton("Check again", { updater.checkForUpdate(isAutomatic = false) }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    }
                }
                is UpdateState.Downloading -> {
                    Text("Downloading update: ${current.percent}% (${current.downloadedBytes / 1048576} / ${(current.totalBytes + 1048575) / 1048576} MB)", style = W.type.small, color = c.text2)
                    LinearProgressIndicator(progress = { current.percent / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = c.accent, trackColor = c.surface3)
                    WButton("Cancel download", { updater.cancelDownload() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                }
                is UpdateState.Downloaded -> {
                    Text("Update ${current.info.version} (${current.info.versionCode}) ready to install", style = W.type.bodyStrong, color = c.accentText)
                    if (current.info.notes.isNotBlank()) Notes(current.info.notes)
                    var canInstall by remember(current.info.versionCode) { mutableStateOf(updater.canRequestPackageInstalls()) }
                    LifecycleResumeEffect(current.info.versionCode) {
                        canInstall = updater.canRequestPackageInstalls()
                        onPauseOrDispose {}
                    }
                    val isBusy = CaptureService.isActive() || state.processing
                    if (!canInstall) {
                        Text("$PRODUCT_NAME needs permission to install updates on this phone.", style = W.type.small, color = c.bad)
                        WButton("Allow update installation", { context.startActivity(updater.createRequestInstallPermissionIntent()) }, Modifier.fillMaxWidth())
                    } else if (isBusy) {
                        Text("Finish or stop recording before updating.", style = W.type.small, color = c.text3)
                        WButton("Install update", {}, Modifier.fillMaxWidth(), enabled = false)
                    } else {
                        WButton("Install update", { updater.installUpdate(current.info, current.apkFile) }, Modifier.fillMaxWidth(), icon = "download")
                    }
                }
                is UpdateState.Installing -> Busy(if (current.pendingUserAction) "Confirm update in system prompt…" else "Starting update installation…")
                is UpdateState.Error -> {
                    Text(current.message, style = W.type.small, color = c.bad)
                    ButtonRow {
                        if (current.info != null) WButton("Retry download", { updater.downloadUpdate(current.info) }, Modifier.weight(1f))
                        WButton("Check again", { updater.checkForUpdate(isAutomatic = false) }, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    }
                }
            }
            Text("Private installation · signed updates come directly, without Google Play.", style = W.type.caption, color = c.text3)
        }
    }

    @Composable private fun Busy(text: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = W.colors.accent)
            Text(text, style = W.type.body, color = W.colors.text2)
        }
    }

    @Composable private fun Notes(notes: String) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.field)).background(W.colors.surface3).padding(horizontal = 14.dp)) {
            Collapsible("Release notes", null) {
                Text(notes, style = W.type.small, color = W.colors.text2)
            }
        }
    }
}
