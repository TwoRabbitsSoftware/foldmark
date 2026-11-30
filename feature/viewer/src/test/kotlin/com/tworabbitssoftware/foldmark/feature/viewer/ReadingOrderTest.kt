// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.TextBlock
import com.tworabbitssoftware.foldmark.engine.api.TextLine
import com.tworabbitssoftware.foldmark.engine.api.TextWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-9 M2f: the column step (P5, spike M0-P2). The pages are the four of the P5 test file, written as the words MuPDF would give. */
class ReadingOrderTest {
    /** A line of text from [x] at [y] (the top of the line, 10 pt high): words 5 pt per letter wide with a 3 pt space between them. */
    private fun line(x: Float, y: Float, text: String): TextLine {
        var cursor = x
        val words = text.split(' ').map { w ->
            val word = TextWord(w, cursor, y, cursor + 5f * w.length, y + 10f)
            cursor += 5f * w.length + 3f
            word
        }
        return TextLine(words)
    }

    /** A block of lines of one paragraph, 14 pt apart. */
    private fun block(x: Float, y: Float, vararg lines: String) = TextBlock(lines.mapIndexed { i, t -> line(x, y + i * 14f, t) })

    private val left = listOf(
        listOf("Cacak one begins the left column and", "continues on a second line of text."),
        listOf("Cacak two is the second paragraph of", "the left column with two lines."),
        listOf("Cacak three closes the left column and", "ends here."),
    )
    private val right = listOf(
        listOf("Sabac one begins the right column and", "continues on a second line of text."),
        listOf("Sabac two is the second paragraph of", "the right column with two lines."),
        listOf("Sabac three closes the right column and", "ends here."),
    )

    /** Paragraphs of a column as MuPDF blocks, 28 pt per line pair plus a 14 pt gap between paragraphs. */
    private fun columnBlocks(x: Float, paragraphs: List<List<String>>): List<TextBlock> {
        var y = 50f
        return paragraphs.map { p ->
            val b = block(x, y, *p.toTypedArray())
            y += p.size * 14f + 14f
            b
        }
    }

    private fun texts(reading: PageReading) = reading.paragraphs.map { it.text }

    // ---- page 1: one column

    @Test fun `a one column page keeps MuPDF's order, one paragraph per block, and has no columns to zoom into`() {
        val page = PageText(columnBlocks(72f, listOf(listOf("Single one is the first paragraph", "and it has two lines."), listOf("Single two is the second."), listOf("Single three is the last."))))
        val reading = ReadingOrder.of(page)
        assertEquals(listOf("Single one is the first paragraph and it has two lines.", "Single two is the second.", "Single three is the last."), texts(reading))
        assertTrue(reading.columns.isEmpty())
    }

    // ---- page 2: two columns, listed column by column

    @Test fun `two columns listed column by column are read left column then right column`() {
        val page = PageText(columnBlocks(50f, left) + columnBlocks(330f, right))
        val reading = ReadingOrder.of(page)
        assertEquals(
            listOf(
                "Cacak one begins the left column and continues on a second line of text.",
                "Cacak two is the second paragraph of the left column with two lines.",
                "Cacak three closes the left column and ends here.",
                "Sabac one begins the right column and continues on a second line of text.",
                "Sabac two is the second paragraph of the right column with two lines.",
                "Sabac three closes the right column and ends here.",
            ),
            texts(reading),
        )
        assertEquals(2, reading.columns.size)
    }

    // ---- page 3: two columns, listed line by line across (MuPDF's raw order is wrong here)

