// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import android.view.MotionEvent
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * **"A stroke is in progress"** (spec 04 "Reading place", 07 "The page stays still under a stroke"): true from the moment a gesture that takes drags (a pen, highlighter pen or eraser stroke, a markup or handle drag) is owned by an overlay
 * until it ends in any way (the lift, the system's cancel, the coroutine's cancel). One state, set by the one driver ([followOverlayGesture]) and read by whatever stands above the pages (the save status line, the notices):
 * while it is on, nothing above the pages changes the page area's layout. A count, so the root's claim and the list's own follow can never leave it on or switch it off under each other.
 */
class StrokeInProgress {
    private var count by mutableIntStateOf(0)

    /** True while a gesture that takes drags is going. Read in composition, so what reads it follows it. */
    val on: Boolean get() = count > 0

    internal fun begin() { count++ }

    internal fun end() { if (count > 0) count-- }
}

/** What the viewer's root needs of the page list to take a touch for an overlay before a control that floats over the pages can have it (see [claimOverlayTouches]). */
internal class OverlayTouchHost {
    /** Turns a point of the page list's own box into a page and PDF points; null off every page. */
    var pageUnder: (Offset) -> OverlayPoint? = { null }

    /** The overlays of the moment. */
    var overlays: List<PageOverlay> = emptyList()

    /** Where the page list's box and the viewer's root start on the screen, so a point of the root is a point of the list minus the difference. */
    var listOrigin: Offset = Offset.Zero
    var rootOrigin: Offset = Offset.Zero

    /** Whether a stroke is in progress (set by [followOverlayGesture], for the root and the list alike). */
    val stroke = StrokeInProgress()

    /**
     * Whether the window that holds the touch is going away (the Activity is being rebuilt for a turn or a fold, or is finishing). A finger's `ACTION_CANCEL` that arrives then is the screen leaving under the finger, the
     * system's cancel that completes the stroke (F-84, F-40), not palm rejection (which stays dropped). Set by the viewer, which knows its Activity.
     */
    var windowLeaving: () -> Boolean = { false }
}

/**
 * **A touch an overlay claims is the overlay's before any control that floats over the pages** (the scrubber at the end edge, the Document menu button, the page pill, the jump-back chip). The
 * operator's intermittent "the handles cannot be dragged" (APK 30, 2026-11-22): a handle's knob that lay under the scrubber's handle (a line that runs to the right margin, with the reader at
 * the right place in the file) was the scrubber's touch, and the page jumped. This is on the root of the viewer, so it sees the touch in the Initial pass, before any of its children; a touch it
 * takes is consumed, and a control's own gesture ignores a consumed touch. Only a touch that an overlay says it [PageOverlay.claims] is taken here; every other touch goes on as before.
 */
internal fun Modifier.claimOverlayTouches(host: OverlayTouchHost): Modifier = pointerInput(host) {
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val overlays = host.overlays
        if (overlays.isEmpty()) return@awaitEachGesture
        val shift = host.listOrigin - host.rootOrigin
        if (!shift.isSpecified) return@awaitEachGesture
        val inList: (Offset) -> OverlayPoint? = { host.pageUnder(it - shift) }
        followOverlayTouches(
            first, inList,
            own = { down, start -> TouchRouter.claim(overlays, pageTouchOf(down, start))?.also { down.consume() } },
            touchSlop = viewConfiguration.touchSlop, longPressTimeoutMillis = viewConfiguration.longPressTimeoutMillis,
            stroke = host.stroke, windowLeaving = host.windowLeaving,
        )
    }
}

private val PointerInputChange.isPen: Boolean get() = type == PointerType.Stylus || type == PointerType.Eraser

/**
 * Watches the pointers until every one is up and returns the first **stylus** (or eraser end) that goes down meanwhile, or null. A stylus that goes down while a gesture of something else is going (a palm that lands first
 * and rests: on Android 10 the system does not drop it) is the pen's: the pen wins over a resting hand (WO-20 round 3, MIN-1).
 */
private suspend fun AwaitPointerEventScope.nextStylusDown(): PointerInputChange? {
    while (currentEvent.changes.any { it.pressed }) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        event.changes.firstOrNull { it.changedToDownIgnoreConsumed() && it.isPen }?.let { return it }
    }
    return null
}

/**
 * **The touches of one gesture of the screen, for the root and for the page list alike** (one driver, so a change happens in one place): the touch that starts it is offered to [own], which asks the contributions (the root asks
 * the ones that claim it, the list the ones that take it) and returns the gesture a contribution owns, or null (then it is the viewer's: a finger or a palm goes on scrolling, but a stylus that goes down meanwhile is still asked about).
 * [followOverlayGesture] follows an owned one; when a stylus goes down in a gesture a finger started, the finger's is cancelled (its stroke is dropped, as for a system cancel) and the stylus's is offered, and after a stylus's own
 * stroke the next stylus touch is offered too while a palm still rests. [onNoPage] is told of a touch that is on no page (it is the viewer's). [atLift] is what a tap-only gesture that decides at the lift does with it (WO-18; see [followOverlayGesture]).
 */
