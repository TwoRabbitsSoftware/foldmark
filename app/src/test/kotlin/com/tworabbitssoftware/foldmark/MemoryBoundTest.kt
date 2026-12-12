// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The real-phone design bound of `MemoryBudgetInstrumentedTest` (tk-2add137dbcec): 550 MB + 120 bytes x the display's pixels. It must let every real phone measured so far pass on its own display, and still
 * catch a regression: the Lenovo's 765 MB on a small phone's display, and a doubling of any phone's measured peak.
 */
class MemoryBoundTest {
    private fun mb(widthPx: Int, heightPx: Int) = MemoryBound.totalPeakKb(widthPx, heightPx) / 1024

    /** The peaks Test Lab measured (days 3 and 4, debuggable builds), each with its own display: width, height, peak MB. */
    private val measured = listOf(
        Triple(720, 1612, 520), // OPPO OP5759L1
        Triple(720, 1612, 535), // lion
        Triple(720, 1600, 615), // realme C53
        Triple(1200, 1920, 765), // Lenovo Tab M11: over the old fixed 750 MB
        Triple(1080, 2400, 654), // OnePlus OP5958L1
        Triple(1080, 2520, 680), // Sony XQ-DC54
        Triple(1224, 2720, 725), // Nothing Phone (4a)
    )

    @Test fun theLenovosPeakPassesOnItsOwnDisplay() {
        assertEquals(813, mb(1200, 1920))
        assertTrue("765 MB is within the Lenovo's bound of ${mb(1200, 1920)} MB", 765 * 1024 <= MemoryBound.totalPeakKb(1200, 1920))
    }

    @Test fun theSamePeakOnASmallPhonesDisplayFails() {
        assertEquals(681, mb(720, 1600))
        assertTrue("765 MB is over a 720 x 1600 phone's bound of ${mb(720, 1600)} MB", 765 * 1024 > MemoryBound.totalPeakKb(720, 1600))
    }

    @Test fun theOldFixedBoundFailedTheLenovoAndTheNewOneDoesNot() {
        val old = 750 * 1024
        assertTrue("before: 765 MB was over the fixed 750 MB", 765 * 1024 > old)
        assertTrue("after: 765 MB is within ${MemoryBound.describe(1200, 1920)}", 765 * 1024 <= MemoryBound.totalPeakKb(1200, 1920))
    }

    @Test fun everyMeasuredPhonePassesOnItsOwnDisplayAndADoublingOfItsPeakFails() {
        for ((w, h, peak) in measured) {
            val bound = MemoryBound.totalPeakKb(w, h)
            assertTrue("$peak MB on $w x $h is within ${MemoryBound.describe(w, h)}", peak * 1024 <= bound)
            assertTrue("a doubling, ${2 * peak} MB on $w x $h, is over ${MemoryBound.describe(w, h)}", 2 * peak * 1024 > bound)
        }
    }

    @Test fun theBoundGrowsWithTheDisplayNotWithItsShape() {
        assertEquals("the same pixels turned", MemoryBound.totalPeakKb(1920, 1200), MemoryBound.totalPeakKb(1200, 1920))
        assertTrue("a bigger display has a higher bound", MemoryBound.totalPeakKb(2560, 1600) > MemoryBound.totalPeakKb(1200, 1920))
        assertEquals(1018, mb(2560, 1600))
        assertEquals(120, MemoryBound.BYTES_PER_PIXEL)
    }

    @Test fun theTextSaysHowTheBoundWasComputed() {
        assertEquals("550 MB + 120 B x 1200 x 1920 = 813 MB", MemoryBound.describe(1200, 1920))
        assertEquals("550 MB + 120 B x 720 x 1600 = 681 MB", MemoryBound.describe(720, 1600))
    }

    @Test(expected = IllegalArgumentException::class) fun aDisplayWithNoSizeIsRefused() {
        MemoryBound.totalPeakKb(0, 1600)
    }
}
