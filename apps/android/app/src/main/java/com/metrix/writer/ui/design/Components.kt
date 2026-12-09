package com.metrix.writer.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * Writer's component kit (MW-132), after the TrickTic CRM phone app
 * (packages/ui/src/styles/components.css, shell.css, workbench.css) and the
 * ADE dock. Rows put the label at the start and the value at the end of the
 * same line; buttons are pills with room around them; a segmented row that
 * does not fit becomes a dropdown.
 */

// ---------------------------------------------------------------- bottom bar

data class TabItem(val key: String, val label: String, val icon: String, val badge: Int = 0, val tag: String? = null)

/**
 * The floating pill bar with a raised round centre action (CRM `.tb`, ADE dock): 64 dp tall,
 * 12 dp from the screen edges, hairline ring and soft shadow. Active tabs tint the icon with
 * the accent and bolden its stroke; there is no indicator pill.
 */
@Composable
fun FloatingTabBar(
    start: List<TabItem>, end: List<TabItem>, selected: String, onSelect: (String) -> Unit,
    centerLabel: String, centerIcon: String, onCenter: () -> Unit, centerActive: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val c = W.colors
    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp).height(82.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth().height(64.dp)
                .shadow(18.dp, CircleShape, ambientColor = Color.Black.copy(alpha = .25f), spotColor = Color.Black.copy(alpha = .25f))
                .clip(CircleShape).background(c.surface.copy(alpha = if (c.dark) .94f else .97f))
                .border(1.dp, c.lineStrong, CircleShape).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            start.forEach { Tab(it, it.key == selected, onSelect, Modifier.weight(1f)) }
            Spacer(Modifier.weight(1f))
            end.forEach { Tab(it, it.key == selected, onSelect, Modifier.weight(1f)) }
        }
        val press = remember { MutableInteractionSource() }
        val pressed by press.collectIsPressedAsState()
        Box(
            Modifier.align(Alignment.TopCenter).size(64.dp).scale(if (pressed) .96f else 1f)
                .shadow(10.dp, CircleShape, spotColor = c.accent).clip(CircleShape)
                .background(c.surface).padding(4.dp).clip(CircleShape)
                .background(Brush.verticalGradient(listOf(c.accent.lighten(.12f), c.accent)))
                .clickable(press, null, role = Role.Button, onClick = onCenter)
                .semantics { contentDescription = centerLabel; if (centerActive) stateDescription = "Recording" }
                .testTag("nav-center"),
            contentAlignment = Alignment.Center,
        ) { LineIcon(centerIcon, size = 28.dp, tint = c.onAccent, stroke = 2.2f) }
    }
}

@Composable
private fun Tab(item: TabItem, active: Boolean, onSelect: (String) -> Unit, modifier: Modifier) {
    val c = W.colors
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(16.dp))
            .selectable(active, role = Role.Tab, onClick = { onSelect(item.key) })
            .semantics { contentDescription = if (item.badge > 0) "${item.label}, ${item.badge} need attention" else item.label }
            .then(item.tag?.let { Modifier.testTag(it) } ?: Modifier),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box {
            LineIcon(item.icon, size = 22.dp, tint = if (active) c.accentText else c.text3, stroke = if (active) 2f else 1.7f)
            if (item.badge > 0) CountBadge(item.badge, Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-6).dp))
        }
        Spacer(Modifier.height(3.dp))
        Text(item.label, style = W.type.tab, color = if (active) c.text else c.text3, maxLines = 1)
    }
}

@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    val c = W.colors
    Box(modifier.heightIn(min = 18.dp).widthIn(min = 18.dp).border(2.dp, c.surface, CircleShape).clip(CircleShape).background(c.accent).padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center) {
        Text(if (count > 99) "99+" else "$count", style = W.type.tab, color = c.onAccent)
    }
}

internal fun Color.lighten(f: Float) = Color(red + (1 - red) * f, green + (1 - green) * f, blue + (1 - blue) * f, alpha)

// ---------------------------------------------------------------- page structure

/** The page header (CRM `.ph-m`): 24 sp title on one line, a 44 dp back button, actions at the end. */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val c = W.colors
    Column(Modifier.fillMaxWidth().padding(start = if (onBack != null) 6.dp else 18.dp, end = 10.dp, top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            onBack?.let {
                IconCircle(if (LocalLayoutDirection.current == LayoutDirection.Rtl) "chevR" else "chevL", "Back", it, tag = "back")
                Spacer(Modifier.width(2.dp))
            }
            Text(title, style = W.type.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() })
            actions()
        }
        subtitle?.let { Text(it, style = W.type.small, color = c.text3, modifier = Modifier.padding(start = if (onBack != null) 12.dp else 0.dp, bottom = 4.dp)) }
    }
}