internal suspend fun AwaitPointerEventScope.followOverlayTouches(
    first: PointerInputChange,
    pageUnder: (Offset) -> OverlayPoint?,
    own: (PointerInputChange, OverlayPoint) -> OwnedGesture?,
    touchSlop: Float,
    longPressTimeoutMillis: Long,
    onNoPage: (PointerInputChange) -> Unit = {},
    atLift: (OwnedGesture, OverlayPoint, TouchKind) -> Unit = { o, at, _ -> o.gesture.ended(at.page, at.x, at.y) },
    stroke: StrokeInProgress? = null,
    windowLeaving: () -> Boolean = { false },
) {
    var down: PointerInputChange? = first
    while (down != null) {
        val start = pageUnder(down.position)
        if (start == null) onNoPage(down)
        val owned = if (start == null) null else own(down, start)
        down = if (owned == null) {
            if (down.isPen) null else nextStylusDown()
        } else {
            followOverlayGesture(down, owned, pageTouchOf(down, start!!).kind, pageUnder, touchSlop, longPressTimeoutMillis, atLift, stroke, windowLeaving)
        }
    }
}

/**
 * What an overlay is told of a new touch at [start] (the page and the point on it): the kind (a finger, a stylus, a mouse), and for a stylus the pressure and whether it erases (WO-20, F-84: the pen's
 * eraser end, or its tip with the barrel button held). **The one place that builds it**, for the viewer's root (the claim of a handle) and for the page list, so the two never tell an overlay different
 * facts about the same touch (the architect's NIT-1: the root left out the barrel button).
 */
