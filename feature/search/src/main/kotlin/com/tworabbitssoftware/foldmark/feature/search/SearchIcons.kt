// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** The icons of S-04 and SH-07, drawn as lines like the rest of the app's icons (no icon library). Each is drawn in the square the scope gives, with a stroke of about a twelfth of its side. */
private fun DrawScope.stroke(width: Float = size.minDimension / 11f) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

internal fun DrawScope.backChevron(color: Color) {
    val w = size.width
    val h = size.height
    drawPath(Path().apply { moveTo(w * 0.62f, h * 0.2f); lineTo(w * 0.3f, h * 0.5f); lineTo(w * 0.62f, h * 0.8f) }, color, style = stroke())
}

internal fun DrawScope.chevron(color: Color, up: Boolean) {
    val w = size.width
    val h = size.height
    val a = if (up) 0.62f else 0.38f
    val b = if (up) 0.38f else 0.62f
    drawPath(Path().apply { moveTo(w * 0.2f, h * a); lineTo(w * 0.5f, h * b); lineTo(w * 0.8f, h * a) }, color, style = stroke())
}

internal fun DrawScope.cross(color: Color) {
    val w = size.width
    val h = size.height
    drawLine(color, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.75f, h * 0.75f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.75f, h * 0.25f), Offset(w * 0.25f, h * 0.75f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

internal fun DrawScope.magnifier(color: Color) {
    val w = size.width
    drawCircle(color, radius = w * 0.28f, center = Offset(w * 0.44f, w * 0.44f), style = stroke())
    drawLine(color, Offset(w * 0.65f, w * 0.65f), Offset(w * 0.85f, w * 0.85f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

/** Look up (F-35): an open book, for a dictionary or a translator. */
internal fun DrawScope.lookUp(color: Color) {
    val w = size.width
    val left = Path().apply { moveTo(w * 0.5f, w * 0.28f); lineTo(w * 0.5f, w * 0.78f); lineTo(w * 0.14f, w * 0.7f); lineTo(w * 0.14f, w * 0.22f); close() }
    val right = Path().apply { moveTo(w * 0.5f, w * 0.28f); lineTo(w * 0.5f, w * 0.78f); lineTo(w * 0.86f, w * 0.7f); lineTo(w * 0.86f, w * 0.22f); close() }
    drawPath(left, color, style = stroke())
    drawPath(right, color, style = stroke())
}

internal fun DrawScope.clock(color: Color) {
    val w = size.width
    drawCircle(color, radius = w * 0.36f, center = Offset(w * 0.5f, w * 0.5f), style = stroke())
    drawPath(Path().apply { moveTo(w * 0.5f, w * 0.28f); lineTo(w * 0.5f, w * 0.5f); lineTo(w * 0.65f, w * 0.6f) }, color, style = stroke())
}

internal fun DrawScope.list(color: Color) {
    val w = size.width
    for (i in 0..2) {
        val y = w * (0.28f + 0.22f * i)
        drawCircle(color, radius = w * 0.04f, center = Offset(w * 0.2f, y))
        drawLine(color, Offset(w * 0.34f, y), Offset(w * 0.82f, y), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
    }
}

internal fun DrawScope.scan(color: Color) {
    val w = size.width
    val a = w * 0.2f
    val b = w * 0.8f
    val k = w * 0.2f
    val s = stroke()
    for ((cx, cy, dx, dy) in listOf(listOf(a, a, 1f, 1f), listOf(b, a, -1f, 1f), listOf(a, b, 1f, -1f), listOf(b, b, -1f, -1f))) {
        drawPath(Path().apply { moveTo(cx + dx * k, cy); lineTo(cx, cy); lineTo(cx, cy + dy * k) }, color, style = s)
    }
    drawLine(color, Offset(w * 0.3f, w * 0.5f), Offset(w * 0.7f, w * 0.5f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

internal fun DrawScope.copy(color: Color) {
    val w = size.width
    drawRoundRect(color, Offset(w * 0.34f, w * 0.34f), Size(w * 0.48f, w * 0.48f), CornerRadius(w * 0.06f), style = stroke())
    drawPath(Path().apply { moveTo(w * 0.24f, w * 0.62f); lineTo(w * 0.24f, w * 0.22f); lineTo(w * 0.62f, w * 0.22f) }, color, style = stroke())
}

internal fun DrawScope.highlighter(color: Color) {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.3f, w * 0.62f); lineTo(w * 0.62f, w * 0.3f); lineTo(w * 0.76f, w * 0.44f); lineTo(w * 0.44f, w * 0.76f); close() }, color, style = stroke())
    drawLine(color, Offset(w * 0.22f, w * 0.86f), Offset(w * 0.5f, w * 0.86f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

internal fun DrawScope.underline(color: Color) {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.3f, w * 0.18f); lineTo(w * 0.3f, w * 0.5f); cubicTo(w * 0.3f, w * 0.78f, w * 0.7f, w * 0.78f, w * 0.7f, w * 0.5f); lineTo(w * 0.7f, w * 0.18f) }, color, style = stroke())
    drawLine(color, Offset(w * 0.22f, w * 0.88f), Offset(w * 0.78f, w * 0.88f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

internal fun DrawScope.strikeOut(color: Color) {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.7f, w * 0.28f); cubicTo(w * 0.6f, w * 0.14f, w * 0.3f, w * 0.18f, w * 0.3f, w * 0.34f); cubicTo(w * 0.3f, w * 0.5f, w * 0.7f, w * 0.52f, w * 0.7f, w * 0.68f); cubicTo(w * 0.7f, w * 0.86f, w * 0.38f, w * 0.88f, w * 0.28f, w * 0.72f) }, color, style = stroke())
    drawLine(color, Offset(w * 0.18f, w * 0.5f), Offset(w * 0.82f, w * 0.5f), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
}

internal fun DrawScope.squiggly(color: Color) {
    val w = size.width
    drawPath(Path().apply { moveTo(w * 0.3f, w * 0.18f); lineTo(w * 0.3f, w * 0.5f); cubicTo(w * 0.3f, w * 0.7f, w * 0.7f, w * 0.7f, w * 0.7f, w * 0.5f); lineTo(w * 0.7f, w * 0.18f) }, color, style = stroke())
    drawPath(Path().apply { moveTo(w * 0.18f, w * 0.88f); lineTo(w * 0.3f, w * 0.78f); lineTo(w * 0.42f, w * 0.88f); lineTo(w * 0.54f, w * 0.78f); lineTo(w * 0.66f, w * 0.88f); lineTo(w * 0.78f, w * 0.78f) }, color, style = stroke())
}

internal fun DrawScope.share(color: Color) {
    val w = size.width
    val a = Offset(w * 0.26f, w * 0.5f)
    val b = Offset(w * 0.72f, w * 0.26f)
    val c = Offset(w * 0.72f, w * 0.74f)
    drawLine(color, a, b, strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
    drawLine(color, a, c, strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
    for (p in listOf(a, b, c)) drawCircle(color, radius = w * 0.09f, center = p)
}

internal fun DrawScope.selectAll(color: Color) {
    val w = size.width
    for (i in 0..3) {
        val y = w * (0.24f + 0.18f * i)
        drawLine(color, Offset(w * 0.2f, y), Offset(w * (if (i == 3) 0.56f else 0.8f), y), strokeWidth = size.minDimension / 11f, cap = StrokeCap.Round)
    }
}
