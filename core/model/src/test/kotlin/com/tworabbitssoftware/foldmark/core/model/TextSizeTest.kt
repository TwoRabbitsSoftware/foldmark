// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** F-98's text size: the steps, the default, A- and A+, and the `em` it makes. */
class TextSizeTest {
    @Test fun `the steps are F-98's and the default is 100`() {
        assertEquals(listOf(80, 90, 100, 115, 130, 150, 175, 200), TextSize.STEPS)
        assertEquals(100, TextSize.DEFAULT_PERCENT)
    }

    @Test fun `A plus and A minus move one step and stop at the ends`() {
        assertEquals(115, TextSize.larger(100))
        assertEquals(90, TextSize.smaller(100))
        assertEquals(200, TextSize.larger(200))
        assertEquals(80, TextSize.smaller(80))
        assertEquals("a value that is no step counts as 100", 115, TextSize.larger(101))
    }

    @Test fun `a value that is no step reads as 100`() {
        assertEquals(100, TextSize.valid(null))
        assertEquals(100, TextSize.valid(0))
        assertEquals(100, TextSize.valid(105))
        assertEquals(150, TextSize.valid(150))
    }

    @Test fun `100 percent follows the phone's font size and the other steps scale it`() {
        assertEquals(12f, TextSize.emPt(100, 1f), 0.001f)
        assertEquals(15f, TextSize.emPt(100, 1.25f), 0.001f)
        assertEquals(24f, TextSize.emPt(200, 1f), 0.001f)
        assertEquals(9.6f, TextSize.emPt(80, 1f), 0.001f)
        assertEquals("a scale that is no number counts as 1", 12f, TextSize.emPt(100, Float.NaN), 0.001f)
        assertEquals("always a layout the model accepts", LayoutSpec.MAX_EM, TextSize.emPt(200, 9f), 0.001f)
    }

    @Test fun `A minus is unavailable at the smallest step and A plus at the largest, and both between`() {
        assertEquals(false, TextSize.canSmaller(80))
        assertEquals(true, TextSize.canLarger(80))
        assertEquals(true, TextSize.canSmaller(200))
        assertEquals(false, TextSize.canLarger(200))
        for (step in TextSize.STEPS.drop(1).dropLast(1)) {
            assertEquals("A− at $step", true, TextSize.canSmaller(step))
            assertEquals("A+ at $step", true, TextSize.canLarger(step))
        }
        assertEquals("a size that is no step counts as the default", true, TextSize.canSmaller(77))
    }
}
