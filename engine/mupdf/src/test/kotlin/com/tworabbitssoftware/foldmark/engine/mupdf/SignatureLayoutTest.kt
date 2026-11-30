// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-22: the layout of a typed signature: one line, centred, as large as the box allows, the same shape at every size. Pure logic. */
class SignatureLayoutTest {
    private val black = floatArrayOf(0f, 0f, 0f)

    /** Five letters, 0.5 em each: 2.5 em. */
    private fun run(resource: String = "F1", glyphs: IntArray = intArrayOf(36, 70, 3, 74, 47)) = GlyphRun(resource, glyphs, FloatArray(glyphs.size) { 0.5f })

    private fun number(content: String, after: String): Float = Regex("([-0-9.]+) ([-0-9.]+) $after").find(content)!!.groupValues.let { it[1].toFloat() }

    @Test fun `a wide box is limited by the height, a narrow one by the width`() {
        val wide = SignatureLayout.layOut(listOf(run()), 400f, 40f, black)
        assertEquals("70% of the height", 28f, wide.fontSizePt, 0.01f)
        val narrow = SignatureLayout.layOut(listOf(run()), 60f, 40f, black)
        assertEquals("the line fits between the two margins: (60 - 4) / 2.5 em", 22.4f, narrow.fontSizePt, 0.01f)
        assertTrue(narrow.widthPt <= 60f)
    }

    @Test fun `the line is centred in the box`() {
        val laid = SignatureLayout.layOut(listOf(run()), 200f, 60f, black)
        val x = Regex("BT\n([-0-9.]+) ([-0-9.]+) Td").find(laid.content)!!.groupValues
        assertEquals((200f - laid.widthPt) / 2f, x[1].toFloat(), 0.01f)
        assertEquals(60f / 2f - 0.28f * laid.fontSizePt, x[2].toFloat(), 0.01f)
    }

    @Test fun `a resize scales the signature and never stretches it`() {
        val small = SignatureLayout.layOut(listOf(run()), 100f, 30f, black)
        val large = SignatureLayout.layOut(listOf(run()), 200f, 60f, black)
        assertEquals("twice the box, twice the letters", small.fontSizePt * 2f, large.fontSizePt, 0.05f)
        assertEquals(small.widthPt * 2f, large.widthPt, 0.1f)
    }

    @Test fun `the letters are glyph numbers in hex and a run of another font starts with its own font name`() {
        val laid = SignatureLayout.layOut(listOf(run(glyphs = intArrayOf(36, 255)), run("F2", intArrayOf(4660))), 300f, 50f, floatArrayOf(0.1f, 0.2f, 0.3f))
        assertTrue(laid.content, laid.content.contains("<002400FF> Tj"))
        assertTrue(laid.content, laid.content.contains("<1234> Tj"))
        assertTrue("the colour", laid.content.contains("0.100 0.200 0.300 rg"))
        val f1 = laid.content.indexOf("/F1 ")
        val f2 = laid.content.indexOf("/F2 ")
        assertTrue("the first run first", f1 in 0 until f2)
        assertTrue("a saved state around it", laid.content.startsWith("q\n") && laid.content.endsWith("ET\nQ\n"))
    }

    @Test fun `the content is plain ASCII and its numbers never use a comma`() {
        val laid = SignatureLayout.layOut(listOf(run()), 123.456f, 45.678f, black)
        assertTrue(laid.content.all { it.code < 128 })
        assertTrue(!laid.content.contains(','))
        number(laid.content, "Td")
    }

    @Test(expected = IllegalArgumentException::class) fun `nothing to draw is refused`() {
        SignatureLayout.layOut(emptyList(), 100f, 40f, black)
    }

    @Test(expected = IllegalArgumentException::class) fun `a box with no size is refused`() {
        SignatureLayout.layOut(listOf(run()), 0f, 40f, black)
    }
}
