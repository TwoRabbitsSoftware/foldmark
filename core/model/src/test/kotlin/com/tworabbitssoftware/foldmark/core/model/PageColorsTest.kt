// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-20's colour maths: the numbers the reviewer computed for rq-a32a5c14b85f, and the picture rule. */
class PageColorsTest {
    private fun rgb(argb: Int) = Triple((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

    private fun near(expected: Triple<Int, Int, Int>, actual: Int, tolerance: Int = 2) {
        val a = rgb(actual)
        assertTrue("expected $expected, got $a", kotlin.math.abs(a.first - expected.first) <= tolerance && kotlin.math.abs(a.second - expected.second) <= tolerance && kotlin.math.abs(a.third - expected.third) <= tolerance)
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun `Normal changes nothing and has no matrix`() {
        assertNull(PageColors.Normal.matrix)
        assertEquals(argb(12, 200, 99), PageColors.Normal.apply(argb(12, 200, 99)))
    }

    @Test fun `Night turns white paper very dark and black text light grey`() {
        near(Triple(30, 30, 30), PageColors.Night.paper)
        near(Triple(230, 230, 230), PageColors.Night.ink)
    }

    @Test fun `Night keeps the hues the reviewer computed`() {
        near(Triple(67, 55, 0), PageColors.Night.apply(argb(255, 240, 80)), tolerance = 3) // a highlight yellow: a dark amber, still yellow
        near(Triple(255, 143, 143), PageColors.Night.apply(argb(220, 30, 30)), tolerance = 3) // red ink: pink
        near(Triple(149, 180, 255), PageColors.Night.apply(argb(20, 60, 200)), tolerance = 3) // link blue: light blue
    }

    @Test fun `Dim darkens every colour to 60 percent and keeps the hue`() {
        near(Triple(153, 153, 153), PageColors.Dim.paper)
        near(Triple(0, 0, 0), PageColors.Dim.ink)
        near(Triple(153, 144, 48), PageColors.Dim.apply(argb(255, 240, 80)))
    }

    @Test fun `the alpha is kept`() {
        assertEquals(0x80, (PageColors.Night.apply(0x80FFFFFF.toInt()) ushr 24) and 0xFF)
    }

    @Test fun `a picture file or a comic archive shows Night as Dim, a PDF does not`() {
        assertEquals(PageColors.Dim, PageColors.Night.shownFor(DocumentFormat.Image))
        assertEquals(PageColors.Dim, PageColors.Night.shownFor(DocumentFormat.ComicArchive))
        assertEquals(PageColors.Night, PageColors.Night.shownFor(DocumentFormat.Pdf))
        assertEquals(PageColors.Dim, PageColors.Dim.shownFor(DocumentFormat.Image))
        assertEquals(PageColors.Normal, PageColors.Normal.shownFor(DocumentFormat.Image))
    }

    @Test fun `a stored key reads back, anything else is Normal`() {
        for (c in PageColors.entries) assertEquals(c, PageColors.of(c.key))
        assertEquals(PageColors.Normal, PageColors.of(null))
        assertEquals(PageColors.Normal, PageColors.of("sepia"))
    }
}
