// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

/**
 * Which letters a font file has (F-55: "the app checks every letter of the name against each style"): the Unicode code points that its character map ([cmap]) gives a glyph, found by reading the
 * font file itself. **Own code, no platform call**: `Paint.hasGlyph` also asks the phone's fallback fonts, so it would say yes for a letter the bundled font lacks, and the PDF would draw it in another
 * font (or not at all). Formats 4 and 12 of the table are read (the formats of the four bundled fonts), for the Unicode and Windows Unicode encodings.
 *
 * A file that is not a font, or whose table does not read, has **no letters at all** (never an exception): every letter is then "missing", the safe side.
 */
class FontCoverage private constructor(private val codePoints: Set<Int>) {
    fun has(codePoint: Int): Boolean = codePoint in codePoints

    /** How many code points the font has (a test and a size check; not a user number). */
    val size: Int get() = codePoints.size

    companion object {
        val NONE = FontCoverage(emptySet())

        fun parse(font: ByteArray): FontCoverage = try {
            FontCoverage(read(font))
        } catch (_: RuntimeException) {
            NONE
        }

        private fun u16(d: ByteArray, at: Int): Int = ((d[at].toInt() and 0xFF) shl 8) or (d[at + 1].toInt() and 0xFF)

        private fun s16(d: ByteArray, at: Int): Int = u16(d, at).toShort().toInt()

        private fun u32(d: ByteArray, at: Int): Long = (u16(d, at).toLong() shl 16) or u16(d, at + 2).toLong()

        private fun read(d: ByteArray): Set<Int> {
            if (d.size < 12) return emptySet()
            val tag = u32(d, 0)
            // 00 01 00 00 (TrueType outlines), "OTTO" (CFF outlines), "true"
            if (tag != 0x00010000L && tag != 0x4F54544FL && tag != 0x74727565L) return emptySet()
            val tables = u16(d, 4)
            var cmapAt = -1
            for (i in 0 until tables) {
                val record = 12 + 16 * i
                if (record + 16 > d.size) return emptySet()
                if (d[record] == 'c'.code.toByte() && d[record + 1] == 'm'.code.toByte() && d[record + 2] == 'a'.code.toByte() && d[record + 3] == 'p'.code.toByte()) cmapAt = u32(d, record + 8).toInt()
            }
            if (cmapAt < 0 || cmapAt + 4 > d.size) return emptySet()
            val subtables = u16(d, cmapAt + 2)
            val out = HashSet<Int>()
            for (i in 0 until subtables) {
                val record = cmapAt + 4 + 8 * i
                if (record + 8 > d.size) break
                val platform = u16(d, record)
                val encoding = u16(d, record + 2)
                val unicode = platform == 0 || (platform == 3 && (encoding == 1 || encoding == 10))
                if (!unicode) continue
                val at = cmapAt + u32(d, record + 4).toInt()
                if (at < 0 || at + 2 > d.size) continue
                when (u16(d, at)) {
                    4 -> format4(d, at, out)
                    12 -> format12(d, at, out)
                }
            }
            return out
        }

        private fun format4(d: ByteArray, at: Int, out: MutableSet<Int>) {
            val segmentsX2 = u16(d, at + 6)
            val segments = segmentsX2 / 2
            val ends = at + 14
            val starts = ends + segmentsX2 + 2
            val deltas = starts + segmentsX2
            val offsets = deltas + segmentsX2
            if (offsets + segmentsX2 > d.size) return
            for (s in 0 until segments) {
                val end = u16(d, ends + 2 * s)
                val start = u16(d, starts + 2 * s)
                val delta = s16(d, deltas + 2 * s)
                val rangeOffset = u16(d, offsets + 2 * s)
                if (start > end) continue
                for (c in start..end) {
                    if (c == 0xFFFF) continue
                    val glyph = if (rangeOffset == 0) {
                        (c + delta) and 0xFFFF
                    } else {
                        val glyphAt = offsets + 2 * s + rangeOffset + 2 * (c - start)
                        if (glyphAt + 2 > d.size) 0 else u16(d, glyphAt).let { if (it == 0) 0 else (it + delta) and 0xFFFF }
                    }
                    if (glyph != 0) out += c
                }
            }
        }

        private fun format12(d: ByteArray, at: Int, out: MutableSet<Int>) {
            val groups = u32(d, at + 12).toInt()
            for (g in 0 until groups) {
                val record = at + 16 + 12 * g
                if (record + 12 > d.size) return
                val start = u32(d, record)
                val end = u32(d, record + 4)
                val glyph = u32(d, record + 8)
                if (end < start || end - start > 0x10FFFF) continue
                for (c in start..end) if (glyph + (c - start) != 0L) out += c.toInt()
            }
        }
    }
}
