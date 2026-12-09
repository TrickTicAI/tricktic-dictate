package com.metrix.writer.ui.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrix.writer.R

/*
 * Writer's design tokens (MW-132), modelled on the TrickTic CRM phone app
 * (packages/ui/src/styles/tokens.css) and the ADE app: a canvas, paper panels
 * with hairline rings, white cards, three text levels and one accent with a
 * soft tint. Each Writer theme keeps its own accent.
 */
@Immutable
data class WriterColors(
    val dark: Boolean,
    /** The canvas behind the panels. */
    val canvas: Color,
    /** Paper panels: the page's grouped surfaces. */
    val paper: Color,
    /** Cards, inputs and the bottom bar. */
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val line: Color,
    val lineStrong: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentPress: Color,
    val accentSoft: Color,
    val accentText: Color,
    val onAccent: Color,
    val ok: Color, val okSoft: Color,
    val warn: Color, val warnSoft: Color,
    val bad: Color, val badSoft: Color,
    val knob: Color,
    val scrim: Color,
)

private fun hair(text: Color, a: Float) = text.copy(alpha = a)

private fun light(canvas: Long, paper: Long, s3: Long, text: Long, text2: Long, text3: Long, accent: Long, press: Long, soft: Long, accentText: Long): WriterColors {
    val t = Color(text)
    return WriterColors(false, Color(canvas), Color(paper), Color.White, Color(paper), Color(s3), hair(t, .09f), hair(t, .16f), t, Color(text2), Color(text3),
        Color(accent), Color(press), Color(soft), Color(accentText), Color.White,
        Color(0xFF17733F), Color(0xFFE7F4EC), Color(0xFF9A560A), Color(0xFFFBF1E1), Color(0xFFC42B2B), Color(0xFFFCECEC), Color.White, Color(0x52181818))
}

private fun dark(canvas: Long, paper: Long, surface: Long, s3: Long, text: Long, text2: Long, text3: Long, accent: Long, press: Long, accentText: Long): WriterColors {
    val t = Color(text)
    return WriterColors(true, Color(canvas), Color(paper), Color(surface), Color(paper), Color(s3), hair(t, .10f), hair(t, .22f), t, Color(text2), Color(text3),
        Color(accent), Color(press), Color(accentText).copy(alpha = .16f), Color(accentText), Color.White,
        Color(0xFF6FCF97), Color(0x1F6FCF97), Color(0xFFE3B465), Color(0x1FE3B465), Color(0xFFF08080), Color(0x1FF08080), Color(0xFFE8E9EF), Color(0x8C000000))
}

/** Paper: warm light, terracotta accent. */
val PaperColors = light(0xFFEEE7DC, 0xFFFAF7EF, 0xFFF0EAE0, 0xFF1F1B17, 0xFF57504A, 0xFF746B63, 0xFFAA491B, 0xFF8E3A12, 0xFFF7E6DA, 0xFF8E3A12)
/** Ink: warm dark. */
val InkColors = dark(0xFF0E0D0C, 0xFF181614, 0xFF201D1A, 0xFF2A2623, 0xFFF0E8E0, 0xFFB9AFA5, 0xFF978D84, 0xFFC2592A, 0xFFAE4C20, 0xFFF1AA80)
/** Sage: calm green light. */
val SageColors = light(0xFFE6EDE3, 0xFFF7FAF5, 0xFFE9F0E6, 0xFF1C2B22, 0xFF465A4C, 0xFF62735F, 0xFF32654A, 0xFF27523C, 0xFFDDEEE2, 0xFF27523C)
/** Ocean: deep blue dark. */
val OceanColors = dark(0xFF08141B, 0xFF0F202A, 0xFF152A36, 0xFF1C3442, 0xFFE0EEF5, 0xFFADC3D0, 0xFF8AA3B2, 0xFF2F7FA8, 0xFF286E92, 0xFF91CFED)

fun writerPalette(mode: String, systemDark: Boolean): WriterColors = when (mode) {
    "sage" -> SageColors; "ocean" -> OceanColors; "dark" -> InkColors; "light" -> PaperColors
    else -> if (systemDark) InkColors else PaperColors
}

