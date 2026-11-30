// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.engine.api.PageTextTree

/** One letter as the engine read it, with no MuPDF object in it, so the mapping below is tested without the native library. */
internal class RawChar(val codePoint: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

internal class RawLine(val chars: List<RawChar>?)

internal class RawBlock(val lines: List<RawLine>?)

/** The page text flattened for the engine boundary: one entry per word in each array. */
internal class FlatPageText(val blocks: IntArray, val lines: IntArray, val texts: Array<String>, val bounds: FloatArray, val truncated: Boolean)

/**
 * The page's structured text, from what MuPDF returned to what crosses the process boundary. **Null-safe in one place** (MuPDF can return null for the blocks, the
 * lines or the characters of a page with none: that is an empty page, not a failure) and **bounded in counts, in bytes and in time**: a hostile or huge page must not
 * overflow the binder's transaction limit (about 1 MB) nor keep the engine busy past its deadline (a page at the old caps took 13 to 23 s, WO-9 round 2, rq-6ad33d9895b2
 * MAJ-2), so the number of words, lines and blocks, the **bytes** of the reply, the letters of one word, the letters read at all and the **time** spent reading are capped
 * ([PageTextTree] holds the same caps for the receiving side).
 */
internal object PageTextMapping {
    /** The most letters read from a page; past it the rest of the page is left out. */
    const val MAX_CHARS = 120_000

    /**
     * How long the engine **reads the letters** of one page's text (from the first letter, not from loading the page) before it stops and marks the page cut short. Well under
     * the call's 10 s deadline (which kills the engine process), so a dense page costs a couple of seconds and never a restart. It is two seconds and not one because one
     * second was seen to be spent on a loaded emulator before a single word was read (WO-9 round 2, the Android 10 whole suite): the page read 0 words and said it was cut short.
     * An idle phone reads 100,000 letters in 0.3 s.
     */
    const val TIME_BUDGET_NANOS = 2_000_000_000L

    /** Splits the lines of [blocks] into words at spaces, in MuPDF's order. A null [blocks] is a page with no text. */
    fun flatten(
        blocks: List<RawBlock>?,
        budgetNanos: Long = Long.MAX_VALUE,
        clock: () -> Long = System::nanoTime,
        maxBytes: Int = PageTextTree.MAX_REPLY_BYTES,
    ): FlatPageText {
        val builder = PageTextBuilder(budgetNanos, clock, maxBytes)
        outer@ for (block in blocks ?: emptyList()) {
            if (!builder.beginBlock()) break
            for (line in block.lines ?: emptyList()) {
                if (!builder.beginLine()) break@outer
                for (ch in line.chars ?: emptyList()) {
                    if (!builder.addChar(ch.codePoint, ch.left, ch.top, ch.right, ch.bottom)) break@outer
                }
                if (!builder.endLine()) break@outer
            }
        }
        return builder.result()
    }
}

/**
 * Builds the flat page text **one letter at a time**, so the engine can stop reading the moment a cap or the time budget is reached (MuPDF's structured text is walked
 * with a callback that stops by exception; reading all of a dense page into objects first is what took more than ten seconds). Every call returns **false when
 * reading must stop**; the page is then marked cut short ([result]'s `truncated`) and what was read so far is kept.
 *
 * Caps: [PageTextTree.MAX_BLOCKS], [PageTextTree.MAX_LINES], [PageTextTree.MAX_WORDS], [PageTextTree.MAX_REPLY_BYTES] (128 KB, or less when the app asks for less; a running estimate: 2 bytes a UTF-16 unit and
 * [PageTextTree.BYTES_PER_WORD_OVERHEAD] a word), [PageTextMapping.MAX_CHARS] letters, and [budgetNanos] of time (looked at every [TIME_CHECK_EVERY] letters).
 */
internal class PageTextBuilder(
    private val budgetNanos: Long = Long.MAX_VALUE,
    private val clock: () -> Long = System::nanoTime,
    /** The byte budget of this reply, as the app asked for it in the call (never more than [PageTextTree.MAX_REPLY_BYTES]). */
    maxBytes: Int = PageTextTree.MAX_REPLY_BYTES,
) {
    private val maxBytes = maxBytes.coerceIn(0, PageTextTree.MAX_REPLY_BYTES)
    private var started = 0L
    private var running = false
    private val blockIds = ArrayList<Int>()
    private val lineIds = ArrayList<Int>()
    private val texts = ArrayList<String>()
    private val bounds = ArrayList<Float>()
    private var truncated = false
    private var bytes = 0L
    private var chars = 0
    private var blockNumber = -1
    private var lineNumber = 0
    private var word = StringBuilder()
    private var l = 0f
    private var t = 0f
    private var r = 0f
    private var b = 0f

    /** Why reading stopped (null when it did not), for the log: which cap or the time. */
    var stopReason: String? = null
        private set

    /** A line for the log: why reading stopped and how far it had come. */
    fun describe(): String =
        "stopped by ${stopReason ?: "nothing"} after $chars letters, ${texts.size} words, $bytes bytes, block $blockNumber, line $lineNumber, ${if (running) (clock() - started) / 1_000_000 else 0} ms"

    /** A new block begins. */
    fun beginBlock(): Boolean {
        blockNumber++
        return if (blockNumber >= PageTextTree.MAX_BLOCKS) stop("the block cap") else true
    }

    /** A new line begins (in the current block). */
    fun beginLine(): Boolean {
        lineNumber++
        return if (lineNumber > PageTextTree.MAX_LINES) stop("the line cap") else true
    }

    /** One letter of the current line, with its box. */
    fun addChar(codePoint: Int, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        // the time is counted from the first letter: loading the page and making MuPDF's text structure are not part of the budget (they can take long on a loaded device)
        if (!running) {
            running = true
            started = clock()
        }
        if (++chars > PageTextMapping.MAX_CHARS) {
            endWord()
            return stop("the letter cap")
        }
        if (chars % TIME_CHECK_EVERY == 0 && clock() - started > budgetNanos) {
            endWord()
            return stop("the time budget")
        }
        if (codePoint == ' '.code || codePoint == 0xA0 || Character.isWhitespace(codePoint)) return endWord()
        if (!(left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite())) return true
        if (word.isEmpty()) {
            l = left
            t = top
            r = right
            b = bottom
        } else {
            l = minOf(l, left)
            t = minOf(t, top)
            r = maxOf(r, right)
            b = maxOf(b, bottom)
        }
        word.appendCodePoint(codePoint)
        return true
    }

    /** The current line ends. */
    fun endLine(): Boolean = endWord()

    /** What was read, in the flat form of the engine boundary. */
    fun result(): FlatPageText = FlatPageText(blockIds.toIntArray(), lineIds.toIntArray(), texts.toTypedArray(), bounds.toFloatArray(), truncated)

    private fun stop(reason: String): Boolean {
        truncated = true
        if (stopReason == null) stopReason = reason
        return false
    }

    private fun endWord(): Boolean {
        if (word.isEmpty()) return true
        val length = word.length // UTF-16 units: a letter outside the basic set is two of them
        if (texts.size >= PageTextTree.MAX_WORDS || bytes + PageTextTree.bytesOf(length) > maxBytes) {
            word = StringBuilder()
            return stop(if (texts.size >= PageTextTree.MAX_WORDS) "the word cap" else "the byte budget")
        }
        bytes += PageTextTree.bytesOf(length)
        blockIds += blockNumber
        lineIds += lineNumber
        texts += PageTextTree.cut(word.toString())
        bounds += l
        bounds += t
        bounds += r
        bounds += b
        word = StringBuilder()
        return true
    }

    companion object {
        /** The clock is read once in this many letters (reading it for every letter would cost more than the letter). */
        const val TIME_CHECK_EVERY = 64
    }
}
