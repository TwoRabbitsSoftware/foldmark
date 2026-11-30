// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.SaveJournalEntry
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.TargetIo
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** What "Share original" (SH-05) would send now (F-73, INV-1). */
enum class OriginalShare {
    /** No save is pending: the file as it was last saved, read from its place. */
    LastSaved,

    /** A save is pending and the backup is intact: "Share the old version", a temporary copy of the backup. */
    OldVersion,

    /**
     * A save is pending and the backup does not match the record (or the note of the save cannot be read): unavailable, with "The file may be incomplete.
     * Share with changes, or finish saving first." The file at its place is never sent.
     */
    Unavailable,
}

/** The result of preparing a temporary copy for sharing. */
sealed interface ShareCopyOutcome {
    /** The temporary copy is complete and was read back. */
    data object Ready : ShareCopyOutcome

    /** "Share the old version" is not available now (see [OriginalShare.Unavailable]). Nothing was sent or written. */
    data object OldVersionUnavailable : ShareCopyOutcome

    /** "Share with changes" is not available: the document is not open, or it is read-only, so it has no changes of its own to send. */
    data object ChangesUnavailable : ShareCopyOutcome

    /** The copy could not be made. The temporary file is gone. */
    data class Failed(val reason: FailReason) : ShareCopyOutcome
}

/**
 * The "original" side of Share (SH-05, F-73, technical-approach section 5, the Share "original" row). It needs no open document, so Home's Share uses it
 * too.
 *
 * **Never the file at its place while a save may be pending.** A pending save may have left that file half-written. The old version comes from the
 * **backup**, and only when the backup's checksum matches the record in the note of the save. A note that cannot be read also counts as pending: the
 * result is "unavailable", never the file. Nothing here deletes anything of the user's or of the save: the only file it removes is the temporary file it
 * was asked to fill, when filling it failed.
 */
class ShareCopies(dirs: DocumentDirs, private val io: TargetIo) {
    private val store = SaveStore(dirs)

    /** What "Share original" would send now, looked at the files now. Reads the backup in full when a save is pending (to check its checksum). */
    fun originalKind(): OriginalShare {
        if (!store.mayBePending()) return OriginalShare.LastSaved
        val journal = store.readJournal() ?: return OriginalShare.Unavailable // an unreadable note: nobody can say what was pending
        return if (backupIntact(journal)) OriginalShare.OldVersion else OriginalShare.Unavailable
    }

