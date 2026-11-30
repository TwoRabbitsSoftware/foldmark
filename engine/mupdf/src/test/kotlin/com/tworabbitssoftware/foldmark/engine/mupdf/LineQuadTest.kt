// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The operator's report on APK 27 (2026-11-21): a selected line that starts with a bullet was drawn as a slanted band. The shape of a line's letters is one **rectangle along the line**, as tall as the
 * tallest letter, from the first letter's left edge to the last letter's right edge. Pure logic, no engine. Sample text uses place names.
 */
class LineQuadTest {
    /** A letter [x0]..[x1] wide whose box runs from [top] down to [bottom] (page coordinates: y grows downward), corners upper-left, upper-right, lower-left, lower-right. */
    private fun glyph(c: Char, x0: Float, x1: Float, top: Float, bottom: Float) = Glyph(c.code, floatArrayOf(x0, top, x1, top, x0, bottom, x1, bottom))

    /** "• Cacak Cuprija": the bullet is a small glyph that sits low (its box is 10 to 18, the letters' 10 to 22). */
    private fun bulleted(): List<Glyph> {
        val glyphs = ArrayList<Glyph>()
        glyphs += glyph('•', 20f, 26f, 14f, 20f) // the bullet: shorter, and lower than the top of the letters
        var x = 30f
        for (c in " Cacak Cuprija") {
            glyphs += glyph(c, x, x + 8f, 10f, 22f)
            x += 8f
        }
        return glyphs
    }

    private fun assertRectangle(q: FloatArray) {
        val top = floatArrayOf(q[2] - q[0], q[3] - q[1])
        val bottom = floatArrayOf(q[6] - q[4], q[7] - q[5])
        val left = floatArrayOf(q[4] - q[0], q[5] - q[1])
        val right = floatArrayOf(q[6] - q[2], q[7] - q[3])
        assertArrayEquals("the top and the bottom are the same vector", top, bottom, 0.001f)
        assertArrayEquals("the left and the right edges are the same vector", left, right, 0.001f)
        assertEquals("a right angle", 0f, top[0] * left[0] + top[1] * left[1], 0.01f)
    }

    private fun length(x: Float, y: Float) = sqrt(x * x + y * y)

    @Test fun `a line that starts with a small low bullet is a rectangle as tall as the tallest letter`() {
        val glyphs = bulleted()
        val q = LineQuad.of(glyphs, 0, glyphs.size - 1)
        assertRectangle(q)
        assertEquals("the top of the tallest letter", 10f, q[1], 0.001f)
        assertEquals("the same at the right end", 10f, q[3], 0.001f)
        assertEquals("the bottom of the lowest letter, at the bullet's end too", 22f, q[5], 0.001f)
        assertEquals(22f, q[7], 0.001f)
        assertEquals("from the bullet's left edge", 20f, q[0], 0.001f)
        assertEquals("to the last letter's right edge", 30f + 14 * 8f, q[2], 0.001f)
    }

    @Test fun `a line that ends with a small raised mark is a rectangle too`() {
        // "Sabac" and a footnote mark: smaller, higher, at the end
        val glyphs = "Sabac".mapIndexed { i, c -> glyph(c, 10f + i * 8f, 18f + i * 8f, 20f, 32f) } + glyph('1', 50f, 54f, 18f, 24f)
        val q = LineQuad.of(glyphs, 0, glyphs.size - 1)
        assertRectangle(q)
        assertEquals("the top is the mark's, which reaches higher", 18f, q[1], 0.001f)
        assertEquals(18f, q[3], 0.001f)
        assertEquals("the bottom is the letters'", 32f, q[5], 0.001f)
        assertEquals(32f, q[7], 0.001f)
        assertEquals(10f, q[0], 0.001f)
        assertEquals(54f, q[2], 0.001f)
    }

    @Test fun `a line of letters of one height is the shape it always was`() {
        val glyphs = "Sremska Mitrovica".mapIndexed { i, c -> glyph(c, 100f + i * 10f, 110f + i * 10f, 50f, 62f) }
        assertArrayEquals(floatArrayOf(180f, 50f, 270f, 50f, 180f, 62f, 270f, 62f), LineQuad.of(glyphs, 8, 16), 0.001f)
    }

