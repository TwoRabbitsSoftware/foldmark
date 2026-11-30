// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-9 M2f: the page text as the app receives it. Null is an empty page, odd boxes are dropped, and the caps hold whatever the sender did. */
class PageTextTreeTest {
    private fun row(block: Int, line: Int, text: String?, l: Float = 0f, t: Float = 0f, r: Float = 10f, b: Float = 10f) = PageTextTree.Row(block, line, text, l, t, r, b)

    @Test fun `null or no rows is a page with no text`() {
        assertTrue(PageTextTree.build(null).isEmpty)
        assertTrue(PageTextTree.build(emptyList()).isEmpty)
    }

    @Test fun `words with the same block and line are one line, a new line or block starts a new one`() {
        val page = PageTextTree.build(
            listOf(row(0, 0, "Cacak"), row(0, 0, "Sabac"), row(0, 1, "Zabalj"), row(1, 2, "Cuprija")),
        )
        assertEquals(2, page.blocks.size)
        assertEquals(listOf(listOf("Cacak", "Sabac"), listOf("Zabalj")), page.blocks[0].lines.map { l -> l.words.map { it.text } })
        assertEquals("Cuprija", page.blocks[1].lines.single().words.single().text)
        assertFalse(page.truncated)
    }

    @Test fun `a word with no text or a box that is not a number is dropped and the rest stays`() {
        val page = PageTextTree.build(
            listOf(row(0, 0, null), row(0, 0, "   "), row(0, 0, "Nan", l = Float.NaN), row(0, 0, "Inf", r = Float.POSITIVE_INFINITY), row(0, 0, "Cacak")),
        )
        assertEquals(listOf("Cacak"), page.blocks.single().lines.single().words.map { it.text })
    }

    @Test fun `a block whose words are all dropped is not kept`() {
        val page = PageTextTree.build(listOf(row(0, 0, null), row(1, 1, "Sabac")))
        assertEquals(1, page.blocks.size)
    }

    @Test fun `the corners of a box are put in order`() {
        val word = PageTextTree.build(listOf(row(0, 0, "Cacak", l = 50f, t = 40f, r = 10f, b = 20f))).blocks.single().lines.single().words.single()
        assertEquals(10f, word.left, 0f)
        assertEquals(50f, word.right, 0f)
        assertEquals(20f, word.top, 0f)
        assertEquals(40f, word.bottom, 0f)
    }

    @Test fun `more words than the cap are cut and the page says it was cut`() {
        val rows = List(PageTextTree.MAX_WORDS + 500) { row(it / 10, it / 10, "w$it") }
        val page = PageTextTree.build(rows)
        assertTrue(page.truncated)
        assertTrue(page.blocks.sumOf { b -> b.lines.sumOf { it.words.size } } <= PageTextTree.MAX_WORDS)
    }

    @Test fun `more blocks than the cap are cut`() {
        val rows = List(PageTextTree.MAX_BLOCKS + 200) { row(it, it, "w") }
        val page = PageTextTree.build(rows)
        assertTrue(page.truncated)
        assertTrue(page.blocks.size <= PageTextTree.MAX_BLOCKS)
    }

    @Test fun `more lines than the cap are cut`() {
        val rows = List(PageTextTree.MAX_LINES + 200) { row(it / 3, it, "w") }
        val page = PageTextTree.build(rows)
        assertTrue(page.truncated)
        assertTrue(page.blocks.sumOf { it.lines.size } <= PageTextTree.MAX_LINES)
    }

    @Test fun `a word is cut to the longest a word may be`() {
        val word = PageTextTree.build(listOf(row(0, 0, "x".repeat(PageTextTree.MAX_WORD_CHARS * 3)))).blocks.single().lines.single().words.single()
        assertEquals(PageTextTree.MAX_WORD_CHARS, word.text.length)
    }

    // ---- WO-9 round 2 (rq-6ad33d9895b2): bytes counted in UTF-16 units, and a word cut at a letter boundary

    private val mathsA = String(Character.toChars(0x1D400)) // MATHEMATICAL BOLD CAPITAL A: two UTF-16 units

