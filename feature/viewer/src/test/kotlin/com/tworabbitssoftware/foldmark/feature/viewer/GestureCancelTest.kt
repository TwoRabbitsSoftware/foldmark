// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The architect's MIN-4: a gesture that is being followed when its coroutine is cancelled (the finger still down, no cancel from the system) is cancelled too, so a handle's drag is not left "on" for good
 * (every long press was swallowed) and ink completes the stroke in progress (06 S-03).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GestureCancelTest {
    private class Counting : PageGesture {
        override val takesDrags: Boolean = true
        var cancelledCount = 0

        override fun ended(page: Int, x: Float, y: Float) {}

        override fun cancelled() {
            cancelledCount++
        }
    }

    @Test fun aCancelledCoroutineCancelsTheGestureOnce() = runTest {
        val gesture = Counting()
        val job = launch { gesture.cancelledWith { awaitCancellation() } }
        runCurrent()
        assertEquals("nothing is cancelled while the touch goes on", 0, gesture.cancelledCount)
        job.cancel()
        runCurrent()
        assertEquals("the gesture was cancelled when its coroutine was", 1, gesture.cancelledCount)
    }

    @Test fun anEventThatComesLeavesTheGestureAlone() = runTest {
        val gesture = Counting()
        var seen = 0
        launch { seen = gesture.cancelledWith { 7 } }
        runCurrent()
        assertEquals(7, seen)
        assertEquals(0, gesture.cancelledCount)
    }
}
