// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The few drawings Home needs, in the 2 dp line style of the design's icons. They carry no spoken name: the control around them has one. */
@Composable
internal fun MoreIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension * 0.075f
        val x = this.size.width / 2
        for (k in 0..2) drawCircle(color, r, Offset(x, this.size.height * (0.25f + 0.25f * k)))
    }
}

@Composable
internal fun FolderIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w / 12f, cap = StrokeCap.Round)
        val p = Path().apply {
            moveTo(w * 0.12f, h * 0.28f)
            lineTo(w * 0.40f, h * 0.28f)
            lineTo(w * 0.50f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.80f)
            lineTo(w * 0.12f, h * 0.80f)
            close()
        }
        drawPath(p, color, style = stroke)
    }
}

@Composable
internal fun LockIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w / 9f, cap = StrokeCap.Round)
        drawRoundRect(color, Offset(w * 0.18f, h * 0.46f), Size(w * 0.64f, h * 0.40f), CornerRadius(w * 0.08f), style = stroke)
        val arc = Path().apply {
            moveTo(w * 0.32f, h * 0.46f)
            lineTo(w * 0.32f, h * 0.32f)
            cubicTo(w * 0.32f, h * 0.10f, w * 0.68f, h * 0.10f, w * 0.68f, h * 0.32f)
            lineTo(w * 0.68f, h * 0.46f)
        }
        drawPath(arc, color, style = stroke)
    }
}

@Composable
internal fun WarnIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w / 10f, cap = StrokeCap.Round)
        val p = Path().apply {
            moveTo(w * 0.5f, h * 0.14f)
            lineTo(w * 0.90f, h * 0.84f)
            lineTo(w * 0.10f, h * 0.84f)
            close()
        }
        drawPath(p, color, style = stroke)
        drawLine(color, Offset(w * 0.5f, h * 0.38f), Offset(w * 0.5f, h * 0.60f), strokeWidth = w / 10f, cap = StrokeCap.Round)
        drawCircle(color, w / 20f, Offset(w * 0.5f, h * 0.73f))
    }
}

@Composable
internal fun CloseIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val sw = w / 12f
        drawLine(color, Offset(w * 0.28f, w * 0.28f), Offset(w * 0.72f, w * 0.72f), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.72f, w * 0.28f), Offset(w * 0.28f, w * 0.72f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
internal fun DocIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = w / 12f, cap = StrokeCap.Round)
        val p = Path().apply {
            moveTo(w * 0.28f, h * 0.14f)
            lineTo(w * 0.58f, h * 0.14f)
            lineTo(w * 0.76f, h * 0.32f)
            lineTo(w * 0.76f, h * 0.86f)
            lineTo(w * 0.28f, h * 0.86f)
            close()
        }
        drawPath(p, color, style = stroke)
    }
}

@Composable
internal fun FindIcon(color: Color, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val stroke = Stroke(width = w / 12f, cap = StrokeCap.Round)
        drawCircle(color, w * 0.22f, Offset(w * 0.44f, w * 0.44f), style = stroke)
        drawLine(color, Offset(w * 0.60f, w * 0.60f), Offset(w * 0.80f, w * 0.80f), strokeWidth = w / 12f, cap = StrokeCap.Round)
    }
}

/** The tiny page drawn when a file has no picture yet (design: grey title bar and lines on a white page). */
@Composable
internal fun PagePlaceholder(line: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(line, Offset(w * 0.22f, h * 0.20f), Size(w * 0.50f, h * 0.06f), CornerRadius(2f))
        for (k in 0..3) {
            drawRoundRect(line.copy(alpha = 0.55f), Offset(w * 0.22f, h * (0.34f + 0.11f * k)), Size(w * if (k == 3) 0.34f else 0.56f, h * 0.035f), CornerRadius(2f))
        }
    }
}