/** A round 44 dp icon button, transparent, as the CRM header actions. */
@Composable
fun IconCircle(icon: String, label: String, onClick: () -> Unit, tint: Color = W.colors.text2, filled: Boolean = false, tag: String? = null, enabled: Boolean = true) {
    val c = W.colors
    Box(Modifier.size(44.dp).clip(CircleShape).then(if (filled) Modifier.background(c.surface).border(1.dp, c.line, CircleShape) else Modifier)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label }
        .then(tag?.let { Modifier.testTag(it) } ?: Modifier), contentAlignment = Alignment.Center) {
        LineIcon(icon, size = 22.dp, tint = if (enabled) tint else tint.copy(alpha = .4f))
    }
}

/** A section title (CRM `.sg-h`): 600/16 with an optional count and an action at the end. */
@Composable
fun GroupTitle(title: String, modifier: Modifier = Modifier, meta: String? = null, action: (@Composable () -> Unit)? = null) {
    val c = W.colors
    Row(modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = W.type.section, color = c.text, modifier = Modifier.semantics { heading() })
        meta?.let { Spacer(Modifier.width(6.dp)); Text(it, style = W.type.section.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.text3) }
        Spacer(Modifier.weight(1f))
        action?.invoke()
    }
}

/** A paper panel: 20 dp corners, hairline ring. Rows inside separate with inset hairlines. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(horizontal = 16.dp), tone: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = W.colors
    val shape = RoundedCornerShape(Corner.panel)
    Column(modifier.fillMaxWidth().clip(shape).background(tone ?: c.surface).border(1.dp, c.line, shape).padding(padding), content = content)
}

/** Stacks rows and draws a hairline between each pair. */
@Composable
fun Rows(modifier: Modifier = Modifier, choices: Boolean = false, content: @Composable () -> Unit) {
    val line = W.colors.line
    val stroke = with(LocalDensity.current) { 1.dp.toPx() }
    var cuts by remember { mutableStateOf(emptyList<Int>()) }
    Layout(content, modifier.then(if (choices) Modifier.selectableGroup() else Modifier).drawWithContent {
        drawContent()
        cuts.forEach { y -> drawLine(line, Offset(0f, y.toFloat()), Offset(size.width, y.toFloat()), stroke) }
    }) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val height = placeables.sumOf { it.height }
        val ys = placeables.runningFold(0) { y, p -> y + p.height }
        cuts = ys.drop(1).dropLast(1)
        layout(constraints.maxWidth, height) { placeables.forEachIndexed { i, p -> p.placeRelative(0, ys[i]) } }
    }
}

/**
 * A settings row (CRM `.srow`): the label (and an optional one-line description) at the start,
 * [trailing] at the end of the same line. 56 dp minimum.
 */
@Composable
fun SRow(
    title: String, modifier: Modifier = Modifier, description: String? = null, icon: String? = null, iconTint: Color? = null,
    titleColor: Color = W.colors.text, trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = W.colors
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background((iconTint ?: c.accent).copy(alpha = .12f)), contentAlignment = Alignment.Center) {
                LineIcon(it, size = 19.dp, tint = iconTint ?: c.accentText)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f, fill = true).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = W.type.rowTitle, color = titleColor)
            description?.let { Text(it, style = W.type.small, color = c.text3) }
        }
        trailing?.let { Row(Modifier.widthIn(max = 220.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = it) }
    }
}

/** A row's value at its end: one line, ellipsised, secondary colour unless toned. */
@Composable
fun RowValue(text: String, color: Color = W.colors.text2, modifier: Modifier = Modifier) {
    Text(text, style = W.type.body, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = modifier)
}

@Composable
fun Chevron() {
    LineIcon(if (LocalLayoutDirection.current == LayoutDirection.Rtl) "chevL" else "chevR", size = 18.dp, tint = W.colors.text3)
}

