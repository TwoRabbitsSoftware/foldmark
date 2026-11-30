// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings.help

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The icons of S-09, drawn from the paths of the design's icon files (24 × 24, a 1.8 stroke with round ends): [strokes] are drawn as lines, [fills] as solid shapes. Decorative: the rows that
 * show them carry the spoken name, so the icon says nothing of its own.
 */
enum class HelpIcon(private val strokes: List<String>, private val fills: List<String> = emptyList()) {
    Document(listOf("M6 3h8l5 5v13H6z", "M14 3v5h5")),
    Contents(
        listOf("M9 6h11M9 12h11M9 18h11"),
        listOf("M3.6 6a.9 .9 0 1 0 1.8 0a.9 .9 0 1 0 -1.8 0z", "M3.6 12a.9 .9 0 1 0 1.8 0a.9 .9 0 1 0 -1.8 0z", "M3.6 18a.9 .9 0 1 0 1.8 0a.9 .9 0 1 0 -1.8 0z"),
    ),
    Search(listOf("M4.5 11a6.5 6.5 0 1 0 13 0a6.5 6.5 0 1 0 -13 0z", "M16 16l4.5 4.5")),
    Pen(listOf("M4 20h4L19 9l-4-4L4 16v4z", "M13.5 6.5l4 4")),
    Sign(listOf("M3 16c2.5-5 4.5-8 6.5-8 2.2 0-0.8 8 1.2 8 1.6 0 2.5-3.5 3.8-3.5 1.2 0 1 2.5 2.8 2.5H21", "M3 20h18")),
    Save(listOf("M5 4h11l3 3v13H5z", "M8 4v5h7V4", "M8 13h8v5H8z")),
    Info(listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M12 11v6M12 7.5v.01")),
    Form(listOf("M6 3h12a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 8h8M8 12h8M8 16h4")),
    Hide(listOf("M3 5h10M3 19h14"), listOf("M4 9h16a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z")),
    Privacy(listOf("M12 3l8 3v6c0 4.5-3.4 8.2-8 9-4.6-.8-8-4.5-8-9V6z")),
    SourceCode(listOf("M8 7l-5 5 5 5M16 7l5 5-5 5M14 4l-4 16")),
    Check(listOf("M5 12.5l4.5 4.5L19 7")),
    Chevron(listOf("M9 6l6 6-6 6")),
    ;

    internal fun paths(): Pair<List<Path>, List<Path>> = strokes.map { PathParser().parsePathString(it).toPath() } to fills.map { PathParser().parsePathString(it).toPath() }
}

/** One of [HelpIcon] at [size], in [color]. */
@Composable
fun HelpIconView(icon: HelpIcon, color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val paths = remember(icon) { icon.paths() }
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 24f
        scale(unit, unit, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            for (fill in paths.second) drawPath(fill, color)
            for (line in paths.first) drawPath(line, color, style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
