// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.engine.api.PageTextTree
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-9 M2f: MuPDF's structured text to what crosses the process boundary. Null-safe in one place, and capped. */
class PageTextMappingTest {
    /** A line of letters, 5 pt wide each, starting at [x]; a space is a letter-sized gap. */
    private fun line(x: Float, y: Float, text: String): RawLine {
        var cursor = x
        return RawLine(text.map { c -> RawChar(c.code, cursor, y, cursor + 5f, y + 10f).also { cursor += 5f } })
    }

    @Test fun `a null page, null blocks, null lines and null characters are an empty page, not a crash`() {
        assertEquals(0, PageTextMapping.flatten(null).texts.size)
        assertEquals(0, PageTextMapping.flatten(listOf(RawBlock(null))).texts.size)
        assertEquals(0, PageTextMapping.flatten(listOf(RawBlock(listOf(RawLine(null))))).texts.size)
        assertEquals(0, PageTextMapping.flatten(emptyList()).texts.size)
    }

    @Test fun `a line is split into words at spaces, each with the box of its letters`() {
        val flat = PageTextMapping.flatten(listOf(RawBlock(listOf(line(10f, 20f, "Cacak Sabac")))))
        assertArrayEquals(arrayOf("Cacak", "Sabac"), flat.texts)
        assertArrayEquals(floatArrayOf(10f, 20f, 35f, 30f, 40f, 20f, 65f, 30f), flat.bounds, 0.001f)
    }

    @Test fun `words carry the block and the line they came from`() {
        val flat = PageTextMapping.flatten(
            listOf(RawBlock(listOf(line(0f, 0f, "a b"), line(0f, 14f, "c"))), RawBlock(listOf(line(0f, 40f, "d")))),
        )
        assertArrayEquals(intArrayOf(0, 0, 0, 1), flat.blocks)
        assertEquals(flat.lines[0], flat.lines[1])
        assertTrue(flat.lines[2] > flat.lines[1])
        assertTrue(flat.lines[3] > flat.lines[2])
    }

    @Test fun `a letter with a box that is not a number is left out`() {
        val chars = listOf(RawChar('a'.code, 0f, 0f, 5f, 10f), RawChar('b'.code, Float.NaN, 0f, 10f, 10f), RawChar('c'.code, 10f, 0f, 15f, 10f))
        assertArrayEquals(arrayOf("ac"), PageTextMapping.flatten(listOf(RawBlock(listOf(RawLine(chars))))).texts)
    }

    @Test fun `no-break spaces and tabs end a word like a space`() {
        val chars = listOf(RawChar('a'.code, 0f, 0f, 5f, 10f), RawChar(0xA0, 5f, 0f, 10f, 10f), RawChar('b'.code, 10f, 0f, 15f, 10f), RawChar('\t'.code, 15f, 0f, 20f, 10f), RawChar('c'.code, 20f, 0f, 25f, 10f))
        assertArrayEquals(arrayOf("a", "b", "c"), PageTextMapping.flatten(listOf(RawBlock(listOf(RawLine(chars))))).texts)
    }

    @Test fun `a page with more words than the cap is cut and says so`() {
        // 3,000 lines of 8 words: more words than the cap but fewer lines (the line cap would stop it first at 4,000), spread over 750 blocks
        val lines = List(3_000) { line(0f, it * 12f, "aa bb cc dd ee ff gg hh") }
        val blocks = lines.chunked(4).map { RawBlock(it) }
        val flat = PageTextMapping.flatten(blocks)
        assertTrue(flat.truncated)
        assertTrue(flat.texts.size <= PageTextTree.MAX_WORDS)
    }

    @Test fun `a page with more blocks than the cap is cut`() {
        val flat = PageTextMapping.flatten(List(PageTextTree.MAX_BLOCKS + 100) { RawBlock(listOf(line(0f, 0f, "a"))) })
        assertTrue(flat.truncated)
        assertTrue(flat.blocks.maxOrNull()!! < PageTextTree.MAX_BLOCKS)
    }

