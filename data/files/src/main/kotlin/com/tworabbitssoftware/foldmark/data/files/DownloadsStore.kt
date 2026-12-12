// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.files

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException

/**
 * The phone's Downloads folder, written through Android's media store (F-71, cycle keep-a-copy): **no permission is needed** for a file the app makes itself on Android 10 and later,
 * and the app never reads other apps' files here. The new file is made **pending** first, so no other app sees it half written, and is published (no longer pending) only once it was
 * written and read back. A file that could not be written is deleted again, so a failed copy leaves nothing in Downloads.
 *
 * The media store gives a new file a name that is free ("name (1).pdf") when the name is taken, so a copy never replaces a file: [nameOf] says the name it got.
 */
class DownloadsStore(private val resolver: ContentResolver) {
    /**
     * Makes a new, empty, pending file named [displayName] of [mimeType] in Downloads and returns its address (`content://media/...`). Throws [IOException] when it cannot
     * (a full phone, a volume that is not there).
     */
    @Throws(IOException::class)
    fun create(displayName: String, mimeType: String): String {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) {
            throw IOException("Downloads could not make the file: ${e.javaClass.simpleName}", e)
        } ?: throw IOException("Downloads gave no address for the new file")
        return uri.toString()
    }

    /** The file is complete and read back: other apps may see it now. Throws [IOException] when that did not work. */
    @Throws(IOException::class)
    fun publish(address: String) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        val rows = try {
            resolver.update(Uri.parse(address), values, null, null)
        } catch (e: Exception) {
            throw IOException("The file could not be published: ${e.javaClass.simpleName}", e)
        }
        if (rows < 1) throw IOException("The file is no longer in Downloads")
    }

    /** Deletes a file this store made (a copy that failed); never throws. */
    fun discard(address: String) {
        try {
            resolver.delete(Uri.parse(address), null, null)
        } catch (_: Exception) {
            // nothing more can be done; the file is pending and other apps do not see it
        }
    }

    /** The name the media store gave the file (it may differ from the one asked for when that was taken), or null. */
    fun nameOf(address: String): String? = try {
        resolver.query(Uri.parse(address), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }

    companion object {
        /** True when [address] is a file of the media store's Downloads (the place [create] makes). */
        fun isDownloadsAddress(address: String): Boolean = try {
            val uri = Uri.parse(address)
            uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == MediaStore.AUTHORITY && uri.path.orEmpty().contains("/downloads/")
        } catch (_: Exception) {
            false
        }

        /** A file name that every file system takes: no path marks, none of `: * ? " < > |`, no control letters, not blank, not just dots; [fallback] when nothing is left. */
        fun cleanName(name: String, fallback: String): String {
            val cleaned = name.map { c -> if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' || c.isISOControl()) '_' else c }
                .joinToString("").trim().trimStart('.').trim()
            if (cleaned.length <= MAX_NAME) return cleaned.ifBlank { fallback }
            // too long: the ending is kept, the name is cut
            val dot = cleaned.lastIndexOf('.')
            val ending = if (dot > 0 && cleaned.length - dot <= 10) cleaned.substring(dot) else ""
            return cleaned.substring(0, MAX_NAME - ending.length) + ending
        }

        private const val MAX_NAME = 120
    }
}
