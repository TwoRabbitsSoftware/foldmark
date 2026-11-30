// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.engine.api.PageText
import kotlin.math.abs

/** One paragraph of a page's reading order: its text and its box in PDF points from the page's top-left corner. */
class Paragraph(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** One column of a page: the box that holds its paragraphs, in PDF points from the page's top-left corner. */
class ColumnBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    fun contains(x: Float): Boolean = x in left..right
}

/**
 * What [ReadingOrder] makes of a page: the paragraphs in the order TalkBack reads them, and the columns the page was found to have ([columns] is empty when the page has
 * no clear gap and MuPDF's own order was kept; the double tap then has no column to zoom into). [truncated] is true when the page had more text than could be read (the
 * caps of the engine's reply) and what is here is only the first part: a screen reader says so (WO-9 round 2, NIT-2).
 */
class PageReading(val paragraphs: List<Paragraph>, val columns: List<ColumnBox>, val truncated: Boolean = false)

/**
 * Where a double tap on a column should zoom to (WO-9, cycle 26): the zoom (a fraction of fit width) at which the column, with a margin, fills the window's width.
 */
object ColumnZoom {
    /** The margin kept at each side of the column, in PDF points. */
    const val MARGIN_PT = 8f

    /** A column that would be zoomed to less than this many times the current zoom is not worth it (it is nearly as wide as the window already). */
    const val MIN_GAIN = 1.15f

    /** The column that holds the point [x] of the page (PDF points), or the nearest one within a margin of it; null when the page has no columns or the point is far from all. */
    fun under(columns: List<ColumnBox>, x: Float): ColumnBox? =
        columns.firstOrNull { x >= it.left - MARGIN_PT && x <= it.right + MARGIN_PT }

    /**
     * The zoom that makes [column] fill the window, for a page [pageWidthPt] wide, or null when that is not a real gain over the [current] zoom (the double tap then
     * keeps its fixed factor).
     */
    fun zoomFor(column: ColumnBox, pageWidthPt: Float, current: Float): Float? {
        val width = column.width + 2 * MARGIN_PT
        if (!(width > 0f) || !(pageWidthPt > 0f)) return null
        val zoom = pageWidthPt / width
        return if (zoom.isFinite() && zoom >= current * MIN_GAIN) zoom else null
    }
}

/**
 * The page's reading order (08 "Page content"; the P5 column step of spike M0-P2). MuPDF's own order is wrong for a two-column page whose file lists the text line by
 * line across both columns, so the app adds its own step on top of MuPDF's structured text:
 *
 * 1. **Cut** every line wherever two words are more than [GAP_CUT] points apart.
 * 2. **Group** the pieces into columns by their left edge ([COLUMN_TOLERANCE] points), and keep two groups apart only if a vertical **gutter** of [MIN_GUTTER] points
 *    separates them (a first-line indent, a centred title or an indented quote has none, and stays part of its column).
 * 3. **Join** the pieces of a column into paragraphs when the gap between one and the next is under [PARAGRAPH_GAP] of the line height.
 * 4. **Read** the columns left to right.
 * 5. **Keep MuPDF's order when the page has no clear gap** (fewer than two columns): one paragraph per MuPDF block.
 *
 * **Known limit** (the spec says so): a heading that spans the columns, tables, three or more uneven columns and right-to-left text can still come out in the wrong order.
 */
object ReadingOrder {
    const val GAP_CUT = 12f
    const val COLUMN_TOLERANCE = 25f
    const val PARAGRAPH_GAP = 0.8f

    /** The least clear space, in points, between the right edge of one column and the left edge of the next (WO-9 round 2, rq-6ad33d9895b2 MAJ-1). */
    const val MIN_GUTTER = 6f

    /** A run of words on one line with no wide gap inside it. */
    private class Piece(first: String, var left: Float, var top: Float, var right: Float, var bottom: Float) {
        private val words = mutableListOf(first)

        fun add(word: String) {
            words += word
        }

        fun text(): String = words.joinToString(" ")
    }

    fun of(page: PageText?): PageReading {
        if (page == null || page.isEmpty) return PageReading(emptyList(), emptyList(), truncated = page?.truncated == true)
        val pieces = cutIntoPieces(page)
        val columns = groupIntoColumns(pieces)
        if (columns.size < 2) return PageReading(mupdfOrder(page), emptyList(), page.truncated)
        val paragraphs = ArrayList<Paragraph>()
        val boxes = ArrayList<ColumnBox>()
        for ((i, column) in columns.withIndex()) {
            val before = paragraphs.size
            joinIntoParagraphs(column, paragraphs)
            val own = paragraphs.subList(before, paragraphs.size)
            if (own.isEmpty()) continue
            // The box of a column is what lies BESIDE the next column: a piece that reaches across the gutter (a full-width title or footer, which belongs to the left group) is
            // read in this column's order but is not part of its box, or the left column's box would span the right one and a double tap on either would zoom to the page middle
            // (WO-9 round 4, MIN-1 of rq-1e117e367721).
            val nextLeft = columns.getOrNull(i + 1)?.minOf { it.left } ?: Float.POSITIVE_INFINITY
            val beside = column.filter { it.right <= nextLeft }.ifEmpty { column }
            boxes += ColumnBox(beside.minOf { it.left }, beside.minOf { it.top }, beside.maxOf { it.right }, beside.maxOf { it.bottom })
        }
        return PageReading(paragraphs, boxes, page.truncated)
    }

