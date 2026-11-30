// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-22: where a signature goes and how big it is: on the page at the reader's place, inside a signature field, the same shape at every size. Pure arithmetic. */
class SignatureGeometryTest {
    private val page = 595f to 842f

    private fun PageRect.width() = right - left

    private fun PageRect.height() = bottom - top

    @Test fun `a signature with no field is centred on the reader's place at its natural height`() {
        val size = SignatureGeometry.typedSize(6f)
        val box = SignatureGeometry.box(size, null, page.first, page.second, 300f, 400f)
        assertEquals(SignatureGeometry.NATURAL_HEIGHT_PT, box.height(), 0.01f)
        assertEquals(300f, (box.left + box.right) / 2f, 0.01f)
        assertEquals(400f, (box.top + box.bottom) / 2f, 0.01f)
    }

    @Test fun `a long name is limited to 60 percent of the page's width and keeps its shape`() {
        val size = SignatureGeometry.typedSize(40f)
        val box = SignatureGeometry.box(size, null, page.first, page.second, 300f, 400f)
        assertEquals(page.first * 0.6f, box.width(), 0.01f)
        assertEquals("the same shape", size.first / size.second, box.width() / box.height(), 0.01f)
    }

    @Test fun `a signature at the edge of the page is kept inside it`() {
        val box = SignatureGeometry.box(SignatureGeometry.typedSize(6f), null, page.first, page.second, 2f, 3f)
        assertTrue(box.left >= 8f - 0.01f && box.top >= 8f - 0.01f)
        val low = SignatureGeometry.box(SignatureGeometry.typedSize(6f), null, page.first, page.second, 590f, 840f)
        assertTrue(low.right <= page.first - 8f + 0.01f && low.bottom <= page.second - 8f + 0.01f)
    }

    @Test fun `in a field it is scaled to fit inside it and centred`() {
        val field = PageRect(100f, 600f, 300f, 640f) // 200 by 40
        val size = SignatureGeometry.typedSize(6f) // about 194 by 48
        val box = SignatureGeometry.box(size, field, page.first, page.second, 50f, 50f)
        assertTrue("inside the field: $box", box.left >= field.left && box.right <= field.right && box.top >= field.top && box.bottom <= field.bottom)
        assertEquals((field.left + field.right) / 2f, (box.left + box.right) / 2f, 0.01f)
        assertEquals((field.top + field.bottom) / 2f, (box.top + box.bottom) / 2f, 0.01f)
        assertEquals("the same shape", size.first / size.second, box.width() / box.height(), 0.01f)
    }

    @Test fun `in a very small field it still fits, and in a big one it is not enlarged more than three times`() {
        val tiny = PageRect(10f, 10f, 40f, 20f)
        val small = SignatureGeometry.box(SignatureGeometry.typedSize(6f), tiny, page.first, page.second, 0f, 0f)
        assertTrue(small.left >= tiny.left && small.right <= tiny.right && small.top >= tiny.top && small.bottom <= tiny.bottom)
        val big = PageRect(0f, 0f, 2000f, 842f)
        val size = SignatureGeometry.typedSize(6f)
        assertEquals(size.second * 3f, SignatureGeometry.box(size, big, page.first, page.second, 0f, 0f).height(), 0.01f)
    }

    private val drawing = SignatureArt.Drawn(
        listOf(
            listOf(StrokePoint(100f, 100f), StrokePoint(500f, 300f), StrokePoint(900f, 120f)),
            listOf(StrokePoint(300f, 350f)), // a dot
        ),
    )

    @Test fun `a drawing is scaled by one number and centred in its box`() {
        val bounds = SignatureGeometry.boundsOf(drawing.strokes)
        val natural = SignatureGeometry.drawnSize(bounds)
        val box = SignatureGeometry.box(natural, null, page.first, page.second, 300f, 400f)
        val ink = SignatureGeometry.ink(drawing, box)
        val all = ink.strokes.flatten()
        assertEquals("fills the box's width", box.width(), all.maxOf { it.x } - all.minOf { it.x }, 0.5f)
        assertEquals("centred", (box.left + box.right) / 2f, (all.maxOf { it.x } + all.minOf { it.x }) / 2f, 0.01f)
        assertEquals("centred", (box.top + box.bottom) / 2f, (all.maxOf { it.y } + all.minOf { it.y }) / 2f, 0.01f)
        val scaleX = (all.maxOf { it.x } - all.minOf { it.x }) / (bounds.right - bounds.left)
        val scaleY = (all.maxOf { it.y } - all.minOf { it.y }) / (bounds.bottom - bounds.top)
        assertEquals("never stretched", scaleX, scaleY, 0.01f)
    }

    @Test fun `a dot becomes a very short line, and the line is as wide as the pad's stroke at that scale`() {
        val box = SignatureGeometry.box(SignatureGeometry.drawnSize(SignatureGeometry.boundsOf(drawing.strokes)), null, page.first, page.second, 300f, 400f)
        val ink = SignatureGeometry.ink(drawing, box)
        assertEquals(2, ink.strokes[1].size)
        assertTrue(ink.thicknessPt in 0.6f..4f)
    }

    @Test fun `a drawing that is one straight line still has a size`() {
        val line = SignatureArt.Drawn(listOf(listOf(StrokePoint(10f, 50f), StrokePoint(400f, 50f))))
        val box = SignatureGeometry.box(SignatureGeometry.drawnSize(SignatureGeometry.boundsOf(line.strokes)), null, page.first, page.second, 300f, 400f)
        val ink = SignatureGeometry.ink(line, box)
        assertTrue(ink.strokes.flatten().all { it.x.isFinite() && it.y.isFinite() })
    }
}
