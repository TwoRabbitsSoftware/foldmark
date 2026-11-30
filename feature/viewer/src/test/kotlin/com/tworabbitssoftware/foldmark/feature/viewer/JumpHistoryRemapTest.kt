// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.Place
import org.junit.Assert.assertEquals
import org.junit.Test

/** WO-28 step 5 (F-98, cycle 59): a re-layout of a flowing document re-maps each jump-back step; the history gives the pages it stands on and takes the answers. */
class JumpHistoryRemapTest {
    private fun place(page: Int) = Place(page, 0.5f, 0.25f, 1.5f)

    @Test fun `the pages are the steps, oldest first, then the target of the last jump`() {
        val h = JumpHistory()
        h.recordJump(place(3), 10)
        h.recordJump(place(10), 20)
        assertEquals(listOf(3, 10, 20), h.pages())
    }

    @Test fun `the answers of a re-layout replace the pages, the place keeps its zoom and goes to the top of its page, and the back control follows`() {
        val h = JumpHistory()
        h.recordJump(place(3), 10)
        h.recordJump(place(10), 20)
        h.remap(listOf(4, 11, 23))
        assertEquals(listOf(4, 11, 23), h.pages())
        assertEquals("the last step is where Back goes", Place(11, 0.5f, 0f, 1.5f), h.top)
        assertEquals(Place(11, 0.5f, 0f, 1.5f), h.back())
        assertEquals(Place(4, 0.5f, 0f, 1.5f), h.top)
    }

    @Test fun `answers that do not match the steps (a jump was made meanwhile) change nothing`() {
        val h = JumpHistory()
        h.recordJump(place(3), 10)
        h.remap(listOf(4)) // two pages are kept (the step and the target): one answer is no answer
        assertEquals(listOf(3, 10), h.pages())
        h.remap(listOf(4, 11, 99))
        assertEquals(listOf(3, 10), h.pages())
    }

    @Test fun `with no steps there is nothing to ask and nothing to put in`() {
        val h = JumpHistory()
        assertEquals(emptyList<Int>(), h.pages())
        h.remap(emptyList())
        assertEquals(emptyList<Int>(), h.pages())
    }

    @Test fun `after a re-layout the control stays however many pages are now between the reader and the target, until the next jump`() {
        val h = JumpHistory()
        h.recordJump(place(3), 10)
        h.landed()
        h.remap(listOf(4, 20)) // the layout made the same text twice as many pages
        h.landed()
        h.scrolledTo(4) // far by the new count
        assertEquals("the control is still there", true, h.visible)
        h.recordJump(place(4), 30)
        h.landed()
        h.scrolledTo(40)
        assertEquals("a new jump is measured as before: far away takes it", false, h.visible)
    }

    @Test fun `a re-layout that has begun keeps the control even when the reader's place is published before the steps are re-mapped`() {
        val h = JumpHistory()
        h.recordJump(place(3), 10)
        h.landed()
        h.beginRelayout()
        h.scrolledTo(30) // the place of the new layout, far from the old numbering's target
        assertEquals(true, h.visible)
        h.remap(listOf(4, 30))
        h.landed()
        h.scrolledTo(30)
        assertEquals(true, h.visible)
        assertEquals(listOf(4, 30), h.pages())
    }
}
