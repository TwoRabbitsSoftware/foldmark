// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import com.tworabbitssoftware.foldmark.core.model.InMemoryStylusPrefs
import com.tworabbitssoftware.foldmark.core.model.InMemoryToolStyles
import com.tworabbitssoftware.foldmark.core.model.SimpleActiveTool
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import com.tworabbitssoftware.foldmark.feature.viewer.TouchKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **What ink would take is what ink takes** (the architect's NIT-3, and WO-20 round 4's rule): the selection asks [InkOverlay.wouldTake] to know that a drawing tool has the touch (a stroke that starts
 * on a handle draws, it does not drag the handle), so it must agree with [InkOverlay.touch] for every tool, every kind of touch and both stylus settings. A table, not a sample.
 */
class InkOverlayTakesTest {
    // To add a row: add the new dimension to the loops below (a read-only document, a palm, ...) and to PageTouch or the overlay's setup; the assertion stays the same, `wouldTake` must equal whether `touch` returns a gesture.
    @Test fun wouldTakeIsExactlyWhetherTouchReturnsAGesture() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var rows = 0
        try {
            for (tool in ToolKind.entries) {
                for (stylusOnly in listOf(false, true)) {
                    for (kind in TouchKind.entries) {
                        for (eraser in listOf(false, true)) {
                            val active = SimpleActiveTool(tool)
                            val ink = InkOverlay(
                                active, InMemoryToolStyles(), InMemoryStylusPrefs(stylusOnly), sessionOf = { null }, scope = scope,
                                offer = StylusOffer(InMemoryStylusOfferMemory(shown = true), InMemoryStylusPrefs(stylusOnly)),
                            )
                            val touch = PageTouch(page = 0, x = 10f, y = 10f, kind = kind, pressure = if (kind == TouchKind.Stylus) 0.5f else null, eraser = eraser)
                            val would = ink.wouldTake(touch)
                            val taken = ink.touch(touch) != null
                            assertEquals("tool $tool, stylus only $stylusOnly, $kind, eraser $eraser: wouldTake says $would, touch ${if (taken) "returned a gesture" else "returned none"}", would, taken)
                            // and wouldTake has no effect: it counted nothing
                            rows++
                        }
                    }
                }
            }
        } finally {
            scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
        assertTrue("the table has rows ($rows)", rows > 20)
    }

    @Test fun wouldTakeCountsNoTouch() {
        val ink = InkOverlay(
            SimpleActiveTool(ToolKind.Pen), InMemoryToolStyles(), InMemoryStylusPrefs(false), sessionOf = { null }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            offer = StylusOffer(InMemoryStylusOfferMemory(shown = true), InMemoryStylusPrefs(false)),
        )
        ink.wouldTake(PageTouch(0, 1f, 1f, TouchKind.Stylus, 0.5f, false))
        assertEquals(0, ink.touchesTaken)
    }
}
