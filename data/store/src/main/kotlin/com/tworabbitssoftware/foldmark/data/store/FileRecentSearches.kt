// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.RecentSearch
import com.tworabbitssoftware.foldmark.core.model.RecentSearchStore
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import java.io.File
import java.io.IOException

/**
 * The recent searches of every file (Q-17, F-30), in one small file that is replaced whole, so a kill leaves the old searches or the new ones ([KeyValueFile]). Each search is a line
 * `<the file's id, in hexadecimal>.<n>=<time of the search in ms> <the words>`, newest first; the words are the person's own and stay on the phone, in this file only.
 *
 * **A file that is missing, damaged or unreadable has no searches** (nothing is wrong: the list before typing is just empty). A write that fails throws an [IOException] and leaves the file as it was.
 * Every call reads and writes the file: not for the main thread.
 */
class FileRecentSearches(private val file: File, private val clock: () -> Long = System::currentTimeMillis) : RecentSearchStore {
    private val lock = Any()

    private fun keyOf(id: DocumentId) = id.value.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    /** Every file's searches as they are on disk: the file's key -> its searches, newest first. */
    private fun read(): LinkedHashMap<String, MutableList<RecentSearch>> {
        val out = LinkedHashMap<String, MutableList<RecentSearch>>()
        val values = KeyValueFile.read(file) ?: return out
        val numbered = values.entries.mapNotNull { (key, value) ->
            val dot = key.lastIndexOf('.')
            val n = key.substring(dot + 1).toIntOrNull()
            val space = value.indexOf(' ')
            val at = if (space > 0) value.substring(0, space).toLongOrNull() else null
            if (dot <= 0 || n == null || at == null) null else Triple(key.substring(0, dot), n, RecentSearch(value.substring(space + 1), at))
        }
        for ((owner, _, search) in numbered.sortedBy { it.second }) out.getOrPut(owner) { ArrayList() }.add(search)
        return out
    }

    @Throws(IOException::class)
    private fun write(all: Map<String, List<RecentSearch>>) {
        val values = LinkedHashMap<String, String?>()
        for ((owner, searches) in all) searches.forEachIndexed { n, s -> values["$owner.$n"] = "${s.atMillis} ${s.query}" }
        KeyValueFile.write(file, values)
    }

    override fun recent(id: DocumentId): List<RecentSearch> = synchronized(lock) { read()[keyOf(id)].orEmpty().take(RecentSearchStore.MAX_PER_FILE) }

    @Throws(IOException::class)
    override fun add(id: DocumentId, query: String) {
        val words = query.trim().replace('\n', ' ')
        if (words.isBlank()) return
        synchronized(lock) {
            val all = read()
            val mine = all.getOrPut(keyOf(id)) { ArrayList() }
            mine.removeAll { it.query.equals(words, ignoreCase = true) }
            mine.add(0, RecentSearch(words, clock()))
            while (mine.size > RecentSearchStore.MAX_PER_FILE) mine.removeAt(mine.size - 1)
            write(all)
        }
    }

    @Throws(IOException::class)
    override fun retainOnly(ids: Collection<DocumentId>) {
        synchronized(lock) {
            val keep = ids.map { keyOf(it) }.toSet()
            val all = read()
            if (!all.keys.removeAll { it !in keep }) return
            write(all)
        }
    }

    @Throws(IOException::class)
    override fun forget(id: DocumentId) {
        synchronized(lock) {
            val all = read()
            if (all.remove(keyOf(id)) == null) return
            write(all)
        }
    }
}
