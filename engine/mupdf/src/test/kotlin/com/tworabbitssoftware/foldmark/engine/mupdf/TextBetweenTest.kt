// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** WO-15: the letter under a point, and the text and shapes between two letters. Sample text uses place names. */
class TextBetweenTest {
    private fun line(text: String, left: Float = 100f, top: Float = 50f): List<Glyph> = text.codePoints().toArray().mapIndexed { i, c ->
        val x0 = left + i * 10f
        val x1 = x0 + 10f
        Glyph(c, floatArrayOf(x0, top, x1, top, x0, top + 12f, x1, top + 12f))
    }

    private val page = listOf(line("Sremska Mitrovica", top = 50f), line("Kovin Pancevo", top = 70f), line("Vrsac", top = 90f))

    @Test fun `a point on a letter finds that letter`() {
        assertEquals(GlyphPosition(1, 0), TextBetween.locate(page, 104f, 75f))
        assertEquals(GlyphPosition(0, 16), TextBetween.locate(page, 264f, 55f))
    }

    @Test fun `a point beside the text finds the nearest letter of its line`() {
        assertEquals("left of the line", GlyphPosition(1, 0), TextBetween.locate(page, 20f, 75f))
        assertEquals("right of the line", GlyphPosition(1, 12), TextBetween.locate(page, 900f, 75f))
    }

    @Test fun `a point above or below the lines finds the nearest line`() {
        assertEquals("above everything", GlyphPosition(0, 0), TextBetween.locate(page, 100f, 5f))
        assertEquals("below everything", GlyphPosition(2, 4), TextBetween.locate(page, 900f, 500f))
    }

    @Test fun `a point between two lines finds the nearer line`() {
        // the lines are 12 high at 50 and 70: the gap is 62 to 70, and 63 is nearer the first line, 69 nearer the second
        assertEquals(0, TextBetween.locate(page, 100f, 63f)!!.line)
        assertEquals(1, TextBetween.locate(page, 100f, 69f)!!.line)
    }

    @Test fun `a page with no letters has no position`() {
        assertNull(TextBetween.locate(emptyList(), 10f, 10f))
        assertNull(TextBetween.locate(listOf(emptyList()), 10f, 10f))
    }

    @Test fun `the text of one line between two letters includes both`() {
        val slice = TextBetween.slice(page, GlyphPosition(0, 8), GlyphPosition(0, 16))
        assertEquals("Mitrovica", slice.text)
        assertEquals(1, slice.quads.size)
        assertArrayEquals(floatArrayOf(180f, 50f, 270f, 50f, 180f, 62f, 270f, 62f), slice.quads[0], 0.001f)
    }

    @Test fun `the text over several lines has a line break between the lines and a shape on each`() {
        val slice = TextBetween.slice(page, GlyphPosition(0, 8), GlyphPosition(2, 2))
        assertEquals("Mitrovica\nKovin Pancevo\nVrs", slice.text)
        assertEquals(3, slice.quads.size)
    }

    @Test fun `white space at the ends of a line's part is not selected`() {
        val slice = TextBetween.slice(page, GlyphPosition(0, 7), GlyphPosition(0, 16))
        assertEquals("the space before Mitrovica is no part of it", "Mitrovica", slice.text)
        assertArrayEquals(floatArrayOf(180f, 50f, 270f, 50f, 180f, 62f, 270f, 62f), slice.quads[0], 0.001f)
    }

    @Test fun `a null start is the start of the page and a null end is its end`() {
        assertEquals("Sremska Mitrovica\nKovin Pancevo\nVrsac", TextBetween.slice(page, null, null).text)
        assertEquals("Sremska Mitrovica\nKovin", TextBetween.slice(page, null, GlyphPosition(1, 4)).text)
        assertEquals("Pancevo\nVrsac", TextBetween.slice(page, GlyphPosition(1, 6), null).text)
    }

    @Test fun `nothing between the letters of a line of spaces`() {
        val spaces = listOf(line("     "))
        assertEquals("", TextBetween.slice(spaces, GlyphPosition(0, 0), GlyphPosition(0, 4)).text)
        assertNotNull(TextBetween.slice(spaces, null, null))
    }

    @Test fun `positions are in reading order`() {
        assertEquals(true, GlyphPosition(0, 16) < GlyphPosition(1, 0))
        assertEquals(true, GlyphPosition(1, 2) < GlyphPosition(1, 3))
    }
}
