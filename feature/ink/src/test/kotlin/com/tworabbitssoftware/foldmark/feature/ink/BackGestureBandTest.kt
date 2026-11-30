// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 07's Back-gesture band: 200 dp at the start edge, 136 dp at the end edge (the scrubber's), centred on the last touch, clamped to the window, never more than 200 dp per edge. */
class BackGestureBandTest {
    private val density = 2.5f

    @Test fun theBandsAreCentredOnTheLastTouch() {
        val (start, end) = BackGestureBand.rects(1000f, 2000f, density, lastTouchY = 900f)
        assertEquals(200f * density, start.height, 0.01f)
        assertEquals(136f * density, end.height, 0.01f)
        assertEquals(900f, (start.top + start.bottom) / 2f, 0.01f)
        assertEquals(900f, (end.top + end.bottom) / 2f, 0.01f)
        assertEquals("the start band is at the left edge, the end band (the scrubber's) at the right", 0f, start.left, 0.01f)
        assertEquals(1000f, end.right, 0.01f)
    }

    @Test fun aTouchNearTheTopOrTheBottomKeepsTheWholeBandInsideTheWindow() {
        val top = BackGestureBand.rects(1000f, 2000f, density, lastTouchY = 10f).first()
        assertEquals(0f, top.top, 0.01f)
        assertEquals(200f * density, top.bottom, 0.01f)
        val bottom = BackGestureBand.rects(1000f, 2000f, density, lastTouchY = 1995f).first()
        assertEquals(2000f, bottom.bottom, 0.01f)
        assertEquals(2000f - 200f * density, bottom.top, 0.01f)
    }

    @Test fun beforeTheFirstTouchTheBandIsInTheMiddle() {
        val start = BackGestureBand.rects(1000f, 2000f, density, lastTouchY = null).first()
        assertEquals(1000f, (start.top + start.bottom) / 2f, 0.01f)
    }

    @Test fun inARightToLeftLanguageTheScrubbersBandIsAtTheLeft() {
        val (start, end) = BackGestureBand.rects(1000f, 2000f, density, lastTouchY = 900f, endIsRight = false)
        assertEquals(1000f, start.right, 0.01f)
        assertEquals(0f, end.left, 0.01f)
    }

    @Test fun theScrubbersEdgeNeverAsksForMoreThan200dpWithTheScrubbersOwn64() {
        assertEquals(200f, BackGestureBand.BAND_WITH_SCRUBBER_DP + 64f, 0.001f)
        assertEquals(200f, BackGestureBand.BAND_DP, 0.001f)
    }

    @Test fun aWindowShorterThanABandGetsABandAsTallAsTheWindow() {
        val (start, end) = BackGestureBand.rects(1000f, 300f, density, lastTouchY = 150f)
        assertEquals(300f, start.height, 0.01f)
        assertEquals(300f, end.height, 0.01f)
        assertTrue(start.top >= 0f && start.bottom <= 300f)
    }

    @Test fun anEmptyWindowAsksForNothing() {
        assertTrue(BackGestureBand.rects(0f, 0f, density, lastTouchY = null).isEmpty())
    }
}