internal fun AwaitPointerEventScope.pageTouchOf(down: PointerInputChange, start: OverlayPoint): PageTouch {
    val kind = when (down.type) {
        PointerType.Stylus, PointerType.Eraser -> TouchKind.Stylus
        PointerType.Mouse -> TouchKind.Mouse
        else -> TouchKind.Finger
    }
    val barrel = down.type == PointerType.Stylus && ((currentEvent.motionEvent?.buttonState ?: 0) and (MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0
    val pressure = if (kind == TouchKind.Stylus) down.pressure.coerceIn(0f, 1f) else null
    return PageTouch(start.page, start.x, start.y, kind, pressure, eraser = down.type == PointerType.Eraser || barrel)
}

/**
 * Runs [wait] (a wait for the next event of the touch) and, when the coroutine is cancelled meanwhile, cancels the gesture too and lets the cancellation go on. Compose itself sends a cancelled event
 * with no pointer in it when the node that follows a touch leaves the screen (that is the "no change for this pointer" branch of [followOverlayGesture]); this is for the one way that does not: the coroutine
 * is cancelled itself (its modifier restarts, or its scope ends) with the finger still down, and what the gesture holds (a handle drag, ink's stroke) would be held for good.
 */
internal inline fun <T> PageGesture.cancelledWith(wait: () -> T): T = try {
    wait()
} catch (e: CancellationException) {
    cancelledBySystem() // the screen under the finger left (a fold, an unfold, a recreation): a stroke is completed, a handle's drag is let go
    throw e
}

/**
 * One touch's gesture of a page overlay, from [down] to the lift: the moves go to the gesture while it takes drags, a second pointer of the same kind ends it (two fingers are the viewer's; a finger
 * or a palm that lands while a stylus draws does not, F-84), the system's cancel ends it, a lift ends it, a tap-only gesture is cancelled when the finger moves further than [touchSlop] or is held
 * longer than [longPressTimeoutMillis]. [pageUnder] turns a point of this scope's box into a page and PDF points; [kind] is what touched.
 *
 * **While a pen owns a gesture that takes drags, the other pointers' changes are consumed** (WO-20 round 4, MIN-1 of the round 3 review): a resting palm that slides must not scroll the page under the pen (on Android 10 the
 * system does not drop it). **Returns** the stylus that goes down in a gesture a finger started (the finger's gesture is cancelled first: the pen wins over a resting hand), or the next stylus touch while a palm still rests
 * after a stylus's own stroke, or null when every pointer is up.
 *
 * **When the coroutine itself is cancelled** (the viewer leaves the composition under a finger: a fold, an unfold, a recreation, a document that closes) the gesture is cancelled too, so what it holds is
 * let go: a handle's drag ends (the selection outlives the screen, and a drag left "on" swallowed every long press for good), and ink completes the stroke in progress (the architect's MIN-4, 06 S-03).
 */
internal suspend fun AwaitPointerEventScope.followOverlayGesture(
    down: PointerInputChange,
    owned: OwnedGesture,
    kind: TouchKind,
    pageUnder: (Offset) -> OverlayPoint?,
    touchSlop: Float,
    longPressTimeoutMillis: Long,
    // what to do with the lift of a tap-only gesture that DECIDES AT THE LIFT (annotate mode, WO-18: it must ask the engine, which suspends, and a pointer scope may not suspend): the caller launches it. The default is the plain end.
    atLift: (OwnedGesture, OverlayPoint, TouchKind) -> Unit = { o, at, _ -> o.gesture.ended(at.page, at.x, at.y) },
    stroke: StrokeInProgress? = null,
    // true while the window is going away (see [OverlayTouchHost.windowLeaving]): a finger's ACTION_CANCEL then is the screen leaving, the system's
    windowLeaving: () -> Boolean = { false },
): PointerInputChange? {
    val gesture = owned.gesture
    val isPen = down.isPen
    if (gesture.takesDrags) down.consume()
    // a gesture that takes drags is a stroke for as long as it goes, however it ends (finally: the coroutine's cancel too)
    val counted = gesture.takesDrags && stroke != null
    if (counted) stroke!!.begin()
    try {
        while (true) {
            val event = gesture.cancelledWith { awaitPointerEvent(PointerEventPass.Initial) }
            // a stylus goes down in a gesture a finger started: the finger's is cancelled (its stroke is dropped) and the stylus's starts (round 3, MIN-1)
            if (!isPen) {
                val pen = event.changes.firstOrNull { it.changedToDownIgnoreConsumed() && it.isPen }
                if (pen != null) {
                    gesture.cancelled()
                    return pen
                }
            }
            // a second pointer of the same kind ends it (two fingers are the viewer's); a finger or a palm that lands while a stylus draws does not (F-84, WO-20)
            if (event.changes.count { it.pressed && it.type == down.type } >= 2) {
                gesture.cancelled()
                break
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
                // Compose cancels the touch with no pointer in the event when the node that follows it leaves the screen (a fold, an unfold, a recreation): the system's, never a palm's
                gesture.cancelledBySystem()
                break
            }
            // the system cancelled the touch (ACTION_CANCEL, or a lift flagged as cancelled: a palm, API 33+): Compose reports ACTION_CANCEL as a lift whose MotionEvent is null, and the flagged lift as a lift with a flag
            // 0 when the lift is not a cancel, 1 for the system's cancel (ACTION_CANCEL, or no MotionEvent: how Compose reports it), 2 for a lift flagged as cancelled (the touch controller's palm rejection)
            val cancel = if (change.pressed) 0 else event.motionEvent.let { when { it == null || it.actionMasked == MotionEvent.ACTION_CANCEL -> 1; (it.flags and MotionEvent.FLAG_CANCELED) != 0 -> 2; else -> 0 } }
            if (cancel != 0) {
                // a lift flagged as cancelled is palm rejection: dropped. An ACTION_CANCEL of a STYLUS is the system's (a gesture, a lost focus, a fold) and the stroke is completed; a finger's ACTION_CANCEL may be palm rejection too
                // (the whole gesture is cancelled when the palm is the first pointer), so it is dropped, never guessed: **unless the window is going away** (the Activity is being rebuilt: a turn, a fold, F-84 and F-40's
                // "the screen under the pen or finger leaving"), which no palm does
                if ((isPen || windowLeaving()) && cancel == 1) gesture.cancelledBySystem() else gesture.cancelled()
                break
            }
            if (change.changedToUpIgnoreConsumed()) {
                val end = pageUnder(change.position)
                // a press that was held is a long press, not the tap of a tap-only gesture
                val held = change.uptimeMillis - down.uptimeMillis > longPressTimeoutMillis
                if (end == null || (!gesture.takesDrags && held)) gesture.cancelled() else if (gesture.decidesAtLift) atLift(owned, end, kind) else gesture.ended(end.page, end.x, end.y)
                change.consume()
                break
            }
            if (!change.pressed) {
                gesture.cancelled()
                break
            }
            if (gesture.takesDrags) {
                // the stylus's samples between two frames first (oldest first), then the one now: a fast line stays smooth (WO-20)
                val sample = if (kind == TouchKind.Stylus) change.pressure.coerceIn(0f, 1f) else null
                for (h in change.historical) pageUnder(h.position)?.let { gesture.moved(it.page, it.x, it.y, sample) }
                pageUnder(change.position)?.let { gesture.moved(it.page, it.x, it.y, sample) }
                change.consume()
                // a palm or a finger that rests (or slides) while the pen draws is not the viewer's to scroll with
                if (isPen) for (other in event.changes) if (other.id != down.id) other.consume()
            } else if ((change.position - down.position).getDistance() > touchSlop) {
                // a drag that happens to start on a mark scrolls: the touch was never taken
                gesture.cancelled()
                break
            }
        }
    } finally {
        if (counted) stroke!!.end()
    }
    // a stylus's own stroke is over: a palm that still rests must not hide the stylus's next one
    return if (isPen) nextStylusDown() else null
}
