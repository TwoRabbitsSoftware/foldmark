// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * The viewer's page overlay (technical-approach section 4, WO-15): the one way another module draws on the pages and takes touches on them, so search marks, the text
 * selection and ink never edit `feature/viewer`. Each module writes a [PageOverlay] and the app hands the list to [ViewerScreen]; the viewer only draws them in a fixed order
 * and offers each new touch to them in a fixed order.
 *
 * **Drawing order** is the [OverlayLayer]: search marks, then the selection, then ink, each above the page's tiles and the one before it.
 *
 * **Input order** (separate from the drawing order, WO-15 round 2; annotate mode joined it in WO-18): the viewer offers each new touch to the contributions **in the order ink, annotate mode (the selected annotation's handles, the tap that selects an annotation, a markup tool's drag), the form fields (a tap on a field, WO-21), the selection (its handles), the search
 * marks** (which is [OverlayLayer]'s reverse), and **the first that takes it owns the whole gesture**; if none does, the viewer itself has it: scroll, zoom, a tap, a long press.
 * **A gesture of two or more fingers always goes to the viewer** (F-41): a contribution that has a gesture is told it was cancelled and the viewer scrolls and zooms.
 */
enum class OverlayLayer {
    /** The marks of a search (WO-16): drawn first, under the selection. A tap on a mark makes it the current match. */
    SearchMarks,

    /** The text selection and its handles (WO-16): over the marks. A touch that starts on a handle is the selection's. */
    Selection,

    /**
     * Form fields (WO-21, F-50): the frames of the fields and **the tap that fills one in**. Asked **after** annotate mode and ink (while a tool is on, a tap is the tool's; the contribution itself also stands aside
     * while annotate mode is on) and **before** the selection's handles and the search marks. Tap-only: a drag that starts on a field scrolls.
     */
    Forms,

    /**
     * Annotate mode (WO-18): the selected annotation's frame and handles, the tap that selects an annotation, and the drag of a markup tool. **Asked before the selection and the search marks**
     * (a tap on an annotation selects it before a search mark takes the tap, and a selected annotation's handles come before the selection's); ink's own touch (WO-20, while a pen or the
     * eraser is on) comes before it, and the two never both have a touch, since one tool is active.
     */
    Annotations,

    /** Ink (WO-20): over everything. While a pen, a highlighter pen or the eraser is on, a one-finger or stylus touch is ink's. */
    Ink,
}

/** What touched the page. A finger of a hand, a stylus, or a mouse. */
enum class TouchKind { Finger, Stylus, Mouse }

/**
 * A new touch on a page, in PDF points from the page's top-left corner as shown (the engine's space), whatever the zoom: the viewer does the arithmetic of the zoom, the pan and the
 * page's fit, so a contribution never needs to know them.
 *
 * @property pressure what the device reports for this touch, 0 to 1, or null when it does not (WO-20, F-84); only a stylus's is worth reading.
 * @property eraser true when the touch is made with a stylus's **eraser end**, or with the pen's tip while its **barrel button** is held (F-84: both erase). Always false for a finger and a mouse.
 */
class PageTouch(val page: Int, val x: Float, val y: Float, val kind: TouchKind, val pressure: Float? = null, val eraser: Boolean = false)

/**
 * A gesture a contribution took ([PageOverlay.touch]). It lives from the first touch to the finger's lift.
 *
 * With [takesDrags] true (ink, a selection handle) the viewer takes the touch from everyone else at once: the page does not scroll under it. With it false (a tap on a search mark) the
 * viewer leaves the touch alone until the finger lifts, and if the finger moves further than a touch's slop first the gesture is [cancelled] and the touch is the viewer's after all
 * (a drag that happens to start on a mark scrolls).
 */
interface PageGesture {
    /** True when this gesture wants the moves too (a drag); false when it only wants the tap. */
    val takesDrags: Boolean

    /** The finger moved to ([x], [y]) of [page], in PDF points; the page can change when a drag crosses into the next page. Only called when [takesDrags]. */
    fun moved(page: Int, x: Float, y: Float) {}

    /**
     * The same move with the pressure the device reports for it, 0 to 1, or null (WO-20, F-84). The viewer calls **this** one; the default forwards to [moved] without the pressure, so a
     * gesture that does not read pressure (a selection handle, a search mark) writes nothing new. A stylus's samples that arrived between two frames are passed too, oldest first.
     */
    fun moved(page: Int, x: Float, y: Float, pressure: Float?) = moved(page, x, y)

    /** The finger was lifted without the gesture being cancelled: for a tap-only gesture this is the tap. */
    fun ended(page: Int, x: Float, y: Float)

    /**
     * True for a tap-only gesture that **cannot tell at the touch whether the tap is its own** (annotate mode must ask the engine which annotation lies under the finger): at the lift the viewer
     * calls [owns] instead of [ended]; when it answers true [ended] follows, and when it answers false the tap goes on to the contributions below this one and then to the viewer's own tap (a link, the bars).
     * Meant for a gesture with [takesDrags] false; the default is false, and everything else is as before.
     */
    val decidesAtLift: Boolean get() = false

    /** Only called when [decidesAtLift]: whether the tap at ([x], [y]) of [page] is this gesture's (true) or is to go on (false). May take its time (an engine call). */
    suspend fun owns(page: Int, x: Float, y: Float): Boolean = true


    /**
     * The gesture was taken away: a second finger came, or the system cancelled it (`ACTION_CANCEL`, or a lift flagged as cancelled: a palm, F-84), or (a tap-only gesture) the finger moved
     * too far. Do not act on it.
     */
    fun cancelled() {}

    /**
     * The gesture was taken away **by the system, not by the reader's hand**, and a gesture that can finish what it has may (06 S-03: "a stroke in progress completed" on a fold, an unfold or a recreation; WO-20 round 4): the screen under
     * the finger left (the node that follows the touch left the composition, or its coroutine was cancelled), or Android cancelled a **stylus** touch (`ACTION_CANCEL` without the palm's `FLAG_CANCELED`). A finger's `ACTION_CANCEL` is not
     * this: the touch controller's palm rejection sends it too, and a palm's path must not become a line, so it stays a [cancelled]. The default is [cancelled]; ink completes its stroke.
     */
    fun cancelledBySystem() = cancelled()
}

/**
 * One module's contribution to the pages (see the file comment above): what to draw in page coordinates and what a touch on it does. Everything has a default that does
 * nothing, so a contribution writes only what it uses.
 */
interface PageOverlay {
    /** Where in the drawing order it sits. Two contributions of one layer are drawn in the order of the list. */
    val layer: OverlayLayer

    /**
     * Draws what this contribution has on [page] (counted from 0) above the page's tiles. [space] turns PDF points into the pixels of this page as drawn, so a quad stays on its
     * word at every zoom and in every window size. Reads of Compose state in here redraw the page when the state changes.
     */
    fun draw(scope: DrawScope, page: Int, space: PageSpace) {}

    /**
     * A new one-finger (or stylus, or mouse) touch on [touch]'s page: return a [PageGesture] to own the gesture from here to the lift, or null to decline and pass the touch to the
     * next contribution (and last to the viewer). Only called while the contribution is the one to ask in the fixed order; an ink contribution with no tool on returns null.
     */
    fun touch(touch: PageTouch): PageGesture? = null

    /**
     * True when this contribution **claims** the touch even where a control that floats over the pages (the scrubber, the Document menu button, the page pill) would take it: a handle's knob (WO-16, the
     * operator's intermittent handle report, APK 30). The viewer's root asks before any control sees the touch; a claimed touch is then offered to [touch] as any other and is consumed, so the control
     * under it does not act. Cheap and free of effects: it is asked for every new touch.
     */
    fun claims(touch: PageTouch): Boolean = false

    /**
     * True when [touch] is one this contribution would take in [touch] (the same answer, with no effect): a contribution that is asked before another and would take the touch must not be passed by
     * that one's [claims] (ink with a drawing tool chosen is asked first: a touch on a handle is then ink's, not the selection's).
     */
    fun wouldTake(touch: PageTouch): Boolean = false

    /**
     * True while this contribution wants the router to write its `FOLDMARK-HANDLE` line for every new touch (the selection, while one is shown: the operator's handle report). The router writes
     * nothing otherwise: a line for every stroke and every scroll was 290 lines in one run (the reviewer's NIT-1).
     */
    val logsTouches: Boolean get() = false

    /**
     * A long press that no contribution took as a gesture and that the viewer would take for itself: return true to take it (the selection starts here, WO-16). While no contribution
     * takes it, the viewer's own long press (the word selection for Highlight) stays, so nothing the reader has is lost.
     */
    fun longPress(touch: PageTouch): Boolean = false
}

/**
 * How one page is laid out on the screen, so a contribution can draw in PDF points: a point (x, y) is at pixel ([originX] + x * [scaleX], [originY] + y * [scaleY]) of the page's own
 * box, whose top-left corner is where the page starts.
 */
class PageSpace(
    val scaleX: Float,
    val scaleY: Float,
    val originX: Float,
    val originY: Float,
    /**
     * F-20: the page colours' filter (null in Normal), for a contribution that draws **what is about to become page content** (the ink stroke being drawn): it draws with it, so its colour does not change when it is
     * committed. Foldmark's own marks (the selection, search marks, frames and handles) do **not** use it: they keep their colours on any page.
     */
    val pageFilter: androidx.compose.ui.graphics.ColorFilter? = null,
    /** F-20: the page colours the page is shown in, for a mark that must be drawn differently on a dark page ([drawMark]). */
    val pageColors: com.tworabbitssoftware.foldmark.core.model.PageColors = com.tworabbitssoftware.foldmark.core.model.PageColors.Normal,
) {
    fun toPixels(x: Float, y: Float): Offset = Offset(originX + x * scaleX, originY + y * scaleY)

    /** The point of the page, in PDF points, that is at pixel ([px], [py]) of the page's box. */
    fun toPoints(px: Float, py: Float): Offset = Offset((px - originX) / scaleX, (py - originY) / scaleY)
}

/** What a touch owner has been given: the contribution and the gesture it took. */
internal class OwnedGesture(val overlay: PageOverlay, val gesture: PageGesture)

/**
 * Draws one of Foldmark's own marks over the page (a search match, the selection's shade) in its own [color]: **multiplied into a light page**, as a highlighter pen does, so the text under it stays as dark as it was;
 * **laid over a Night page at [nightAlpha]** (F-20), since multiplying into a page that is nearly black would hide the mark (found by the F-20 build: the selection was 2 levels from the Night paper).
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMark(path: androidx.compose.ui.graphics.Path, color: androidx.compose.ui.graphics.Color, space: PageSpace, nightAlpha: Float = 0.5f) {
    if (space.pageColors == com.tworabbitssoftware.foldmark.core.model.PageColors.Night) drawPath(path, color.copy(alpha = nightAlpha))
    else drawPath(path, color, blendMode = androidx.compose.ui.graphics.BlendMode.Multiply)
}

/**
 * The input order of the page overlay (see [OverlayLayer]): **ink, then the selection, then the search marks, then the viewer.** Pure logic, tested without the screen. Within one layer
 * the contribution that is drawn last (it lies on top) is asked first.
 */
internal object TouchRouter {
    /** [overlays] in the order a touch is offered to them. */
    fun inputOrder(overlays: List<PageOverlay>): List<PageOverlay> =
        overlays.withIndex().sortedWith(compareByDescending<IndexedValue<PageOverlay>> { it.value.layer.ordinal }.thenByDescending { it.index }).map { it.value }

    /** Offers a new touch to the contributions in the input order; the first that takes it owns the gesture. Null when none does: the viewer has it. */
    fun begin(overlays: List<PageOverlay>, touch: PageTouch): OwnedGesture? {
        for (overlay in inputOrder(overlays)) {
            val gesture = overlay.touch(touch) ?: continue
            logOwner(overlays, touch, overlay.layer.name)
            return OwnedGesture(overlay, gesture)
        }
        logOwner(overlays, touch, "none (the viewer has it)")
        return null
    }

    /** Like [begin], but only the contributions that [PageOverlay.claims] the touch are asked: what the viewer's root takes before a control that floats over the pages. */
    fun claim(overlays: List<PageOverlay>, touch: PageTouch): OwnedGesture? {
        for (overlay in inputOrder(overlays)) {
            // a contribution that claims the touch has it, also when it is one that would take it anyway (annotate mode's corner knobs); one that only would take it keeps it from those below
            if (overlay.claims(touch)) {
                val gesture = overlay.touch(touch)
                if (gesture != null) {
                    logOwner(overlays, touch, overlay.layer.name + " (claimed before the controls over the pages)")
                    return OwnedGesture(overlay, gesture)
                }
            }
            if (overlay.wouldTake(touch)) return null
        }
        return null
    }

    /**
     * Offers a touch to the contributions that come **after** [after] in the input order (a tap-only gesture that [PageGesture.decidesAtLift] handed its tap on): the first that takes it owns it.
     * Null when none does: the viewer's own tap follows.
     */
    fun beginAfter(overlays: List<PageOverlay>, after: PageOverlay, touch: PageTouch): OwnedGesture? {
        val order = inputOrder(overlays)
        val from = order.indexOf(after)
        for (overlay in order.drop(from + 1)) {
            val gesture = overlay.touch(touch) ?: continue
            logOwner(overlays, touch, overlay.layer.name + " (a tap its owner passed on)")
            return OwnedGesture(overlay, gesture)
        }
        return null
    }

    /** The diagnostic line of which layer took a new touch (tag `FOLDMARK-HANDLE`, with the selection's own line, which says why); see the operator's intermittent handle report, 2026-11-22. */
    private fun logOwner(overlays: List<PageOverlay>, touch: PageTouch, owner: String) {
        if (overlays.none { it.logsTouches }) return // only while a selection is shown, as the selection's own line
        try {
            android.util.Log.i("FOLDMARK-HANDLE", "router: touch page=${touch.page + 1} at=(${touch.x.toInt()},${touch.y.toInt()})pt -> taken by: $owner")
        } catch (_: RuntimeException) {
            // the plain unit tests have no Android log
        }
    }

    /** Offers a long press the viewer would take for itself to the contributions in the input order; true when one took it. */
    fun longPress(overlays: List<PageOverlay>, touch: PageTouch): Boolean = inputOrder(overlays).any { it.longPress(touch) }
}
