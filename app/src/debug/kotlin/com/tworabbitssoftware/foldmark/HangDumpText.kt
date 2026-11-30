// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

/**
 * The text of a hang dump (`FOLDMARK-HANG`, see `HangDump` in the instrumented tests), made so that Android's log does not cut it. **The dump used to be ONE message with every thread**: the log cuts a
 * message at about 4 KB, so in a 300-second hang of the Settings tests (2026-11-27) the dump ended after ten threads and the main thread, the one that matters, was not in it. Now the main thread comes
 * first and the text is written in pieces under the limit ([pieces]).
 */
object HangDumpText {
    /** One thread: its name, its state and its stack, as the dump shows it. */
    class ThreadStack(val name: String, val state: String, val frames: List<String>) {
        fun text(): String = "$name ($state)\n" + frames.joinToString("") { "    at $it\n" }
    }

    /** The most bytes of one piece (the log's limit is about 4,000 for a message, tag and header included). */
    const val PIECE_LIMIT_BYTES = 3_000

    /** Every thread's text, the thread called [mainName] first (the order of the others is kept). */
    fun render(threads: List<ThreadStack>, mainName: String = "main"): String =
        (threads.filter { it.name == mainName } + threads.filter { it.name != mainName }).joinToString("") { it.text() }

    /**
     * [text] cut into consecutive pieces of at most [limitBytes] bytes of UTF-8 (so that the pieces together are exactly [text]: no line is lost). A piece ends at a line end when it can; a line longer than a
     * piece is cut inside it, never in the middle of a letter.
     */
    fun pieces(text: String, limitBytes: Int = PIECE_LIMIT_BYTES): List<String> {
        require(limitBytes >= 8) { "a piece must hold at least one letter" }
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = start
            var bytes = 0
            var lastLineEnd = -1
            while (end < text.length) {
                val cp = text.codePointAt(end)
                val width = when {
                    cp < 0x80 -> 1
                    cp < 0x800 -> 2
                    cp < 0x10000 -> 3
                    else -> 4
                }
                if (bytes + width > limitBytes) break
                bytes += width
                end += Character.charCount(cp)
                if (cp == '\n'.code) lastLineEnd = end
            }
            // a piece that does not reach the end of the text stops at the last line end it holds, when it holds one
            if (end < text.length && lastLineEnd > start) end = lastLineEnd
            out += text.substring(start, end)
            start = end
        }
        return out
    }
}
