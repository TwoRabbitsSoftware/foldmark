// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/**
 * **Annotate mode on the pages** (S-03, WO-18): a [PageOverlay] of the layer [OverlayLayer.Annotations], so it is asked for a touch **before the selection and the search marks** (the input order of
 * WO-15) and draws over them. It does three things, all through the [AnnotateController]:
 *
 * - **A markup tool is chosen** (Highlight, Underline, Strike-out, Squiggly): a one-finger, stylus or mouse touch is the tool's whole gesture, so the drag marks the text and does not scroll the page
 *   (a second finger always goes to the viewer, F-41). While the finger moves a thin line shows where it went; at the lift the engine snaps the mark to the lines of text under it.
 * - **Select is chosen, an annotation is selected and the touch starts on its handle or body:** a drag moves it (ink and other movable annotations) or, from a corner, resizes it. Text markup shows its
 *   frame but no handles (F-43: it can be recoloured or deleted, not moved). A touch on the body that does not move is a tap on the same spot: the next annotation underneath is selected.
 * - **Select is chosen and the touch is anywhere else:** a tap-only gesture that asks the engine, at the lift, which annotation lies under the finger ([PageGesture.decidesAtLift]). One is selected; a tap on
 *   nothing lets go of the selection; with nothing selected before, and nothing under the finger, the tap goes on (a search mark, a link, the bars) as if annotate mode were not there.
 *
 * The Pen, the Highlighter pen and the Eraser are WO-20's: this overlay declines their touches.
 *
 * @param pxPerDp the pixels in one dp, for the size of a handle's touch area (48 dp).
 */