    @Test fun `a page with more lines than the cap is cut`() {
        val flat = PageTextMapping.flatten(listOf(RawBlock(List(PageTextTree.MAX_LINES + 100) { line(0f, it * 12f, "a") })))
        assertTrue(flat.truncated)
        assertTrue(flat.texts.size <= PageTextTree.MAX_LINES)
    }

    @Test fun `a page of one enormous line of letters stops at the letter cap, and one word stays short`() {
        val huge = RawLine(List(PageTextMapping.MAX_CHARS + 5_000) { RawChar('x'.code, it.toFloat(), 0f, it + 1f, 10f) })
        val flat = PageTextMapping.flatten(listOf(RawBlock(listOf(huge))))
        assertTrue(flat.truncated)
        assertTrue(flat.texts.all { it.length <= PageTextTree.MAX_WORD_CHARS })
    }

    @Test fun `a normal page is not marked cut`() {
        assertFalse(PageTextMapping.flatten(listOf(RawBlock(listOf(line(0f, 0f, "Cacak Sabac"))))).truncated)
    }

    // ---- bytes, not only counts (WO-6 round 2 lesson, rq-7b6b812bd8a4)

    /** Lines of [perLine] words of [letters] letters, 4 lines to a block. */
    private fun words(count: Int, letters: Int, perLine: Int = 8): List<RawBlock> {
        val text = (0 until perLine).joinToString(" ") { "x".repeat(letters) }
        val lines = List((count + perLine - 1) / perLine) { line(0f, it * 12f, text) }
        return lines.chunked(4).map { RawBlock(it) }
    }

