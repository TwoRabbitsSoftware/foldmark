// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import java.text.Normalizer
import java.util.Locale

/** A match as the search found it, before it crosses the process boundary: its shapes (four corners per quad, 8 floats) and the words around it for the results list. */
internal class RawHit(val quads: List<FloatArray>, val before: String, val match: String, val after: String)

/** What [TextSearch.search] found on one page. */
internal class SearchOutcome(val hits: List<RawHit>, val hadText: Boolean, val truncated: Boolean)

/**
 * Finds a query in the lines of one page (F-30). Pure logic over the same letters [WordSelection] reads, so it is tested without the engine.
 *
 * **One path for every option.** MuPDF's own search has flags for case and accents but none for whole words, so the folding and the matching are done here for all of them,
 * and a phone's MuPDF version cannot change what is found. Both the page and the query are folded the same way: lower case (unless [matchCase]), the letter and its accents
 * taken apart and the accents dropped (so "Cafe", "café" and "CAFÉ" find each other), compatibility forms spelled out (the ligature "ﬁ" is "fi"), and every run of white space,
 * a line break included, is one space. A phrase can therefore run over a line break.
 *
 * Hits do not overlap: the search goes on after the end of a match. A hit's quads are one per line the match touches.
 */
internal object TextSearch {
    /** The most letters of one page the search reads (a hostile page cannot keep the engine busy for ever); more than this and the outcome says it was cut short. */
    const val MAX_GLYPHS = 300_000

    /** About how many characters of the page's own spelling are kept on each side of a match for the results list. */
    const val SNIPPET_CHARS = 28

    fun search(lines: List<List<Glyph>>, query: String, matchCase: Boolean, wholeWords: Boolean, maxHits: Int): SearchOutcome {
        val needle = foldQuery(query, matchCase)

        // The flow of the page: one folded unit at a time, each pointing back at the letter it came from.
        val glyphs = ArrayList<Glyph>()
        val glyphLine = ArrayList<Int>()
        val units = StringBuilder()
        val unitGlyph = ArrayList<Int>()
        var hadText = false
        var truncated = false
        lines@ for ((lineIndex, line) in lines.withIndex()) {
            for (glyph in line) {
                if (glyphs.size >= MAX_GLYPHS) {
                    truncated = true
                    break@lines
                }
                val g = glyphs.size
                glyphs += glyph
                glyphLine += lineIndex
                if (!isSpace(glyph.codePoint)) hadText = true
                val folded = foldCodePoint(glyph.codePoint, matchCase)
                for (c in folded) {
                    if (isSpace(c.code)) {
                        if (units.isNotEmpty() && units.last() != ' ') addUnit(units, unitGlyph, ' ', g)
                    } else {
                        addUnit(units, unitGlyph, c, g)
                    }
                }
            }
            // the end of a line is a space in the flow
            if (units.isNotEmpty() && units.last() != ' ' && glyphs.isNotEmpty()) addUnit(units, unitGlyph, ' ', glyphs.size - 1)
        }
        if (needle.isEmpty() || !hadText) return SearchOutcome(emptyList(), hadText, truncated)

        val hits = ArrayList<RawHit>()
        var from = 0
        while (true) {
            val at = units.indexOf(needle, from)
            if (at < 0) break
            val end = at + needle.length
            if (wholeWords && !atWordEdges(units, at, end)) {
                from = at + 1
                continue
            }
            if (hits.size >= maxHits) {
                truncated = true
                break
            }
            val first = unitGlyph[at]
            val last = unitGlyph[end - 1]
            hits += RawHit(quadsOf(glyphs, glyphLine, first, last), snippetBefore(glyphs, glyphLine, first), rawText(glyphs, glyphLine, first, last + 1), snippetAfter(glyphs, glyphLine, last + 1))
            from = end
        }
        return SearchOutcome(hits, hadText, truncated)
    }

    /** The query as the page is folded: see the class comment. Empty for a query of nothing but white space. */
    fun foldQuery(query: String, matchCase: Boolean): String {
        val out = StringBuilder()
        var i = 0
        while (i < query.length) {
            val cp = query.codePointAt(i)
            i += Character.charCount(cp)
            for (c in foldCodePoint(cp, matchCase)) {
                if (isSpace(c.code)) {
                    if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                } else {
                    out.append(c)
                }
            }
        }
        while (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1)
        return out.toString()
    }

