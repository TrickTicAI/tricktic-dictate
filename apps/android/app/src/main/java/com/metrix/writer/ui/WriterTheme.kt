package com.metrix.writer.ui

import com.metrix.writer.ui.design.scheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

fun writerColors(mode: String, systemDark: Boolean) = com.metrix.writer.ui.design.writerPalette(mode, systemDark).let { it.scheme() }

@Composable fun WriterTheme(mode: String = "system", content: @Composable () -> Unit) {
    val palette = com.metrix.writer.ui.design.writerPalette(mode, isSystemInDarkTheme())
    androidx.compose.runtime.CompositionLocalProvider(com.metrix.writer.ui.design.LocalWriterColors provides palette) {
        MaterialTheme(colorScheme = palette.scheme(),
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp)),
            typography = com.metrix.writer.ui.design.WriterMaterialType, content = content)
    }
}

/** Writer's icon names, drawn with the CRM/Lucide line set. */
@Composable fun WriterIcon(name: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    com.metrix.writer.ui.design.LineIcon(com.metrix.writer.ui.design.crmIconName(name), modifier, size = 22.dp, tint = tint)
}

fun formatDuration(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds < 3600) "${seconds / 60}:${(seconds % 60).toString().padStart(2,'0')}" else "${seconds / 3600}h ${(seconds % 3600) / 60}m"
}
