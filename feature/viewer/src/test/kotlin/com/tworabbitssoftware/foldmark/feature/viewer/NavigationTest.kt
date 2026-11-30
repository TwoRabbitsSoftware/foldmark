// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-5 M2b: the jump-back memory, the Go to page number, and the scrubber's maths. */
class NavigationTest {
    private fun at(page: Int, y: Float = 0.3f) = Place(page, 0.5f, y, 1f)

    // ---- JumpHistory

    @Test fun `a jump keeps the place the reader left and shows the control`() {
        val jumps = JumpHistory()
        assertFalse(jumps.visible)
        jumps.recordJump(at(2, 0.4f), 49)
        assertTrue(jumps.visible)
        assertEquals(at(2, 0.4f), jumps.top)
    }

    @Test fun `a jump to the page the reader is on is no jump`() {
        val jumps = JumpHistory()
        jumps.recordJump(at(5), 5)
        assertFalse(jumps.visible)
        assertEquals(0, jumps.size)
    }

    @Test fun `back returns the last step and takes it away`() {
        val jumps = JumpHistory()
        jumps.recordJump(at(2), 49)
        jumps.landed()
        assertEquals(at(2), jumps.back())
        assertFalse("with no step left the control goes", jumps.visible)
        assertNull(jumps.back())
    }

    @Test fun `several jumps are walked back one by one, the latest first`() {
        val jumps = JumpHistory()
        jumps.recordJump(at(0), 10)
        jumps.recordJump(at(10), 30)
        jumps.recordJump(at(30), 50)
        assertEquals(30, jumps.back()!!.page)
        assertEquals(10, jumps.back()!!.page)
        assertEquals(0, jumps.back()!!.page)
        assertNull(jumps.back())
    }

    @Test fun `it keeps 20 steps and the oldest goes first`() {
        val jumps = JumpHistory()
        for (i in 0 until 25) jumps.recordJump(at(i), i + 100)
        assertEquals(JumpHistory.CAPACITY, jumps.size)
        var last = -1
        var count = 0
        while (true) {
            last = (jumps.back() ?: break).page
            count++
        }
        assertEquals(20, count)
        assertEquals("the oldest five were dropped", 5, last)
    }

    @Test fun `scrolling far from the target takes the control away, but only once the jump has landed`() {
        val jumps = JumpHistory()
        jumps.recordJump(at(2), 49)
        jumps.scrolledTo(2) // the list still shows the old place while it moves
        assertTrue("not armed yet: the old place is not far scrolling", jumps.visible)
        jumps.landed()
        jumps.scrolledTo(48)
        assertTrue("a page near the target keeps it", jumps.visible)
        jumps.scrolledTo(49 + JumpHistory.FAR_PAGES)
        assertFalse(jumps.visible)
        assertEquals("the steps go with it", 0, jumps.size)
    }

    @Test fun `the cross forgets every step`() {
        val jumps = JumpHistory()
        jumps.recordJump(at(1), 20)
        jumps.recordJump(at(20), 40)
        jumps.clear()
        assertFalse(jumps.visible)
        assertEquals(0, jumps.size)
    }

    // ---- Go to page

    @Test fun `a number inside the document is a page, counted from 1 for the person and from 0 inside`() {
        assertEquals(GoToPageInput.Valid(0), GoToPage.parse("1", 12))
        assertEquals(GoToPageInput.Valid(11), GoToPage.parse(" 12 ", 12))
    }

    @Test fun `a number outside the document names itself and the range`() {
        assertEquals(GoToPageInput.OutOfRange(15, 12), GoToPage.parse("15", 12))
        assertEquals(GoToPageInput.OutOfRange(0, 12), GoToPage.parse("0", 12))
    }

    @Test fun `a number too long for any document is out of range and does not overflow`() {
        assertTrue(GoToPage.parse("99999999999999999999999", 12) is GoToPageInput.OutOfRange)
    }

    @Test fun `nothing, or something that is not a number, is empty`() {
        assertEquals(GoToPageInput.Empty, GoToPage.parse("", 12))
        assertEquals(GoToPageInput.Empty, GoToPage.parse("   ", 12))
        assertEquals(GoToPageInput.Empty, GoToPage.parse("3a", 12))
        assertEquals(GoToPageInput.Empty, GoToPage.parse("-3", 12))
    }

    // ---- the scrubber

    @Test fun `the ends of the track are the first and the last page`() {
        assertEquals(0, ScrubberMath.pageAt(0f, 60))
        assertEquals(59, ScrubberMath.pageAt(1f, 60))
        assertEquals(0f, ScrubberMath.progress(0, 0f, 60), 0.0001f)
        assertEquals(1f, ScrubberMath.progress(59, 0f, 60), 0.0001f)
    }

    @Test fun `a handle's page and a page's handle agree`() {
        for (page in 0 until 60) {
            assertEquals(page, ScrubberMath.pageAt(ScrubberMath.progress(page, 0f, 60), 60))
        }
    }

    @Test fun `a one-page document has nowhere to scrub`() {
        assertEquals(0, ScrubberMath.pageAt(0.7f, 1))
        assertEquals(0f, ScrubberMath.progress(0, 0.5f, 1), 0.0001f)
    }
}