    @Test fun `a run of one letter is that letter's own box`() {
        val glyphs = bulleted()
        assertArrayEquals(floatArrayOf(20f, 14f, 26f, 14f, 20f, 20f, 26f, 20f), LineQuad.of(glyphs, 0, 0), 0.001f)
    }

    @Test fun `a line turned by 90 degrees gets a rectangle along it`() {
        // the same bulleted line, text running down the page: every corner (x, y) goes to (-y, x)
        val glyphs = bulleted().map { g -> Glyph(g.codePoint, FloatArray(8) { i -> if (i % 2 == 0) -g.corners[i + 1] else g.corners[i - 1] }) }
        val q = LineQuad.of(glyphs, 0, glyphs.size - 1)
        assertRectangle(q)
        val along = length(q[2] - q[0], q[3] - q[1])
        val across = length(q[4] - q[0], q[5] - q[1])
        assertEquals("as long as the line", 30f + 14 * 8f - 20f, along, 0.01f)
        assertEquals("as tall as the tallest letter", 12f, across, 0.01f)
        assertEquals("it runs down the page, as the line does", 0f, q[2] - q[0], 0.001f)
        assertTrue(q[3] > q[1])
        // and it is the horizontal one turned the same way
        val flat = LineQuad.of(bulleted(), 0, glyphs.size - 1)
        val turned = FloatArray(8) { i -> if (i % 2 == 0) -flat[i + 1] else flat[i - 1] }
        assertArrayEquals(turned, q, 0.01f)
    }

    @Test fun `a letter the engine gave no box says nothing about the height`() {
        val glyphs = bulleted().toMutableList()
        glyphs[3] = Glyph(' '.code, FloatArray(8)) // all corners at the origin
        val q = LineQuad.of(glyphs, 0, glyphs.size - 1)
        assertRectangle(q)
        assertEquals(10f, q[1], 0.001f)
        assertEquals(22f, q[5], 0.001f)
    }

    @Test fun `letters with no box at all give the old shape and no failure`() {
        val glyphs = listOf(Glyph('a'.code, FloatArray(8)), Glyph('b'.code, FloatArray(8)))
        assertArrayEquals(FloatArray(8), LineQuad.of(glyphs, 0, 1), 0f)
        assertTrue(abs(LineQuad.of(glyphs, 0, 1)[0]) == 0f)
    }

    // ---------------------------------------------------------------- the three places that build the shape of a line

    @Test fun `the shape of a selection over a bulleted line is a rectangle`() {
        val page = listOf(bulleted())
        val slice = TextBetween.slice(page, GlyphPosition(0, 0), GlyphPosition(0, 14))
        assertEquals(1, slice.quads.size)
        assertRectangle(slice.quads[0])
        assertEquals(10f, slice.quads[0][1], 0.001f)
        assertEquals(22f, slice.quads[0][5], 0.001f)
    }

    @Test fun `the shape of a search hit that ends with a small raised mark is a rectangle`() {
        val line = "Sabac".mapIndexed { i, c -> glyph(c, 10f + i * 8f, 18f + i * 8f, 20f, 32f) } + glyph('1', 50f, 54f, 18f, 24f)
        val outcome = TextSearch.search(listOf(line), "Sabac1", matchCase = false, wholeWords = false, maxHits = 10)
        assertEquals(1, outcome.hits.size)
        val quads = outcome.hits.single().quads
        assertEquals(1, quads.size)
        assertRectangle(quads[0])
        assertEquals(18f, quads[0][1], 0.001f)
        assertEquals(32f, quads[0][5], 0.001f)
    }

    @Test fun `the shape of a word that has a small raised letter is a rectangle`() {
        val line = "Sabac".mapIndexed { i, c -> glyph(c, 10f + i * 8f, 18f + i * 8f, 20f, 32f) } + glyph('2', 50f, 54f, 16f, 22f)
        val hit = WordSelection.wordAt(listOf(line), 12f, 25f)!!
        assertRectangle(hit.corners)
        assertEquals(16f, hit.corners[1], 0.001f)
        assertEquals(32f, hit.corners[5], 0.001f)
    }
}
