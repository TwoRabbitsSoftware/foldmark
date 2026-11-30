// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

/** One letter of a line as the engine read it: its Unicode code point and its four corners (upper-left, upper-right, lower-left, lower-right: x, y each). */
internal class Glyph(val codePoint: Int, val corners: FloatArray) {
    init {
        require(corners.size == 8) { "A glyph has four corners" }
    }

    fun contains(x: Float, y: Float): Boolean {
        val xs = floatArrayOf(corners[0], corners[2], corners[4], corners[6])
        val ys = floatArrayOf(corners[1], corners[3], corners[5], corners[7])
        return x >= xs.min() && x <= xs.max() && y >= ys.min() && y <= ys.max()
    }
}

/** The word found under a point: its text and the four corners of the shape that covers it (upper-left, upper-right, lower-left, lower-right). */
internal class WordHit(val text: String, val corners: FloatArray)

/**
 * Finds the word under a point in the lines of a page. Pure logic, so it is tested without the engine.
 *
 * A word is a run of letters, digits, combining marks, apostrophes and underscores inside one line; spaces and other punctuation end it. A point on a
 * space, or outside every letter, finds nothing. The shape is [LineQuad]'s: a rectangle along the word, from the first letter's left edge to the last letter's right edge, as tall as the tallest letter.
 */
internal object WordSelection {
    fun wordAt(lines: List<List<Glyph>>, x: Float, y: Float): WordHit? {
        for (line in lines) {
            val hit = line.indexOfFirst { it.contains(x, y) }
            if (hit < 0) continue
            if (!isWordPart(line[hit].codePoint)) return null
            var first = hit
            var last = hit
            while (first > 0 && isWordPart(line[first - 1].codePoint)) first--
            while (last < line.size - 1 && isWordPart(line[last + 1].codePoint)) last++
            val text = StringBuilder()
            for (i in first..last) text.appendCodePoint(line[i].codePoint)
            return WordHit(text.toString(), LineQuad.of(line, first, last))
        }
        return null
    }

    private fun isWordPart(codePoint: Int): Boolean =
        Character.isLetterOrDigit(codePoint) ||
            Character.getType(codePoint).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() } ||
            codePoint == '\''.code || codePoint == 0x2019 || codePoint == '_'.code
}
