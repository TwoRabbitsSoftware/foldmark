// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * **Free panning (F-11): a page wider than the window follows one finger in both directions at once.** The page list scrolls up and down and the sideways scroller moves the page, each on its own axis, and a drag
 * went to the one that saw the movement first: a diagonal drag moved along one axis only. While [zoomed] says the page is wider than the window, this handler takes a one-finger drag of the touch kind in the Initial
 * pass, before either of them: every move goes to both ([sideways] with the finger's own dx, [list] with the finger's dy), and a lift with speed starts both flings together, each with the platform's [fling] (so each
 * stops at its own end: at a page's side the sideways part stops while the up and down part goes on through the pages).
 *
 * It takes nothing else, so every other path is as it was: a touch that something took before it (an overlay's stroke or handle: the change is consumed), a stylus, two fingers (the pinch, which takes them), a tap or a
 * long press (no move past the touch slop, and a finger that moves only after the long-press timeout is a long press that went on, not a pan), and a page that fits the window (then [zoomed] is false and the list alone scrolls).
 */
internal fun Modifier.freePan(list: LazyListState, sideways: ScrollableState, fling: FlingBehavior, zoomed: () -> Boolean): Modifier = pointerInput(list, sideways, fling) {
    coroutineScope {
        var flinging: Job? = null
        val minimumFling = 50f * density // dp per second, as the platform's own minimum
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            flinging?.cancel() // a touch stops a fling, whether or not it pans
            if (!zoomed() || down.type != PointerType.Touch || down.isConsumed) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPointerInputChange(down)
            var panning = false
            var lastX = down.position.x
            var lastY = down.position.y
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (event.changes.count { it.pressed } > 1 || change.isConsumed) return@awaitEachGesture // a second finger is the pinch's; a consumed change is somebody else's
                tracker.addPointerInputChange(change)
                if (!change.pressed) {
                    if (panning) {
                        val v = tracker.calculateVelocity()
                        if (kotlin.math.abs(v.x) > minimumFling || kotlin.math.abs(v.y) > minimumFling) {
                            flinging = launch {
                                coroutineScope {
                                    // the sideways state takes the finger's own direction; the list's delta is the other way round
                                    launch { sideways.scroll { with(fling) { performFling(v.x) } } }
                                    launch { list.scroll { with(fling) { performFling(-v.y) } } }
                                }
                            }
                        }
                    }
                    return@awaitEachGesture
                }
                // a finger that stayed past the long-press timeout before it moved made a long press (the selection, its menu): moving it afterwards is not a pan, the page's own gesture has the rest of the touch
                if (!panning && change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) return@awaitEachGesture
                if (!panning && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) panning = true
                if (panning) {
                    // the whole way from where the finger went down (the part before the slop is not lost): the page is under the finger
                    sideways.dispatchRawDelta(change.position.x - lastX)
                    list.dispatchRawDelta(-(change.position.y - lastY))
                    lastX = change.position.x
                    lastY = change.position.y
                    change.consume()
                }
            }
        }
    }
}