    private fun backupIntact(j: SaveJournalEntry): Boolean {
        val file = File(j.backupFile)
        if (!file.isFile) return false
        return try {
            Hashing.of(file) == Digest(j.oldSha256, j.oldSize)
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Fills [target] with the original: the old version when a save is pending, else the file at [address] as it was last saved. The copy is read back
     * against the checksum of what it was copied from, so a short or damaged copy is never offered.
     */
    fun original(address: String, target: File): ShareCopyOutcome = try {
        when (originalKind()) {
            OriginalShare.Unavailable -> ShareCopyOutcome.OldVersionUnavailable
            OriginalShare.OldVersion -> {
                val j = store.readJournal()
                if (j == null || !backupIntact(j)) {
                    ShareCopyOutcome.OldVersionUnavailable // changed since the look
                } else {
                    copyChecked(File(j.backupFile), target, Digest(j.oldSha256, j.oldSize))
                }
            }
            OriginalShare.LastSaved -> {
                target.parentFile?.mkdirs()
                val copied = io.openRead(address).use { input -> FileOutputStream(target).use { out -> Hashing.copyAndHash(input, out).also { out.flush(); out.fd.sync() } } }
                if (Hashing.of(target) == copied) ShareCopyOutcome.Ready else dropped(target)
            }
        }
    } catch (_: IOException) {
        dropped(target, FailReason.InputOutput)
    } catch (_: SecurityException) {
        dropped(target, FailReason.NotAvailable)
    }

    private fun copyChecked(source: File, target: File, expected: Digest): ShareCopyOutcome {
        target.parentFile?.mkdirs()
        val copied = source.inputStream().use { input -> FileOutputStream(target).use { out -> Hashing.copyAndHash(input, out).also { out.flush(); out.fd.sync() } } }
        return if (copied == expected && Hashing.of(target) == expected) ShareCopyOutcome.Ready else dropped(target)
    }

    private fun dropped(target: File, reason: FailReason = FailReason.InputOutput): ShareCopyOutcome {
        target.delete() // the temporary file is the only thing this class ever removes
        return ShareCopyOutcome.Failed(reason)
    }
}

/**
 * The folder of the temporary copies Share makes (F-73): **removed after about a day** (older than 24 hours at a sweep: see `AppShare` for when sweeps run). [root] is a folder of its own inside the app's cache (never
 * the folder of drafts, working copies, backups or journals), and every copy lives in a folder of its own inside it, named by a random id, so that two
 * shares of the same name never meet and the name the receiving app sees is the file's own.
 *
 * [sweep] is the only deletion: it removes entries of [root] older than [maxAgeMillis], and nothing outside [root], whatever it finds there.
 */
class ShareFolder(private val root: File, private val clock: () -> Long = System::currentTimeMillis, private val maxAgeMillis: Long = MAX_AGE_MILLIS) {
    /**
     * A new, empty place for one temporary copy named after [displayName]; the folder is made now and carries the time of now. [forPdf] false (the file is another format): the name gets **no ".pdf"** (see [safeName]);
     * [endedFor] gives it its own ending once the type is known.
     */
    fun newFile(displayName: String?, forPdf: Boolean = true): File {
        val folder = File(root, UUID.randomUUID().toString())
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("The share folder cannot be made")
        folder.setLastModified(clock())
        return File(folder, safeName(displayName, forPdf))
    }

    /**
     * Removes what is older than the limit (by the newest time of the entry and what is in it). Returns how many entries were removed. Never throws: an
     * entry that cannot be removed now is tried again at the next sweep.
     */
    fun sweep(): Int {
        val children = root.listFiles() ?: return 0
        val rootPath = try {
            root.canonicalFile.toPath()
        } catch (_: IOException) {
            return 0
        }
        var removed = 0
        val limit = clock() - maxAgeMillis
        for (child in children) {
            try {
                // nothing outside the root: a link that leads elsewhere is not followed (its canonical place is not under the root)
                if (!child.canonicalFile.toPath().startsWith(rootPath) || child.canonicalFile.toPath() == rootPath) continue
                if (newest(child) <= limit && child.deleteRecursively()) removed++
            } catch (_: IOException) {
                // tried again at the next sweep
            }
        }
        return removed
    }

    private fun newest(file: File): Long = if (file.isDirectory) maxOf(file.lastModified(), file.listFiles().orEmpty().maxOfOrNull { newest(it) } ?: 0L) else file.lastModified()

    companion object {
        const val MAX_AGE_MILLIS = 24L * 60 * 60 * 1000

        /**
         * A file name every receiving app can take: no path marks or control characters, not empty, ending in ".pdf" **unless it already ends in the extension of another format the app opens** (".epub", ".docx",
         * ".png"...: Share sends the file itself, F-98, so an e-book keeps its name and does not become "book.epub.pdf").
         */
        fun safeName(displayName: String?, forPdf: Boolean = true): String {
            val cleaned = (displayName ?: "").map { c -> if (c.isISOControl() || c in "\\/:*?\"<>|") '_' else c }.joinToString("").trim().trim('.')
            val own = com.tworabbitssoftware.foldmark.core.model.FileFormats.extensionOf(cleaned)
            if (own != null && own != "pdf" && own in com.tworabbitssoftware.foldmark.core.model.FileFormats.acceptedExtensions) {
                // the extension is kept as it was written (".DOCX"), whatever the rest is cut to
                val extension = "." + cleaned.takeLast(own.length)
                return fitted(cleaned.dropLast(extension.length), extension)
            }
            val withoutPdf = if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned.dropLast(4) else cleaned
            // another format with no ending of its own in its name gets none here (never ".pdf": Share sends the file itself, cycle 66); [endedFor] gives it its own once its type is known
            return fitted(withoutPdf, if (forPdf) ".pdf" else "")
        }

        /**
         * **The copy, with its own ending** (Share, cycle 66): a file whose name has no ending the app knows gets the ending of [type] ("epub", "jpg", "docx"), by being renamed inside its own folder; a name that has one keeps it,
         * a type with no ending of its own (`application/octet-stream`, a PDF's name is made already) leaves the name as it is. Returns the file the share sheet is given: the renamed one, or [file] when nothing changed or the rename failed.
         */
        fun endedFor(file: File, type: String): File {
            val formats = com.tworabbitssoftware.foldmark.core.model.FileFormats
            val ending = formats.extensionForType(type) ?: return file
            val own = formats.extensionOf(file.name)
            if (own != null && own in formats.acceptedExtensions) return file
            val target = File(file.parentFile, fitted(file.name, ".$ending"))
            return if (target.exists() || !file.renameTo(target)) file else target
        }

        /** The longest name (in characters) Share gives a copy, and in bytes of UTF-8: a file system takes 255 bytes in a name, and a script with three bytes to a letter reaches that before 104 letters. */
        private const val MAX_NAME_CHARS = 104
        private const val MAX_NAME_BYTES = 255

        /** [stem] cut (never in the middle of a letter) so that [stem] and [extension] fit the limits: the extension stays, so a long name keeps its ending. */
        private fun fitted(stem: String, extension: String): String {
            var cut = stem.trim()
            while (cut.isNotEmpty() && (cut.length + extension.length > MAX_NAME_CHARS || utf8Bytes(cut) + utf8Bytes(extension) > MAX_NAME_BYTES)) {
                cut = cut.dropLast(if (cut.length >= 2 && cut.last().isLowSurrogate() && cut[cut.length - 2].isHighSurrogate()) 2 else 1)
            }
            return cut.trim().ifEmpty { "document" } + extension
        }

        private fun utf8Bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size
    }
}
