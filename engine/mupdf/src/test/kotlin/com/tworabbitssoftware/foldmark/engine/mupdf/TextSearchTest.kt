// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-15: the search folds case and accents, finds whole words only when asked, runs over line breaks, and is bounded. Sample text uses place names. */
class TextSearchTest {
    /** A line of text, one letter 10 points wide, starting at x = [left] and 12 points high from y = [top]. */
    private fun line(text: String, left: Float = 100f, top: Float = 50f): List<Glyph> = text.codePoints().toArray().mapIndexed { i, c ->
        val x0 = left + i * 10f
        val x1 = x0 + 10f
        Glyph(c, floatArrayOf(x0, top, x1, top, x0, top + 12f, x1, top + 12f))
    }

    private fun find(text: String, query: String, matchCase: Boolean = false, wholeWords: Boolean = false, maxHits: Int = 300) =
        TextSearch.search(listOf(line(text)), query, matchCase, wholeWords, maxHits)

    @Test fun `case does not matter by default and does with match case`() {
        assertEquals(2, find("Čačak and ČAČAK", "čačak").hits.size)
        assertEquals(1, find("Čačak and ČAČAK", "ČAČAK", matchCase = true).hits.size)
        assertEquals(0, find("Čačak", "čačak", matchCase = true).hits.size)
    }

    @Test fun `accents do not matter, in either direction, with or without match case`() {
        assertEquals("the query without accents finds the word with them", 1, find("Šabac Žabalj", "zabalj").hits.size)
        assertEquals("and the other way round", 1, find("Sabac Zabalj", "Žabalj").hits.size)
        assertEquals("match case keeps the accent folding", 1, find("Ćuprija", "Cuprija", matchCase = true).hits.size)
        assertEquals("a ligature is its letters", 1, find("ofﬁce", "office").hits.size)
    }

    @Test fun `a phrase is found over several spaces and over a line break`() {
        assertEquals(1, find("Sremska   Mitrovica", "sremska mitrovica").hits.size)
        val lines = listOf(line("Sremska", top = 50f), line("Mitrovica", top = 70f))
        val outcome = TextSearch.search(lines, "Sremska Mitrovica", matchCase = false, wholeWords = false, maxHits = 300)
        assertEquals(1, outcome.hits.size)
        assertEquals("a match over two lines has one shape on each", 2, outcome.hits[0].quads.size)
        assertEquals("the match as the page spells it, the line break as one space", "Sremska Mitrovica", outcome.hits[0].match)
    }

    @Test fun `whole words keep a match only at the edge of a word`() {
        val text = "Cacak Cacka Cacaka"
        assertEquals("without the option the word inside another is found", 3, find(text, "cac").hits.size)
        assertEquals("with the option only a whole word", 0, find(text, "cac", wholeWords = true).hits.size)
        assertEquals(1, find(text, "cacak", wholeWords = true).hits.size)
        assertEquals("a word next to punctuation is a whole word", 1, find("Sabac, Zabalj.", "zabalj", wholeWords = true).hits.size)
        assertEquals("an underscore or a digit is part of a word", 0, find("Sabac2", "sabac", wholeWords = true).hits.size)
    }

    @Test fun `a hit has the shape of the letters it covers`() {
        val outcome = find("Sabac Zabalj", "zabalj")
        val q = outcome.hits.single().quads.single()
        // "Zabalj" is the 7th to the 12th letter: x from 100 + 6 * 10 to 100 + 12 * 10, y from 50 to 62
        assertArrayEquals(floatArrayOf(160f, 50f, 220f, 50f, 160f, 62f, 220f, 62f), q, 0.001f)
    }

    @Test fun `the hits come with the words around them`() {
        val outcome = find("Subotica Sabac Zrenjanin Valjevo Pozarevac Uzice Nis Kraljevo", "zrenjanin")
        val hit = outcome.hits.single()
        assertEquals("Zrenjanin", hit.match)
        assertTrue("before ends with the words before: ${hit.before}", hit.before.endsWith("Sabac"))
        assertTrue("after starts with the words after: ${hit.after}", hit.after.startsWith("Valjevo"))
        assertTrue(hit.before.length <= TextSearch.SNIPPET_CHARS && hit.after.length <= TextSearch.SNIPPET_CHARS)
    }