/** A row that opens another page: value and chevron at the end. */
@Composable
fun LinkRow(title: String, value: String?, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null, description: String? = null,
            valueColor: Color = W.colors.text2, enabled: Boolean = true, tag: String? = null, badge: (@Composable () -> Unit)? = null) {
    SRow(title, modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        description = description, icon = icon) {
        badge?.invoke()
        value?.takeIf { it.isNotEmpty() }?.let { RowValue(it, valueColor, Modifier.weight(1f, fill = false)) }
        Chevron()
    }
}

/** A row with a switch at its end; the whole row toggles. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, description: String? = null,
              icon: String? = null, enabled: Boolean = true, tag: String? = null, label: String = title) {
    SRow(title, modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .semantics { contentDescription = label }.then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        description = description, icon = icon, titleColor = if (enabled) W.colors.text else W.colors.text3) {
        Toggle(checked, enabled)
    }
}

/** A choice of several in a group; a check at the end marks the selected one. */
@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, description: String? = null,
              enabled: Boolean = true, tag: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val c = W.colors
    SRow(title, modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        description = description, titleColor = when { !enabled -> c.text3; selected -> c.accentText; else -> c.text }) {
        trailing?.invoke(this)
        Radio(selected, enabled)
    }
}

/** A command row: accent (or danger) title, no chevron. */
@Composable
fun CommandRow(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, description: String? = null, danger: Boolean = false,
               enabled: Boolean = true, icon: String? = null, tag: String? = null) {
    val c = W.colors
    SRow(title, modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).then(tag?.let { Modifier.testTag(it) } ?: Modifier),
        description = description, icon = icon, iconTint = if (danger) c.bad else null,
        titleColor = when { !enabled -> c.text3; danger -> c.bad; else -> c.accentText })
}

// ---------------------------------------------------------------- controls

/** The CRM switch: 44×26 track, 22 dp knob, accent when on. Visual only; the row toggles. */
@Composable
fun Toggle(checked: Boolean, enabled: Boolean = true) {
    val c = W.colors
    val x by animateDpAsState(if (checked) 20.dp else 2.dp, label = "knob")
    Box(Modifier.size(44.dp, 26.dp).clip(CircleShape).background(if (checked) c.accent else c.lineStrong).then(if (!enabled) Modifier.background(c.surface.copy(alpha = .45f)) else Modifier)) {
        Box(Modifier.offset(x = x, y = 2.dp).size(22.dp).shadow(1.dp, CircleShape).clip(CircleShape).background(c.knob))
    }
}

@Composable
fun Radio(selected: Boolean, enabled: Boolean = true) {
    val c = W.colors
    Box(Modifier.size(22.dp).clip(CircleShape).border(if (selected) 6.5.dp else 1.5.dp, if (selected) c.accent else c.lineStrong, CircleShape)
        .then(if (!enabled) Modifier.background(c.surface3) else Modifier))
}

@Composable
fun Check(checked: Boolean) {
    val c = W.colors
    Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(if (checked) c.accent else Color.Transparent)
        .border(1.5.dp, if (checked) c.accent else c.lineStrong, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
        if (checked) LineIcon("check", size = 14.dp, tint = c.onAccent, stroke = 3f)
    }
}

enum class ButtonKind { Primary, Secondary, Ghost, Danger, DangerSoft }

/**
 * The CRM button: a 48 dp pill. Primary is the accent with a top sheen; secondary a frosted
 * capsule with a hairline ring; ghost text only; danger red. Pressing scales to .97.
 */
