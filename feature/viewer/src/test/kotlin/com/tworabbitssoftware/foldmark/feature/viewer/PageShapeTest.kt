// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-7: the aspect used for layout is held between 1/50 and 50, and the real page is drawn inside that box. */
class PageShapeTest {
    private val a4 = PageSize(595f, 842f)

    @Test fun `an ordinary page is laid out with its own shape and fills its box`() {
        assertEquals(PageMath.layoutAspect(a4), a4.aspect, 0f)
        assertEquals(1528, PageMath.heightPx(1080, a4)) // 1080 * 842 / 595
        assertNull("it fills the box: drawn exactly as before", PageMath.fit(1080, a4))
    }

    @Test fun `a page of 1 pt by 10 million pt is laid out 50 times as high as wide`() {
        val hostile = PageSize(1f, 10_000_000f)
        assertEquals(50f, PageMath.layoutAspect(hostile), 0f)
        assertEquals(54_000, PageMath.heightPx(1080, hostile))
    }

    @Test fun `a page 10 million pt wide and 1 pt high is laid out 1 over 50 as high as wide`() {
        val hostile = PageSize(10_000_000f, 1f)
        assertEquals(1f / 50f, PageMath.layoutAspect(hostile), 0f)
        assertEquals(22, PageMath.heightPx(1080, hostile)) // 1080 / 50, rounded
    }

    @Test fun `the box never passes the largest size Compose can lay out, also at 800 percent zoom`() {
        val hostile = PageSize(1f, 10_000_000f)
        val atMaxZoom = PageMath.heightPx(1080 * 8, hostile)
        assertTrue("$atMaxZoom is under 262,143", atMaxZoom <= PageMath.MAX_BOX_PX && PageMath.MAX_BOX_PX < 262_143)
        assertNotNull("and the page is drawn inside the cut box", PageMath.fit(1080 * 8, hostile))
    }

    @Test fun `the real page is scaled to fit inside the box and centred`() {
        val tall = PageSize(1f, 10_000_000f)
        val fit = PageMath.fit(1080, tall)!!
        assertEquals("scaled by the height, the limit here", 54_000f / 10_000_000f, fit.scale, 1e-9f)
        assertTrue("it is a hair-thin strip inside the box", fit.drawWidth <= 1 && fit.drawHeight in 53_999..54_000)
        assertEquals("centred across", (1080 - fit.drawWidth) / 2, fit.offsetX)
    }

    @Test fun `a page a little beyond the limit becomes a strip with real width`() {
        val tall = PageSize(100f, 6_000f) // aspect 60
        val fit = PageMath.fit(1000, tall)!!
        assertEquals("the box is 50:1, so the page is scaled by the height", 50_000f / 6_000f, fit.scale, 1e-3f)
        assertEquals((100f * fit.scale).toInt().toDouble(), fit.drawWidth.toDouble(), 1.0)
        assertEquals((1000 - fit.drawWidth) / 2, fit.offsetX)
    }

    @Test fun `a point of the page is found inside the strip and nothing is found outside it`() {
        val tall = PageSize(100f, 6_000f)
        val fit = PageMath.fit(1000, tall)!!
        val inside = PageMath.toPagePoint(fit.offsetX + fit.drawWidth / 2f, fit.offsetY + fit.drawHeight / 2f, 1000, tall)!!
        assertEquals(50f, inside.first, 1f)
        assertEquals(3_000f, inside.second, 5f)
        assertNull("left of the strip", PageMath.toPagePoint(1f, 100f, 1000, tall))
    }

    @Test fun `for an ordinary page a point is turned into points as it always was`() {
        val point = PageMath.toPagePoint(540f, 763.5f, 1080, a4)!!
        assertEquals(297.5f, point.first, 0.01f)
        assertEquals(421f, point.second, 0.5f)
    }
}
