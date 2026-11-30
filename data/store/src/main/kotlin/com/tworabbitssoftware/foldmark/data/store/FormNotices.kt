// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import java.io.File
import java.io.IOException

/** The two notices about a form that are shown once for each document (F-50, cycle 70). The pure XFA notice is not one of them: it shows at every open. */
enum class FormNoticeKind(val flag: Char) { Hybrid('h'), Scripts('s') }

/**
 * **Which forms already showed their one-time notices** (F-50, cycle 70, the architect's MIN-1 in rq-f1ee9fd4b8eb): the hybrid ("made for Adobe") and the scripts notice are remembered **per document**, like the
 * Office notice ([OfficeNotices]): one small file that is replaced whole, the newest [LIMIT] documents, not backed up (the folder is in the no-backup area), and emptied by "Reset all settings" ([clear], F-80).
 * A file that is missing or damaged reads as "never shown", so the notice comes once more: the safe side of a courtesy.
 *
 * Each document is one entry, with the kinds it has shown ("h", "s", or both); a notice shown later for the same document keeps its place and does not cost a second entry.
 */
class FormNotices(private val file: File) {
    private val lock = Any()

    /** The entries, oldest first: the flags of the kinds shown and the document's id. */
    private fun read(): List<Pair<String, String>> {
        val kv = KeyValueFile.read(file) ?: return emptyList()
        val count = kv["count"]?.toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { i ->
            val v = kv["$i"] ?: return@mapNotNull null
            val at = v.indexOf(':')
            if (at < 1) null else v.substring(0, at) to v.substring(at + 1)
        }
    }

    /** True when the notice of [kind] was shown for [id] before. */
    fun wasShown(id: DocumentId, kind: FormNoticeKind): Boolean = synchronized(lock) { read().any { (flags, doc) -> doc == id.value && kind.flag in flags } }

    /**
     * Remembers that the notice of [kind] was shown for [id]. Nothing changes when it was already. @throws IOException when the file cannot be written; the record is then as it was and the notice
     * comes again at the next open.
     */
    @Throws(IOException::class)
    fun markShown(id: DocumentId, kind: FormNoticeKind) = synchronized(lock) {
        val entries = read()
        val mine = entries.firstOrNull { it.second == id.value }
        if (mine != null && kind.flag in mine.first) return@synchronized
        val flags = (mine?.first.orEmpty() + kind.flag).toList().sorted().joinToString("")
        val next = (entries.map { if (it.second == id.value) flags to it.second else it } + if (mine == null) listOf(flags to id.value) else emptyList()).takeLast(LIMIT)
        val values = LinkedHashMap<String, String?>()
        values["count"] = next.size.toString()
        next.forEachIndexed { i, (f, doc) -> values["$i"] = "$f:$doc" }
        KeyValueFile.write(file, values)
    }

    /** Forgets every document ("Reset all settings", F-80): the notices come again for a file seen before. @throws IOException when the file cannot be written; the record is then as it was */
    @Throws(IOException::class)
    fun clear() = synchronized(lock) {
        if (read().isEmpty()) return@synchronized
        KeyValueFile.write(file, linkedMapOf<String, String?>("count" to "0"))
    }

    companion object {
        /** How many documents are remembered. */
        const val LIMIT = 500
    }
}
