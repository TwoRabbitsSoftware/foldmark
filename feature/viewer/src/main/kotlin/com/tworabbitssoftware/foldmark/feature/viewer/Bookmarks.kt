// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.Bookmark
import com.tworabbitssoftware.foldmark.core.model.BookmarkAdd
import com.tworabbitssoftware.foldmark.core.model.BookmarkList
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Test tags of the bookmarks (F-21). */
object BookmarkTags {
    /** The live region that says "Page 30 bookmarked" / "Bookmark removed" (it draws nothing). */
    const val NOTE = "bookmark-note"

    // the tabs of the panel and the Bookmarks tab (SH-01)
    const val TAB_CONTENTS = "contents-tab-contents"
    const val TAB_BOOKMARKS = "contents-tab-bookmarks"
    const val ADD = "bookmarks-add"
    const val ADD_REASON = "bookmarks-add-reason"
    const val EMPTY = "bookmarks-empty"
    const val UNREADABLE = "bookmarks-unreadable"
    const val CHANGED = "bookmarks-changed"
    const val NOTICE = "bookmarks-notice"
    const val LIST = "bookmarks-list"
    const val HERE = "bookmarks-you-are-here"
    const val MENU_RENAME = "bookmark-menu-rename"
    const val MENU_REMOVE = "bookmark-menu-remove"
    fun row(page: Int) = "bookmark-row-$page"
    fun more(page: Int) = "bookmark-more-$page"

    // D-19 Name this bookmark
    const val SHEET = "bookmark-name-sheet"
    const val NAME_FIELD = "bookmark-name-field"
    const val NAME_COUNTER = "bookmark-name-counter"
    const val SAVE = "bookmark-name-save"
    const val CANCEL = "bookmark-name-cancel"
}

/** What a change to the bookmarks says to a screen reader (F-21). [serial] makes two equal changes in a row two announcements. */
data class BookmarkNote(val kind: Kind, val page: Int, val serial: Long) {
    enum class Kind { Added, Removed, Full, Failed }

    /** True for a change that was refused or failed: it is also drawn (the window's short notice, the tab's notice line), not only spoken; an add and a remove show themselves. */
    val visible: Boolean get() = kind == Kind.Full || kind == Kind.Failed
}

/**
 * The bookmarks of the open document, for the viewer (F-21): the list the Bookmarks tab and the Document menu's row read, and the changes they make. The store is read and written one call at a time on [io]
 * (never on the main thread, in the order asked); the list and the note are Compose state, changed on the thread of [scope]. **A bookmark is not a change to the document**: nothing here touches the file,
 * its working copy or its journal.
 */
