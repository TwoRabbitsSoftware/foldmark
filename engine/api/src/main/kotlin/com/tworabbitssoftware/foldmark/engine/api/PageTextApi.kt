// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.api

/**
 * One word of a page's text with its box, in PDF points from the page's top-left corner as shown (the same space as [TextRange] quads and [PageLink]).
 * **Added in WO-9 (m2f-text-memory), outside the frozen types, with the lead's approval: additions only.**
 */
class TextWord(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float)

/** One line of text: its words in the order MuPDF reads them. */
class TextLine(val words: List<TextWord>)

/** One block of MuPDF's structured text (a paragraph, as MuPDF sees it): its lines in order. */
class TextBlock(val lines: List<TextLine>)

/**
 * The text of one page as MuPDF's structured text gives it: blocks, lines and words with boxes, **in MuPDF's own order**. The app puts its own reading order on top
 * (the column step, 08 "Page content"). Empty ([blocks] empty) for a page with no text, such as a scanned picture.
 *
 * @property truncated true when the page had more text than the caps allow ([PageTextTree.MAX_WORDS], [PageTextTree.MAX_BLOCKS], [PageTextTree.MAX_LINES]) and the
 * rest was left out, so a hostile or huge page cannot overflow the process boundary (about 1 MB per call).
 */
class PageText(val blocks: List<TextBlock>, val truncated: Boolean = false) {
    /** True for a page with no text at all (a scan): the page's node says "scanned image, no text". */
    val isEmpty: Boolean get() = blocks.isEmpty()
}

/** Builds a [PageText] from the flat arrays the engine process sends, and holds the caps. Never throws on odd input. */
object PageTextTree {
    const val MAX_WORDS = 20_000
    const val MAX_LINES = 4_000
    const val MAX_BLOCKS = 1_000
    const val MAX_WORD_CHARS = 120

    /**
     * What one word costs in a reply, besides its letters (2 bytes each): its box (4 floats), its block and line numbers and the parcel's own padding. **The reply of one page
     * is bounded in bytes** ([MAX_REPLY_BYTES]) as well as in counts: 20,000 words of 120 letters would be 5 MB, far over the binder's limit of about 1 MB (the lesson of WO-6
     * round 2, rq-7b6b812bd8a4: a count cap does not bound a reply).
     */
    const val BYTES_PER_WORD_OVERHEAD = 32

    /**
     * The most a page's text may cost in one reply: **128 KB**. The binder's buffer is about 1 MB for the whole process and **every reply in flight shares it** (page texts, outlines,
     * links, the system's own traffic), so a budget near half of it is not safe: 384 KB failed in the binder on Android 10 in 3 of 4 whole-suite runs and the page then had no words
     * (WO-9 round 3, rq-58bd39b4f4ab). 128 KB is about 2,300 dense words of 12 letters, far more than one page's node needs. A dense page of 2,000 words of 6 letters is about
     * 90 KB and fits.
     */
    const val MAX_REPLY_BYTES = 128 * 1024

    /** The budget of the second ask, after a live engine's reply of [MAX_REPLY_BYTES] failed in the binder: half of it. */
    const val RETRY_REPLY_BYTES = MAX_REPLY_BYTES / 2

    /**
     * The cost of a word of [letters] UTF-16 units in a reply (a letter outside the basic set, such as a maths letter or an emoji, is **two** units and so 4 bytes: a page of
     * them costs about 1.4 times a page of plain letters, which is why the budget counts bytes and not letters).
     */
    fun bytesOf(letters: Int): Long = letters.coerceAtMost(MAX_WORD_CHARS) * 2L + BYTES_PER_WORD_OVERHEAD

    /** A word cut to [MAX_WORD_CHARS] UTF-16 units **at a letter boundary**: a long word of supplementary letters is never left with half of a pair at its end. */
    fun cut(word: String): String {
        if (word.length <= MAX_WORD_CHARS) return word
        val halfPair = Character.isHighSurrogate(word[MAX_WORD_CHARS - 1]) && Character.isLowSurrogate(word[MAX_WORD_CHARS])
        return word.substring(0, if (halfPair) MAX_WORD_CHARS - 1 else MAX_WORD_CHARS)
    }

    /** One word as the flat form carries it: [block] and [line] are the numbers of the block and line it belongs to (consecutive words with the same pair are one line). */
    class Row(val block: Int, val line: Int, val text: String?, val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * The page text of [rows], in order. A null or empty list is a page with no text. A word with an empty text, or with a box that is not a finite number, is
     * dropped (its line and block stay if other words are left); the caps are applied here once more, whatever the sender did, and the byte budget is [maxBytes] (the
     * budget the app asked the engine for, never more than [MAX_REPLY_BYTES]).
     */
    fun build(rows: List<Row>?, maxBytes: Int = MAX_REPLY_BYTES): PageText {
        val budget = maxBytes.coerceAtMost(MAX_REPLY_BYTES)
        if (rows.isNullOrEmpty()) return PageText(emptyList())
        val blocks = ArrayList<TextBlock>()
        var lines = ArrayList<TextLine>()
        var words = ArrayList<TextWord>()
        var lineCount = 0
        var wordCount = 0
        var truncated = false
        var bytes = 0L
        var block = Int.MIN_VALUE
        var line = Int.MIN_VALUE
        fun closeLine() {
            if (words.isNotEmpty()) {
                lines += TextLine(words)
                lineCount++
            }
            words = ArrayList()
        }
        fun closeBlock() {
            closeLine()
            if (lines.isNotEmpty()) blocks += TextBlock(lines)
            lines = ArrayList()
        }
        for (row in rows) {
            val text = row.text?.trim().orEmpty()
            if (text.isEmpty() || !(row.left.isFinite() && row.top.isFinite() && row.right.isFinite() && row.bottom.isFinite())) continue
            if (row.block != block) {
                closeBlock()
                block = row.block
                line = row.line
            } else if (row.line != line) {
                closeLine()
                line = row.line
            }
            if (wordCount >= MAX_WORDS || lineCount >= MAX_LINES || blocks.size >= MAX_BLOCKS || bytes + bytesOf(text.length) > budget) {
                truncated = true
                break
            }
            bytes += bytesOf(text.length)
            words += TextWord(cut(text),minOf(row.left, row.right), minOf(row.top, row.bottom), maxOf(row.left, row.right), maxOf(row.top, row.bottom))
            wordCount++
        }
        closeBlock()
        return PageText(blocks, truncated)
    }
}
