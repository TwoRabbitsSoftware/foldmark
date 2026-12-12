// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.feature.viewer.drawMark
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageSpace
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch

/**
 * The text selection on the pages (SH-07, F-31), a [PageOverlay] of the layer [OverlayLayer.Selection] (WO-15's page overlay; `feature/viewer` is never edited).
 *
 * - **Drawing:** the selected text is shaded blue, with a **handle at each end** (a stem along the end of the line and a round knob under it, as in the design). The shade is multiplied over the page so the
 *   text stays readable.
 * - **Touch** (the order of WO-15: ink, then the selection's handles, then the search marks, then the viewer): a touch that starts on a handle is the selection's and the whole drag is its; while a
 *   selection is shown, **a tap anywhere else clears it** ("tap elsewhere", 04), and a touch that moves is the viewer's after all (the page scrolls under the selection).
 * - **A long press that no contribution took** starts a selection at the word under it ([PageOverlay.longPress]). The selection is the overlay's now: the viewer's own word selection (for Highlight)
 *   that WO-15 left in place until this order is no longer reached, and Highlight is a row of the selection's menu.
 */
class SelectionOverlay(private val controller: SelectionController) : PageOverlay {
    override val layer: OverlayLayer = OverlayLayer.Selection

    // how many PDF points a dp is, for each page, as of its last drawing: a touch comes in PDF points and must be told how far is "on the handle"
    private val pointsPerDp = HashMap<Int, Float>()

