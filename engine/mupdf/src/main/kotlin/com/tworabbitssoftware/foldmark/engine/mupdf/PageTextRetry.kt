// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.PageTextTree

/**
 * How the app asks for a page's text when the reply may not fit the binder (WO-9 round 3, rq-58bd39b4f4ab MAJ-1). The binder's buffer (about 1 MB) is shared by every reply in
 * flight, so even a reply well under it can fail; the engine is then alive and only that reply was lost.
 *
 * The first ask is for [PageTextTree.MAX_REPLY_BYTES]. If the reply of a **live** engine fails, the same page is asked for **once more with half of that**
 * ([PageTextTree.RETRY_REPLY_BYTES]) before the page is given up as "no text, cut short". The page stays usable in both cases (the screen reader is told when text is missing).
 */
internal object PageTextRetry {
    /** The budgets asked for in turn. */
    val budgets: List<Int> = listOf(PageTextTree.MAX_REPLY_BYTES, PageTextTree.RETRY_REPLY_BYTES)

    /**
     * Asks with each budget in turn until [attempt] gives a page. [attempt] returns null when a live engine's reply of that size failed in the binder (and throws for anything
     * else, a death included, which is not retried here). With no answer at all: no text, cut short.
     */
    inline fun read(attempt: (maxBytes: Int) -> PageText?): PageText {
        for (budget in budgets) attempt(budget)?.let { return it }
        return PageText(emptyList(), truncated = true)
    }
}
