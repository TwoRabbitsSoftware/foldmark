// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.api

import com.tworabbitssoftware.foldmark.core.model.SearchHit

/**
 * The hits of one search on one page, and whether the page had text at all, so the session can say "This document has no searchable text" only when **no** page had any
 * (a page with no text gives no hits and is no failure). **Added in WO-15 (m3a-search-engine); additions only.**
 *
 * @property hits the hits in reading order, at most [MAX_HITS_PER_PAGE].
 * @property hadText true when the page has at least one letter (a scanned picture has none).
 * @property truncated true when the page had more hits than [MAX_HITS_PER_PAGE], or more text than the engine reads for one search, or the reply had to be cut to fit the
 * process boundary: the hits that are here are right, but there may be more.
 */
class PageSearch(val hits: List<SearchHit>, val hadText: Boolean, val truncated: Boolean = false) {
    companion object {
        /** The most hits the engine sends for one page: a hostile page ("a" on a page of nothing but "a") cannot overflow the process boundary (about 1 MB per call, shared by every reply in flight). */
        const val MAX_HITS_PER_PAGE = 300

        /** A page that says nothing and has no text. */
        val NONE = PageSearch(emptyList(), hadText = false)
    }
}

/** A point on a page, in PDF points from the page's top-left corner as shown: where a selection handle is, or a finger. **Added in WO-15.** */
data class TextPoint(val page: Int, val x: Float, val y: Float)

/**
 * The text between two points (F-31), possibly over several pages. **Added in WO-15.**
 *
 * @property text the plain text, the lines of a page separated by a line break and the pages by a line break too. Exactly what Copy puts on the clipboard.
 * @property parts one entry per page the text touches, in page order: the page, that page's own text and the shapes that cover it (one quad per line), for drawing the selection.
 * @property truncated true when the selection was longer than the engine reads in one call ([MAX_PAGES], [MAX_BYTES]) and only the first part is here.
 */
class TextSelection(val text: String, val parts: List<TextRange>, val truncated: Boolean = false) {
    /** True when there is no text between the points (both on empty space, for example). */
    val isEmpty: Boolean get() = text.isEmpty()

    companion object {
        /** The most pages one call reads. */
        const val MAX_PAGES = 50

        /** The most text and shapes one call sends, by the engine's own estimate (2 bytes a UTF-16 unit and 32 a shape), under the process boundary's shared buffer. */
        const val MAX_BYTES = 128 * 1024

        val EMPTY = TextSelection("", emptyList())
    }
}
