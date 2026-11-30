// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.session.SearchUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** S-04's logic (F-30): the first match is current and centred, typing waits, a new query cancels the old search, "No results" does not move the view, and a search that is cut off is not a result. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchModelTest {
    private val quad = Quad(1f, 1f, 2f, 1f, 1f, 2f, 2f, 2f)
    private fun hit(page: Int, index: Int) = SearchHit(page, index, listOf(quad), "before", "rent", "after")

    private class Run(val query: String, val options: SearchOptions)

    private val runs = ArrayList<Run>()
    private val wentTo = ArrayList<SearchHit>()
    private val remembered = ArrayList<String>()

    private fun TestScope.model(searcher: (String, SearchOptions) -> Flow<SearchUpdate>) = SearchModel(
        scope = this, search = { q, o -> runs += Run(q, o); searcher(q, o) }, goTo = { wentTo += it }, remember = { remembered += it }, debounceMillis = 300,
    )

    private fun update(hits: List<SearchHit>, done: Int, of: Int, anyText: Boolean = true, cutShort: Boolean = false) =
        SearchUpdate(hits, pagesSearched = done, pageCount = of, finished = done == of, anyText = anyText, cutShort = cutShort)

    /** A search that finds 3 hits on page 0 and 1 hit on page 2 of 3 pages. */
    private fun found(@Suppress("UNUSED_PARAMETER") q: String, @Suppress("UNUSED_PARAMETER") o: SearchOptions): Flow<SearchUpdate> = flow {
        emit(update(listOf(hit(0, 0), hit(0, 1), hit(0, 2)), 1, 3))
        emit(update(emptyList(), 2, 3))
        emit(update(listOf(hit(2, 0)), 3, 3))
    }

    @Test fun `the first match is the current one and is brought to the centre, and the count says one of all`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        assertEquals(SearchView.Results, m.state.view)
        assertEquals(4, m.state.hits.size)
        assertEquals(0, m.state.current)
        assertEquals("the first match is centred, once", listOf(hit(0, 0)), wentTo)
        assertFalse(m.state.searching)
        assertEquals(3, m.state.pagesSearched)
    }

    @Test fun `a closed search takes no words, so a late text event from the keyboard does not start a search`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        m.stop()
        m.accepting = false // what closing S-04 does
        m.setQuery("rent") // the input method commits its composing text as the box goes away
        m.setOptions(SearchOptions(matchCase = true, wholeWords = false))
        m.submit()
        advanceUntilIdle()
        assertEquals("nothing was searched again", 1, runs.size)
        assertEquals("the words stay empty", "", m.state.query)
        assertEquals(SearchView.BeforeTyping, m.state.view)
        m.accepting = true // opening S-04 again
        m.setQuery("rent")
        advanceUntilIdle()
        assertEquals(2, runs.size)
    }

    @Test fun `typing waits a little and only the last words are searched`() = runTest {
        val m = model(::found)
        m.setQuery("r")
        advanceTimeBy(100)
        m.setQuery("re")
        advanceTimeBy(100)
        m.setQuery("rent")
        advanceTimeBy(299)
        assertTrue("nothing is searched while the person is still typing", runs.isEmpty())
        assertEquals(SearchView.Searching, m.state.view)
        advanceUntilIdle()
        assertEquals(listOf("rent"), runs.map { it.query })
    }

    @Test fun `a new query cancels the old search`() = runTest {
        var cancelled = false
        val m = model { q, _ ->
            if (q == "old") flow {
                emit(update(listOf(hit(0, 0)), 1, 5))
                try {
                    awaitCancellation()
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            } else found(q, SearchOptions())
        }
        m.setQuery("old")
        advanceUntilIdle()
        assertEquals(1, m.state.hits.size)
        assertEquals(SearchView.Results, m.state.view)
        m.setQuery("new")
        advanceUntilIdle()
        assertTrue("the old search was cancelled", cancelled)
        assertEquals("only the new search's matches are shown", 4, m.state.hits.size)
    }

    @Test fun `no results is said and the view does not move`() = runTest {
        val m = model { _, _ -> flow { emit(update(emptyList(), 3, 3)) } }
        m.setQuery("zzz")
        advanceUntilIdle()
        assertEquals(SearchView.NoResults, m.state.view)
        assertTrue("the view does not move for no results", wentTo.isEmpty())
        assertTrue("and nothing is remembered", remembered.isEmpty())
    }

    @Test fun `a document with no text at all says it has no searchable text`() = runTest {
        val m = model { _, _ -> flow { emit(update(emptyList(), 2, 2, anyText = false)) } }
        m.setQuery("rent")
        advanceUntilIdle()
        assertEquals(SearchView.NoText, m.state.view)
    }

    @Test fun `while the search runs and nothing is found yet it shows progress, and results are usable while it still runs`() = runTest {
        val m = model { _, _ ->
            flow {
                emit(update(emptyList(), 6, 12))
                delay(1_000)
                emit(update(listOf(hit(6, 0)), 7, 12))
                awaitCancellation()
            }
        }
        m.setQuery("rent")
        advanceTimeBy(301)
        assertEquals(SearchView.Searching, m.state.view)
        assertEquals(6, m.state.pagesSearched)
        assertEquals(12, m.state.pageCount)
        advanceTimeBy(1_000)
        assertEquals(SearchView.Results, m.state.view)
        assertTrue("still searching", m.state.searching)
        assertEquals(listOf(hit(6, 0)), wentTo)
        m.stop()
    }

    @Test fun `next and previous go round the matches found so far and tell the viewer each time`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        wentTo.clear()
        m.previous()
        assertEquals("before the first comes the last", 3, m.state.current)
        m.next()
        assertEquals("after the last comes the first", 0, m.state.current)
        m.next()
        m.next()
        assertEquals(2, m.state.current)
        assertEquals(listOf(hit(2, 0), hit(0, 0), hit(0, 1), hit(0, 2)), wentTo)
    }

    @Test fun `a result tapped in the list or a mark tapped on a page becomes the current match`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        wentTo.clear()
        m.select(2)
        assertEquals(2, m.state.current)
        m.select(hit(2, 0))
        assertEquals(3, m.state.current)
        m.select(hit(9, 9)) // a match that is not in the list: nothing changes
        assertEquals(3, m.state.current)
        assertEquals(listOf(hit(0, 2), hit(2, 0)), wentTo)
    }

    @Test fun `a document that closes during the search, or fails to open, ends it as stopped and never as a result`() = runTest {
        val closed = model { _, _ -> flow { throw IllegalStateException("No document is open") } }
        closed.setQuery("rent")
        advanceUntilIdle()
        assertEquals(SearchView.Stopped, closed.state.view)
        assertFalse(closed.state.searching)
        val failed = model { _, _ -> flow { emit(update(listOf(hit(0, 0)), 1, 3)); throw IOException("could not open") } }
        failed.setQuery("rent")
        advanceUntilIdle()
        assertEquals("what was found before the failure stays", SearchView.Results, failed.state.view)
        assertFalse(failed.state.searching)
        assertTrue(failed.state.stopped)
        val empty = model { _, _ -> flow { throw IOException("could not open") } }
        empty.setQuery("rent")
        advanceUntilIdle()
        assertEquals(SearchView.Stopped, empty.state.view)
    }

    @Test fun `changing the options searches the same words again at once`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        runs.clear()
        m.setOptions(SearchOptions(matchCase = true))
        advanceTimeBy(1) // no waiting for typing
        assertEquals(1, runs.size)
        assertEquals("rent", runs[0].query)
        assertTrue(runs[0].options.matchCase)
        advanceUntilIdle()
        m.setOptions(SearchOptions(matchCase = true)) // unchanged: nothing to do
        advanceUntilIdle()
        assertEquals(1, runs.size)
    }

    @Test fun `an empty box is the state before typing and searches nothing`() = runTest {
        val m = model(::found)
        assertEquals(SearchView.BeforeTyping, m.state.view)
        m.setQuery("  ")
        advanceUntilIdle()
        assertTrue(runs.isEmpty())
        assertEquals(SearchView.BeforeTyping, m.state.view)
        m.setQuery("rent")
        advanceUntilIdle()
        m.setQuery("")
        advanceUntilIdle()
        assertEquals(SearchView.BeforeTyping, m.state.view)
        assertTrue("the old matches are gone", m.state.hits.isEmpty())
    }

    @Test fun `the words of a search that found something are remembered once it has finished`() = runTest {
        val m = model(::found)
        m.setQuery("rent")
        advanceUntilIdle()
        assertEquals(listOf("rent"), remembered)
    }

    @Test fun `a search that was cut short says so`() = runTest {
        val m = model { _, _ -> flow { emit(update(listOf(hit(0, 0)), 1, 1, cutShort = true)) } }
        m.setQuery("rent")
        advanceUntilIdle()
        assertTrue(m.state.cutShort)
    }

    @Test fun `closing the search stops it, takes the matches away and keeps the options`() = runTest {
        val m = model(::found)
        m.setOptions(SearchOptions(wholeWords = true))
        m.setQuery("rent")
        advanceUntilIdle()
        m.optionsShown = true
        m.stop()
        assertEquals(SearchView.BeforeTyping, m.state.view)
        assertTrue(m.state.hits.isEmpty())
        assertTrue("the options chosen stay", m.state.options.wholeWords)
        assertFalse(m.optionsShown)
    }
}
