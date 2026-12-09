package com.metrix.writer.ui.design

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val cache = HashMap<Pair<String, Float>, ImageVector>()

/** The CRM/Lucide icon [name] as a vector: 24-unit grid, round caps and joins, [stroke] units wide. */
fun lineIcon(name: String, stroke: Float = 1.75f): ImageVector = synchronized(cache) {
    cache.getOrPut(name to stroke) {
        val paths = IconPaths[name] ?: IconPaths.getValue("info")
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { (d, filled) ->
                addPath(
                    PathParser().parsePathString(d).toNodes(),
                    fill = if (filled) SolidColor(Color.Black) else null,
                    stroke = if (filled) null else SolidColor(Color.Black),
                    strokeLineWidth = stroke, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
    }
}

/** A decorative line icon; label the control around it. Sizes as the CRM: 18 default, 22 large, 28 extra. */
@Composable
fun LineIcon(name: String, modifier: Modifier = Modifier, size: Dp = 22.dp, tint: Color = W.colors.text2, stroke: Float = 1.75f) {
    val vector = remember(name, stroke) { lineIcon(name, stroke) }
    Icon(vector, contentDescription = null, modifier = modifier.size(size), tint = tint)
}

/** Writer's older icon names mapped to the CRM set. */
internal fun crmIconName(writer: String): String = when (writer) {
    "Home" -> "home"; "History" -> "history"; "Settings" -> "settings"; "Dictionary", "Words" -> "book"
    "Statistics" -> "chart"; "wave", "record" -> "wave"; "back" -> "chevL"; "next" -> "chevR"
    "check" -> "check"; "close" -> "x"; "search" -> "search"; "add" -> "plus"; "copy" -> "copy"
    "share" -> "share"; "insert" -> "download"; "layers" -> "layers"; "cloud" -> "cloud"; "phone" -> "phoneDev"
    "play" -> "play"; "pause" -> "pause"; "back10" -> "rotateCcw"; "forward10" -> "rotateCw"; "lock" -> "lock"
    "more" -> "dots"; "mic" -> "mic"; "alert" -> "alertTri"; "stop" -> "stop"
    else -> if (IconPaths.containsKey(writer)) writer else "info"
}
