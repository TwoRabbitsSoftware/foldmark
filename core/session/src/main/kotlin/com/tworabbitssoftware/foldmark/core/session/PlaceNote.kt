// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FlowPlace
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.Place
import java.io.File

/**
 * The small note with the place, written when the app goes to the background (technical-approach section 6), so that the reader
 * comes back to the same spot after Android closed the app. One short text file per document, in private storage.
 *
 * Format (version 1), one value per line:
 * ```
 * foldmark-place 1
 * <page> <centerX> <centerY> <zoom>
 * flow <width> <height> <em> <pages> <chapter> <page in chapter> <pages in chapter> <words>        (only for a flowing document, F-98 cycle 59: the layout the note was taken in, its page count, the chapter place
 * (chapter -1: not known) and the first words of the page, percent-encoded, or - for none)
 * ```
 * The third line is optional, so a note of a PDF is as it was, and a reader that stops after the second line reads a flowing note as a page number.
 * Reading never throws: a missing, short or damaged note is "no note".
 */
class PlaceNoteStore(private val directory: File) {
    fun save(id: DocumentId, place: Place, flow: FlowPlace? = null) {
        try {
            directory.mkdirs()
            val target = fileFor(id)
            val temp = File(directory, target.name + ".tmp")
            val flowLine = if (flow == null) "" else "flow ${flow.layout.widthPt} ${flow.layout.heightPt} ${flow.layout.emPt} ${flow.pageCount} ${flow.chapter} ${flow.pageInChapter} ${flow.chapterPages} ${flow.anchor?.takeIf { it.isNotBlank() }?.let { java.net.URLEncoder.encode(it, "UTF-8") } ?: "-"}\n"
            temp.writeText("$HEADER\n${place.page} ${place.centerX} ${place.centerY} ${place.zoom}\n$flowLine")
            if (!temp.renameTo(target)) {
                // renameTo can refuse to replace on some file systems
                target.delete()
                temp.renameTo(target)
            }
        } catch (_: java.io.IOException) {
            // a note is a convenience; failing to write it must never disturb the reader
        }
    }

    fun load(id: DocumentId): Place? = try {
        val lines = fileFor(id).readLines()
        if (lines.size < 2 || lines[0] != HEADER) {
            null
        } else {
            val parts = lines[1].trim().split(' ')
            if (parts.size != 4) {
                null
            } else {
                Place.clamped(
                    page = parts[0].toInt(),
                    centerX = parts[1].toFloat(),
                    centerY = parts[2].toFloat(),
                    zoom = parts[3].toFloat(),
                )
            }
        }
    } catch (_: java.io.IOException) {
        null
    } catch (_: NumberFormatException) {
        null
    }

    /** The layout, page count and first words of a flowing document's note, or null when the note has none (a PDF's, a missing one, or a damaged third line). Never throws. */
    fun loadFlow(id: DocumentId): FlowPlace? = try {
        val lines = fileFor(id).readLines()
        if (lines.size < 3 || lines[0] != HEADER) {
            null
        } else {
            val parts = lines[2].trim().split(' ')
            if (parts.size != 9 || parts[0] != "flow") {
                null
            } else {
                val anchor = if (parts[8] == "-") null else java.net.URLDecoder.decode(parts[8], "UTF-8").takeIf { it.isNotBlank() }
                FlowPlace(LayoutSpec(parts[1].toFloat(), parts[2].toFloat(), parts[3].toFloat()), parts[4].toInt(), parts[5].toInt(), parts[6].toInt(), parts[7].toInt(), anchor)
            }
        }
    } catch (_: java.io.IOException) {
        null
    } catch (_: NumberFormatException) {
        null
    } catch (_: IllegalArgumentException) {
        null // a layout out of range
    }

    fun delete(id: DocumentId) {
        fileFor(id).delete()
    }

    internal fun fileFor(id: DocumentId): File {
        // the id is opaque and may hold any character; keep only safe ones in the file name
        val safe = id.value.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("").take(MAX_NAME)
        return File(directory, "$safe.place")
    }

    private companion object {
        const val HEADER = "foldmark-place 1"
        const val MAX_NAME = 80
    }
}
