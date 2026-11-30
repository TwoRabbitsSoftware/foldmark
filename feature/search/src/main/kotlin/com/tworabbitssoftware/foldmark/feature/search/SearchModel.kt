// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.session.SearchUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.IOException

/** What S-04 is showing (04, S-04 "States"; F-30). */
enum class SearchView {
    /** The search box is empty: a hint and "Recent in this file". */
    BeforeTyping,

    /** Words typed and no match found yet: the search runs, with progress. */
    Searching,

    /** At least one match: "1 of 41", and "Still searching" while more come. */
    Results,

    /** The search finished with no match: "No results", and the view does not move. */
    NoResults,

    /** The search finished and no page of the document has any text (a scan): "This document has no searchable text". */
    NoText,

    /** The search ended before it finished (the document closed, or could not be read): no claim is made about results. */
    Stopped,
}

/**
 * Everything S-04 shows, in one value: the words, the options, the matches found so far in reading order, which one is the current one, and how far the search has got.
 *
 * @property current the index of the current match in [hits], or -1 when there is none.
 * @property searching true while the search runs.
 * @property pagesSearched how many pages are done; [pageCount] is how many there are ("Still searching - page 6 of 12").
 * @property anyText true once a page with text was read; false after a **finished** search means a document with no searchable text.
 * @property cutShort true when some pages could not be searched in full (or had more hits than the engine sends): what is found is right, there may be more (WO-15: "S-04 must say so").
 * @property stopped true when the search ended before it finished (the document closed, or could not be read).
 */
data class SearchState(
    val query: String = "",
    val options: SearchOptions = SearchOptions(),
    val hits: List<SearchHit> = emptyList(),
    val current: Int = -1,
    val searching: Boolean = false,
    val pagesSearched: Int = 0,
    val pageCount: Int = 0,
    val anyText: Boolean = false,
    val cutShort: Boolean = false,
    val stopped: Boolean = false,
) {
    val currentHit: SearchHit? get() = hits.getOrNull(current)

    val view: SearchView
        get() = when {
            query.isBlank() -> SearchView.BeforeTyping
            hits.isNotEmpty() -> SearchView.Results
            searching -> SearchView.Searching
            stopped -> SearchView.Stopped
            anyText -> SearchView.NoResults
            else -> SearchView.NoText
        }
}

/**
 * The logic of S-04 (F-30), without a screen: the words and options, the search that runs for them, the matches as they arrive, and the current one. **Everything that needs the screen is given in:**
 * [search] runs a search (the session's flow), [goTo] is told when a match becomes the current one so the viewer can bring it to the centre ("1 of 41" and the first match is centred; the view does
 * not move for "No results"), and [remember] is told the words of a search that found something (the recent searches of the file).
 *
 * **A new query cancels the old search** (the old flow is cancelled before the new one starts), typing waits [debounceMillis] so a word being typed is not searched letter by letter, and a change of the
 * options searches again at once. A search that ends because the document closed ([IllegalStateException]) or could not be opened ([IOException]) ends as [SearchView.Stopped], never as a result.
 * [next] and [previous] go round: after the last match found so far comes the first.
 *
 * [state] is Compose state (the page marks are drawn from it and redraw when it changes), so **run this with a main-thread [scope]**.
 */
class SearchModel(
    private val scope: CoroutineScope,
    private val search: (String, SearchOptions) -> Flow<SearchUpdate>,
    private val goTo: (SearchHit) -> Unit,
    private val remember: (String) -> Unit = {},
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
) {
    var state by mutableStateOf(SearchState())
        private set

    /** Whether the options (match case, whole words) are shown under the box (the "Aa" button, 04 S-04). */
    var optionsShown by mutableStateOf(false)

    private var job: Job? = null

    /**
     * False while S-04 is closed: a late text event from the keyboard (an input method commits its composing text when the box goes away) must not put the old words back and start a search nobody sees.
     * The controller turns it off when it closes and on when it opens.
     */
    var accepting: Boolean = true

    /** The words changed (the person typed): the old search is cancelled and, after a short wait, the new one starts. An empty box is the state before typing. */
    fun setQuery(text: String) {
        if (!accepting || text == state.query) return
        state = state.copy(query = text)
        restart(wait = true)
    }

    /** Match case or whole words changed: the same words are searched again at once. */
    fun setOptions(options: SearchOptions) {
        if (!accepting || options == state.options) return
        state = state.copy(options = options)
        restart(wait = false)
    }

    /** The search key of the keyboard: the search starts at once (no waiting for more typing). */
    fun submit() {
        if (!accepting || state.query.isBlank()) return
        restart(wait = false)
    }

    /** The next match; after the last one found so far, the first. */
    fun next() {
        if (state.hits.isEmpty()) return
        select((state.current + 1) % state.hits.size)
    }

    /** The previous match; before the first, the last one found so far. */
    fun previous() {
        if (state.hits.isEmpty()) return
        select((state.current - 1 + state.hits.size) % state.hits.size)
    }

    /** Makes the [index]th match the current one (a result tapped in the list) and tells [goTo]. */
    fun select(index: Int) {
        val hit = state.hits.getOrNull(index) ?: return
        state = state.copy(current = index)
        goTo(hit)
    }

    /** A mark on a page was tapped: that match becomes the current one. */
    fun select(hit: SearchHit) {
        val index = state.hits.indexOfFirst { it.page == hit.page && it.indexOnPage == hit.indexOnPage }
        if (index >= 0) select(index)
    }

    /** S-04 was closed: the search stops and everything it showed goes (the marks leave the pages). The options chosen stay for the next time. */
    fun stop() {
        job?.cancel()
        job = null
        state = SearchState(options = state.options)
        optionsShown = false
    }

    private fun restart(wait: Boolean) {
        job?.cancel()
        job = null
        val wanted = state.query
        val options = state.options
        state = state.copy(hits = emptyList(), current = -1, pagesSearched = 0, pageCount = 0, anyText = false, cutShort = false, stopped = false, searching = wanted.isNotBlank())
        if (wanted.isBlank()) return
        job = scope.launch {
            if (wait) delay(debounceMillis)
            try {
                search(wanted, options).collect { update ->
                    val first = state.hits.isEmpty() && update.hits.isNotEmpty()
                    val hits = if (update.hits.isEmpty()) state.hits else state.hits + update.hits
                    state = state.copy(
                        hits = hits, current = if (first) 0 else state.current,
                        pagesSearched = update.pagesSearched, pageCount = update.pageCount, anyText = update.anyText, cutShort = update.cutShort, searching = !update.finished,
                    )
                    if (first) goTo(hits[0])
                    if (update.finished && hits.isNotEmpty()) remember(wanted)
                }
                if (state.searching) state = state.copy(searching = false, stopped = true) // the flow ended without saying it was finished
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                state = state.copy(searching = false, stopped = true) // "No document is open": the document closed while the search ran
            } catch (_: IOException) {
                state = state.copy(searching = false, stopped = true) // the document failed to open
            }
        }
    }

    companion object {
        /** How long typing waits before a search starts (ESTIMATE): a word being typed is not searched letter by letter. */
        const val DEBOUNCE_MILLIS = 300L
    }
}