    /** MuPDF's own order: one paragraph per block, its lines joined by a space. */
    private fun mupdfOrder(page: PageText): List<Paragraph> {
        val out = ArrayList<Paragraph>()
        for (block in page.blocks) {
            val words = block.lines.flatMap { it.words }
            if (words.isEmpty()) continue
            out += Paragraph(
                words.joinToString(" ") { it.text },
                words.minOf { it.left }, words.minOf { it.top }, words.maxOf { it.right }, words.maxOf { it.bottom },
            )
        }
        return out
    }

    private fun cutIntoPieces(page: PageText): List<Piece> {
        val pieces = ArrayList<Piece>()
        for (block in page.blocks) for (line in block.lines) {
            var current: Piece? = null
            var lastRight = 0f
            for (word in line.words) {
                val piece = current
                if (piece == null || word.left - lastRight > GAP_CUT) {
                    current = Piece(word.text, word.left, word.top, word.right, word.bottom)
                    pieces += current
                } else {
                    piece.add(word.text)
                    piece.right = maxOf(piece.right, word.right)
                    piece.top = minOf(piece.top, word.top)
                    piece.bottom = maxOf(piece.bottom, word.bottom)
                }
                lastRight = word.right
            }
        }
        return pieces
    }

    /**
     * The pieces of each column, columns left to right. Left edges within [COLUMN_TOLERANCE] of a column's first edge belong to it; a column with a single piece (a stray
     * page number, an indented heading) is not a column: its piece joins the nearest other one. Fewer than two columns left: the page has no clear gap.
     */
    private fun groupIntoColumns(pieces: List<Piece>): List<List<Piece>> {
        if (pieces.isEmpty()) return emptyList()
        val sorted = pieces.sortedBy { it.left }
        val clusters = ArrayList<MutableList<Piece>>()
        for (piece in sorted) {
            val last = clusters.lastOrNull()
            if (last == null || piece.left - last.first().left > COLUMN_TOLERANCE) clusters += mutableListOf(piece) else last += piece
        }
        if (clusters.size < 2) return clusters
        val strays = clusters.filter { it.size < 2 }
        // two groups are columns only when a vertical gutter separates them: the left group ends ([MIN_GUTTER] points) before the right group starts. Groups that run into each
        // other (a first-line indent, a centred title, an indented quote over one column of text) are one column.
        val real = withGutters(clusters.filter { it.size >= 2 })
        if (real.isEmpty()) return emptyList()
        for (stray in strays) {
            val nearest = real.minByOrNull { abs(it.first().left - stray.first().left) } ?: continue
            nearest += stray
        }
        return real.sortedBy { c -> c.minOf { it.left } }
    }

    /** The groups left to right, with each group that has no gutter before it (see [hasGutter]) joined to the previous group. */
    private fun withGutters(groups: List<MutableList<Piece>>): MutableList<MutableList<Piece>> {
        val out = ArrayList<MutableList<Piece>>()
        for (group in groups.sortedBy { g -> g.minOf { it.left } }) {
            val last = out.lastOrNull()
            if (last != null && !hasGutter(last, group)) last += group else out += group
        }
        return out
    }

    /**
     * Whether [group] starts at least [MIN_GUTTER] points to the right of [before], **measured only over the height where [group] has pieces**: of [before], only the pieces that
     * lie beside [group] (overlapping its top and bottom) count. A title or a footer that spans the page belongs to the left group and reaches past the right one, but it is
     * not beside the right column, so it does not hide the gutter (WO-9 round 3, MIN-1). When nothing of [before] is beside [group] (a centred title above the body, a quote between
     * two paragraphs), all of [before] counts, as before.
     */
    private fun hasGutter(before: List<Piece>, group: List<Piece>): Boolean {
        val top = group.minOf { it.top }
        val bottom = group.maxOf { it.bottom }
        val beside = before.filter { it.bottom > top && it.top < bottom }.ifEmpty { before }
        return beside.maxOf { it.right } + MIN_GUTTER <= group.minOf { it.left }
    }

    private fun joinIntoParagraphs(column: List<Piece>, out: MutableList<Paragraph>) {
        val ordered = column.sortedWith(compareBy({ it.top }, { it.left }))
        var text = StringBuilder()
        var left = 0f
        var top = 0f
        var right = 0f
        var bottom = 0f
        var previous: Piece? = null
        fun flush() {
            val t = text.toString().trim().replace(Regex("\\s+"), " ")
            if (t.isNotEmpty()) out += Paragraph(t, left, top, right, bottom)
            text = StringBuilder()
        }
        for (piece in ordered) {
            val height = (piece.bottom - piece.top).coerceAtLeast(1f)
            val prev = previous
            if (prev == null || piece.top - prev.bottom > height * PARAGRAPH_GAP) {
                flush()
                left = piece.left
                top = piece.top
                right = piece.right
                bottom = piece.bottom
                text.append(piece.text())
            } else {
                text.append(' ').append(piece.text())
                left = minOf(left, piece.left)
                right = maxOf(right, piece.right)
                bottom = maxOf(bottom, piece.bottom)
            }
            previous = piece
        }
        flush()
    }
}
