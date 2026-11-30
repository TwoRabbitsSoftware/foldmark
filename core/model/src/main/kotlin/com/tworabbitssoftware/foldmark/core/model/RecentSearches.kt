// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/** One thing the reader searched for in a file, and when (Q-17, F-30). **Added in WO-16.** */
data class RecentSearch(val query: String, val atMillis: Long)

/**
 * The searches a person made in each file, kept on the phone and shown before typing as "Recent in this file" (F-30, Q-17). They are cleared with "Clear recent files" and when the file is removed from the
 * list (the caller of those two calls forgets each file that went; a file that stays, with unsaved changes, keeps its searches). The calls read and write a small file: never call them on the main thread.
 */
interface RecentSearchStore {
    /** The searches of [id], newest first, at most [MAX_PER_FILE]. */
    fun recent(id: DocumentId): List<RecentSearch>

    /** Notes a search of [id]: it goes to the top (the same words as an older one replace it), and the oldest beyond [MAX_PER_FILE] go. A blank query is ignored. */
    fun add(id: DocumentId, query: String)

    /** Forgets every search of [id] (the file was removed from the list). */
    fun forget(id: DocumentId)

    /** Forgets the searches of every file that is not in [ids]: the files of the recent list are the only ones whose searches are kept (called after "Clear recent files", "Remove from list" and a purge). */
    fun retainOnly(ids: Collection<DocumentId>)

    companion object {
        /** The most searches kept for one file (ESTIMATE). */
        const val MAX_PER_FILE = 8
    }
}
