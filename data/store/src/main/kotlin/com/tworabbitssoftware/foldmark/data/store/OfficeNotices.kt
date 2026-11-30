// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.files.KeyValueFile
import java.io.File
import java.io.IOException

/**
 * **Which Office files already showed their notice** (F-98: "The layout is approximate: fonts and page breaks may differ from the original." comes **the first time each Office file is opened**, dismissible, and not again).
 * Remembered per document, in one small file that is replaced whole. A file that is missing or damaged reads as "never shown", so the notice comes once more: the safe side of a courtesy.
 *
 * The record is a convenience, so it is bounded: the newest [LIMIT] documents are kept and the oldest go. It does not depend on the recent list (a file that fell off Home still remembers).
 */
class OfficeNotices(private val file: File) {
    private val lock = Any()

    private fun read(): List<String> {
        val kv = KeyValueFile.read(file) ?: return emptyList()
        val count = kv["count"]?.toIntOrNull() ?: return emptyList()
        return (0 until count).mapNotNull { kv["$it"] }
    }

    /** True when the notice was shown for [id] before. */
    fun wasShown(id: DocumentId): Boolean = synchronized(lock) { id.value in read() }

    /**
     * Remembers that the notice was shown for [id]. Nothing changes when it was already. @throws IOException when the file cannot be written; the record is then as it was and the notice
     * comes again at the next open.
     */
    @Throws(IOException::class)
    fun markShown(id: DocumentId) = synchronized(lock) {
        val ids = read()
        if (id.value in ids) return@synchronized
        val next = (ids + id.value).takeLast(LIMIT)
        val values = LinkedHashMap<String, String?>()
        values["count"] = next.size.toString()
        next.forEachIndexed { i, v -> values["$i"] = v }
        KeyValueFile.write(file, values)
    }

    /**
     * Forgets every document (["Reset all settings"](F-80), cycle 65): the notice comes again for a file seen before. @throws IOException when the file cannot be written; the record is then as it was.
     */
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