    @Test fun `a letter outside the basic set costs four bytes, so a word of them costs more than the same count of plain letters`() {
        assertEquals(2, mathsA.length)
        val plain = "a".repeat(9)
        val maths = mathsA.repeat(9)
        assertEquals(9 * 2 + PageTextTree.BYTES_PER_WORD_OVERHEAD.toLong(), PageTextTree.bytesOf(plain.length))
        assertEquals(18 * 2 + PageTextTree.BYTES_PER_WORD_OVERHEAD.toLong(), PageTextTree.bytesOf(maths.length))
        // a page of 20,000 words of 9 maths letters (about 1.36 MB by the reviewer's arithmetic) is cut at the budget, not at the word count
        val rows = List(PageTextTree.MAX_WORDS) { PageTextTree.Row(it / 40, it / 8, maths, 0f, 0f, 10f, 10f) }
        val page = PageTextTree.build(rows)
        val words = page.blocks.sumOf { b -> b.lines.sumOf { it.words.size } }
        val bytes = page.blocks.sumOf { b -> b.lines.sumOf { l -> l.words.sumOf { PageTextTree.bytesOf(it.text.length) } } }
        assertTrue(page.truncated)
        assertTrue("cut by the budget ($words words)", words < PageTextTree.MAX_WORDS / 2)
        assertTrue("within the budget ($bytes)", bytes <= PageTextTree.MAX_REPLY_BYTES)
    }

    @Test fun `a long word of supplementary letters is cut between two letters and never in the middle of one`() {
        val long = mathsA.repeat(PageTextTree.MAX_WORD_CHARS) // twice the length in units
        val cut = PageTextTree.cut(long)
        assertEquals(PageTextTree.MAX_WORD_CHARS, cut.length) // 60 letters of 2 units
        assertTrue("no half of a pair at its end", !Character.isHighSurrogate(cut.last()))
        // an odd limit: a word that would be cut in the middle of a pair at unit 120 is cut one unit sooner
        val odd = "a" + mathsA.repeat(PageTextTree.MAX_WORD_CHARS)
        val cutOdd = PageTextTree.cut(odd)
        assertEquals(PageTextTree.MAX_WORD_CHARS - 1, cutOdd.length)
        assertTrue(!Character.isHighSurrogate(cutOdd.last()))
        assertEquals("a short word is as it was", "Cacak", PageTextTree.cut("Cacak"))
        assertEquals("a word of exactly the limit is kept whole", "x".repeat(PageTextTree.MAX_WORD_CHARS), PageTextTree.cut("x".repeat(PageTextTree.MAX_WORD_CHARS)))
    }

    @Test fun `the receiving side holds the byte budget too, whatever the sender did`() {
        val fits = (PageTextTree.MAX_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt()
        val rows = List(fits + 50) { PageTextTree.Row(it / 40, it / 8, "abcdef", 0f, 0f, 10f, 10f) }
        val page = PageTextTree.build(rows)
        assertTrue(page.truncated)
        assertEquals(fits, page.blocks.sumOf { b -> b.lines.sumOf { it.words.size } })
        assertEquals(false, PageTextTree.build(rows.take(fits)).truncated)
    }

    @Test fun `the budget is 128 KB and the second ask has half of it (WO-9 round 3)`() {
        assertEquals(128 * 1024, PageTextTree.MAX_REPLY_BYTES)
        assertEquals(64 * 1024, PageTextTree.RETRY_REPLY_BYTES)
    }

    @Test fun `the budget the app asked for is held, and a larger one than the cap is never taken`() {
        val rows = List(5_000) { PageTextTree.Row(it / 40, it / 8, "abcdef", 0f, 0f, 10f, 10f) }
        val half = PageTextTree.build(rows, PageTextTree.RETRY_REPLY_BYTES)
        assertEquals((PageTextTree.RETRY_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt(), half.blocks.sumOf { b -> b.lines.sumOf { it.words.size } })
        assertTrue(half.truncated)
        val greedy = PageTextTree.build(rows, Int.MAX_VALUE)
        assertEquals("the cap of the engine holds whatever was asked", (PageTextTree.MAX_REPLY_BYTES / PageTextTree.bytesOf(6)).toInt(), greedy.blocks.sumOf { b -> b.lines.sumOf { it.words.size } })
    }
}
