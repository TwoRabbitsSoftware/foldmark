// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.Bookmark
import com.tworabbitssoftware.foldmark.core.model.BookmarkAdd
import com.tworabbitssoftware.foldmark.core.model.BookmarkList
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.core.model.BookmarkTotals
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import java.io.File
import java.io.IOException

/**
 * The bookmarks of every file (F-21): one small file `<id>.bm` per document in [directory], written whole (a temporary file, then a replace: [KeyValueFile]) so a kill leaves the old list or the new one.
 * It is a marked file (`format=1` first, `end=1` last), so a file cut at a line is told from a whole one. Each bookmark is a line `b.<n>=<page> <pages then> <name>`; the name is the rest of the line, so any
 * characters survive. The directory belongs in the app's no-backup folder, like the place notes.
 *
 * **What the files hold about a document:** the file is named by the [DocumentId] (the hash, `doc-...`) and holds only the bookmarks (page, the page count then, the name). **No address and no file name**, so
 * bookmarks left after "Clear recent files" leave no reading history behind.
 *
 * **The only holder:** the store is the only holder of each list and every change reads the file, changes it and writes it again inside one lock, so two windows do not lose each other's bookmarks.
 *
 * **A file that cannot be read** (damaged, cut, a format this version does not know) is renamed to `<id>.bm.damaged` (the newest damaged file replaces an older one kept aside), and its file reads as an
 * empty list with [BookmarkList.unreadable] until a bookmark is written to it. Nothing here throws on reading; a write that fails throws an [IOException] and leaves the file as it was.
 */
class FileBookmarks(private val directory: File) : BookmarkStore {
    private val lock = Any()
    private val unreadable = HashSet<DocumentId>()

    private fun fileOf(id: DocumentId) = File(directory, "${id.value}.bm")

    private fun asideOf(id: DocumentId) = File(directory, "${id.value}.bm.damaged")

    /** The bookmarks of [id] as they are on disk, or null when the file is there and cannot be read. A missing file is an empty list. */
    private fun read(id: DocumentId): List<Bookmark>? {
        val file = fileOf(id)
        if (!file.exists()) return emptyList()
        val values = KeyValueFile.read(file)
        val marker = values?.let { KeyValueFile.markerOf(it) }
        val parsed = if (values == null || marker == null || !marker.complete || marker.format != FORMAT) null else parse(values)
        if (parsed != null) return parsed
        val aside = asideOf(id)
        // every damaged read is remembered, under the lock of the caller, so that the tab says so whoever read the file first (Settings' count, an add, the tab itself)
        unreadable += id
        try {
            // the newest damaged file replaces an older one kept aside
            if (aside.exists()) aside.delete()
            if (!file.renameTo(aside)) file.delete()
        } catch (_: SecurityException) {
            // nothing more can be done; the file stays where it is and reads as damaged again next time
        }
        return null
    }

    private fun parse(values: Map<String, String>): List<Bookmark>? {
        val out = ArrayList<Bookmark>()
        for ((key, value) in values) {
            if (key == KeyValueFile.FORMAT_KEY || key == KeyValueFile.END_KEY) continue
            if (!key.startsWith("b.")) return null
            val first = value.indexOf(' ')
            val second = value.indexOf(' ', first + 1)
            if (first <= 0 || second < 0) return null
            val page = value.substring(0, first).toIntOrNull()
            val pages = value.substring(first + 1, second).toIntOrNull()
            if (page == null || page < 0 || pages == null || pages < 0) return null
            out += Bookmark(page, value.substring(second + 1).ifEmpty { null }, pages)
        }
        // one bookmark per page, in page order
        return out.distinctBy { it.page }.sortedBy { it.page }.take(BookmarkStore.MAX_PER_FILE)
    }

