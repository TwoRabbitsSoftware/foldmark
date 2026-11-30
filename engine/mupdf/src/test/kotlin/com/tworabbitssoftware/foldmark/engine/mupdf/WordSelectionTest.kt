// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WordSelectionTest {
    /** A line of text, one letter 10 points wide, starting at x = 100 and 12 points high from y = 50. */
    private fun line(text: String, left: Float = 100f, top: Float = 50f): List<Glyph> = text.codePoints().toArray().mapIndexed { i, c ->
        val x0 = left + i * 10f
        val x1 = x0 + 10f
        Glyph(c, floatArrayOf(x0, top, x1, top, x0, top + 12f, x1, top + 12f))
    }

    @Test fun `a point on a letter finds the whole word and the shape that covers it`() {
        val lines = listOf(line("Čačak Ćuprija Đurđevdan"))
        val hit = WordSelection.wordAt(lines, 112f, 55f)
        assertNotNull(hit)
        assertEquals("Čačak", hit!!.text)
        // from the upper-left of the first letter to the lower-right of the last: 5 letters of 10 points from x = 100
        assertArrayEquals(floatArrayOf(100f, 50f, 150f, 50f, 100f, 62f, 150f, 62f), hit.corners, 0.001f)
    }

    @Test fun `the last letter and the first letter of a word both find it`() {
        val lines = listOf(line("Šabac Žabalj"))
        assertEquals("Šabac", WordSelection.wordAt(lines, 149f, 55f)!!.text)
        assertEquals("Žabalj", WordSelection.wordAt(lines, 161f, 55f)!!.text)
        assertEquals("Žabalj", WordSelection.wordAt(lines, 219f, 55f)!!.text)
    }

    @Test fun `a point on a space or beside the text finds nothing`() {
        val lines = listOf(line("Šabac Žabalj"))
        assertNull("the space", WordSelection.wordAt(lines, 155f, 55f))
        assertNull("left of the line", WordSelection.wordAt(lines, 50f, 55f))
        assertNull("below the line", WordSelection.wordAt(lines, 112f, 90f))
    }

    @Test fun `punctuation ends a word but an apostrophe and a combining mark do not`() {
        assertEquals("Čačak", WordSelection.wordAt(listOf(line("Čačak, Šabac")), 112f, 55f)!!.text)
        assertEquals("d'Ćuprija", WordSelection.wordAt(listOf(line("d'Ćuprija x")), 150f, 55f)!!.text)
        // c + combining caron is two code points but one word
        assertEquals("čak", WordSelection.wordAt(listOf(line("čak x")), 125f, 55f)!!.text)
    }

    @Test fun `a point on punctuation finds nothing`() {
        assertNull(WordSelection.wordAt(listOf(line("Čačak, Šabac")), 155f, 55f))
    }

    @Test fun `the second line is searched too and a word never spans two lines`() {
        val lines = listOf(line("Čačak", top = 50f), line("Žabalj", top = 70f))
        assertEquals("Žabalj", WordSelection.wordAt(lines, 112f, 75f)!!.text)
        assertEquals("Čačak", WordSelection.wordAt(lines, 112f, 55f)!!.text)
    }

    @Test fun `no lines find nothing`() {
        assertNull(WordSelection.wordAt(emptyList(), 1f, 1f))
        assertNull(WordSelection.wordAt(listOf(emptyList()), 1f, 1f))
    }
}