/** The Material scheme derived from the tokens, so Material components left on a page still match. */
fun WriterColors.scheme(): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = accentSoft, onPrimaryContainer = accentText,
        secondary = text2, onSecondary = surface, secondaryContainer = surface3, onSecondaryContainer = text,
        tertiary = warn, onTertiary = onAccent, tertiaryContainer = warnSoft, onTertiaryContainer = warn,
        error = bad, onError = onAccent, errorContainer = badSoft, onErrorContainer = bad,
        background = canvas, onBackground = text, surface = canvas, onSurface = text, onSurfaceVariant = text3,
        surfaceVariant = surface3, surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = paper,
        surfaceContainerHigh = surface3, surfaceContainerHighest = surface3, surfaceBright = surface,
        outline = lineStrong, outlineVariant = line, scrim = scrim, inverseSurface = text, inverseOnSurface = surface,
    )
}

/** Rubik, as the CRM: 400 body, 500 labels and buttons, 600 titles. Covers Latin and Hebrew. */
val Rubik = FontFamily(
    Font(R.font.rubik_regular, FontWeight.Normal),
    Font(R.font.rubik_medium, FontWeight.Medium),
    Font(R.font.rubik_semibold, FontWeight.SemiBold),
    Font(R.font.rubik_bold, FontWeight.Bold),
)

/** The CRM's phone scale: 24 page title, 16 section, 15 body, 13 secondary, 12 caption, 11 tab label. */
@Immutable
data class WriterType(
    val title: TextStyle, val heading: TextStyle, val section: TextStyle, val rowTitle: TextStyle,
    val body: TextStyle, val bodyStrong: TextStyle, val small: TextStyle, val caption: TextStyle,
    val label: TextStyle, val button: TextStyle, val tab: TextStyle, val figure: TextStyle,
)

private val base = TextStyle(fontFamily = Rubik, textDirection = TextDirection.Content, letterSpacing = 0.sp)

val WriterTypeScale = WriterType(
    title = base.copy(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    heading = base.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    section = base.copy(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    rowTitle = base.copy(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium),
    body = base.copy(fontSize = 15.sp, lineHeight = 22.sp),
    bodyStrong = base.copy(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    small = base.copy(fontSize = 13.sp, lineHeight = 18.sp),
    caption = base.copy(fontSize = 12.sp, lineHeight = 16.sp),
    label = base.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    button = base.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    tab = base.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium),
    figure = base.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum", textDirection = TextDirection.Ltr),
)

/** Material roles mapped onto the scale, for Material components and older call sites. */
val WriterMaterialType = Typography().let { m ->
    fun s(style: TextStyle) = style
    m.copy(
        displayLarge = m.displayLarge.merge(base), displayMedium = m.displayMedium.merge(base), displaySmall = m.displaySmall.merge(base),
        headlineLarge = s(WriterTypeScale.title.copy(fontSize = 28.sp, lineHeight = 34.sp)), headlineMedium = s(WriterTypeScale.title), headlineSmall = s(WriterTypeScale.heading),
        titleLarge = s(WriterTypeScale.heading), titleMedium = s(WriterTypeScale.section), titleSmall = s(WriterTypeScale.section.copy(fontSize = 14.sp, lineHeight = 19.sp)),
        bodyLarge = s(WriterTypeScale.body), bodyMedium = s(WriterTypeScale.body.copy(fontSize = 14.sp, lineHeight = 20.sp)), bodySmall = s(WriterTypeScale.small),
        labelLarge = s(WriterTypeScale.button.copy(fontSize = 14.sp)), labelMedium = s(WriterTypeScale.caption.copy(fontWeight = FontWeight.Medium)), labelSmall = s(WriterTypeScale.tab),
    )
}

/** Spacing and corner scale (dp), as the CRM: 16 gutters, 12 inside groups, 20 paper panels. */
object Space {
    val gutter = 16.dp
    val group = 12.dp
    val section = 24.dp
    val rowPad = 16.dp
    val control = 48.dp
}
object Corner {
    val chip = 6.dp
    val field = 12.dp
    val card = 16.dp
    val panel = 20.dp
}

val LocalWriterColors = staticCompositionLocalOf { PaperColors }

object W {
    val colors: WriterColors @Composable @ReadOnlyComposable get() = LocalWriterColors.current
    val type: WriterType get() = WriterTypeScale
}