class BookmarkController(
    private val store: BookmarkStore,
    val id: DocumentId,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    /** The bookmarks as last read from the store, in page order. Empty until [load] has run. */
    var list by mutableStateOf(BookmarkList(emptyList()))
        private set

    /** The last change, for the live region ([BookmarkNoteRegion]); null before the first. */
    var note by mutableStateOf<BookmarkNote?>(null)
        private set

    /** True once the list was read from the store at least once (a restored Rename sheet waits for it). */
    var loaded by mutableStateOf(false)
        private set

    private var serial = 0L

    private var shownSerial = 0L

    /**
     * True the first time it is asked for the [BookmarkNote.serial] of a note, false for that one again (and for an older one). The window's short notice is shown from a composition that can start anew
     * with no new change (a half-open fold changes the layout without rebuilding the Activity): this controller outlives it, so an old failure is not shown a second time.
     */
    fun claimShown(serial: Long): Boolean {
        if (serial <= shownSerial) return false
        shownSerial = serial
        return true
    }

    /** The bookmark of [page] (zero-based), or null. */
    fun at(page: Int): Bookmark? = list.bookmarks.firstOrNull { it.page == page }

    /** True when no bookmark can be added to this file (its limit) and [page] has none. */
    fun isFullFor(page: Int): Boolean = list.bookmarks.size >= BookmarkStore.MAX_PER_FILE && at(page) == null

    /** Reads the list again from the store (the tab was shown, the document was opened). */
    fun load() {
        scope.launch {
            val read = withContext(io) { runCatching { store.list(id) }.getOrNull() }
            if (read != null) {
                list = read
                loaded = true
            }
        }
    }

    /** Adds the bookmark of [page] (zero-based) of a file of [pageCount] pages when there is none, and removes it when there is one: the row of the menu, Ctrl+D, the button of the tab. */
    fun toggle(page: Int, pageCount: Int) = change(page) {
        if (store.list(id).bookmarks.any { it.page == page }) {
            store.remove(id, page)
            BookmarkNote.Kind.Removed
        } else {
            when (store.add(id, page, pageCount)) {
                BookmarkAdd.Added -> BookmarkNote.Kind.Added
                BookmarkAdd.AlreadyThere -> BookmarkNote.Kind.Added
                BookmarkAdd.Full -> BookmarkNote.Kind.Full
            }
        }
    }

    /** Adds the bookmark of [page] when there is none (the button at the top of the tab). */
    fun add(page: Int, pageCount: Int) = change(page) {
        when (store.add(id, page, pageCount)) {
            BookmarkAdd.Added, BookmarkAdd.AlreadyThere -> BookmarkNote.Kind.Added
            BookmarkAdd.Full -> BookmarkNote.Kind.Full
        }
    }

    /** Removes the bookmark of [page] (the row's Remove). */
    fun remove(page: Int) = change(page) {
        store.remove(id, page)
        BookmarkNote.Kind.Removed
    }

    /** Names the bookmark of [page]; an empty name removes the name. */
    fun rename(page: Int, name: String) {
        scope.launch {
            val done = withContext(io) { runCatching { store.rename(id, page, name) }.isSuccess }
            refreshAfter(page, if (done) null else BookmarkNote.Kind.Failed)
        }
    }

    private fun change(page: Int, work: () -> BookmarkNote.Kind) {
        scope.launch {
            val kind = withContext(io) { runCatching(work).getOrDefault(BookmarkNote.Kind.Failed) }
            refreshAfter(page, kind)
        }
    }

    private suspend fun refreshAfter(page: Int, kind: BookmarkNote.Kind?) {
        val read = withContext(io) { runCatching { store.list(id) }.getOrNull() }
        if (read != null) {
            list = read
            loaded = true
        }
        if (kind != null) note = BookmarkNote(kind, page, ++serial)
    }
}

/** The Document menu's "Bookmark this page" row (SH-04, F-21), right after Share; "Remove bookmark" on a bookmarked page. [page] is zero-based, the page the page indicator shows. */
fun bookmarkMenuRow(context: android.content.Context, controller: BookmarkController, page: Int, pageCount: Int): DocumentMenuRow {
    val bookmarked = controller.at(page) != null
    val label = context.getString(if (bookmarked) R.string.bookmark_row_remove else R.string.bookmark_row_add)
    if (controller.isFullFor(page)) {
        val reason = context.getString(R.string.bookmark_full, BookmarkStore.MAX_PER_FILE)
        return DocumentMenuRow(DocumentMenuRowId.Bookmark, label, "$label, ${context.getString(R.string.annotation_unavailable)}. $reason", enabled = false, disabledReason = reason, action = {})
    }
    return DocumentMenuRow(DocumentMenuRowId.Bookmark, label, label, enabled = true, disabledReason = null, action = { controller.toggle(page, pageCount) })
}

/** The words of a [BookmarkNote]. */
@Composable
internal fun bookmarkNoteText(note: BookmarkNote): String = when (note.kind) {
    BookmarkNote.Kind.Added -> stringResource(R.string.bookmark_added, note.page + 1)
    BookmarkNote.Kind.Removed -> stringResource(R.string.bookmark_removed)
    BookmarkNote.Kind.Full -> stringResource(R.string.bookmark_full, BookmarkStore.MAX_PER_FILE)
    BookmarkNote.Kind.Failed -> stringResource(R.string.bookmark_failed)
}

/**
 * What a screen reader says after a bookmark was added or removed ("Page 30 bookmarked", "Bookmark removed"): a polite live region that draws nothing (a box of 1 dp, still on the screen, as Page colours' announcement).
 * It is outside the menu, which has closed by then.
 */
@Composable
internal fun BookmarkNoteRegion(controller: BookmarkController?, modifier: Modifier = Modifier) {
    val note = controller?.note ?: return
    val text = bookmarkNoteText(note)
    Box(modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text }.testTag(BookmarkTags.NOTE))
}
