// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.PageTextTree
import com.tworabbitssoftware.foldmark.engine.api.TextBlock
import com.tworabbitssoftware.foldmark.engine.api.TextLine
import com.tworabbitssoftware.foldmark.engine.api.TextWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-9 round 3 (rq-58bd39b4f4ab MAJ-1): a page's text is asked for once more with half the budget when a live engine's reply did not cross the binder. */
class PageTextRetryTest {
    private fun page(vararg words: String) = PageText(listOf(TextBlock(listOf(TextLine(words.mapIndexed { i, w -> TextWord(w, i * 10f, 0f, i * 10f + 8f, 10f) })))))

    @Test fun `the budgets are 128 KB and then half of it`() {
        assertEquals(listOf(128 * 1024, 64 * 1024), PageTextRetry.budgets)
    }

    @Test fun `an answer at the first budget is the answer and nothing is asked twice`() {
        val asked = ArrayList<Int>()
        val answer = page("Cacak")
        val got = PageTextRetry.read { budget -> asked += budget; answer }
        assertSame(answer, got)
        assertEquals(listOf(PageTextTree.MAX_REPLY_BYTES), asked)
    }

    @Test fun `a reply that failed in the binder is asked for once more with half the budget, and that answer is used`() {
        val asked = ArrayList<Int>()
        val answer = page("Sabac")
        val got = PageTextRetry.read { budget -> asked += budget; if (budget == PageTextTree.MAX_REPLY_BYTES) null else answer }
        assertSame(answer, got)
        assertEquals(listOf(PageTextTree.MAX_REPLY_BYTES, PageTextTree.RETRY_REPLY_BYTES), asked)
    }

    @Test fun `when the smaller reply fails too the page has no text and is cut short, after two asks and no more`() {
        val asked = ArrayList<Int>()
        val got = PageTextRetry.read { budget -> asked += budget; null }
        assertTrue(got.isEmpty)
        assertTrue(got.truncated)
        assertEquals(2, asked.size)
    }

    @Test fun `a failure that is not a failed reply, a death for one, is not retried`() {
        var asks = 0
        try {
            PageTextRetry.read { asks++; throw IllegalStateException("the engine died") }
            throw AssertionError("the failure was swallowed")
        } catch (e: IllegalStateException) {
            assertEquals("the engine died", e.message)
        }
        assertEquals(1, asks)
    }
}
