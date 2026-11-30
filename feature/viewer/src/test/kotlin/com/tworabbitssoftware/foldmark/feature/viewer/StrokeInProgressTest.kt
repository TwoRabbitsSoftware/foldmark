// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

/** The one "a stroke is in progress" state (spec 04 "Reading place"): a count of the gestures that take drags, so the root's claim and the page list's own follow can never switch each other off. */
class StrokeInProgressTest {
    @Test fun itIsOnFromTheStartOfAGestureToItsEndAndOffAfterwards() {
        val s = StrokeInProgress()
        assertEquals(false, s.on)
        s.begin()
        assertEquals(true, s.on)
        s.end()
        assertEquals(false, s.on)
    }

    @Test fun twoGesturesAtOnceKeepItOnUntilBothAreOver() {
        val s = StrokeInProgress()
        s.begin()
        s.begin()
        s.end()
        assertEquals("one of the two is still going", true, s.on)
        s.end()
        assertEquals(false, s.on)
    }

    @Test fun anEndWithNoStartDoesNotLeaveItOwingOne() {
        val s = StrokeInProgress()
        s.end()
        s.begin()
        assertEquals(true, s.on)
        s.end()
        assertEquals("the stray end did not make the next stroke start at minus one", false, s.on)
    }
}