@Composable
fun WButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Primary, icon: String? = null,
            enabled: Boolean = true, small: Boolean = false, tag: String? = null) {
    val c = W.colors
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .97f else 1f, label = "press")
    val (bg, fg) = when (kind) {
        ButtonKind.Primary -> (if (pressed) c.accentPress else c.accent) to c.onAccent
        ButtonKind.Secondary -> c.surface to c.text
        ButtonKind.Ghost -> Color.Transparent to c.accentText
        ButtonKind.Danger -> c.bad to Color.White
        ButtonKind.DangerSoft -> c.badSoft to c.bad
    }
    val shape = CircleShape
    Row(
        modifier.scale(scale).heightIn(min = if (small) 40.dp else 48.dp)
            .then(if (kind == ButtonKind.Primary && enabled) Modifier.shadow(6.dp, shape, spotColor = c.accent, ambientColor = Color.Transparent) else Modifier)
            .clip(shape).background(if (enabled) bg else c.surface3)
            .then(if (kind == ButtonKind.Primary && enabled) Modifier.background(Brush.verticalGradient(0f to Color.White.copy(alpha = .20f), .55f to Color.Transparent)) else Modifier)
            .then(if (kind == ButtonKind.Secondary) Modifier.border(1.dp, c.text.copy(alpha = if (c.dark) .22f else .15f), shape) else Modifier)
            .clickable(press, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(tag?.let { Modifier.testTag(it) } ?: Modifier)
            .padding(horizontal = if (kind == ButtonKind.Ghost) 12.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        val tint = if (enabled) fg else c.text3
        icon?.let { LineIcon(it, size = 18.dp, tint = tint, stroke = 2f); Spacer(Modifier.width(8.dp)) }
        Text(text, style = W.type.button, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Buttons in a row with an 8 dp gap that share the width evenly (CRM `.acts-row`). */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** A small chip (CRM `.chip`): 6 dp corners, 12 sp; tone colours only the text unless [soft]. */
enum class Tone { Neutral, Accent, Ok, Warn, Bad }

@Composable
fun Tone.content(): Color = W.colors.let { c -> when (this) { Tone.Neutral -> c.text2; Tone.Accent -> c.accentText; Tone.Ok -> c.ok; Tone.Warn -> c.warn; Tone.Bad -> c.bad } }
@Composable
fun Tone.soft(): Color = W.colors.let { c -> when (this) { Tone.Neutral -> c.surface3; Tone.Accent -> c.accentSoft; Tone.Ok -> c.okSoft; Tone.Warn -> c.warnSoft; Tone.Bad -> c.badSoft } }

@Composable
fun Chip(text: String, tone: Tone = Tone.Neutral, modifier: Modifier = Modifier, dot: Boolean = false) {
    Row(modifier.heightIn(min = 24.dp).clip(RoundedCornerShape(Corner.chip)).background(tone.soft()).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (dot) { Box(Modifier.size(7.dp).clip(CircleShape).background(tone.content())); Spacer(Modifier.width(6.dp)) }
        Text(text, style = W.type.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = tone.content(), maxLines = 1)
    }
}

/** A notice (CRM `.banner`): soft tone background, 16 dp corners, title, text and actions. */
@Composable
fun Banner(title: String, text: String? = null, tone: Tone = Tone.Accent, icon: String? = null, modifier: Modifier = Modifier,
           actions: (@Composable RowScope.() -> Unit)? = null) {
    val c = W.colors
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Corner.card)).background(tone.soft()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let { LineIcon(it, size = 20.dp, tint = tone.content()); Spacer(Modifier.width(10.dp)) }
            Text(title, style = W.type.bodyStrong, color = if (tone == Tone.Neutral) c.text else tone.content())
        }
        text?.let { Text(it, style = W.type.small, color = c.text2) }
        actions?.let { Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = it) }
    }
}

/**
 * A capsule segmented control (CRM `.seg.capsule`). When its options do not fit on one line it
 * becomes a [Picker] showing the current option (CRM-356).
 */
@Composable
fun <T> Segmented(label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, tag: (T) -> String? = { null }) {
    val c = W.colors
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val need = with(density) { options.sumOf { measurer.measure(name(it), W.type.label).size.width + 32.dp.roundToPx() } + 8.dp.roundToPx() }
        if (need > constraints.maxWidth) {
            Picker(label, name(selected), options.map(name), name(selected)) { picked -> onSelect(options.first { name(it) == picked }) }
        } else {
            Row(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(c.surface3).border(1.dp, c.line, CircleShape).padding(4.dp)
                .selectableGroup().semantics { contentDescription = label }) {
                options.forEach { option ->
                    val on = option == selected
                    Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape)
                        .then(if (on) Modifier.background(c.accent).background(Brush.verticalGradient(0f to Color.White.copy(alpha = .18f), .6f to Color.Transparent)) else Modifier)
                        .selectable(on, role = Role.RadioButton) { onSelect(option) }
                        .then(tag(option)?.let { Modifier.testTag(it) } ?: Modifier), contentAlignment = Alignment.Center) {
                        Text(name(option), style = W.type.label, color = if (on) c.onAccent else c.text2, maxLines = 1)
                    }
                }
            }
        }
    }
}