    @Test fun `two columns listed line by line across are read column by column, never a line of one joined to a line of the other`() {
        // MuPDF gives one block per row: the left line and the right line of the same height together, row after row
        val rows = ArrayList<TextBlock>()
        var y = 50f
        val flatLeft = left.flatMap { it + "" }.dropLast(1)
        val flatRight = right.flatMap { it + "" }.dropLast(1)
        for (k in flatLeft.indices) {
            val l = flatLeft[k]
            val r = flatRight[k]
            val lines = mutableListOf<TextLine>()
            if (l.isNotEmpty()) lines += line(50f, y, l)
            if (r.isNotEmpty()) lines += line(330f, y, r)
            if (lines.isNotEmpty()) rows += TextBlock(lines)
            y += 14f
        }
        val reading = ReadingOrder.of(PageText(rows))
        assertEquals(
            listOf(
                "Cacak one begins the left column and continues on a second line of text.",
                "Cacak two is the second paragraph of the left column with two lines.",
                "Cacak three closes the left column and ends here.",
                "Sabac one begins the right column and continues on a second line of text.",
                "Sabac two is the second paragraph of the right column with two lines.",
                "Sabac three closes the right column and ends here.",
            ),
            texts(reading),
        )
    }

    // ---- page 4: a picture, no text

    @Test fun `a page whose text was cut short says so, with its paragraphs, with no paragraphs, and as columns`() {
        val one = listOf(TextBlock(listOf(line(72f, 50f, "Cacak line one"))))
        assertTrue("one column", ReadingOrder.of(PageText(one, truncated = true)).truncated)
        assertTrue("nothing readable", ReadingOrder.of(PageText(emptyList(), truncated = true)).truncated)
        assertTrue("two columns", ReadingOrder.of(PageText(columnBlocks(50f, left) + columnBlocks(330f, right), truncated = true)).truncated)
        assertTrue("a whole page is not marked", !ReadingOrder.of(PageText(one)).truncated)
        assertTrue("and neither is a page with no text", !ReadingOrder.of(PageText(emptyList())).truncated && !ReadingOrder.of(null).truncated)
    }

    @Test fun `a page with no text has no paragraphs`() {
        assertEquals(0, ReadingOrder.of(PageText(emptyList())).paragraphs.size)
        assertEquals(0, ReadingOrder.of(null).paragraphs.size)
    }

    // ---- the rules, one by one

    @Test fun `a gap of 12 points or less is not a cut and a wider one is`() {
        // two words 12 pt apart stay in one piece; 13 pt apart they are two pieces, which with a second line like it makes two columns
        fun twoLines(gap: Float): PageText {
            fun row(y: Float) = TextLine(listOf(TextWord("Alpha", 50f, y, 75f, y + 10f), TextWord("Beta", 75f + gap, y, 95f + gap, y + 10f)))
            return PageText(listOf(TextBlock(listOf(row(50f), row(64f)))))
        }
        assertTrue("12 pt: one piece per line, no columns", ReadingOrder.of(twoLines(12f)).columns.isEmpty())
        assertEquals("13 pt: two columns", 2, ReadingOrder.of(twoLines(13f)).columns.size)
    }

    @Test fun `left edges within 25 points are one column, 26 points apart are two when a gutter separates them`() {
        // the middle column is narrow ("Zz" is 10 pt wide, so it ends at 310): the lines 26 pt from it start at 326, past a 6 pt gutter
        fun page(offset: Float): PageText {
            val rows = (0 until 3).map { i ->
                TextBlock(listOf(line(50f, 50f + i * 14f, "Cacak line"), line(300f, 50f + i * 14f, "Zz"), line(300f + offset, 120f + i * 14f, "Sabac more")))
            }
            return PageText(rows)
        }
        assertEquals("25 pt: the indented lines stay in the column", 2, ReadingOrder.of(page(25f)).columns.size)
        // 26 pt apart the indented lines make a column of their own, and with 3 pieces it is a real third column
        assertEquals(3, ReadingOrder.of(page(26f)).columns.size)
    }

    // ---- WO-9 round 2, MAJ-1 (rq-6ad33d9895b2): a gutter separates columns; indents, centred titles and quotes over one column are not columns

    private val bodyLines = listOf(
        "line and goes on in the second line and ends in the third line.",
        "Another paragraph runs on in the same way for its three lines.",
        "A last paragraph of the page closes with its own three lines.",
    )

