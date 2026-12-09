package com.metrix.writer.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrix.writer.ui.WriterIcon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import com.metrix.writer.ui.design.*
import com.metrix.writer.ui.design.Tone as DTone
import com.metrix.writer.ui.rememberSearchReveal

/*
 * The settings kit (MW-SETTINGS-1), drawn with the MW-132 design kit (after the TrickTic CRM). Every settings page is groups of rows:
 * a small header, then one rounded container whose rows are separated by
 * hairlines. Rows never nest another container, so there is no card inside a
 * card. A row's second line is its live value, not a description.
 */

/** How a status reads: neutral, fine, needs attention, or failed. */
internal enum class Tone { Neutral, Ok, Attention, Error }

@Composable internal fun Tone.color(): Color = W.colors.let { c -> when (this) {
    Tone.Neutral -> c.text2
    Tone.Ok -> c.ok
    Tone.Attention -> c.warn
    Tone.Error -> c.bad
} }

private fun Tone.kit() = when (this) { Tone.Neutral -> DTone.Neutral; Tone.Ok -> DTone.Ok; Tone.Attention -> DTone.Warn; Tone.Error -> DTone.Bad }

/** Values short enough to sit at the end of their row; longer ones read as the row's second line. */
private fun short(value: String?) = value != null && value.length <= 26 && '\n' !in value

/**
 * A header and one paper panel; its rows are separated by inset hairlines. [title] also anchors search
 * and is a heading for screen readers. [choices] marks the rows as one radio group; the heading names it.
 */
@Composable internal fun SettingsGroup(title: String? = null, footer: String? = null, choices: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Corner.panel)
    Column(if (title != null) rememberSearchReveal(title, shape) else Modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        title?.let { GroupTitle(it) }
        Panel(Modifier.then(if (choices) Modifier.selectableGroup() else Modifier), content = content)
        footer?.let { Footnote(it) }
    }
}

/** Free content inside a group. */
@Composable internal fun GroupBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().hairlineAbove().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

/** Each row draws a hairline above itself; the panel's ring hides the first one. */
@Composable internal fun Modifier.hairlineAbove(): Modifier {
    val line = W.colors.line
    return drawBehind { drawLine(line, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(size.width, 0f), 1.dp.toPx()) }
}

/** Opens another page. [value] is the live state at the row's end; [tone] colours it when something needs attention. */
@Composable internal fun NavRow(title: String, value: String?, onClick: () -> Unit, icon: String? = null, tone: Tone = Tone.Neutral,
                                enabled: Boolean = true, tag: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val inline = short(value)
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        description = value?.takeIf { !inline && it.isNotEmpty() }, icon = icon?.let { crmIconName(it) },
        titleColor = if (enabled) W.colors.text else W.colors.text3) {
        trailing?.invoke()
        if (inline && !value.isNullOrEmpty()) RowValue(value, tone.color(), Modifier.weight(1f, fill = false))
        Chevron()
    }
}

/** A switch at the row's end; the whole row toggles it. [value] is shown under the title only when it says more than on/off. */
@Composable internal fun SwitchRow(title: String, value: String?, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true,
                                   description: String = title, tag: String? = null) {
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .then(if (description != title) Modifier.semantics { contentDescription = description } else Modifier)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        description = value?.takeIf { it.isNotEmpty() && it !in setOf("On", "Off") }, titleColor = if (enabled) W.colors.text else W.colors.text3) {
        Toggle(checked, enabled)
    }
}

/** One choice of several; the whole row selects it, the mark sits at the end. [trailing] may hold a small action. */
@Composable internal fun RadioRow(title: String, value: String?, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true,
                                  tone: Tone = Tone.Neutral, tag: String? = null, trailing: (@Composable () -> Unit)? = null) {
    val c = W.colors
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        description = value?.takeIf { it.isNotEmpty() }, titleColor = when { !enabled -> c.text3; selected -> c.accentText; else -> c.text }) {
        trailing?.invoke()
        Radio(selected, enabled)
    }
}

/** A command. [danger] colours it red; destructive commands still confirm in a dialog. */
@Composable internal fun ActionRow(title: String, onClick: () -> Unit, value: String? = null, danger: Boolean = false, enabled: Boolean = true,
                                   tag: String? = null) {
    val c = W.colors
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .then(if (tag != null) Modifier.testTag(tag) else Modifier), description = value,
        titleColor = when { !enabled -> c.text3; danger -> c.bad; else -> c.accentText })
}

/** A label and a value that cannot be changed here: the value at the end when short, otherwise below. */
@Composable internal fun InfoRow(title: String, value: String, tone: Tone = Tone.Neutral, tag: String? = null) {
    val inline = short(value)
    SRow(title, rememberSearchReveal(title, MaterialTheme.shapes.medium).hairlineAbove().then(if (tag != null) Modifier.testTag(tag) else Modifier),
        description = value.takeIf { !inline }) {
        if (inline) RowValue(value, tone.color(), Modifier.weight(1f, fill = false))
    }
}

@Composable internal fun StatusChip(label: String, tone: Tone) { Chip(label, tone.kit(), dot = true) }

/** One sentence under the header saying what the page is for. */
@Composable internal fun PageIntro(text: String) { Footnote(text) }

/** A free-form group for settings pages that are not rows (account, backup, updates). */
@Composable internal fun SettingsSection(title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(rememberSearchReveal(title, RoundedCornerShape(Corner.panel)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GroupTitle(title)
        Panel(padding = PaddingValues(16.dp)) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
        subtitle?.let { Footnote(it) }
    }
}