/**
 * A dropdown (CRM `.pick`): a 48 dp field showing the value and a chevron. On a phone the options
 * open as a bottom sheet with 52 dp rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Picker(label: String, value: String, options: List<String>, selected: String?, modifier: Modifier = Modifier, compact: Boolean = false,
           describe: (String) -> String? = { null }, tag: String? = null, onSelect: (String) -> Unit) {
    val c = W.colors
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chev")
    Row(modifier.then(if (compact) Modifier else Modifier.fillMaxWidth()).heightIn(min = 48.dp).clip(RoundedCornerShape(Corner.field))
        .background(c.surface).border(1.dp, if (open) c.accent else c.lineStrong, RoundedCornerShape(Corner.field))
        .clickable(role = Role.DropdownList) { open = true }.semantics { contentDescription = "$label: $value" }
        .then(tag?.let { Modifier.testTag(it) } ?: Modifier).padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(value, style = W.type.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (compact) Modifier else Modifier.weight(1f))
        Spacer(Modifier.width(6.dp))
        LineIcon("chevD", size = 18.dp, tint = c.text3, modifier = Modifier.rotate(turn))
    }
    if (open) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { open = false }, sheetState = sheet, containerColor = c.surface,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), scrimColor = c.scrim) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text(label, style = W.type.section, color = c.text, modifier = Modifier.padding(bottom = 8.dp))
                Rows(choices = true) {
                    options.forEach { option ->
                        val on = option == selected
                        SRow(option, Modifier.selectable(on, role = Role.RadioButton) { open = false; onSelect(option) },
                            description = describe(option), titleColor = if (on) c.accentText else c.text) {
                            if (on) LineIcon("check", size = 20.dp, tint = c.accentText, stroke = 2.2f)
                        }
                    }
                }
            }
        }
    }
}

/** A field-style row: label at the start, a compact dropdown at the end of the same line. */
@Composable
fun PickerRow(title: String, value: String, options: List<String>, onSelect: (String) -> Unit, description: String? = null, tag: String? = null) {
    SRow(title, description = description) {
        Picker(title, value, options, value, compact = true, tag = tag, onSelect = onSelect)
    }
}

/** A pill search field (CRM `.findbox` on glass). */
@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, tag: String? = null) {
    val c = W.colors
    Row(modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(c.surface).border(1.dp, c.lineStrong, CircleShape).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LineIcon("search", size = 19.dp, tint = c.text3)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = W.type.body, color = c.text3, maxLines = 1)
            BasicTextField(value, onChange, singleLine = true, textStyle = W.type.body.copy(color = c.text), cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder }
                    .then(tag?.let { Modifier.testTag(it) } ?: Modifier)) // The tag sits on the field so tests can type into it.
        }
        if (value.isNotEmpty()) IconCircle("x", "Clear search", { onChange("") }, tint = c.text3)
    }
}

/** A filter chip (CRM `.chipf`): 36 dp, selected gets the accent tint. */
@Composable
fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null, tag: String? = null) {
    val c = W.colors
    Row(modifier.height(36.dp).clip(CircleShape).background(if (selected) c.accentSoft else c.surface)
        .border(1.dp, if (selected) c.accent.copy(alpha = .45f) else c.line, CircleShape)
        .selectable(selected, role = Role.Tab, onClick = onClick).then(tag?.let { Modifier.testTag(it) } ?: Modifier).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = W.type.label, color = if (selected) c.accentText else c.text2, maxLines = 1)
        count?.let { Spacer(Modifier.width(6.dp)); Text("$it", style = W.type.label, color = c.text3) }
    }
}

/**
 * A collapsible group: a row with a summary and a chevron that opens the rest in place, so long
 * pages stay near one and a half screens.
 */
@Composable
fun Collapsible(title: String, summary: String?, modifier: Modifier = Modifier, initiallyOpen: Boolean = false, tag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "chev")
    Column(modifier.fillMaxWidth()) {
        SRow(title, Modifier.clickable(role = Role.Button, onClickLabel = if (open) "Collapse" else "Expand") { open = !open }
            .then(tag?.let { Modifier.testTag(it) } ?: Modifier), description = if (open) null else summary) {
            LineIcon("chevD", size = 18.dp, tint = W.colors.text3, modifier = Modifier.rotate(turn))
        }
        AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), content = content)
        }
    }
}

/** Secondary text under a group: one line, muted. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(text, style = W.type.small, color = W.colors.text3, modifier = modifier.padding(horizontal = 6.dp))
}

/** A large stat: figure, caption. */
@Composable
fun Stat(value: String, caption: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = W.type.figure, color = W.colors.text)
        Text(caption, style = W.type.small, color = W.colors.text3)
    }
}

