// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * A small file of `key=value` lines that is always written whole: to a temporary file, synced, then renamed over the real one, so a kill leaves
 * either the old file or the new one and never half of it (technical-approach section 5, step 3.4). No JSON library is needed.
 *
 * Format: the first line is [HEADER]; every other line is `key=value` with `\` written as `\\` and a newline as `\n`.
 * Reading never throws: a missing, empty or damaged file is `null`.
 *
 * **A marked file** (written with a `format`): the line after [HEADER] is `format=<n>` and the very last line is `end=1`. A reader that finds a complete
 * file (it ends in a newline) can then tell a file that was written to its end from one that was cut at a line boundary, and a format it knows from one
 * it does not ([markerOf]). The keys `format` and `end` are reserved for it.
 */
object KeyValueFile {
    const val HEADER = "foldmark-kv 1"
    const val FORMAT_KEY = "format"
    const val END_KEY = "end"

    /** What the marker lines of a file that was read say. */
    class Marker(
        /** The file ends with `end=1`: it was written to its end. */
        val complete: Boolean,
        /** The `format` on the first line after the header, or null when that line is not a `format`. */
        val format: String?,
    )

    /** The marker of a file read with [read]: the order of keys is the order of the lines. */
    fun markerOf(values: Map<String, String>): Marker = Marker(
        complete = values.keys.lastOrNull() == END_KEY && values[END_KEY] == "1",
        format = if (values.keys.firstOrNull() == FORMAT_KEY) values[FORMAT_KEY] else null,
    )

    /**
     * [midWrite] is a test seam: it is called after the first half of the bytes went into the temporary file and before the second half, so a test can end the
     * write with a full disk at that moment. When writing the temporary file fails, **the temporary file is deleted** (a partial one would otherwise be
     * left behind, and a reader could mistake it for the journal being written).
     *
     * With [format] the file is a marked one: `format=<format>` first and `end=1` last.
     */
    @Throws(IOException::class)
    fun write(file: File, values: Map<String, String?>, midWrite: () -> Unit = {}, format: Int? = null) {
        file.parentFile?.mkdirs()
        val text = buildString {
            append(HEADER).append('\n')
            if (format != null) append(FORMAT_KEY).append('=').append(format).append('\n')
            for ((key, value) in values) {
                if (value == null) continue
                require(key.isNotEmpty() && '=' !in key && '\n' !in key) { "bad key: $key" }
                require(format == null || (key != FORMAT_KEY && key != END_KEY)) { "reserved key: $key" }
                append(key).append('=').append(escape(value)).append('\n')
            }
            if (format != null) append(END_KEY).append("=1\n")
        }
        val temp = File(file.path + ".tmp")
        try {
            FileOutputStream(temp).use { out ->
                val bytes = text.toByteArray(Charsets.UTF_8)
                val half = bytes.size / 2
                out.write(bytes, 0, half)
                midWrite()
                out.write(bytes, half, bytes.size - half)
                out.flush()
                out.fd.sync()
            }
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
        if (!temp.renameTo(file)) {
            // Some file systems refuse to rename over an existing file; the new content is complete in [temp], so replace in two steps.
            if (file.exists() && !file.delete()) throw IOException("could not replace ${file.name}")
            if (!temp.renameTo(file)) throw IOException("could not rename ${temp.name}")
        }
    }

    fun read(file: File): Map<String, String>? {
        if (!file.isFile) return null
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (_: IOException) {
            return null
        }
        // every line ends in a newline: a file that ends in the middle of a line is a write that did not finish
        if (!text.endsWith('\n')) return null
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0] != HEADER) return null
        val map = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            if (line.isEmpty()) continue
            val at = line.indexOf('=')
            if (at <= 0) return null
            map[line.substring(0, at)] = unescape(line.substring(at + 1)) ?: return null
        }
        return map
    }

    private fun escape(value: String): String = value.replace("\\", "\\\\").replace("\n", "\\n")

    private fun unescape(value: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\') {
                out.append(c)
                i++
                continue
            }
            if (i + 1 >= value.length) return null
            when (value[i + 1]) {
                '\\' -> out.append('\\')
                'n' -> out.append('\n')
                else -> return null
            }
            i += 2
        }
        return out.toString()
    }
}