    /** A paragraph of three lines as one MuPDF block: the first line starts at [firstX], the other two at [x]. */
    private fun paragraph(firstX: Float, x: Float, y: Float, name: String, rest: String) = TextBlock(
        listOf(
            line(firstX, y, "$name one starts here with its first words of the paragraph"),
            line(x, y + 14f, rest),
            line(x, y + 28f, "and so it ends in the third line of this paragraph."),
        ),
    )

    private fun indentedPage(indent: Float) = PageText(
        listOf(
            paragraph(72f + indent, 72f, 50f, "Cacak", bodyLines[0]),
            paragraph(72f + indent, 72f, 110f, "Sabac", bodyLines[1]),
            paragraph(72f + indent, 72f, 170f, "Zabalj", bodyLines[2]),
        ),
    )

    private fun mupdfOrderOf(page: PageText) = page.blocks.map { b -> b.lines.joinToString(" ") { l -> l.words.joinToString(" ") { it.text } } }

    @Test fun `a first line indent of 36 points (Word's default) is one column read in MuPDF's order`() {
        val page = indentedPage(36f)
        val reading = ReadingOrder.of(page)
        assertTrue("no columns", reading.columns.isEmpty())
        assertEquals(mupdfOrderOf(page), texts(reading))
    }

    @Test fun `a first line indent of 18 points is one column too`() {
        val page = indentedPage(18f)
        val reading = ReadingOrder.of(page)
        assertTrue(reading.columns.isEmpty())
        assertEquals(mupdfOrderOf(page), texts(reading))
    }

    @Test fun `a centred two line title over one column is read before the body`() {
        val title = TextBlock(listOf(line(200f, 50f, "Cuprija Report"), line(215f, 64f, "Durdevdan Edition")))
        val body = columnBlocks(72f, listOf(listOf("Cacak one is the first paragraph of the body and it runs on", "into its second line before it ends."), listOf("Sabac two is the second paragraph of the body and it runs on", "into its second line as well.")))
            .map { b -> TextBlock(b.lines.map { l -> TextLine(l.words.map { w -> TextWord(w.text, w.left, w.top + 40f, w.right, w.bottom + 40f) }) }) }
        val page = PageText(listOf(title) + body)
        val reading = ReadingOrder.of(page)
        assertTrue("no columns", reading.columns.isEmpty())
        assertEquals("Cuprija Report Durdevdan Edition", texts(reading).first())
        assertEquals(mupdfOrderOf(page), texts(reading))
    }

    @Test fun `a block quote indented 40 points between two paragraphs stays between them`() {
        val before = TextBlock(listOf(line(72f, 50f, "Cacak one is the first paragraph of the page and it runs on"), line(72f, 64f, "into a second line before it ends.")))
        val quote = TextBlock(listOf(line(112f, 90f, "A quote from the Sabac book is set in from the left edge"), line(112f, 104f, "and it takes two lines of its own."), line(112f, 118f, "Its third line is here too.")))
        val after = TextBlock(listOf(line(72f, 144f, "Zabalj two is the paragraph after the quote and it runs on"), line(72f, 158f, "into a second line before it ends.")))
        val page = PageText(listOf(before, quote, after))
        val reading = ReadingOrder.of(page)
        assertTrue("no columns", reading.columns.isEmpty())
        assertEquals(mupdfOrderOf(page), texts(reading))
    }

    @Test fun `two columns with a gutter of 6 points are columns and with less they are one`() {
        fun page(gutter: Float): PageText {
            // "Cacak line" is 5 * 5 + 3 + 4 * 5 = 48 pt wide: the left column's lines end at 98, and the right column starts [gutter] points after that
            fun col(x: Float) = (0 until 3).map { i -> TextBlock(listOf(line(x, 50f + i * 14f, "Cacak line"))) }
            return PageText(col(50f) + col(98f + gutter))
        }
        assertEquals("6 pt gutter: two columns", 2, ReadingOrder.of(page(6f)).columns.size)
        assertTrue("5 pt: no gutter", ReadingOrder.of(page(5f)).columns.isEmpty())
    }

