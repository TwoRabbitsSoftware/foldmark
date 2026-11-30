// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.PageSearch
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** WO-15: the session searches page by page as a flow, a new query cancels the old one, and it says when the whole document has no text. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionSearchTest {
    private fun TestScope.session(engine: FakeEngine) = DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10)

    private fun hit(page: Int, index: Int) = SearchHit(page, index, listOf(Quad(1f, 1f, 2f, 1f, 1f, 2f, 2f, 2f)), "before", "Nis", "after")

    @Test fun `the hits come page by page with the progress, and the last update says it is finished`() = runTest {
        val engine = FakeEngine(pages = 3)
        engine.searchByPage[0] = PageSearch(listOf(hit(0, 0), hit(0, 1)), hadText = true)
        engine.searchByPage[2] = PageSearch(listOf(hit(2, 0)), hadText = true)
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val updates = s.search("nis").toList()
        assertEquals(3, updates.size)
        assertEquals(listOf(2, 0, 1), updates.map { it.hits.size })
        assertEquals(listOf(1, 2, 3), updates.map { it.pagesSearched })
        assertTrue(updates.all { it.pageCount == 3 })
        assertEquals(listOf(false, false, true), updates.map { it.finished })
        assertTrue(updates.last().anyText)
        assertFalse(updates.last().cutShort)
        s.close()
    }

    @Test fun `the first page's hits arrive before the last page is searched`() = runTest {
        val engine = FakeEngine(pages = 1000)
        engine.searchByPage[0] = PageSearch(listOf(hit(0, 0)), hadText = true)
        val s = session(engine)
        s.open(FakeFile(pages = 1000), null)
        val first = s.search("nis").first()
        assertEquals(1, first.hits.size)
        assertFalse(first.finished)
        assertEquals("only the first page was asked for when its hits were delivered", listOf(0), engine.searchedPages)
        s.close()
    }

    @Test fun `a new query cancels the old one and no page is read after the old collection stopped`() = runTest {
        val engine = FakeEngine(pages = 1000)
        val s = session(engine)
        s.open(FakeFile(pages = 1000), null)
        var seen = 0
        val old = launch {
            s.search("nis").collect {
                seen++
                // the newer query arrives: the old collection is cancelled (collectLatest does exactly this)
                if (it.pagesSearched == 5) cancel()
            }
        }
        old.join()
        assertEquals("collected up to the update that cancelled it", 5, seen)
        assertEquals("and the engine was asked for no page after that one", (0 until 5).toList(), engine.searchedPages)
        s.close()
    }

    @Test fun `a document with no text at all says so on its last update`() = runTest {
        val engine = FakeEngine(pages = 3)
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val updates = s.search("nis").toList()
        assertTrue(updates.last().finished)
        assertFalse("no page had text", updates.last().anyText)
        assertTrue(updates.all { it.hits.isEmpty() })
        s.close()
    }

    @Test fun `one page with text makes the document searchable even when nothing was found`() = runTest {
        val engine = FakeEngine(pages = 3)
        engine.searchByPage[1] = PageSearch(emptyList(), hadText = true)
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        assertTrue(s.search("zzz").toList().last().anyText)
        s.close()
    }

    @Test fun `a blank query finishes at once with nothing and asks the engine nothing`() = runTest {
        val engine = FakeEngine(pages = 3)
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val updates = s.search("   ").toList()
        assertEquals(1, updates.size)
        assertTrue(updates.single().finished && updates.single().hits.isEmpty())
        assertTrue(engine.searchedPages.isEmpty())
        s.close()
    }

    @Test fun `a page the engine cannot search is left out and the search says it was cut short, then goes on`() = runTest {
        val engine = FakeEngine(pages = 3)
        engine.searchFailures[1] = IOException("the reply failed")
        engine.searchByPage[2] = PageSearch(listOf(hit(2, 0)), hadText = true)
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val updates = s.search("nis").toList()
        assertEquals(3, updates.size)
        assertTrue(updates.last().cutShort)
        assertEquals(1, updates.last().hits.size)
        assertTrue("the document was not reloaded for a failed page", s.state.value is SessionState.Open)
        s.close()
    }

    @Test fun `after three pages in a row that cannot be searched the search ends, cut short`() = runTest {
        val engine = FakeEngine(pages = 50)
        for (p in 0 until 50) engine.searchFailures[p] = IOException("no")
        val s = session(engine)
        s.open(FakeFile(pages = 50), null)
        val updates = s.search("nis").toList()
        assertTrue(updates.last().finished && updates.last().cutShort)
        assertEquals(DocumentSession.MAX_FAILED_PAGES_IN_A_ROW, updates.last().pagesSearched)
        s.close()
    }

    @Test fun `a page that has more hits than the engine sends says it was cut short`() = runTest {
        val engine = FakeEngine(pages = 1)
        engine.searchByPage[0] = PageSearch(listOf(hit(0, 0)), hadText = true, truncated = true)
        val s = session(engine)
        s.open(FakeFile(pages = 1), null)
        assertTrue(s.search("nis").toList().last().cutShort)
        s.close()
    }

    @Test fun `an engine that cannot search finds nothing, and says the document has no text`() = runTest {
        val engine = FakeEngine(pages = 2)
        engine.canSearch = false
        val s = session(engine)
        s.open(FakeFile(pages = 2), null)
        val last = s.search("nis", SearchOptions(matchCase = true)).toList().last()
        assertFalse(last.anyText)
        assertTrue(last.hits.isEmpty())
        s.close()
    }

    @Test fun `an engine that dies during a page reloads once and the page is searched again`() = runTest {
        val engine = FakeEngine(pages = 2)
        engine.searchByPage[0] = PageSearch(listOf(hit(0, 0)), hadText = true)
        var died = false
        engine.onSearch = { page ->
            if (page == 0 && !died) {
                died = true
                engine.searchFailures[0] = EngineDiedException()
            } else if (page == 0) {
                engine.searchFailures.remove(0)
            }
        }
        val s = session(engine)
        s.open(FakeFile(pages = 2), null)
        val updates = s.search("nis").toList()
        assertEquals(2, updates.size)
        assertTrue(updates.last().finished)
        s.close()
    }

    @Test fun `copy is allowed unless the engine says the author forbade it, and an engine that cannot say allows it`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 2), null)
        assertTrue(s.copyAllowed())
        engine.copyAllowedAnswer = false
        assertFalse(s.copyAllowed())
        engine.copyAllowedAnswer = null
        assertTrue(s.copyAllowed())
        s.close()
    }

    @Test fun `the text between two points is what the engine gives, and empty for an engine that cannot`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 2), null)
        val quad = Quad(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        engine.selectionAnswer = TextSelection("Nis\nSabac", listOf(TextRange(0, "Nis", listOf(quad)), TextRange(1, "Sabac", listOf(quad))))
        val got = s.textBetween(TextPoint(0, 1f, 1f), TextPoint(1, 2f, 2f))
        assertEquals("Nis\nSabac", got.text)
        assertEquals(listOf(0, 1), got.parts.map { it.page })
        engine.selectionAnswer = null
        assertTrue(s.textBetween(TextPoint(0, 1f, 1f), TextPoint(1, 2f, 2f)).isEmpty)
        s.close()
    }
}