    @Test fun `hits do not overlap and are counted in reading order`() {
        assertEquals("aa in aaaa is two hits", 2, find("aaaa", "aa").hits.size)
        val ordered = find("Nis Nis Nis", "nis").hits.map { it.quads.single()[0] }
        assertEquals(ordered.sorted(), ordered)
    }

    @Test fun `a page with no text has no hits and says it had no text`() {
        val empty = TextSearch.search(emptyList(), "nis", false, false, 300)
        assertEquals(0, empty.hits.size)
        assertFalse(empty.hadText)
        val spaces = find("      ", "nis")
        assertFalse("white space is no text", spaces.hadText)
        assertTrue(find("Nis", "zzz").hadText)
    }

    @Test fun `a blank query finds nothing`() {
        assertEquals(0, find("Nis", "").hits.size)
        assertEquals(0, find("Nis", "   ").hits.size)
    }

    @Test fun `the hits of a page are capped and it says so`() {
        val outcome = find("a".repeat(50), "a", maxHits = 10)
        assertEquals(10, outcome.hits.size)
        assertTrue(outcome.truncated)
        assertFalse(find("a".repeat(5), "a", maxHits = 10).truncated)
    }

    @Test fun `a page with more letters than the cap is read as far as the cap and says so`() {
        val big = listOf(line("x".repeat(TextSearch.MAX_GLYPHS + 5)))
        val outcome = TextSearch.search(big, "y", false, false, 300)
        assertTrue(outcome.truncated)
        assertTrue(outcome.hadText)
    }

    // WO-15 round 2 (rq-3ff9c59d41a2 MIN-1): letters that NFKD does not take apart into a letter and a mark

    @Test fun `a stroke letter is found by the plain letter, with the team's own sample line`() {
        val sample = "Čačak Ćuprija Đurđevdan Šabac Žabalj"
        assertEquals("the plain spelling finds the word with strokes", 1, find(sample, "durdevdan").hits.size)
        assertEquals("with its capital", 1, find(sample, "DURDEVDAN").hits.size)
        assertEquals("the spelling on the page finds itself", 1, find(sample, "đurđevdan").hits.size)
        assertEquals("and the other letters of the line still fold", 1, find(sample, "cacak cuprija").hits.size)
        assertEquals("a spelling habit (Dj for đ) is no folding", 0, find(sample, "djurdjevdan").hits.size)
    }

    @Test fun `the other letters with a stroke and the dotless i`() {
        assertEquals("ł", 1, find("Łódź", "lodz").hits.size)
        assertEquals("ø", 1, find("Ørsta", "orsta").hits.size)
        assertEquals("ħ", 1, find("Ħal Luqa", "hal luqa").hits.size)
        assertEquals("ŧ", 1, find("Ŧorsk", "torsk").hits.size)
        assertEquals("the dotless i", 1, find("Kırıkkale", "kirikkale").hits.size)
    }

    @Test fun `a ligature of two letters and the sharp s fold to their letters`() {
        assertEquals(1, find("Straße", "strasse").hits.size)
        assertEquals("and the other way round", 1, find("Strasse", "straße").hits.size)
        assertEquals(1, find("Ærø", "aero").hits.size)
        assertEquals(1, find("Œuvre", "oeuvre").hits.size)
    }

    @Test fun `the Greek final sigma and the capital sigma are one letter`() {
        assertEquals("a capital query finds the word with the final sigma", 1, find("οδος", "ΟΔΟΣ").hits.size)
        assertEquals("and the other way round", 1, find("ΟΔΟΣ", "οδος").hits.size)
        assertEquals(1, find("οδοσ", "οδος").hits.size)
    }

    @Test fun `match case keeps the case but not the stroke`() {
        assertEquals("Đ against D with the same case", 1, find("Đurđevdan", "Durdevdan", matchCase = true).hits.size)
        assertEquals("a small d is not the capital D", 0, find("Đurđevdan", "durdevdan", matchCase = true).hits.size)
        assertEquals("Ł against L", 1, find("Łódź", "Lodz", matchCase = true).hits.size)
    }

    @Test fun `folding is the same for the page and the query`() {
        assertEquals("cafe", TextSearch.foldQuery("  CAFÉ ", matchCase = false))
        assertEquals("CAFE", TextSearch.foldQuery("CAFÉ", matchCase = true))
        assertEquals("fi", TextSearch.foldCodePoint(0xFB01, matchCase = false))
        assertEquals("", TextSearch.foldCodePoint(0x0301, matchCase = false))
    }
}
