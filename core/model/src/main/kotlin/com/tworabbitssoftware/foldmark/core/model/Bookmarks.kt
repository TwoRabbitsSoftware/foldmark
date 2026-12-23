// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * One bookmark of a file (F-21): a page, an optional name, and how many pages the file had when it was made (so the Bookmarks tab can tell that the file changed since).
 * [page] is zero-based, like [Place.page]; the reader sees it plus one.
 */
data class Bookmark(val page: Int, val name: String?, val pageCountThen: Int) {
    init {
        require(page >= 0) { "A bookmark page must not be negative: $page" }
    }
}

/** The bookmarks of one file, in page order, and whether its bookmarks file was damaged (the tab then says so and the list starts empty). */
data class BookmarkList(val bookmarks: List<Bookmark>, val unreadable: Boolean = false)

/** The result of [BookmarkStore.add]. */
enum class BookmarkAdd { Added, AlreadyThere, Full }

/** How many bookmarks there are in all and in how many files (the Settings row "Delete all bookmarks", F-21). */
data class BookmarkTotals(val bookmarks: Int, val files: Int, val setAside: Int = 0)

/**
 * The bookmarks a person made in each file (F-21): kept on the phone, one small file per document, never inside the PDF. **Reading never throws**: a missing file is an empty list; a file that
 * can't be read is set aside (renamed; a newer damaged one replaces an older one set aside) and reads as an empty list with [BookmarkList.unreadable]. The writing calls throw an `IOException` when the phone cannot write, and then leave the file as it was.
 * The calls read and write small files: never call them on the main thread.
 */
interface BookmarkStore {
    /** The bookmarks of [id], in page order. */
    fun list(id: DocumentId): BookmarkList

    /** Bookmarks [page] (zero-based) of a file of [pageCount] pages, without a name. A page that has a bookmark stays as it is; a file with [MAX_PER_FILE] bookmarks takes no more. */
    fun add(id: DocumentId, page: Int, pageCount: Int): BookmarkAdd

    /** Removes the bookmark of [page]; true when there was one. */
    fun remove(id: DocumentId, page: Int): Boolean

    /** Names the bookmark of [page] ([cleanName] is applied; a name that is empty after it removes the name); true when there is such a bookmark. */
    fun rename(id: DocumentId, page: Int, name: String): Boolean

    /** Gives [to] the bookmarks of [from] (Save a copy that becomes the open document); the bookmarks [to] already has are replaced. [from] keeps its own. */
    fun copy(from: DocumentId, to: DocumentId)

    /**
     * The retirement of a document of the same file (Find file): the bookmarks of [from] go to [to] **when [to] has none** (when it has some they stay as they are), then [from] is forgotten ([forget]).
     * One step under the store's lock: nothing can be added to [to] between the look and the copy.
     */
    fun handOver(from: DocumentId, to: DocumentId)

    /** Forgets everything kept for [id] (its document was retired: nobody can reach its bookmarks any more). Nothing to forget is not a failure. */
    fun forget(id: DocumentId)

    /** The number of bookmarks and of files that have any, and of damaged files set aside (not bookmarks, but "Delete all bookmarks" removes them). */
    fun totals(): BookmarkTotals

    /** Deletes every bookmark of every file ("Delete all bookmarks"). */
    fun deleteAll()

    companion object {
        /** The longest name (F-21). */
        const val MAX_NAME = 80

        /** The most bookmarks one file has (F-21). */
        const val MAX_PER_FILE = 500

        /** A name as it is kept: line breaks become spaces, the ends are trimmed, at most [MAX_NAME] characters; null for no name. */
        fun cleanName(raw: String): String? {
            val oneLine = raw.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').trim()
            return cutToMaxName(oneLine).trimEnd().ifEmpty { null }
        }

        /** [raw] cut to at most [MAX_NAME] characters, never in the middle of a character that takes two (an emoji): the half of it that would be left is dropped. */
        fun cutToMaxName(raw: String): String {
            if (raw.length <= MAX_NAME) return raw
            val end = if (raw[MAX_NAME - 1].isHighSurrogate()) MAX_NAME - 1 else MAX_NAME
            return raw.substring(0, end)
        }
    }
}
