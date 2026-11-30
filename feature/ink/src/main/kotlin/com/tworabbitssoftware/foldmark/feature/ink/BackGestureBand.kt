// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.tworabbitssoftware.foldmark.core.model.ActiveTool
import kotlin.math.roundToInt

/**
 * **The Back-gesture band while a drawing or marking tool is active** (07, from P8): Android's Back gesture takes a stroke that starts within about 30 dp of a side edge and moves inward, and
 * it honours only **200 dp of height per edge**. So while a tool other than Select is chosen, the app asks for **one band of 200 dp on each side edge, centred on the last touch**, clamped
 * to the window, **re-centred on every touch the app receives** (Android decides at touch-down, so the band is in place before the next stroke); **on the end edge, where the scrubber is, the
 * band is 136 dp**, so that the band and the scrubber's own 64 dp area (F-12) are 200 dp together. Outside the band an inward stroke from the edge is Back (Help says so).
 */
object BackGestureBand {
    /** The height Android honours per edge, and the band on the edge with no scrubber. */
    const val BAND_DP = 200f

    /** The band on the edge with the scrubber: 200 minus the scrubber's own 64 dp. */
    const val BAND_WITH_SCRUBBER_DP = 136f

    /** How far from the edge the band reaches into the window (Back starts within about 30 dp; a little more). */
    const val DEPTH_DP = 40f

    /**
     * The rectangles to exclude in a window of [widthPx] x [heightPx], bands centred on [lastTouchY] (null: the middle), at the start and the end edge. [endIsRight] says which side is the end
     * (the right in a left-to-right language). Pure arithmetic, tested apart from the screen.
     */
    fun rects(widthPx: Float, heightPx: Float, density: Float, lastTouchY: Float?, endIsRight: Boolean = true): List<Rect> {
        if (widthPx <= 0f || heightPx <= 0f) return emptyList()
        val centre = lastTouchY?.takeIf { it.isFinite() } ?: (heightPx / 2f)
        val depth = (DEPTH_DP * density).coerceAtMost(widthPx / 2f)
        fun band(heightDp: Float, left: Float): Rect {
            val h = (heightDp * density).coerceAtMost(heightPx)
            val top = (centre - h / 2f).coerceIn(0f, heightPx - h)
            return Rect(left, top, left + depth, top + h)
        }
        val start = band(BAND_DP, if (endIsRight) 0f else widthPx - depth)
        val end = band(BAND_WITH_SCRUBBER_DP, if (endIsRight) widthPx - depth else 0f)
        return listOf(start, end)
    }
}

/**
 * Wraps the box that holds the pages and, while a drawing or marking tool is chosen in [tool], asks the system to leave the Back gesture out of [BackGestureBand]: a small invisible box at each side
 * edge, moved to the height of the last touch (the system reads a node's place, so moving the node moves the band). It watches every new touch on the box without taking it (it sees the touch
 * before its children and consumes nothing), and the invisible boxes take no touch.
 */
@Composable
fun InkBackGestureBand(tool: ActiveTool, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val chosen by tool.toolChanges.collectAsState()
    val drawing = chosen.takesOneFingerDrag
    val density = LocalDensity.current
    val endIsRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val touch = remember { LastTouch() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .onSizeChanged { size = it }
            .then(
                if (!drawing) Modifier else Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        touch.y = down.position.y
                    }
                },
            ),
    ) {
        content()
        if (drawing) {
            // the rectangles of BackGestureBand, one box each: the first is the start edge, the last the end edge
            for (index in 0..1) {
                val rect = { BackGestureBand.rects(size.width.toFloat(), size.height.toFloat(), density.density, touch.y.takeIf { it.isFinite() }, endIsRight).getOrNull(index) }
                Box(
                    Modifier
                        .align(if ((index == 0) == endIsRight) Alignment.TopStart else Alignment.TopEnd)
                        .offset { IntOffset(0, rect()?.top?.roundToInt() ?: 0) }
                        .size(with(density) { (rect()?.width ?: 0f).toDp() }, with(density) { (rect()?.height ?: 0f).toDp() })
                        .systemGestureExclusion(),
                )
            }
        }
    }
}

/** The height of the last touch in the box, as Compose state (NaN before the first). */
private class LastTouch {
    var y by mutableFloatStateOf(Float.NaN)
}
