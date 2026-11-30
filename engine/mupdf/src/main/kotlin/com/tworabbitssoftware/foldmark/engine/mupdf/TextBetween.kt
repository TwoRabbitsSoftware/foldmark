// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

/** A letter's place in the lines of a page: its line and its index in that line. */
internal data class GlyphPosition(val line: Int, val index: Int) : Comparable<GlyphPosition> {
    override fun compareTo(other: GlyphPosition): Int = if (line != other.line) line.compareTo(other.line) else index.compareTo(other.index)
}

/** The text of one page's part of a selection and the shapes that cover it (four corners per quad, 8 floats, one quad per line). */
internal class SelectionSlice(val text: String, val quads: List<FloatArray>)

/**
 * The text between two points (F-31), on the lines of one page at a time. Pure logic over the letters [WordSelection] reads, so it is tested without the engine.
 *
 * [locate] finds the letter a point is on, or the nearest one; [slice] cuts the text and the shapes between two letters (or from the start of the page, or to its end, for the
 * pages in the middle of a selection that runs over several). The lines of a page are separated by a line break in the text: it is the text as it stands on the page.
 */
internal object TextBetween {
    /**
     * The letter at (x, y), or the nearest: a letter whose shape holds the point; failing that the line the point is on (or the nearest line above or below it) and in it
     * the letter nearest by its middle. Null for a page with no letters.
     */
    fun locate(lines: List<List<Glyph>>, x: Float, y: Float): GlyphPosition? {
        var best: GlyphPosition? = null
        var bestDistance = Float.MAX_VALUE
        for ((li, line) in lines.withIndex()) {
            if (line.isEmpty()) continue
            val inside = line.indexOfFirst { it.contains(x, y) }
            if (inside >= 0) return GlyphPosition(li, inside)
            val top = line.minOf { minOf(it.corners[1], it.corners[3], it.corners[5], it.corners[7]) }
            val bottom = line.maxOf { maxOf(it.corners[1], it.corners[3], it.corners[5], it.corners[7]) }
            // how far the point is from the line's band: nothing when it is level with it
            val vertical = when {
                y < top -> top - y
                y > bottom -> y - bottom
                else -> 0f
            }
            val (index, horizontal) = nearestIn(line, x)
            // the line the point is level with wins over a nearer line above or below; among them the nearest wins
            val distance = vertical * 1000f + horizontal
            if (distance < bestDistance) {
                bestDistance = distance
                best = GlyphPosition(li, index)
            }
        }
        return best
    }

    /** The letter of [line] whose middle is nearest to [x], and how far. */
    private fun nearestIn(line: List<Glyph>, x: Float): Pair<Int, Float> {
        var index = 0
        var distance = Float.MAX_VALUE
        for ((i, glyph) in line.withIndex()) {
            val middle = (glyph.corners[0] + glyph.corners[2] + glyph.corners[4] + glyph.corners[6]) / 4f
            val d = kotlin.math.abs(middle - x)
            if (d < distance) {
                distance = d
                index = i
            }
        }
        return index to distance
    }

    /**
     * The text and shapes from [start] to [end], both letters included. A null [start] is the start of the page; a null [end] is its end. The two must be in order
     * ([start] before [end]); the caller puts them in order.
     */
    fun slice(lines: List<List<Glyph>>, start: GlyphPosition?, end: GlyphPosition?): SelectionSlice {
        val first = start?.line ?: 0
        val last = end?.line ?: (lines.size - 1)
        val text = StringBuilder()
        val quads = ArrayList<FloatArray>()
        for (li in first..last) {
            if (li !in lines.indices) continue
            val line = lines[li]
            if (line.isEmpty()) continue
            var a = if (start != null && li == start.line) start.index else 0
            var b = if (end != null && li == end.line) end.index else line.size - 1
            a = a.coerceIn(0, line.size - 1)
            b = b.coerceIn(0, line.size - 1)
            if (b < a) continue
            // white space at the ends of a line's part is no part of the selection
            while (a < b && isSpace(line[a].codePoint)) a++
            while (b > a && isSpace(line[b].codePoint)) b--
            if (isSpace(line[a].codePoint)) continue
            if (text.isNotEmpty()) text.append('\n')
            for (g in a..b) text.appendCodePoint(line[g].codePoint)
            quads += LineQuad.of(line, a, b)
        }
        return SelectionSlice(text.toString(), quads)
    }

    private fun isSpace(codePoint: Int): Boolean = Character.isWhitespace(codePoint) || codePoint == 0xA0 || codePoint == 0x202F || codePoint == 0
}
