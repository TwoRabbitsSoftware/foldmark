// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import android.os.ParcelFileDescriptor
import android.system.Os
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.artifex.mupdf.fitz.Document

/**
 * The one place where a document is opened. The engine service uses it for every open, and the tests use it to look inside a
 * document the way the service sees it.
 *
 * Rules kept here:
 * - **PDF JavaScript never runs** (check M9): every opened document gets `disableJs()`, and no code anywhere calls the call
 *   that would turn scripts on (`scripts/quality/check.ps1` fails the build if that word appears in the source).
 * - **The file comes as a descriptor**, never as a path of the user's file or a `content://` address.
 * - The password is used for one `authenticatePassword` call and then forgotten.
 *
 * Call it only on the engine's MuPDF thread (or, in a test, from one thread at a time).
 */
class DocumentOpener {
    private companion object {
        /** A PDF has its header in the first kilobyte (the PDF reference allows leading junk up to that). */
        const val HEADER_SEARCH_BYTES = 1024
    }

    sealed interface Outcome {
        /**
         * @property wasRepaired true when MuPDF had to repair the file to read it (a damaged or cut-off file). The file on disk is
         * then not what a save would write over: WO-2 turns Save into Save a copy.
         */
        class Opened(val document: Document, val pageCount: Int, val wasRepaired: Boolean, val kind: DocumentKind = DocumentKind.Pdf, val engineFormat: String? = null) : Outcome
        data object NeedsPassword : Outcome
        data object WrongPassword : Outcome
        /** The file could not be opened; [reason] is the one D-04 shows. */
        data class Failed(val reason: CannotOpenReason) : Outcome
    }

    /**
     * Opens the document behind [file]. On [Outcome.Opened] the caller owns the document and the descriptor; otherwise both are released.
     * [magic] is the type to tell MuPDF (a MIME type; `FileFormats.magicOf`), or null to pass nothing (WO-27, F-98): a file of another format than PDF is opened through a stream with that type, so a plain
     * text file is read as text. A document that flows is laid out at [layout] before its pages are counted.
     */
    fun open(file: ParcelFileDescriptor, password: String?, magic: String? = null, layout: LayoutSpec? = null): Outcome {
        val doc = try {
            openFromDescriptor(file, magic)
        } catch (_: Throwable) {
            return Outcome.Failed(whyItFailed(file))
        }
        if (doc.needsPassword()) {
            if (password == null) {
                doc.destroy()
                return Outcome.NeedsPassword
            }
            if (!doc.authenticatePassword(password)) {
                doc.destroy()
                return Outcome.WrongPassword
            }
        }
        val pdf = doc.asPDF()
        // Scripts are off by default; this second lock makes sure, whatever the library's default is.
        pdf?.disableJs()
        val repaired = pdf?.wasRepaired() ?: false
        val kind = when {
            pdf != null -> DocumentKind.Pdf
            doc.isReflowable -> DocumentKind.Flowing
            else -> DocumentKind.Fixed
        }
        // A document that flows has no pages until it is laid out: the page count is asked for after that.
        if (kind == DocumentKind.Flowing) {
            val spec = layout ?: LayoutSpec.DEFAULT
            try {
                doc.layout(spec.widthPt, spec.heightPt, spec.emPt)
            } catch (_: Throwable) {
                doc.destroy()
                return Outcome.Failed(CannotOpenReason.Damaged)
            }
        }
        // Counted once here. Counting again for every page load walks the whole page tree (about 30 ms for 1,000 pages).
        return Outcome.Opened(doc, doc.countPages(), repaired, kind, runCatching { doc.getMetaData(Document.META_FORMAT) }.getOrNull())
    }

    /**
     * Why MuPDF could not open the file: nothing in it (empty), no PDF header in its first kilobyte (not a PDF), or a PDF that MuPDF cannot
     * read (damaged). Reads with a positional read, so the descriptor's own position does not move.
     */
    private fun whyItFailed(file: ParcelFileDescriptor): CannotOpenReason = try {
        val size = Os.fstat(file.fileDescriptor).st_size
        if (size == 0L) {
            CannotOpenReason.Empty
        } else {
            val head = ByteArray(minOf(size, HEADER_SEARCH_BYTES.toLong()).toInt())
            val read = Os.pread(file.fileDescriptor, head, 0, head.size, 0L)
            if (String(head, 0, read, Charsets.ISO_8859_1).contains("%PDF")) CannotOpenReason.Damaged else CannotOpenReason.NotAPdf
        }
    } catch (_: Exception) {
        CannotOpenReason.Unknown
    }

    /**
     * First choice: MuPDF reads the file natively through this process's own descriptor (`/proc/self/fd/N`), which is several times
     * faster for large files than a Java stream, because MuPDF reads the page tree with thousands of small reads (about 100 ms
     * against about 20 ms to load page 1 of a 1,000-page file, measured). That reopen is refused when the file belongs to another
     * app; then the Java stream over the descriptor is used. No path of the user's file is involved: only this process's own
     * descriptor number.
     */
    private fun openFromDescriptor(file: ParcelFileDescriptor, magic: String?): Document {
        // A type for another format than PDF: through a stream over the descriptor (a path of this process's own descriptor has no file name for MuPDF to read an extension from), so the type is the handler's
        // hint. Nothing else is tried: the type is the app's word for what the file is.
        if (magic != null && magic != "application/pdf") return Document.openDocument(FdStream(file.fileDescriptor), magic)
        try {
            return Document.openDocument("/proc/self/fd/${file.fd}")
        } catch (_: Throwable) {
            return Document.openDocument(FdStream(file.fileDescriptor), "application/pdf")
        }
    }
}
