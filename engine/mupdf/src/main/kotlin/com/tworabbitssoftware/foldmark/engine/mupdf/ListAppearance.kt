// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * **What another PDF app paints for a list box's picks** (known issue K3). MuPDF's appearance of a list box writes the options from the first one down and marks none; Acrobat shades the picked rows. This reads
 * where MuPDF put the rows and shades the picked ones in Acrobat's colour, behind the text. **No text is moved**: a list that has to be scrolled to its picks is drawn by MuPDF from the first row to show ([topFor]
 * says which; the caller makes MuPDF draw from there).
 *
 * MuPDF writes the text in one of two ways, and both are read:
 * - with a simple font (every option can be written in it): `2 68 Td`, then for each row `0 -12.276 Td` and its text, every option; the page's y goes up;
 * - with a composite font (an option has a letter such as č, ć or đ): the box is turned upside down, `1 0 0 -1 2 11.9 Tm`, the first row's text there, then `0 -13.2 Td` before each next row; y goes down; **only the
 *   rows that fit the box are written**.
 */
internal object ListAppearance {
    /** The picked rows' shade, as Acrobat writes it. */
    private const val SHADE = "0.600006 0.756866 0.854904 rg"

    private const val NUM = """(-?[0-9]*\.?[0-9]+)"""
    private val MOVE = Regex("""^$NUM $NUM Td$""")
    private val MATRIX = Regex("""^$NUM $NUM $NUM $NUM $NUM $NUM Tm$""")
    private val FONT = Regex("""^/\S+ $NUM Tf$""")

    /** Where the rows stand, in the box's own space: the first row's baseline, the way to the next row (1 or -1) and a row's height. */
    private class Rows(val first: Float, val down: Float, val height: Float)

    /**
     * The index of the option the list must begin at for the picks at [places] to be seen (the /TI the field then needs): 0 when they all fit from the first. It is scrolled only as far as it must be, and never past the
     * first pick. [content] is MuPDF's stream (read as ISO-8859-1, so every byte stays as it was), [height] its box. Null when the stream is not as MuPDF writes a list box.
     */
    fun topFor(content: String, height: Float, places: List<Int>): Int? {
        val rows = rowsOf(content) ?: return null
        if (places.isEmpty()) return null
        val shown = floor((height - 2f) / rows.height).toInt().coerceAtLeast(1)
        return if (places.max() < shown) 0 else minOf(places.min(), places.max() - shown + 1).coerceAtLeast(0)
    }

    /**
     * [content] with the rows [picked] shaded, behind the text; [picked] counts from the first row drawn, and what lies before it is left out. [width] is the box's. Null when the stream is not as MuPDF writes a list box
     * (then it is left as it is).
     */
    fun shade(content: String, width: Float, picked: List<Int>): String? {
        val rows = rowsOf(content) ?: return null
        if (picked.isEmpty()) return null
        val shade = picked.filter { it >= 0 }.joinToString("") { index ->
            // the shade reaches a quarter row below the row's baseline and three quarters above it
            val baseline = rows.first + rows.down * rows.height * index
            val low = if (rows.down < 0f) baseline - rows.height / 4f else baseline - rows.height * 3f / 4f
            "1 ${number(low)} ${number(width - 2f)} ${number(rows.height)} re\nf\n"
        }
        val begin = content.indexOf("BT\n")
        return content.substring(0, begin) + "q\n$SHADE\n" + shade + "Q\n" + content.substring(begin)
    }

    /** Follows the text's position from `BT` to `ET` and notes where each row's text is shown. Null when it is not a list's. */
    private fun rowsOf(content: String): Rows? {
        var at = content.indexOf("BT\n")
        if (at < 0) return null
        var y = 0f
        var scale = 1f // the text matrix's y scale: -1 where the box is turned upside down
        var size = 0f
        var positions = 0
        var turned = false
        val baselines = ArrayList<Float>()
        while (at < content.length) {
            val end = content.indexOf('\n', at).let { if (it < 0) content.length else it }
            val line = content.substring(at, end)
            val matrix = MATRIX.matchEntire(line)
            val move = MOVE.matchEntire(line)
            if (matrix != null) {
                if (positions == 0) turned = true
                scale = matrix.groupValues[4].toFloatOrNull() ?: return null
                y = matrix.groupValues[6].toFloatOrNull() ?: return null
                positions++
            } else if (move != null) {
                y += scale * (move.groupValues[2].toFloatOrNull() ?: return null)
                positions++
            }
            FONT.matchEntire(line)?.let { size = it.groupValues[1].toFloatOrNull() ?: size }
            if ((line.endsWith("Tj") || line.endsWith("TJ")) && (baselines.isEmpty() || abs(baselines.last() - y) > 0.01f)) baselines += y
            if (line == "ET") break
            at = end + 1
        }
        // a plain list always places the text and then steps to each row; one line of text with one position is another field's
        if (baselines.isEmpty() || (!turned && positions < 2)) return null
        val rowHeight = if (baselines.size > 1) abs(baselines[1] - baselines[0]) else size * LINE
        return if (rowHeight <= 0f) null else Rows(baselines.first(), if (scale < 0f) 1f else -1f, rowHeight)
    }

    /** A line of text is this much of its font size, for a list of one row, which has no step to read. */
    private const val LINE = 1.116f

    private fun number(value: Float): String = String.format(Locale.US, "%.3f", value)
}