    /**
     * The letters that NFKD does not take apart into a letter and a mark, folded to the plain letter or letters a person types without them (F-30: "if MuPDF can't fold accents, our code
     * does"): letters with a stroke (đ, ł, ø, ħ, ŧ), the dotless i, the ligatures that are two letters (æ, œ, ß), and the Greek final sigma (ς is σ, so "ΟΔΟΣ" finds "οδος"). Capitals are in
     * the table too, for a search that matches case. "Dj" for "đ" is a spelling habit, not folding, and is not here.
     */
    private val UNDECOMPOSED = mapOf(
        'đ' to "d", 'Đ' to "D", 'ł' to "l", 'Ł' to "L", 'ø' to "o", 'Ø' to "O", 'ħ' to "h", 'Ħ' to "H", 'ŧ' to "t", 'Ŧ' to "T",
        'ı' to "i", 'ς' to "σ", 'ß' to "ss", 'ẞ' to "SS", 'æ' to "ae", 'Æ' to "AE", 'œ' to "oe", 'Œ' to "OE",
    )

    /** One letter as the search compares it: lower case (unless [matchCase]), accents dropped, compatibility forms spelled out. May be empty (a lone accent) or longer than one char (a ligature). */
    fun foldCodePoint(codePoint: Int, matchCase: Boolean): String {
        var s = String(Character.toChars(codePoint))
        if (!matchCase) s = s.lowercase(Locale.ROOT)
        val decomposed = Normalizer.normalize(s, Normalizer.Form.NFKD)
        val out = StringBuilder(decomposed.length)
        var i = 0
        while (i < decomposed.length) {
            val cp = decomposed.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.getType(cp) == Character.NON_SPACING_MARK.toInt()) continue
            val plain = if (cp <= 0xFFFF) UNDECOMPOSED[cp.toChar()] else null
            if (plain != null) out.append(plain) else out.appendCodePoint(cp)
        }
        return out.toString()
    }

    private fun addUnit(units: StringBuilder, unitGlyph: ArrayList<Int>, c: Char, glyph: Int) {
        units.append(c)
        unitGlyph += glyph
    }

    private fun isSpace(codePoint: Int): Boolean = Character.isWhitespace(codePoint) || codePoint == 0xA0 || codePoint == 0x202F || codePoint == 0

    private fun isWordChar(c: Char): Boolean = Character.isLetterOrDigit(c) || c == '_'

    /** A match starts and ends at the edge of a word: a letter or digit next to it, on the side where the query itself has one, is no edge. */
    private fun atWordEdges(units: CharSequence, start: Int, end: Int): Boolean {
        if (isWordChar(units[start]) && start > 0 && isWordChar(units[start - 1])) return false
        if (isWordChar(units[end - 1]) && end < units.length && isWordChar(units[end])) return false
        return true
    }

    /** The shapes of letters [first] to [last], one per line, with the white space at both ends of a line's part left out. */
    private fun quadsOf(glyphs: List<Glyph>, glyphLine: List<Int>, first: Int, last: Int): List<FloatArray> {
        val quads = ArrayList<FloatArray>()
        var g = first
        while (g <= last) {
            val line = glyphLine[g]
            var end = g
            while (end + 1 <= last && glyphLine[end + 1] == line) end++
            var a = g
            var b = end
            while (a < b && isSpace(glyphs[a].codePoint)) a++
            while (b > a && isSpace(glyphs[b].codePoint)) b--
            if (!isSpace(glyphs[a].codePoint)) {
                quads += LineQuad.of(glyphs, a, b)
            }
            g = end + 1
        }
        return quads
    }

    /** The page's own spelling of letters [from] until [to] (not including), white space and line breaks as one space, trimmed. */
    private fun rawText(glyphs: List<Glyph>, glyphLine: List<Int>, from: Int, to: Int): String {
        val sb = StringBuilder()
        for (g in from until to) {
            if (g > from && glyphLine[g] != glyphLine[g - 1] && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            val cp = glyphs[g].codePoint
            if (isSpace(cp)) {
                if (sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            } else {
                sb.appendCodePoint(cp)
            }
        }
        return sb.toString().trim()
    }

    private fun snippetBefore(glyphs: List<Glyph>, glyphLine: List<Int>, first: Int): String {
        val text = rawText(glyphs, glyphLine, maxOf(0, first - SNIPPET_CHARS * 2), first)
        if (text.length <= SNIPPET_CHARS) return text
        val cut = text.substring(text.length - SNIPPET_CHARS)
        val space = cut.indexOf(' ')
        // a word cut in two at the start is dropped, so the snippet starts on a word
        return if (space in 0 until cut.length - 1 && text[text.length - SNIPPET_CHARS - 1] != ' ') cut.substring(space + 1) else cut.trimStart()
    }

    private fun snippetAfter(glyphs: List<Glyph>, glyphLine: List<Int>, from: Int): String {
        val text = rawText(glyphs, glyphLine, from, minOf(glyphs.size, from + SNIPPET_CHARS * 2))
        if (text.length <= SNIPPET_CHARS) return text
        val cut = text.substring(0, SNIPPET_CHARS)
        val space = cut.lastIndexOf(' ')
        return if (space > 0 && text[SNIPPET_CHARS] != ' ') cut.substring(0, space) else cut.trimEnd()
    }
}
