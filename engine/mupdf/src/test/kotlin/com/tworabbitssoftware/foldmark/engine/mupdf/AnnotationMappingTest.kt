// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-17: the pure helpers of the engine's annotation calls. Place names stand for sample text. */
class AnnotationMappingTest {
    private val quad = Quad(10f, 20f, 60f, 20f, 10f, 32f, 60f, 32f)
    private val stroke = listOf(InkPoint(5f, 5f), InkPoint(15f, 25f), InkPoint(40f, 30f))

    private val markup = AnnotationInfo(
        AnnotationId("fm-a"), 2, AnnotationKind.Squiggly, 0xFFFF0000.toInt(), 0.5f, "Čačak Ćuprija", 1_700_000_000_000L,
        PageRect(10f, 20f, 60f, 32f), false, quads = listOf(quad, quad), objectNumber = 57, indexOnPage = 3,
    )
    private val ink = AnnotationInfo(
        AnnotationId("fm-b"), 2, AnnotationKind.Ink, 0xFF0000FF.toInt(), 1f, null, null,
        PageRect(5f, 5f, 40f, 30f), true, strokes = listOf(stroke, listOf(InkPoint(1f, 1f))), strokeWidthPt = 3f,
    )
    private val other = AnnotationInfo(AnnotationId.ofObject(9), 2, AnnotationKind.Other, 0xFFFFFF00.toInt(), 1f, "Đurđevdan", null, PageRect(100f, 100f, 140f, 120f), true)

    @Test fun `a list of annotations goes through the flat arrays and comes back the same`() {
        val list = listOf(markup, ink, other)
        assertEquals(list, AnnotationMapping.unflatten(AnnotationMapping.flatten(list)))
    }

    @Test fun `an empty list round trips`() {
        assertEquals(emptyList<AnnotationInfo>(), AnnotationMapping.unflatten(AnnotationMapping.flatten(emptyList())))
    }

    @Test fun `a reply that is cut short gives the whole entries and never an exception`() {
        val flat = AnnotationMapping.flatten(listOf(markup, ink))
        val cut = FlatAnnotations(
            flat.ids, flat.pages, flat.kinds, flat.colors, flat.opacities, flat.authors, flat.dates, flat.bounds.copyOf(4), flat.movable,
            flat.quadCounts, flat.quads, flat.strokeCounts, flat.strokeLengths, flat.points, flat.widths, flat.objects, flat.indexes,
        )
        assertEquals(listOf(markup), AnnotationMapping.unflatten(cut))
    }

    @Test fun `an id that the journal cannot hold is left out of the reply`() {
        val flat = AnnotationMapping.flatten(listOf(markup, ink))
        val bad = FlatAnnotations(
            arrayOf("a;b", flat.ids[1]), flat.pages, flat.kinds, flat.colors, flat.opacities, flat.authors, flat.dates, flat.bounds, flat.movable,
            flat.quadCounts, flat.quads, flat.strokeCounts, flat.strokeLengths, flat.points, flat.widths, flat.objects, flat.indexes,
        )
        assertEquals(listOf(ink), AnnotationMapping.unflatten(bad))
    }

    @Test fun `no author, no date and no width stay none`() {
        val back = AnnotationMapping.unflatten(AnnotationMapping.flatten(listOf(ink))).single()
        assertNull(back.author)
        assertNull(back.dateMillis)
        val plain = AnnotationMapping.unflatten(AnnotationMapping.flatten(listOf(other))).single()
        assertNull(plain.strokeWidthPt)
    }

