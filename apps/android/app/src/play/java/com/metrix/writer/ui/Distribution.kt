package com.metrix.writer.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import com.metrix.writer.ui.settings.hairlineAbove

/** The Play app is updated by Google Play only: no updater, install permission or sideload guidance. */
internal object Distribution {
    val searchEntries: List<SettingEntry> = emptyList()
    @Suppress("UNUSED_PARAMETER") fun onVisible(context: Context) = Unit
    @Suppress("UNUSED_PARAMETER") @Composable fun InstallationHelp(open: (Intent) -> Unit) = Unit
    /** About's version row; Google Play installs the updates. */
    @Suppress("UNUSED_PARAMETER") @Composable fun VersionRows(vm: WriterViewModel, state: WriterState) {
        com.metrix.writer.ui.design.SRow("Version", androidx.compose.ui.Modifier.hairlineAbove(), description = "Updates come from Google Play") {
            com.metrix.writer.ui.design.RowValue("${com.metrix.writer.BuildConfig.VERSION_NAME} (${com.metrix.writer.BuildConfig.VERSION_CODE})")
        }
    }
}