    override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
        val selection = controller.selection ?: return
        pointsPerDp[page] = scope.density / space.scaleX
        for (part in selection.parts) if (part.page == page) for (q in part.quads) scope.drawMark(path(q, space), SHADE, space, nightAlpha = 0.45f)
        val ends = handles(page) ?: return
        val radius = with(scope) { HANDLE_RADIUS.toPx() }
        val stem = with(scope) { 2.dp.toPx() }
        ends.forEach { (corner, top) ->
            val c = space.toPixels(corner.x, corner.y)
            val t = space.toPixels(top.x, top.y)
            scope.drawLine(HANDLE, t, c, strokeWidth = stem, cap = StrokeCap.Round)
            scope.drawCircle(HANDLE, radius = radius, center = Offset(c.x, c.y + radius))
        }
    }

    /** A touch on a knob is the selection's before any control that floats over the pages (the scrubber, the menu button): see [PageOverlay.claims]. */
    override fun claims(touch: PageTouch): Boolean = controller.active && grabbed(touch) != null

    override val logsTouches: Boolean get() = controller.active

    override fun touch(touch: PageTouch): PageGesture? {
        if (!controller.active) return null
        val grab = grabbed(touch)
        HandleLog.line(describe(touch, grab))
        if (grab != null) {
            val (startHandle, offsetX, offsetY) = grab
            val fixed = controller.beginDrag(startHandle) ?: return null
            return object : PageGesture {
                override val takesDrags: Boolean = true
                override fun moved(page: Int, x: Float, y: Float) = controller.dragTo(fixed, page, x - offsetX, y - offsetY)
                override fun ended(page: Int, x: Float, y: Float) {
                    controller.dragTo(fixed, page, x - offsetX, y - offsetY)
                    controller.endDrag()
                }

                override fun cancelled() = controller.endDrag()
            }
        }
        // a tap away from the handles clears the selection; a touch that moves is the viewer's (the gesture is cancelled)
        return object : PageGesture {
            override val takesDrags: Boolean = false
            override fun ended(page: Int, x: Float, y: Float) = controller.clear()
        }
    }

    /** The one `FOLDMARK-HANDLE` line of a touch (see [HandleLog]): the place, the distance in dp to each knob of this page, and what the selection did with it. */
    private fun describe(touch: PageTouch, grab: Triple<Boolean, Float, Float>?): String {
        val sel = controller.selection
        val firstPage = sel?.parts?.firstOrNull { it.quads.isNotEmpty() }?.page
        val lastPage = sel?.parts?.lastOrNull { it.quads.isNotEmpty() }?.page
        val perDp = pointsPerDp[touch.page]
        val scale = perDp ?: DEFAULT_POINTS_PER_DP
        val knobs = handles(touch.page).orEmpty().joinToString(" ") { end ->
            val dx = touch.x - end.corner.x
            val dy = touch.y - (end.corner.y + HANDLE_RADIUS_DP * scale)
            val whole = distanceToHandle(touch, end, scale) / scale
            (if (end.isStart) "start" else "end") + ": knob=" + String.format(java.util.Locale.ROOT, "%.1f", kotlin.math.sqrt(dx * dx + dy * dy) / scale) + "dp stem=" + String.format(java.util.Locale.ROOT, "%.1f", whole) + "dp"
        }
        val outcome = when {
            grab != null -> "HIT ${if (grab.first) "start" else "end"} handle, taken by the selection"
            handles(touch.page) == null -> "MISS: no handle is on page ${touch.page + 1} (the selection's ends are on pages ${firstPage?.plus(1)} and ${lastPage?.plus(1)}): a tap elsewhere, the selection clears when the finger lifts"
            else -> "MISS: outside the ${HIT_RADIUS_DP.toInt()} dp reach: a tap elsewhere, the selection clears when the finger lifts"
        }
        return "touch page=${touch.page + 1} at=(${touch.x.toInt()},${touch.y.toInt()})pt kind=${touch.kind} knobs: ${knobs.ifEmpty { "none on this page" }} reach=${HIT_RADIUS_DP.toInt()}dp scaleKnown=${perDp != null} -> $outcome"
    }

    /**
     * A long press that no contribution took as a gesture. **A hold on a handle is not a long press on the word under the finger** (the operator's "another entire word gets selected instead", APK 30):
     * a person who presses a handle and waits a moment before pulling must not lose the selection to a new one; while a handle is being dragged the same. So a long press on a handle (the whole handle:
     * [grabbed]) or during a drag is swallowed, and one anywhere else starts a selection at the word there, as before.
     */
    override fun longPress(touch: PageTouch): Boolean {
        val onHandle = controller.active && grabbed(touch) != null
        if (onHandle || controller.dragging) {
            HandleLog.line("long press page=${touch.page + 1} at=(${touch.x.toInt()},${touch.y.toInt()})pt: on a handle (or a handle is being dragged): no new selection")
            return true
        }
        HandleLog.line("long press page=${touch.page + 1} at=(${touch.x.toInt()},${touch.y.toInt()})pt: starts a selection at the word there")
        controller.startAt(touch.page, touch.x, touch.y)
        return true
    }

    /**
     * Which handle a touch is on, and how far the touch is from the point of the text the handle stands for (so the text point follows the finger without jumping): (start?, dx, dy), or null.
     * **The whole handle is the target, not only its knob** (the operator's "nothing happens" on titles and when zoomed in, APK 30): the handle is a stem from the top of the line to its corner and a
     * knob under the corner, and a touch within [HIT_RADIUS_DP] of that segment takes it. On a tall line (a title, or any line zoomed in) a finger on the stem or on the end of the line is far from
     * the knob's middle, and was a "tap elsewhere" (the selection cleared, or a long press began a new selection at the word under the finger).
     */
    private fun grabbed(touch: PageTouch): Triple<Boolean, Float, Float>? {
        val ends = handles(touch.page) ?: return null
        val perDp = pointsPerDp[touch.page] ?: DEFAULT_POINTS_PER_DP
        val reach = HIT_RADIUS_DP * perDp
        val sel = controller.selection ?: return null
        val firstPage = sel.parts.firstOrNull { it.quads.isNotEmpty() }?.page
        val lastPage = sel.parts.lastOrNull { it.quads.isNotEmpty() }?.page
        var best: Triple<Boolean, Float, Float>? = null
        var bestDistance = Float.MAX_VALUE
        for (end in ends) {
            val isStart = end.isStart
            if ((isStart && touch.page != firstPage) || (!isStart && touch.page != lastPage)) continue
            val distance = distanceToHandle(touch, end, perDp)
            if (distance <= reach && distance < bestDistance) {
                bestDistance = distance
                // the text point of a handle is on the line's middle, the knob is under the line: the touch keeps its distance from the line's end
                val lineMiddleY = (end.top.y + end.corner.y) / 2f
                best = Triple(isStart, touch.x - end.corner.x, touch.y - lineMiddleY)
            }
        }
        return best
    }

    /** How far [touch] is from the handle [end] in PDF points: the distance to the segment from the top of the line's end to the middle of the knob (which is [HANDLE_RADIUS_DP] under the corner). */
    private fun distanceToHandle(touch: PageTouch, end: HandleLine, perDp: Float): Float {
        val knobY = end.corner.y + HANDLE_RADIUS_DP * perDp
        return distanceToSegment(touch.x, touch.y, end.top.x, end.top.y, end.corner.x, knobY)
    }

    /** The distance from the point ([px], [py]) to the segment from ([ax], [ay]) to ([bx], [by]). */
    private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared <= 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
        return kotlin.math.hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun handles(page: Int): List<HandleLine>? {
        val sel = controller.selection ?: return null
        val firstPart = sel.parts.firstOrNull { it.quads.isNotEmpty() }
        val lastPart = sel.parts.lastOrNull { it.quads.isNotEmpty() }
        val out = ArrayList<HandleLine>(2)
        if (firstPart != null && firstPart.page == page) {
            val q = firstPart.quads.first()
            out += HandleLine(Offset(q.llX, q.llY), Offset(q.ulX, q.ulY), true)
        }
        if (lastPart != null && lastPart.page == page) {
            val q = lastPart.quads.last()
            out += HandleLine(Offset(q.lrX, q.lrY), Offset(q.urX, q.urY), false)
        }
        return out.ifEmpty { null }
    }

    private fun path(q: Quad, space: PageSpace): Path {
        val ul = space.toPixels(q.ulX, q.ulY)
        val ur = space.toPixels(q.urX, q.urY)
        val lr = space.toPixels(q.lrX, q.lrY)
        val ll = space.toPixels(q.llX, q.llY)
        return Path().apply {
            moveTo(ul.x, ul.y)
            lineTo(ur.x, ur.y)
            lineTo(lr.x, lr.y)
            lineTo(ll.x, ll.y)
            close()
        }
    }

    private companion object {
        /** The selection's shade: light blue, multiplied over the page so the text stays black. */
        val SHADE = Color(0xFFB9CCF5)

        /** The handles: the accent blue. */
        val HANDLE = Color(0xFF2457C5)

        /** The knob of a handle, in dp, and how far from the knob's middle a touch still takes it (48 dp is the touch area of every control). */
        val HANDLE_RADIUS = 8.dp
        const val HANDLE_RADIUS_DP = 8f
        const val HIT_RADIUS_DP = 28f

        /** Before a page was drawn: a guess of how many PDF points a dp is (a page that fits a 360 dp window is 595 points wide). */
        const val DEFAULT_POINTS_PER_DP = 1.6f
    }
}

/** The stem of a handle on a page, in PDF points: the corner at the bottom of the line, the corner at the top, and whether it is the handle at the start of the text. */
private class HandleLine(val corner: Offset, val top: Offset, val isStart: Boolean) {
    operator fun component1() = corner
    operator fun component2() = top
}
