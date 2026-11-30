// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The address of the document a window had open, kept next to the place note so that, when Android closes the app and the Activity comes back with
 * its saved state and no session, the same document is opened again (technical-approach section 6). The grant that lets the app read the address
 * is the persistable one taken when the file was picked; it lives in Android, not here.
 *
 * One small text file per window, replaced with a rename:
 * ```
 * foldmark-last-document 1
 * <the address>
 * from-home      (only when the file was opened from Home; a file written before this line existed has none, which reads as "not from Home")
 * ```
 * "From Home" is remembered with the address, as the arrival flag is (in the registry): a document restored after Android closed the app is then still "opened from
 * Home", so D-04 offers "Pick another file" and Back goes to Home if the restored open fails or is left (S-01, D-04).
 * Reading never throws: a missing or damaged file is "nothing to restore".
 */
class LastDocumentStore(private val directory: File) {
    fun save(windowKey: String, address: String, fromHome: Boolean = false) {
        try {
            directory.mkdirs()
            val target = fileFor(windowKey)
            val temp = File(directory, target.name + ".tmp")
            temp.writeText("$HEADER\n$address\n" + (if (fromHome) "$FROM_HOME\n" else ""))
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // a convenience: failing to write it must never disturb the reader
        }
    }

    fun load(windowKey: String): String? = try {
        val lines = fileFor(windowKey).readLines()
        if (lines.size >= 2 && lines[0] == HEADER && lines[1].isNotBlank()) lines[1] else null
    } catch (_: IOException) {
        null
    }

    /** True when the remembered document was opened from Home (a file written before this line existed has none: "not from Home"). */
    fun loadFromHome(windowKey: String): Boolean = try {
        val lines = fileFor(windowKey).readLines()
        lines.size >= 3 && lines[0] == HEADER && lines[2] == FROM_HOME
    } catch (_: IOException) {
        false
    }

    fun clear(windowKey: String) {
        fileFor(windowKey).delete()
    }

    private fun fileFor(windowKey: String): File {
        val safe = windowKey.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(MAX_NAME)
        return File(directory, "$safe.last")
    }

    private companion object {
        const val HEADER = "foldmark-last-document 1"
        const val FROM_HOME = "from-home"
        const val MAX_NAME = 80
    }
}