    @Throws(IOException::class)
    private fun write(id: DocumentId, bookmarks: List<Bookmark>) {
        val file = fileOf(id)
        // an empty list leaves no file, unless a damaged file of this id is set aside: then an empty one stays, so the set-aside file alone never says "couldn't be read" again
        if (bookmarks.isEmpty() && !asideOf(id).exists()) {
            if (file.exists() && !file.delete()) throw IOException("could not remove ${file.name}")
            return
        }
        val values = LinkedHashMap<String, String?>()
        bookmarks.sortedBy { it.page }.forEachIndexed { n, b -> values["b.$n"] = "${b.page} ${b.pageCountThen} ${b.name.orEmpty()}" }
        KeyValueFile.write(file, values, format = FORMAT.toInt())
    }

    override fun list(id: DocumentId): BookmarkList = synchronized(lock) {
        val read = read(id)
        BookmarkList(read.orEmpty(), unreadable = read == null || isUnreadable(id))
    }

    /**
     * True when the file of [id] was found damaged (by any read since this store was made) and no bookmark was written since, **or** when it is not there and a damaged one is set aside (found before the
     * last start; no new file is kept for this). Writing a bookmark ends it: an empty list written then leaves an empty marked file, not nothing.
     */
    private fun isUnreadable(id: DocumentId): Boolean = id in unreadable || (!fileOf(id).exists() && asideOf(id).exists())

    /** What is on disk for a change: a damaged file counts as empty (the change starts a new file). */
    private fun current(id: DocumentId): List<Bookmark> = read(id).orEmpty()

    @Throws(IOException::class)
    override fun add(id: DocumentId, page: Int, pageCount: Int): BookmarkAdd = synchronized(lock) {
        val now = current(id)
        if (now.any { it.page == page }) return BookmarkAdd.AlreadyThere
        if (now.size >= BookmarkStore.MAX_PER_FILE) return BookmarkAdd.Full
        write(id, now + Bookmark(page, null, pageCount))
        unreadable -= id
        BookmarkAdd.Added
    }

    @Throws(IOException::class)
    override fun remove(id: DocumentId, page: Int): Boolean = synchronized(lock) {
        val now = current(id)
        if (now.none { it.page == page }) return false
        write(id, now.filter { it.page != page })
        true
    }

    @Throws(IOException::class)
    override fun rename(id: DocumentId, page: Int, name: String): Boolean = synchronized(lock) {
        val now = current(id)
        if (now.none { it.page == page }) return false
        val clean = BookmarkStore.cleanName(name)
        write(id, now.map { if (it.page == page) it.copy(name = clean) else it })
        true
    }

    @Throws(IOException::class)
    override fun copy(from: DocumentId, to: DocumentId): Unit = synchronized(lock) {
        if (from == to) return
        // the file that took the copy gets the original's bookmarks, whatever it had before (none at all, too)
        write(to, current(from))
        unreadable -= to
    }

    @Throws(IOException::class)
    override fun handOver(from: DocumentId, to: DocumentId): Unit = synchronized(lock) {
        if (from != to && current(to).isEmpty()) {
            write(to, current(from))
            unreadable -= to
        }
        forget(from)
    }

    @Throws(IOException::class)
    override fun forget(id: DocumentId): Unit = synchronized(lock) {
        for (file in listOf(fileOf(id), asideOf(id))) if (file.exists() && !file.delete()) throw IOException("could not remove ${file.name}")
        unreadable -= id
    }

    private fun files(): List<File> = directory.listFiles { f -> f.isFile && f.name.endsWith(".bm") }.orEmpty().toList()

    override fun totals(): BookmarkTotals = synchronized(lock) {
        var bookmarks = 0
        var withAny = 0
        for (file in files()) {
            val id = DocumentId(file.name.removeSuffix(".bm").ifBlank { continue })
            val n = read(id)?.size ?: 0
            if (n > 0) withAny++
            bookmarks += n
        }
        BookmarkTotals(bookmarks, withAny, setAside = directory.listFiles { f -> f.isFile && f.name.endsWith(".bm.damaged") }.orEmpty().size)
    }

    @Throws(IOException::class)
    override fun deleteAll(): Unit = synchronized(lock) {
        for (file in directory.listFiles().orEmpty()) {
            if (file.isFile && !file.delete()) throw IOException("could not remove ${file.name}")
        }
        unreadable.clear()
    }

    private companion object {
        const val FORMAT = "1"
    }
}
