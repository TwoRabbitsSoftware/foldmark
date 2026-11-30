// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.os.ParcelFileDescriptor
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** What [NewVersionWriter.write] wrote and checked. */
internal class WrittenFile(val sizeBytes: Long, val sha256: String, val incremental: Boolean, val reopenedOk: Boolean)

/**
 * Writes the complete new version of an open PDF document to a private file (technical-approach section 5, step 3.2). Runs on the engine's MuPDF thread.
 *
 * - **Incremental when MuPDF allows it.** The old file's bytes are copied into the new file first, then MuPDF appends its changes (`save` with
 *   `incremental`). The result counts as incremental **only if the new file really starts with the old file's bytes**, checked byte for byte while the
 *   new file is read for its checksum: `data/save`'s prefix rule relies on exactly that meaning.
 * - **A full rewrite** when MuPDF refuses the incremental save, when the file was repaired when it was opened (appending to a repaired file would
 *   keep its damage), or when this document was already written once without being reopened (MuPDF's own record of what is new then starts after
 *   that write, so only a full rewrite is sure to hold everything).
 * - **The result is checked here**, by opening the new file again as a second `Document` (never the session's document): it must open without
 *   repair and have the same number of pages.
 * - **A failure is typed** ([WriteFailure]); the half-written file is deleted.
 */
internal class NewVersionWriter {
    /**
     * @param document the open document (a PDF; other kinds cannot be saved).
     * @param source the descriptor the document was opened from: it holds the old file's bytes.
     * @param repaired whether MuPDF repaired the file at open.
     * @param writtenBefore whether this document was written once already.
     * @param pageCount the page count of the open document, which the new file must also have.
     */
    fun write(document: Document, source: FileDescriptor, repaired: Boolean, writtenBefore: Boolean, pageCount: Int, target: File, password: String? = null): WrittenFile {
        val pdf = document.asPDF() ?: throw WriteFailedException(WriteFailure.Unknown, "Only a PDF document can be saved")
        try {
            target.parentFile?.mkdirs()
            val oldSize = Os.fstat(source).st_size
            var incremental = false
            if (!repaired && !writtenBefore && pdf.canBeSavedIncrementally()) {
                try {
                    copyOldBytes(source, oldSize, target)
                    pdf.save(target.path, "incremental")
                    incremental = true // proven below; the prefix check can still turn this off
                } catch (e: Exception) {
                    if (isOutOfSpace(e)) throw e // a full rewrite would not fit either
                    incremental = false
                }
            }
            if (!incremental) {
                target.delete()
                pdf.save(target.path, "")
            }
            val (size, sha, startsWithOld) = checksumAndPrefix(target, source, oldSize)
            val reallyIncremental = incremental && startsWithOld
            val reopened = reopenedOk(target, pageCount, password)
            return WrittenFile(size, sha, reallyIncremental, reopened)
        } catch (e: WriteFailedException) {
            target.delete()
            throw e
        } catch (e: Throwable) {
            target.delete()
            throw WriteFailedException(failureOf(e), "The new version could not be written: ${e.message}", e)
        }
    }

    /** The old file's bytes, copied to [target] (made new), and forced to disk so the append that follows is on top of them. */
    private fun copyOldBytes(source: FileDescriptor, oldSize: Long, target: File) {
        FileOutputStream(target, false).use { out ->
            val buffer = ByteArray(COPY_BUFFER)
            var position = 0L
            while (position < oldSize) {
                val want = minOf(buffer.size.toLong(), oldSize - position).toInt()
                val read = Os.pread(source, buffer, 0, want, position)
                if (read <= 0) throw IOException("The old file ended early at $position of $oldSize bytes")
                out.write(buffer, 0, read)
                position += read
            }
            out.fd.sync()
        }
    }

    private fun checksumAndPrefix(target: File, source: FileDescriptor, oldSize: Long): Triple<Long, String, Boolean> =
        checksumAndPrefix(target, oldSize) { buffer, offset, length, position -> Os.pread(source, buffer, offset, length, position) }

    /**
     * Opens the written file as a second document and checks it: opens without repair, same page count. It goes through [DocumentOpener], the one place
     * where a document is opened (scripts are turned off there; check M9).
     */
    private fun reopenedOk(target: File, pageCount: Int, password: String?): Boolean = try {
        val descriptor = ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
        // a protected document keeps its protection when it is written (A-12), so the check opens the new file with the document's own password (held in the engine's memory for the open document only)
        when (val outcome = DocumentOpener().open(descriptor, password)) {
            is DocumentOpener.Outcome.Opened -> {
                try {
                    !outcome.wasRepaired && outcome.pageCount == pageCount
                } finally {
                    outcome.document.destroy()
                    descriptor.close()
                }
            }
            else -> false // DocumentOpener has already released the descriptor
        }
    } catch (_: Throwable) {
        false
    }
    private fun isOutOfSpace(e: Throwable): Boolean = failureOf(e) == WriteFailure.NoSpace

    companion object {
        private const val COPY_BUFFER = 256 * 1024

        /**
         * Reads the new file once: its size, its SHA-256, and whether its first [oldSize] bytes are the old file's. [readOld] reads the old file at a
         * position (like `pread`: buffer, offset, length, position; returns the bytes read, 0 or less at the end). Separate, so it is tested without a device.
         */
        internal fun checksumAndPrefix(target: File, oldSize: Long, readOld: (ByteArray, Int, Int, Long) -> Int): Triple<Long, String, Boolean> {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(COPY_BUFFER)
            val oldBuffer = ByteArray(COPY_BUFFER)
            var position = 0L
            var prefixOk = true
            FileInputStream(target).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    if (prefixOk && position < oldSize) {
                        val n = minOf(read.toLong(), oldSize - position).toInt()
                        var got = 0
                        while (got < n) {
                            val r = readOld(oldBuffer, got, n - got, position + got)
                            if (r <= 0) {
                                prefixOk = false
                                break
                            }
                            got += r
                        }
                        if (prefixOk) {
                            for (i in 0 until n) {
                                if (oldBuffer[i] != buffer[i]) {
                                    prefixOk = false
                                    break
                                }
                            }
                        }
                    }
                    position += read
                }
            }
            if (position < oldSize) prefixOk = false
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            return Triple(position, hex, prefixOk)
        }

        /** Maps what went wrong to the reason a screen can say in words. MuPDF reports a system error as text, so the text is read too. */
        fun failureOf(e: Throwable): WriteFailure {
            var cause: Throwable? = e
            var depth = 0
            while (cause != null && depth < 6) {
                if (cause is WriteFailedException) return cause.reason
                if (cause is ErrnoException) {
                    return when (cause.errno) {
                        OsConstants.ENOSPC, OsConstants.EDQUOT -> WriteFailure.NoSpace
                        OsConstants.EROFS, OsConstants.EACCES, OsConstants.EPERM -> WriteFailure.ReadOnly
                        else -> WriteFailure.Io
                    }
                }
                val text = (cause.message ?: "").lowercase()
                when {
                    "no space" in text || "enospc" in text || "disk full" in text || "quota" in text -> return WriteFailure.NoSpace
                    "read-only" in text || "read only" in text || "erofs" in text || "permission denied" in text || "eacces" in text -> return WriteFailure.ReadOnly
                }
                cause = cause.cause
                depth++
            }
            return if (e is IOException) WriteFailure.Io else WriteFailure.Unknown
        }
    }
}