    /** Two columns listed line by line across (one MuPDF block per row), a gutter of [gutter] points, from [firstRow] down: the left lines end at 103, the right ones start after the gutter. */
    private fun acrossRows(gutter: Float, firstRow: Float): List<TextBlock> {
        val leftLines = listOf("Cacak one", "Cacak two", "Cacak three")
        val rightLines = listOf("Sabac one", "Sabac two", "Sabac three")
        return leftLines.indices.map { k -> TextBlock(listOf(line(50f, firstRow + k * 14f, leftLines[k]), line(103f + gutter, firstRow + k * 14f, rightLines[k]))) }
    }

    @Test fun `two columns listed across with a 20 point gutter under a full width two line title are still two columns (MIN-1)`() {
        // the reviewer's page: the title's lines start at the left column's edge and reach past the right column, so before this step they hid the gutter
        val title = TextBlock(listOf(line(50f, 50f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak"), line(50f, 64f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak")))
        val page = PageText(listOf(title) + acrossRows(20f, 100f))
        val reading = ReadingOrder.of(page)
        assertEquals(2, reading.columns.size)
        assertEquals(
            listOf(
                "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak",
                "Cacak one Cacak two Cacak three",
                "Sabac one Sabac two Sabac three",
            ),
            texts(reading),
        )
    }

    @Test fun `a double tap on either column under a full width title zooms to the tapped column, not to the page middle (WO-9 round 4, MIN-1 of rq-1e117e367721)`() {
        // the page of the test above: the title's lines start at the left column's edge (50) and reach past the right column; the left lines end at 103, the right ones are 123 to 176
        val title = TextBlock(listOf(line(50f, 50f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak"), line(50f, 64f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak")))
        val reading = ReadingOrder.of(PageText(listOf(title) + acrossRows(20f, 100f)))
        assertEquals(2, reading.columns.size)
        val (leftBox, rightBox) = reading.columns
        assertEquals("the left column's box ends where its own lines end, not where the title ends", 103f, leftBox.right, 0.01f)
        assertEquals(50f, leftBox.left, 0.01f)
        assertEquals(123f, rightBox.left, 0.01f)
        assertEquals(176f, rightBox.right, 0.01f)
        // the tap on the left column and on the right column each find their own box
        assertEquals(leftBox, ColumnZoom.under(reading.columns, 80f))
        assertEquals(rightBox, ColumnZoom.under(reading.columns, 150f))
        // and each zooms to its own column (a column of 53 points with the margins is 69 wide on a 612 pt page: far more than the 2.4 times of the page middle)
        val zoomLeft = ColumnZoom.zoomFor(leftBox, 612f, 1f)
        val zoomRight = ColumnZoom.zoomFor(rightBox, 612f, 1f)
        assertTrue("left column zoom $zoomLeft", zoomLeft != null && zoomLeft > 5f)
        assertTrue("right column zoom $zoomRight", zoomRight != null && zoomRight > 5f)
    }

