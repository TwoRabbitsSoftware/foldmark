// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import java.util.Locale

/** A run of letters drawn in one font: the font's name in the appearance's resources ([resource], `F1` or `F2`), each letter's glyph number and its advance in em (1.0 = the font size). */
internal class GlyphRun(val resource: String, val glyphs: IntArray, val advancesEm: FloatArray) {
    init {
        require(glyphs.size == advancesEm.size) { "One advance for each glyph" }
    }

    val widthEm: Float get() = advancesEm.sum()
}

/** What [SignatureLayout.layOut] decided: the appearance stream's content, and the size the letters are drawn at, in points. */
internal class LaidOutSignature(val content: String, val fontSizePt: Float, val widthPt: Float)

/**
 * The layout of a typed signature (F-55, WO-22), pure logic so it is tested without the engine: **one line, centred in the box, as large as the box allows** and never larger than 70% of its height,
 * the same shape at every size (a resize of the box scales it, it never stretches it). MuPDF's own FreeText drawing would use its built-in font (spike-engine A3), so the engine writes the appearance
 * stream itself: the letters are glyph numbers in hex (the fonts are embedded with an Identity encoding), each run in its font, in the colour [rgb]. The box's own origin is its lower-left corner (an
 * appearance stream's space, y upwards).
 */
internal object SignatureLayout {
    /** The share of the box's height the letters may use (the handwriting fonts have tall loops above and below the line). */
    private const val MAX_HEIGHT_SHARE = 0.7f

    /** The room kept free at both ends of the line, in points: a flourish at the end of a letter is drawn a little past its advance. */
    private const val SIDE_PT = 2f

    fun layOut(runs: List<GlyphRun>, boxWidthPt: Float, boxHeightPt: Float, rgb: FloatArray): LaidOutSignature {
        require(runs.isNotEmpty() && runs.all { it.glyphs.isNotEmpty() }) { "There is nothing to draw" }
        require(boxWidthPt > 0f && boxHeightPt > 0f) { "The box has a size" }
        val widthEm = runs.sumOf { it.widthEm.toDouble() }.toFloat().coerceAtLeast(0.01f)
        val available = (boxWidthPt - 2f * SIDE_PT).coerceAtLeast(boxWidthPt * 0.5f)
        val size = minOf(boxHeightPt * MAX_HEIGHT_SHARE, available / widthEm).coerceAtLeast(0.5f)
        val width = widthEm * size
        val x = (boxWidthPt - width) / 2f
        val baseline = boxHeightPt / 2f - 0.28f * size // the line sits so that the letters' middle (about 0.28 em above the baseline) is the box's middle
        val out = StringBuilder()
        out.append("q\n")
        out.append(number(rgb[0])).append(' ').append(number(rgb[1])).append(' ').append(number(rgb[2])).append(" rg\n")
        out.append("BT\n")
        out.append(number(x)).append(' ').append(number(baseline)).append(" Td\n")
        for (run in runs) {
            out.append('/').append(run.resource).append(' ').append(number(size)).append(" Tf\n")
            out.append('<')
            for (g in run.glyphs) out.append(String.format(Locale.ROOT, "%04X", g and 0xFFFF))
            out.append("> Tj\n")
        }
        out.append("ET\nQ\n")
        return LaidOutSignature(out.toString(), size, width)
    }

    private fun number(v: Float): String = String.format(Locale.ROOT, "%.3f", v)
}
