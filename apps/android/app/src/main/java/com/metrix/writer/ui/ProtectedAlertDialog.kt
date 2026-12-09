package com.metrix.writer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.metrix.writer.protectTouches
import com.metrix.writer.ui.design.Corner
import com.metrix.writer.ui.design.W

/** Dialogs have their own Window; the Activity's touch guard does not cover them. */
@Composable internal fun ProtectedAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
) = WriterDialog(onDismissRequest, confirmButton, dismissButton, title, text, icon, modifier, properties, protect = true)

/**
 * The app's dialog (MW-132): a 20 dp paper sheet in the Writer colours, Rubik heading and body.
 * Pass kit `WButton`s as the buttons. [protect] guards the dialog's own window against obscured touches.
 */
@Composable internal fun WriterDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    properties: DialogProperties = DialogProperties(),
    protect: Boolean = true,
) {
    val c = W.colors
    AlertDialog(onDismissRequest = onDismissRequest, modifier = modifier, properties = properties, icon = icon,
        title = title?.let { content -> { ProvideTextStyle(W.type.heading) { content() } } },
        text = text?.let { content -> { ProvideTextStyle(W.type.body) { content() } } },
        dismissButton = dismissButton, confirmButton = {
            if (protect) {
                val window = (LocalView.current.parent as DialogWindowProvider).window
                DisposableEffect(window) {
                    val restore = window.protectTouches()
                    onDispose { restore() }
                }
            }
            confirmButton()
        },
        shape = RoundedCornerShape(Corner.panel), containerColor = c.paper, iconContentColor = c.accentText,
        titleContentColor = c.text, textContentColor = c.text2, tonalElevation = 0.dp)
}