    @Test fun `a full width footer under two columns does not hide the gutter either, and a gutter of 5 points under a title is still no gutter`() {
        val footer = TextBlock(listOf(line(50f, 200f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac"), line(50f, 214f, "Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak")))
        assertEquals(2, ReadingOrder.of(PageText(acrossRows(20f, 100f) + footer)).columns.size)
        val title = TextBlock(listOf(line(50f, 50f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak"), line(50f, 64f, "Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak Ruma Sabac Zabalj Cacak")))
        assertTrue("5 pt is no gutter even under a title", ReadingOrder.of(PageText(listOf(title) + acrossRows(5f, 100f))).columns.isEmpty())
    }

    @Test fun `lines join into a paragraph when the gap is under 0,8 of the line height and split when it is wider`() {
        fun column(gap: Float): PageText {
            val x2 = 330f
            fun col(x: Float, name: String) = listOf(
                TextBlock(listOf(line(x, 50f, "$name first"))),
                TextBlock(listOf(line(x, 60f + gap, "$name second"))),
            )
            return PageText(col(50f, "Cacak") + col(x2, "Sabac"))
        }
        // lines are 10 pt high: the gap between the first line's bottom (60) and the second's top (60 + gap) is gap
        assertEquals(2, ReadingOrder.of(column(7.9f)).paragraphs.size) // joined: one paragraph per column
        assertEquals(4, ReadingOrder.of(column(8.1f)).paragraphs.size) // split: two per column
    }

    @Test fun `a page with no clear gap keeps MuPDF's order even when it is not top to bottom`() {
        // three blocks in an odd order, all starting at the same left edge: no gap, so the order given is the order kept
        val page = PageText(
            listOf(
                TextBlock(listOf(line(72f, 300f, "Cuprija third"))),
                TextBlock(listOf(line(72f, 50f, "Cacak first"))),
                TextBlock(listOf(line(72f, 150f, "Sabac second"))),
            ),
        )
        assertEquals(listOf("Cuprija third", "Cacak first", "Sabac second"), texts(ReadingOrder.of(page)))
    }

    @Test fun `a single stray piece, such as a page number off to the side, is not a column`() {
        val body = (0 until 4).map { i -> TextBlock(listOf(line(72f, 50f + i * 14f, "Zabalj body line"))) }
        val number = TextBlock(listOf(line(400f, 700f, "12")))
        val reading = ReadingOrder.of(PageText(body + number))
        assertTrue("one column plus a stray piece is a page with no clear gap", reading.columns.isEmpty())
        assertEquals(5, reading.paragraphs.size)
    }

    @Test fun `the columns have boxes that hold their paragraphs, left to right`() {
        val reading = ReadingOrder.of(PageText(columnBlocks(50f, left) + columnBlocks(330f, right)))
        val (a, b) = reading.columns
        assertTrue(a.left < b.left)
        assertTrue("the first column's box ends before the second begins", a.right < b.left)
        assertTrue(a.contains(60f) && !a.contains(340f))
    }

    @Test fun `words in the wrong places do not break it`() {
        // a box that is upside down, and a page of one word
        val odd = PageText(listOf(TextBlock(listOf(TextLine(listOf(TextWord("Cacak", 90f, 40f, 50f, 20f)))))))
        assertEquals(listOf("Cacak"), texts(ReadingOrder.of(odd)))
    }

    // ---- the double tap into a column (cycle 26)

    private val twoColumns = listOf(ColumnBox(50f, 50f, 300f, 600f), ColumnBox(330f, 50f, 580f, 600f))

    @Test fun `the column under a point is the one that holds it, within a small margin`() {
        assertEquals(twoColumns[0], ColumnZoom.under(twoColumns, 100f))
        assertEquals(twoColumns[1], ColumnZoom.under(twoColumns, 400f))
        assertEquals("a point just outside a column still finds it", twoColumns[0], ColumnZoom.under(twoColumns, 306f))
        assertEquals("in the gap between the columns, nothing", null, ColumnZoom.under(twoColumns, 315f))
        assertEquals(null, ColumnZoom.under(emptyList(), 100f))
    }

    @Test fun `the zoom that makes a column fill the window is the page width over the column width with its margins`() {
        // a 612 pt page, a 250 pt column: 612 / (250 + 16)
        assertEquals(612f / 266f, ColumnZoom.zoomFor(twoColumns[0], 612f, 1f)!!, 0.001f)
    }

    @Test fun `a column that is nearly as wide as the window is not worth zooming into`() {
        assertEquals(null, ColumnZoom.zoomFor(ColumnBox(20f, 0f, 590f, 100f), 612f, 1f))
        // and when the page is already zoomed to about that much
        assertEquals(null, ColumnZoom.zoomFor(twoColumns[0], 612f, 2.2f))
    }
}
