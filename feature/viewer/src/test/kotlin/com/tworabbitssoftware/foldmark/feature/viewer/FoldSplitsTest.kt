// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-8 M2e, book posture (06 rule 1): nothing across a half-open fold. The page goes in the larger pane, Contents in the other, and the hinge between them stays empty. */
class FoldSplitsTest {
    private fun split(extent: Float, start: Float, end: Float, vertical: Boolean = true) = FoldSplits.of(vertical, extent, start, end)

    @Test fun `with a fold in the middle the page is on the start side and the other pane is the end side`() {
        val s = split(840f, 400f, 440f)!!
        assertTrue(s.pageIsStart)
        assertEquals(0f, s.pageStart, 0f)
        assertEquals(400f, s.pageEnd, 0f)
        assertEquals(440f, s.otherStart, 0f)
        assertEquals(840f, s.otherEnd, 0f)
    }

    @Test fun `with the fold nearer the start the page is on the larger end side`() {
        val s = split(840f, 300f, 340f)!!
        assertFalse(s.pageIsStart)
        assertEquals(340f, s.pageStart, 0f)
        assertEquals(840f, s.pageEnd, 0f)
        assertEquals(0f, s.otherStart, 0f)
        assertEquals(300f, s.otherEnd, 0f)
        assertEquals(500f, s.pageLength, 0f)
        assertEquals(300f, s.otherLength, 0f)
    }

    @Test fun `with the fold nearer the end the page is on the larger start side`() {
        val s = split(840f, 500f, 540f)!!
        assertTrue(s.pageIsStart)
        assertEquals(500f, s.pageLength, 0f)
        assertEquals(300f, s.otherLength, 0f)
    }

    @Test fun `neither pane touches the hinge, whatever its place`() {
        for (hinge in listOf(100f to 140f, 300f to 340f, 400f to 440f, 500f to 540f, 700f to 740f)) {
            val s = split(840f, hinge.first, hinge.second)!!
            assertTrue("page ends at or before the hinge, or starts at or after it: $s", s.pageEnd <= hinge.first || s.pageStart >= hinge.second)
            assertTrue("the other pane too: $s", s.otherEnd <= hinge.first || s.otherStart >= hinge.second)
            assertTrue("the panes are on opposite sides: $s", s.pageStart >= s.otherEnd || s.pageEnd <= s.otherStart)
        }
    }

    @Test fun `a fold along an edge, or none that lies inside the area, splits nothing`() {
        assertNull("at the start edge", split(840f, 0f, 30f))
        assertNull("at the end edge", split(840f, 810f, 840f))
        assertNull("over the whole area", split(840f, 0f, 840f))
        assertNull("no area", split(0f, 0f, 0f))
        assertNull("not a number", split(840f, Float.NaN, 440f))
    }

    @Test fun `a hinge given the wrong way round, or running past the area, is put right`() {
        val reversed = split(840f, 440f, 400f)!!
        assertEquals(400f, reversed.hingeStart, 0f)
        assertEquals(440f, reversed.hingeEnd, 0f)
        assertNotNull(split(840f, 800f, 900f).let { it ?: FoldSplits.of(true, 840f, 500f, 540f) })
        assertNull("past the end edge", split(840f, 800f, 900f))
    }

    @Test fun `a horizontal fold is split the same way along the other axis`() {
        val s = split(883f, 400f, 440f, vertical = false)!!
        assertFalse(s.vertical)
        assertFalse("the bottom half (443) is larger than the top one (400)", s.pageIsStart)
        assertEquals(443f, s.pageLength, 0f)
        assertEquals(400f, s.otherLength, 0f)
    }
}