class AnnotateOverlay(
    private val controller: AnnotateController,
    private val scope: CoroutineScope,
    /** True where a contribution BELOW this layer claims the touch (a text selection's knob, WO-16): annotate mode then does not take it, so the knob is dragged and not scrolled or tapped away. */
    private val yieldsTo: (PageTouch) -> Boolean = { false },
    /** Whether each touch is written to the log (FOLDMARK-ANNOTATE, a diagnosis for a drag that scrolled instead of marking): **debug builds only** (the app passes whether it is debuggable); a release build writes nothing of the reader's touches. */
    private val logTouches: Boolean = false,
    private val pxPerDp: () -> Float,
) : PageOverlay {
    override val layer = OverlayLayer.Annotations

    /** The selected annotation as Compose state, so the page is drawn again when it changes ([AnnotateController.selected] is a flow). */
    private var selected by mutableStateOf<AnnotationInfo?>(null)

    /** What the finger is doing now, drawn over the page: a line for a markup drag, a frame for a move or a resize. */
    private var preview by mutableStateOf<Preview?>(null)

    private val spaces = HashMap<Int, PageSpace>()

    init {
        scope.launch { controller.selected.collect { selected = it } }
    }

    private sealed interface Preview {
        class Line(val page: Int, val from: Offset, val to: Offset) : Preview

        class Frame(val page: Int, val rect: PageRect) : Preview
    }

    private enum class Corner { UpperLeft, UpperRight, LowerLeft, LowerRight }

    // ---------------------------------------------------------------- drawing

    override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
        spaces[page] = space
        val dp = pxPerDp()
        val shown = preview
        if (shown is Preview.Line && shown.page == page) {
            val colour = markColour()
            // F-20 (MIN-1 of rq-b973a202329e): the line being dragged is about to become page content, so it is drawn in the page colours, like the ink stroke being drawn
            scope.drawLine(colour, space.toPixels(shown.from.x, shown.from.y), space.toPixels(shown.to.x, shown.to.y), strokeWidth = 3f * dp, alpha = 0.6f, colorFilter = space.pageFilter)
        }
        val info = selected ?: return
        if (info.page != page) return
        val rect = if (shown is Preview.Frame && shown.page == page) shown.rect else info.bounds
        val topLeft = space.toPixels(rect.left, rect.top)
        val size = Size(rect.width * space.scaleX, rect.height * space.scaleY)
        // a white line under a blue one, so the frame is seen on a dark mark and on a light one
        scope.drawRect(Color.White, topLeft, size, style = Stroke(width = 4f * dp))
        scope.drawRect(FRAME, topLeft, size, style = Stroke(width = 2f * dp))
        // the corner handles only in annotate mode: in reading mode (F-43, cycle marks-in-reading) a drag pans and moving is "Edit in annotate mode", so the frame alone shows the selection
        if (info.movable && controller.active.value) {
            for (corner in Corner.entries) {
                val at = cornerPoint(rect, corner)
                val centre = space.toPixels(at.x, at.y)
                scope.drawCircle(Color.White, radius = 7f * dp, center = centre)
                scope.drawCircle(FRAME, radius = 5f * dp, center = centre)
            }
        }
    }

    private fun markColour(): Color {
        val tool = controller.tools.tool
        val argb = controller.styles.styleOf(tool).colorArgb
        return Color(argb)
    }

    private fun cornerPoint(rect: PageRect, corner: Corner): Offset = when (corner) {
        Corner.UpperLeft -> Offset(rect.left, rect.top)
        Corner.UpperRight -> Offset(rect.right, rect.top)
        Corner.LowerLeft -> Offset(rect.left, rect.bottom)
        Corner.LowerRight -> Offset(rect.right, rect.bottom)
    }

    // ---------------------------------------------------------------- touches

    override fun touch(touch: PageTouch): PageGesture? {
        val decision = decide(touch)
        val gesture = when (decision) {
            null -> null
            is Decision.Markup -> MarkupDrag(decision.tool, touch)
            is Decision.Handle -> Edit(decision.info, decision.corner, touch)
            is Decision.Body -> Edit(decision.info, null, touch)
            Decision.Tap -> Tap()
        }
        // what a touch became (a diagnosis for a drag that scrolled instead of marking: the log says whether annotate mode took it)
        if (logTouches) android.util.Log.i("FOLDMARK-ANNOTATE", "touch page ${touch.page} at ${touch.x.toInt()},${touch.y.toInt()} tool ${controller.tools.tool} active ${controller.active.value}: ${gesture?.javaClass?.simpleName ?: "declined"}")
        return gesture
    }

    /** What the claim root needs to know before a control that floats over the pages has the touch: the same answer as [touch], with no effect (the table test checks that they agree). */
    override fun wouldTake(touch: PageTouch): Boolean = decide(touch) != null

    /**
     * **The selected annotation's corner knobs (resize) are knobs like the text selection's handles:** a touch on one is annotate mode's before the scrubber, the page pill or the Document menu button
     * (the operator's intermittent handle report, APK 30). The body (a move) is not: it is page content, and where it lies under a control the control keeps its touch.
     */
    override fun claims(touch: PageTouch): Boolean = decide(touch) is Decision.Handle

    /** What a touch is, decided in one place for [touch], [wouldTake] and [claims]: null when annotate mode does not take it. */
    private sealed interface Decision {
        class Markup(val tool: ToolKind) : Decision

        class Handle(val info: AnnotationInfo, val corner: Corner) : Decision

        class Body(val info: AnnotationInfo) : Decision

        data object Tap : Decision
    }

    private fun decide(touch: PageTouch): Decision? {
        if (!controller.active.value) return null
        if (yieldsTo(touch)) return null
        val tool = controller.tools.tool
        if (tool.markup != null) return Decision.Markup(tool)
        if (tool != ToolKind.Select) return null // the pens and the eraser are WO-20's
        val info = selected
        if (info != null && info.page == touch.page) {
            if (info.movable) {
                val corner = cornerAt(info, touch)
                if (corner != null) return Decision.Handle(info, corner)
            }
            // the body: a drag moves a movable annotation; a touch that does not move is the tap on the same spot
            if (info.bounds.contains(touch.x, touch.y)) return Decision.Body(info)
        }
        return Decision.Tap
    }

    private fun cornerAt(info: AnnotationInfo, touch: PageTouch): Corner? {
        val radiusPt = HANDLE_TOUCH_DP * 0.5f * pxPerDp() / (spaces[touch.page]?.scaleX ?: DEFAULT_SCALE)
        return Corner.entries.firstOrNull { c -> cornerPoint(info.bounds, c).let { hypot(it.x - touch.x, it.y - touch.y) <= radiusPt } }
    }
    /**
     * A markup tool's drag: from the first touch to the lift, one mark over the text between. **A cancel follows the stroke's list** (F-40, F-84, cycle 64): a system cancel (the screen under the finger left:
     * a fold, an unfold, a rebuild; Compose's cancel with no pointer; a stylus's own `ACTION_CANCEL`) marks the text from the start to the last point; a palm-flagged lift, the pen taking over, a second
     * pointer and a finger's `ACTION_CANCEL` mark nothing ([cancelled]).
     */
    private inner class MarkupDrag(private val tool: ToolKind, first: PageTouch) : PageGesture {
        private val startPage = first.page
        private val start = Offset(first.x, first.y)
        private var lastPage = first.page
        private var last = start
        override val takesDrags = true

        override fun moved(page: Int, x: Float, y: Float) {
            lastPage = page
            last = Offset(x, y)
            if (page == startPage) preview = Preview.Line(page, start, Offset(x, y))
        }

        override fun cancelledBySystem() {
            preview = null
            if (logTouches) android.util.Log.i("FOLDMARK-ANNOTATE", "markup drag cancelled BY THE SYSTEM (from ${start.x.toInt()},${start.y.toInt()} to ${last.x.toInt()},${last.y.toInt()}): marks it")
            controller.markInBackground(tool, TextPoint(startPage, start.x, start.y), TextPoint(lastPage, last.x, last.y)) // the controller's scope: it outlives the Activity that is being rebuilt
        }

        override fun cancelled() {
            preview = null
            if (logTouches) android.util.Log.i("FOLDMARK-ANNOTATE", "markup drag cancelled (dropped): marks nothing")
        }

        override fun ended(page: Int, x: Float, y: Float) {
            preview = null
            if (logTouches) android.util.Log.i("FOLDMARK-ANNOTATE", "markup drag ended on page $page at ${x.toInt()},${y.toInt()} (from ${start.x.toInt()},${start.y.toInt()})")
            controller.markInBackground(tool, TextPoint(startPage, start.x, start.y), TextPoint(page, x, y))
        }

    }

    /** A tap with Select: the engine is asked, at the lift, what lies under the finger. */
    private inner class Tap : PageGesture {
        override val takesDrags = false
        override val decidesAtLift = true

        override fun ended(page: Int, x: Float, y: Float) = Unit

        override suspend fun owns(page: Int, x: Float, y: Float): Boolean {
            val hadSelection = controller.selected.value != null
            val found = controller.tapAt(page, x, y)
            // nothing under the finger and nothing selected before: the tap is not ours, it goes on
            return found != null || hadSelection
        }
    }

    /** A touch on the selected annotation's handle ([corner]) or body (null): a drag resizes or moves it; with no movement it is a tap on the same spot. **It is applied only at the lift** (F-43, cycle 64): any cancel, the system's too, leaves the annotation where it was. */
    private inner class Edit(private val info: AnnotationInfo, private val corner: Corner?, first: PageTouch) : PageGesture {
        private val start = Offset(first.x, first.y)
        private var latest = start
        override val takesDrags = true

        override fun moved(page: Int, x: Float, y: Float) {
            if (page != info.page || !info.movable) return
            latest = Offset(x, y)
            preview = Preview.Frame(info.page, target())
        }

        /** Where the frame is now: moved by the drag, or with the dragged corner at the finger (never smaller than [AnnotateController.MIN_SIZE_PT]). */
        private fun target(): PageRect {
            val b = info.bounds
            if (corner == null) return b.moved(latest.x - start.x, latest.y - start.y)
            var left = b.left
            var top = b.top
            var right = b.right
            var bottom = b.bottom
            when (corner) {
                Corner.UpperLeft -> { left = latest.x; top = latest.y }
                Corner.UpperRight -> { right = latest.x; top = latest.y }
                Corner.LowerLeft -> { left = latest.x; bottom = latest.y }
                Corner.LowerRight -> { right = latest.x; bottom = latest.y }
            }
            val min = AnnotateController.MIN_SIZE_PT
            if (right - left < min) if (corner == Corner.UpperLeft || corner == Corner.LowerLeft) left = right - min else right = left + min
            if (bottom - top < min) if (corner == Corner.UpperLeft || corner == Corner.UpperRight) top = bottom - min else bottom = top + min
            return PageRect(left, top, right, bottom)
        }

        override fun ended(page: Int, x: Float, y: Float) {
            val moved = abs(latest.x - start.x) > TAP_SLOP_PT || abs(latest.y - start.y) > TAP_SLOP_PT
            val to = target()
            scope.launch {
                try {
                    when {
                        !moved -> controller.tapAt(info.page, start.x, start.y) // the same spot again: the next one underneath
                        corner == null -> controller.moveSelected(to.left - info.bounds.left, to.top - info.bounds.top)
                        else -> controller.resizeSelected(to)
                    }
                } finally {
                    preview = null
                }
            }
        }

        override fun cancelled() {
            preview = null
        }
    }

    private companion object {
        /** The frame: a blue that is seen on the page and on a yellow highlight, with a white line under it. */
        val FRAME = Color(0xFF1565C0)

        /** A handle's touch area is 48 dp across (08). */
        const val HANDLE_TOUCH_DP = 48f

        /** The scale of a page nobody has drawn yet: points to pixels at about 100 % of a phone's width. */
        const val DEFAULT_SCALE = 2f

        /** A touch that moved less than this many points is a tap. */
        const val TAP_SLOP_PT = 3f
    }
}
