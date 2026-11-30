// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

/**
 * The advance widths of a TrueType font file, read from the file's own tables (`head`, `hhea`, `hmtx`, `cmap` format 4 or 12), with no platform code in between: what a font file says a letter is wide, to be
 * compared with what the phone measures when it draws with that file (InterFontTest: which file is drawn).
 */
internal class TtfAdvances(private val data: ByteArray) {
    private fun u16(o: Int) = ((data[o].toInt() and 0xFF) shl 8) or (data[o + 1].toInt() and 0xFF)
    private fun s16(o: Int) = u16(o).toShort().toInt()
    private fun u32(o: Int) = (u16(o).toLong() shl 16) or u16(o + 2).toLong()

    private val tables: Map<String, Int> = (0 until u16(4)).associate { i ->
        val record = 12 + 16 * i
        String(data, record, 4, Charsets.ISO_8859_1) to u32(record + 8).toInt()
    }

    private fun table(tag: String) = tables[tag] ?: throw IllegalArgumentException("the font has no '$tag' table")

    val unitsPerEm: Int = u16(table("head") + 18)
    private val hmtx = table("hmtx")
    private val numberOfHMetrics = u16(table("hhea") + 34)

    /** The cmap subtable to use: where it begins and its format (12 when there is one, else 4). */
    private val cmap: Pair<Int, Int> = run {
        val cmapOffset = table("cmap")
        var best: Pair<Int, Int>? = null
        for (i in 0 until u16(cmapOffset + 2)) {
            val record = cmapOffset + 4 + 8 * i
            val platform = u16(record)
            val encoding = u16(record + 2)
            val start = cmapOffset + u32(record + 4).toInt()
            val format = u16(start)
            if (format in listOf(4, 12) && (platform to encoding) in listOf(3 to 1, 3 to 10, 0 to 3, 0 to 4) && (best == null || format == 12)) best = start to format
        }
        best ?: throw IllegalArgumentException("the font has no Unicode cmap of format 4 or 12")
    }

    private fun glyphOf(codePoint: Int): Int {
        val (o, format) = cmap
        if (format == 12) {
            for (g in 0 until u32(o + 12).toInt()) {
                val group = o + 16 + 12 * g
                val first = u32(group)
                val last = u32(group + 4)
                if (codePoint in first..last) return (u32(group + 8) + codePoint - first).toInt()
            }
            return 0
        }
        val segments = u16(o + 6) / 2
        val ends = o + 14
        val starts = ends + 2 * segments + 2
        val deltas = starts + 2 * segments
        val rangeOffsets = deltas + 2 * segments
        for (i in 0 until segments) {
            if (codePoint <= u16(ends + 2 * i)) {
                if (codePoint < u16(starts + 2 * i)) return 0
                val rangeOffset = u16(rangeOffsets + 2 * i)
                if (rangeOffset == 0) return (codePoint + s16(deltas + 2 * i)) and 0xFFFF
                val glyph = u16(rangeOffsets + 2 * i + rangeOffset + 2 * (codePoint - u16(starts + 2 * i)))
                return if (glyph == 0) 0 else (glyph + s16(deltas + 2 * i)) and 0xFFFF
            }
        }
        return 0
    }

    /** The advance of a letter in font units (0 when the font has no glyph for it). */
    fun advanceUnits(codePoint: Int): Int {
        val glyph = glyphOf(codePoint)
        if (glyph == 0) return 0
        return u16(hmtx + 4 * minOf(glyph, numberOfHMetrics - 1))
    }
}