    @Test fun `a page of words that costs exactly the byte budget is whole and one word more is cut`() {
        val fits = (PageTextTree.MAX_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt()
        assertEquals(false, PageTextMapping.flatten(words(fits, 6, perLine = 1)).truncated)
        assertEquals(fits, PageTextMapping.flatten(words(fits, 6, perLine = 1)).texts.size)
        val over = PageTextMapping.flatten(words(fits + 1, 6, perLine = 1))
        assertTrue(over.truncated)
        assertEquals(fits, over.texts.size)
    }

    // ---- time (WO-9 round 2, rq-6ad33d9895b2 MAJ-2b): a page at the caps took 13 to 23 s to read; reading stops after a budget and the page is marked cut short

    /** A clock that moves 1 ms every time it is read. */
    private class TickingClock {
        var now = 0L
        val read: () -> Long = { now += 1_000_000L; now }
    }

    @Test fun `reading stops when the time budget is spent, keeps what was read, and marks the page cut short`() {
        val clock = TickingClock()
        val flat = PageTextMapping.flatten(words(20_000, 9), budgetNanos = 5_000_000L, clock = clock.read)
        assertTrue("cut short", flat.truncated)
        assertTrue("some words were read (${flat.texts.size})", flat.texts.size > 10)
        // the clock is read once at the start and once in 64 letters: the elapsed time passes 5 ms at the 7th reading, so at about 384 letters, 10 to a word with its space
        assertTrue("and it stopped soon after the budget (${flat.texts.size} words)", flat.texts.size < 45)
        assertTrue("the clock was not read for every letter (${clock.now / 1_000_000} readings)", clock.now / 1_000_000 < 10)
    }

    @Test fun `the time is counted from the first letter, so a slow load of the page does not use the budget up`() {
        var now = 0L
        val builder = PageTextBuilder(budgetNanos = 1_000_000_000L, clock = { now })
        now += 60_000_000_000L // a minute passes between making the builder and the first letter (loading the page, making MuPDF's text structure)
        assertTrue(builder.beginBlock())
        assertTrue(builder.beginLine())
        repeat(200) { assertTrue("letter $it is read", builder.addChar('a'.code, it.toFloat(), 0f, it + 1f, 10f)) }
        assertTrue(builder.endLine())
        assertFalse("not cut short", builder.result().truncated)
        assertEquals(1, builder.result().texts.size)
    }

    @Test fun `a page that is read within the budget is whole and not marked cut short`() {
        val clock = TickingClock()
        val flat = PageTextMapping.flatten(words(100, 9), budgetNanos = 1_000_000_000L, clock = clock.read)
        assertFalse(flat.truncated)
        assertEquals(104, flat.texts.size) // 13 lines of 8 words
    }

    @Test fun `the builder says to stop at the cap, and not before it`() {
        val builder = PageTextBuilder()
        builder.beginBlock()
        builder.beginLine()
        var read = 0
        while (builder.addChar('x'.code, read.toFloat(), 0f, read + 1f, 10f)) {
            read++
            if (read > PageTextMapping.MAX_CHARS + 10) break
        }
        assertEquals("it said stop at the first letter past the cap", PageTextMapping.MAX_CHARS, read)
        assertTrue(builder.result().truncated)
    }

    /** A line of [count] words of [letters] letters outside the basic set (two UTF-16 units each), words 12 pt apart. */
    private fun mathsLine(y: Float, count: Int, letters: Int): RawLine {
        val chars = ArrayList<RawChar>()
        var x = 0f
        repeat(count) {
            repeat(letters) { chars += RawChar(0x1D400 + it, x, y, x + 5f, y + 10f).also { x += 5f } }
            chars += RawChar(' '.code, x, y, x + 5f, y + 10f).also { x += 5f }
        }
        return RawLine(chars)
    }

    @Test fun `a page of letters outside the basic set is counted in UTF-16 units, so it is cut sooner than the same number of plain letters`() {
        // 9 letters of 2 units: 36 + 32 = 68 bytes a word, against 50 for plain ones
        val lines = List(3_000) { mathsLine(it * 12f, 8, 9) } // 24,000 words
        val flat = PageTextMapping.flatten(lines.chunked(4).map { RawBlock(it) })
        assertTrue(flat.truncated)
        assertTrue("every word has its 18 units", flat.texts.all { it.length == 18 })
        val bytes = flat.texts.sumOf { PageTextTree.bytesOf(it.length) }
        assertTrue("within the byte budget ($bytes)", bytes <= PageTextTree.MAX_REPLY_BYTES)
        assertEquals("exactly as many words as the budget holds", (PageTextTree.MAX_REPLY_BYTES / PageTextTree.bytesOf(18)).toInt(), flat.texts.size)
    }

    @Test fun `a word of supplementary letters longer than the limit is cut between two letters`() {
        val flat = PageTextMapping.flatten(listOf(RawBlock(listOf(mathsLine(0f, 1, PageTextTree.MAX_WORD_CHARS)))))
        val word = flat.texts.single()
        assertEquals(PageTextTree.MAX_WORD_CHARS, word.length)
        assertTrue(!Character.isHighSurrogate(word.last()))
        val odd = RawLine(listOf(RawChar('a'.code, 0f, 0f, 5f, 10f)) + (0 until PageTextTree.MAX_WORD_CHARS).map { RawChar(0x1D400, 5f + it, 0f, 6f + it, 10f) })
        val cutOdd = PageTextMapping.flatten(listOf(RawBlock(listOf(odd)))).texts.single()
        assertEquals(PageTextTree.MAX_WORD_CHARS - 1, cutOdd.length)
        assertTrue(!Character.isHighSurrogate(cutOdd.last()))
    }

    @Test fun `the builder holds the byte budget it was asked for, and never more than the cap`() {
        val half = PageTextMapping.flatten(words(5_000, 6, perLine = 1), maxBytes = PageTextTree.RETRY_REPLY_BYTES)
        assertTrue(half.truncated)
        assertEquals((PageTextTree.RETRY_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt(), half.texts.size)
        val greedy = PageTextMapping.flatten(words(5_000, 6, perLine = 1), maxBytes = Int.MAX_VALUE)
        assertEquals((PageTextTree.MAX_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt(), greedy.texts.size)
    }

    @Test fun `a page of 120 letter words is cut by bytes long before the word count cap`() {
        val flat = PageTextMapping.flatten(words(15_000, 120, perLine = 1))
        assertTrue(flat.truncated)
        val bytes = flat.texts.sumOf { PageTextTree.bytesOf(it.length) }
        assertTrue("within the byte budget ($bytes)", bytes <= PageTextTree.MAX_REPLY_BYTES)
        assertTrue("and well under the word cap (${flat.texts.size})", flat.texts.size < 3_000)
    }
}
