// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.model.RecentSearch
import com.tworabbitssoftware.foldmark.core.model.RecentSearchStore
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/**
 * S-04 for one open document (F-30): the search itself ([model]), the marks it puts on the pages ([overlay], given to the viewer's page overlay), whether S-04 is open, whether the list of all results is
 * open, and "Recent in this file". The app keeps one per window and document, so a fold or a rotation (the Activity is rebuilt) loses nothing.
 *
 * **The first match is centred** by [ViewerState.centerOn] (which also records a jump-back step), and the jump-back control then offers a return **to where the search started**, not to the match before
 * (each match would otherwise add a step): after every move the steps are replaced by the one from the place the reader was in when S-04 opened.
 *
 * **Closing S-04 leaves the reader at the current result** (04, S-04 "Leaves"): the marks go and the view does not move. A second system Back is the Back rule's and closes the document.
 *
 * Run it with a main-thread [scope] (the model's state is Compose state).
 */
class SearchController(
    private val scope: CoroutineScope,
    val session: DocumentSession,
    private val viewer: ViewerState,
    private val recentStore: RecentSearchStore?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Whether searches are kept at all (the "Remember recent files" setting, F-30 and S-06): asked on the IO dispatcher, at the moment a search finishes; with it off nothing is written. */
    private val remembering: () -> Boolean = { true },
    /** What runs a search: the session's. A test gives its own to make a search that is cut short, or one that fails. */
    search: (String, com.tworabbitssoftware.foldmark.core.model.SearchOptions) -> kotlinx.coroutines.flow.Flow<com.tworabbitssoftware.foldmark.core.session.SearchUpdate> = { query, options -> session.search(query, options) },
) {
    /** The words, the matches and the current one. */
    val model = SearchModel(scope, search = search, goTo = ::centre, remember = ::rememberWords)

    /** The marks on the pages: one of the viewer's page overlays. */
    val overlay = SearchMarksOverlay(model)

    /** True while S-04 is open: its bars replace the document's top bar and the page bar. */
    var open by mutableStateOf(false)
        private set

    /** True while the list of all results is open over the page (a phone; a wide window shows it beside the page). */
    var resultsOpen by mutableStateOf(false)

    /** "Recent in this file", newest first; read when S-04 opens and after a search is remembered. */
    var recent by mutableStateOf<List<RecentSearch>>(emptyList())
        private set

    /** Bumped every time S-04 is opened (also with words, by "Search for this"): the search box takes the focus when it changes. */
    var openCount by mutableStateOf(0)
        private set

    private var startPlace: Place? = null

    /** Opens S-04 (the search button, Ctrl+F). With [words] (Search for this, a recent search) the search starts at once. */
    fun open(words: String? = null) {
        model.accepting = true
        if (!open) {
            open = true
            startPlace = session.place.value
            loadRecent()
        }
        openCount++
        if (words != null) {
            model.setQuery(words)
            model.submit()
        }
    }

    /** Closes S-04: the search stops and the marks go; the view stays where the current result put it. */
    fun close() {
        model.stop()
        model.accepting = false
        open = false
        resultsOpen = false
        startPlace = null
    }

    private fun loadRecent() {
        val store = recentStore ?: return
        scope.launch {
            recent = try {
                withContext(ioDispatcher) { store.recent(session.id) }
            } catch (_: IOException) {
                emptyList()
            }
        }
    }

    private fun rememberWords(words: String) {
        val store = recentStore ?: return
        scope.launch {
            try {
                withContext(ioDispatcher) { if (remembering()) store.add(session.id, words) }
            } catch (_: IOException) {
                // a search that cannot be written is just not remembered
            }
            loadRecent()
        }
    }

    /** Brings [hit] to the centre of the window and keeps one jump-back step: from where S-04 was opened. */
    private fun centre(hit: SearchHit) {
        scope.launch {
            val xs = hit.quads.flatMap { listOf(it.ulX, it.urX, it.llX, it.lrX) }
            val ys = hit.quads.flatMap { listOf(it.ulY, it.urY, it.llY, it.lrY) }
            if (xs.isEmpty()) return@launch
            try {
                viewer.centerOn(session, hit.page, xs.reduce(::min), ys.reduce(::min), xs.reduce(::max), ys.reduce(::max))
            } catch (_: IllegalStateException) {
                return@launch // the document closed: the reader stays where they are
            } catch (_: IOException) {
                return@launch // the engine could not say how big the page is: the reader stays where they are
            }
            val from = startPlace ?: return@launch
            viewer.jumps.clear()
            viewer.jumps.recordJump(from, hit.page)
        }
    }
}