    @Test fun `colours come from grey, RGB and CMYK and go back to RGB`() {
        assertEquals(0xFF000000.toInt(), AnnotationMapping.argbOf(null))
        assertEquals(0xFF808080.toInt(), AnnotationMapping.argbOf(floatArrayOf(0.5f)))
        assertEquals(0xFFFF0000.toInt(), AnnotationMapping.argbOf(floatArrayOf(1f, 0f, 0f)))
        assertEquals(0xFFFF0000.toInt(), AnnotationMapping.argbOf(floatArrayOf(0f, 1f, 1f, 0f)))
        assertEquals(0xFF000000.toInt(), AnnotationMapping.argbOf(floatArrayOf(0f, 0f, 0f, 1f)))
        assertEquals(0xFF000000.toInt(), AnnotationMapping.argbOf(floatArrayOf()))
        val rgb = AnnotationMapping.rgbOf(0x80FF8000.toInt())
        assertEquals(listOf(1f, 128f / 255f, 0f), rgb.toList())
        assertEquals(0xFFFF8000.toInt(), AnnotationMapping.argbOf(rgb))
    }

    @Test fun `a touch is on a markup when it is on one of its quads, with a little slop`() {
        assertTrue(AnnotationMapping.hits(markup, 30f, 25f))
        assertTrue(AnnotationMapping.hits(markup, 62f, 25f))
        assertFalse(AnnotationMapping.hits(markup, 70f, 25f))
        assertFalse(AnnotationMapping.hits(markup, 30f, 40f))
    }

    @Test fun `a touch is on ink when it is near a stroke and not just inside its box`() {
        assertTrue(AnnotationMapping.hits(ink, 10f, 15f))
        assertFalse("inside the box, far from the line", AnnotationMapping.hits(ink, 38f, 8f))
        assertTrue("a single-point stroke is a dot", AnnotationMapping.hits(ink, 1f, 2f))
        assertFalse(AnnotationMapping.hits(ink, 100f, 100f))
    }

    @Test fun `a touch is on another app's annotation when it is in its rectangle`() {
        assertTrue(AnnotationMapping.hits(other, 120f, 110f))
        assertFalse(AnnotationMapping.hits(other, 200f, 110f))
    }

    @Test fun `ink moves by an offset and scales into a new rectangle`() {
        val moved = AnnotationMapping.translated(listOf(stroke), 10f, -5f)
        assertEquals(listOf(InkPoint(15f, 0f), InkPoint(25f, 20f), InkPoint(50f, 25f)), moved.single())
        val scaled = AnnotationMapping.scaled(listOf(stroke), PageRect(0f, 0f, 70f, 50f))
        assertEquals(PageRect(0f, 0f, 70f, 50f), AnnotationMapping.boundsOf(scaled))
        assertEquals(InkPoint(0f, 0f), scaled.single().first())
        assertEquals(InkPoint(70f, 50f), scaled.single().last())
    }

    @Test fun `moving and scaling keep the pressure of each point`() {
        val pressed = listOf(listOf(InkPoint(0f, 0f, 0.2f), InkPoint(10f, 10f, 0.9f), InkPoint(20f, 5f)))
        assertEquals(listOf(0.2f, 0.9f, null), AnnotationMapping.translated(pressed, 3f, 3f).single().map { it.pressure })
        assertEquals(listOf(0.2f, 0.9f, null), AnnotationMapping.scaled(pressed, PageRect(0f, 0f, 40f, 40f)).single().map { it.pressure })
    }

    @Test fun `a stroke with no width keeps its line when it is scaled`() {
        val flat = listOf(listOf(InkPoint(10f, 10f), InkPoint(10f, 30f)))
        val scaled = AnnotationMapping.scaled(flat, PageRect(50f, 0f, 90f, 60f))
        assertEquals(listOf(InkPoint(50f, 0f), InkPoint(50f, 60f)), scaled.single())
    }

    @Test fun `the bounds of nothing are empty`() {
        assertEquals(PageRect(0f, 0f, 0f, 0f), AnnotationMapping.boundsOf(emptyList()))
        assertEquals(emptyList<List<InkPoint>>(), AnnotationMapping.scaled(emptyList(), PageRect(0f, 0f, 1f, 1f)))
    }
}
