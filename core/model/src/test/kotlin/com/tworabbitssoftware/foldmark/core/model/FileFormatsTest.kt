// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** F-98 "Opening" (cycle 57): which format a file is, from its MIME type or its extension, and the type MuPDF is told. File names are place names. */
class FileFormatsTest {
    private fun hint(mime: String?, name: String?) = FormatHint(mime, name)

    @Test fun `every MIME type of the table names its format`() {
        val table = mapOf(
            "application/epub+zip" to DocumentFormat.Epub, "application/x-fictionbook" to DocumentFormat.FictionBook, "application/x-mobipocket-ebook" to DocumentFormat.Mobi,
            "text/plain" to DocumentFormat.PlainText, "text/markdown" to DocumentFormat.Markdown, "text/html" to DocumentFormat.Html, "application/xhtml+xml" to DocumentFormat.Html,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to DocumentFormat.Word,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to DocumentFormat.Excel,
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" to DocumentFormat.PowerPoint,
            "application/vnd.hancom.hwpx" to DocumentFormat.Hancom, "application/haansofthwpx" to DocumentFormat.Hancom,
            "application/vnd.ms-xpsdocument" to DocumentFormat.Xps, "application/oxps" to DocumentFormat.Xps, "application/xps" to DocumentFormat.Xps,
            "application/vnd.comicbook+zip" to DocumentFormat.ComicArchive, "application/x-cbz" to DocumentFormat.ComicArchive, "application/x-cbt" to DocumentFormat.ComicArchive,
            "image/png" to DocumentFormat.Image, "image/jpeg" to DocumentFormat.Image, "image/tiff" to DocumentFormat.Image, "image/bmp" to DocumentFormat.Image, "image/gif" to DocumentFormat.Image,
            "image/jp2" to DocumentFormat.Image, "image/jpx" to DocumentFormat.Image, "image/vnd.adobe.photoshop" to DocumentFormat.Image, "image/x-jbig2" to DocumentFormat.Image,
            "image/x-portable-anymap" to DocumentFormat.Image, "image/x-portable-bitmap" to DocumentFormat.Image, "image/x-portable-graymap" to DocumentFormat.Image,
            "image/x-portable-pixmap" to DocumentFormat.Image, "image/x-portable-arbitrarymap" to DocumentFormat.Image, "image/x-portable-floatmap" to DocumentFormat.Image,
            "image/x-pkm" to DocumentFormat.Image, "image/svg+xml" to DocumentFormat.Svg, "application/pdf" to DocumentFormat.Pdf,
        )
        for ((mime, format) in table) assertEquals(mime, format, FileFormats.formatOf(hint(mime, null)))
    }

    @Test fun `every extension of the table names its format`() {
        val table = mapOf(
            "epub" to DocumentFormat.Epub, "fb2" to DocumentFormat.FictionBook, "mobi" to DocumentFormat.Mobi, "prc" to DocumentFormat.Mobi, "pdb" to DocumentFormat.Mobi,
            "txt" to DocumentFormat.PlainText, "text" to DocumentFormat.PlainText, "log" to DocumentFormat.PlainText, "md" to DocumentFormat.Markdown,
            "html" to DocumentFormat.Html, "htm" to DocumentFormat.Html, "xhtml" to DocumentFormat.Html, "docx" to DocumentFormat.Word, "xlsx" to DocumentFormat.Excel,
            "pptx" to DocumentFormat.PowerPoint, "hwpx" to DocumentFormat.Hancom, "xps" to DocumentFormat.Xps, "oxps" to DocumentFormat.Xps, "cbz" to DocumentFormat.ComicArchive,
            "cbt" to DocumentFormat.ComicArchive, "png" to DocumentFormat.Image, "jpg" to DocumentFormat.Image, "jpeg" to DocumentFormat.Image, "jfif" to DocumentFormat.Image,
            "tif" to DocumentFormat.Image, "tiff" to DocumentFormat.Image, "bmp" to DocumentFormat.Image, "gif" to DocumentFormat.Image, "jp2" to DocumentFormat.Image,
            "jpx" to DocumentFormat.Image, "j2k" to DocumentFormat.Image, "psd" to DocumentFormat.Image, "pbm" to DocumentFormat.Image, "pgm" to DocumentFormat.Image,
            "ppm" to DocumentFormat.Image, "pnm" to DocumentFormat.Image, "pam" to DocumentFormat.Image, "pfm" to DocumentFormat.Image, "pkm" to DocumentFormat.Image,
            "jb2" to DocumentFormat.Image, "jbig2" to DocumentFormat.Image, "svg" to DocumentFormat.Svg, "pdf" to DocumentFormat.Pdf,
        )
        for ((extension, format) in table) assertEquals(extension, format, FileFormats.formatOf(hint(null, "Cacak Cuprija.$extension")))
    }

    @Test fun `the kind of each format`() {
        assertEquals(DocumentKind.Pdf, DocumentFormat.Pdf.kind)
        val flowing = listOf(
            DocumentFormat.Epub, DocumentFormat.FictionBook, DocumentFormat.Mobi, DocumentFormat.PlainText, DocumentFormat.Markdown, DocumentFormat.Html,
            DocumentFormat.Word, DocumentFormat.Excel, DocumentFormat.PowerPoint, DocumentFormat.Hancom,
        )
        for (f in flowing) assertEquals("$f", DocumentKind.Flowing, f.kind)
        for (f in listOf(DocumentFormat.Xps, DocumentFormat.ComicArchive, DocumentFormat.Image, DocumentFormat.Svg)) assertEquals("$f", DocumentKind.Fixed, f.kind)
        assertEquals(setOf(DocumentFormat.Word, DocumentFormat.Excel, DocumentFormat.PowerPoint, DocumentFormat.Hancom, DocumentFormat.Office), DocumentFormat.entries.filter { it.isOffice }.toSet())
    }

    @Test fun `the badge is short, and a PDF has none`() {
        assertNull(DocumentFormat.Pdf.badge)
        assertEquals("EPUB", DocumentFormat.Epub.badge)
        assertEquals("DOCX", DocumentFormat.Word.badge)
        assertEquals("TXT", DocumentFormat.PlainText.badge)
        assertEquals("Image", DocumentFormat.Image.badge)
    }

    @Test fun `the MIME type wins, and a generic or unknown one does not stop the extension`() {
        assertEquals(DocumentFormat.Epub, FileFormats.formatOf(hint("application/epub+zip", "Sabac.txt")))
        assertEquals(DocumentFormat.PlainText, FileFormats.formatOf(hint("application/octet-stream", "Sabac.TXT")))
        assertEquals(DocumentFormat.Epub, FileFormats.formatOf(hint("application/x-something-else", "Sabac.epub")))
        assertEquals("parameters and case are ignored", DocumentFormat.PlainText, FileFormats.formatOf(hint("Text/Plain; charset=UTF-8", null)))
    }

    @Test fun `with neither a type nor an extension that is known, nothing is passed`() {
        assertNull(FileFormats.magicOf(FormatHint.NONE))
        assertNull(FileFormats.magicOf(hint("application/octet-stream", null)))
        assertNull(FileFormats.magicOf(hint("", "")))
        assertNull(FileFormats.magicOf(hint(null, "Zabalj")))
        assertNull("a name that ends in a dot has no extension", FileFormats.magicOf(hint(null, "Zabalj.")))
        assertNull("a hidden file has no extension", FileFormats.magicOf(hint(null, ".epub")))
        assertNull("a format the app does not read", FileFormats.magicOf(hint("application/vnd.oasis.opendocument.text", "Sabac.odt")))
        assertNull(FileFormats.magicOf(hint("image/webp", "Sabac.webp")))
        assertNull("JPEG XR is off the list (cycle 57)", FileFormats.magicOf(hint("image/vnd.ms-photo", "Sabac.jxr")))
        assertNull("a bare .xml is left out on purpose (cycle 54)", FileFormats.magicOf(hint("text/xml", "Sabac.xml")))
    }

    @Test fun `the type MuPDF is told is the one the open test of WO-29 used`() {
        assertEquals("application/epub+zip", FileFormats.magicOf(hint(null, "a.epub")))
        assertEquals("text/plain", FileFormats.magicOf(hint(null, "a.log")))
        assertEquals("text/html", FileFormats.magicOf(hint(null, "a.htm")))
        assertEquals("application/xhtml+xml", FileFormats.magicOf(hint(null, "a.xhtml")))
        assertEquals("application/x-cbt", FileFormats.magicOf(hint(null, "a.cbt")))
        assertEquals("image/jpeg", FileFormats.magicOf(hint(null, "a.jfif")))
        assertEquals("image/jp2", FileFormats.magicOf(hint(null, "a.j2k")))
        assertEquals("image/x-portable-floatmap", FileFormats.magicOf(hint(null, "a.pfm")))
        assertEquals("application/vnd.ms-xpsdocument", FileFormats.magicOf(hint("application/oxps", null)))
    }

    @Test fun `the extension is the last dot of the name, lower case, and a path is ignored`() {
        assertEquals("txt", FileFormats.extensionOf("Cacak.Cuprija.TXT"))
        assertEquals("epub", FileFormats.extensionOf("Documents/Sabac/Zabalj.epub"))
        assertNull(FileFormats.extensionOf(null))
        assertNull(FileFormats.extensionOf("Zabalj"))
    }

    @Test fun `the name MuPDF gives a format is understood when there was no hint`() {
        assertEquals(DocumentFormat.Epub, FileFormats.formatOfEngineName("EPUB"))
        assertEquals(DocumentFormat.FictionBook, FileFormats.formatOfEngineName("FictionBook2"))
        assertEquals(DocumentFormat.Xps, FileFormats.formatOfEngineName("XPS"))
        assertEquals(DocumentFormat.ComicArchive, FileFormats.formatOfEngineName("CBZ"))
        assertEquals(DocumentFormat.Image, FileFormats.formatOfEngineName("PNG"))
        // the names the phone's MuPDF gave the samples
        assertEquals("the general Office, never a guessed DOCX (cycle 62)", DocumentFormat.Office, FileFormats.formatOfEngineName("Office document"))
        assertEquals(DocumentFormat.ComicArchive, FileFormats.formatOfEngineName("zip"))
        assertEquals(DocumentFormat.ComicArchive, FileFormats.formatOfEngineName("tar"))
        assertEquals(DocumentFormat.PlainText, FileFormats.formatOfEngineName("Text"))
        assertEquals(DocumentFormat.Markdown, FileFormats.formatOfEngineName("Markdown document"))
        assertEquals(DocumentFormat.Html, FileFormats.formatOfEngineName("HTML5"))
        assertEquals(DocumentFormat.Html, FileFormats.formatOfEngineName("XHTML"))
        for (image in listOf("TIFF", "BMP", "PNM", "JBIG2", "Image")) assertEquals(image, DocumentFormat.Image, FileFormats.formatOfEngineName(image))
        assertEquals(DocumentFormat.FictionBook, FileFormats.formatOfEngineName("FictionBook2"))
        assertNull(FileFormats.formatOfEngineName("Something New"))
        assertNull(FileFormats.formatOfEngineName(null))
    }

    @Test fun `what MuPDF says the file is wins over the hint (the reviewer's three rows)`() {
        assertEquals("an EPUB a provider calls text/plain", DocumentFormat.Epub, FileFormats.resolve(hint("text/plain", "Sabac.txt"), DocumentKind.Flowing, "EPUB"))
        assertEquals("an EPUB named .docx: not Office", DocumentFormat.Epub, FileFormats.resolve(hint(null, "Sabac.docx"), DocumentKind.Flowing, "EPUB"))
        // the names MuPDF really gives (measured on the phone, `mupdf-format-names.txt`): all four Office formats are "Office document"
        assertEquals("an Office file called text/html: the hint names no Office format, so the general Office", DocumentFormat.Office, FileFormats.resolve(hint("text/html", null), DocumentKind.Flowing, "Office document"))
        assertTrue("an Office file called text/html still gets the Office notice", FileFormats.resolve(hint("text/html", null), DocumentKind.Flowing, "Office document").isOffice)
        assertEquals("an Excel file with its own type: Excel", DocumentFormat.Excel, FileFormats.resolve(hint("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", null), DocumentKind.Flowing, "Office document"))
        assertTrue("a book named .docx gets no Office notice", !FileFormats.resolve(hint(null, "Sabac.docx"), DocumentKind.Flowing, "EPUB").isOffice)
    }

    @Test fun `the hint tells apart what one MuPDF handler reads, and names what MuPDF does not name`() {
        assertEquals("plain text, Markdown and HTML are one handler: the hint decides", DocumentFormat.PlainText, FileFormats.resolve(hint("text/plain", null), DocumentKind.Flowing, "HTML"))
        assertEquals(DocumentFormat.Markdown, FileFormats.resolve(hint(null, "Cacak.md"), DocumentKind.Flowing, "HTML"))
        assertEquals("no hint: what MuPDF says", DocumentFormat.Html, FileFormats.resolve(FormatHint.NONE, DocumentKind.Flowing, "HTML"))
        assertEquals("MuPDF names nothing we know: the hint", DocumentFormat.Hancom, FileFormats.resolve(hint("application/vnd.hancom.hwpx", null), DocumentKind.Flowing, "Something New"))
        assertEquals("a hint of another kind than the document is not believed", DocumentFormat.Html, FileFormats.resolve(hint("image/png", null), DocumentKind.Flowing, null))
        assertEquals("neither: the best guess of the kind", DocumentFormat.Image, FileFormats.resolve(FormatHint.NONE, DocumentKind.Fixed, null))
        assertEquals("a PDF is a PDF whatever the hint says", DocumentFormat.Pdf, FileFormats.resolve(hint("application/epub+zip", "Sabac.epub"), DocumentKind.Pdf, "EPUB"))
    }

    @Test fun `a layout must be sensible`() {
        assertEquals(360f, LayoutSpec.DEFAULT.widthPt, 0f)
        for (bad in listOf({ LayoutSpec(0f, 640f, 12f) }, { LayoutSpec(360f, Float.NaN, 12f) }, { LayoutSpec(360f, 640f, 0f) }, { LayoutSpec(99_999f, 640f, 12f) })) {
            try {
                bad()
                fail("a layout out of range must be refused")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    // ---------------------------------------------------------------- WO-28: the general Office badge, what the app was told, the accepted types

    @Test fun `an Office file with no extension and a generic type gets the general Office badge and the notice`() {
        for (h in listOf(FormatHint.NONE, hint("application/octet-stream", null), hint("application/octet-stream", "Sabac"), hint(null, "Zabalj.bin"), hint("text/html", null))) {
            val f = FileFormats.resolve(h, DocumentKind.Flowing, "Office document")
            assertEquals("$h", DocumentFormat.Office, f)
            assertEquals("Office", f.badge)
            assertTrue(f.isOffice)
            assertEquals(DocumentKind.Flowing, f.kind)
        }
        assertEquals("a name that says which Office format wins over the general one", DocumentFormat.Word, FileFormats.resolve(hint(null, "Cacak.docx"), DocumentKind.Flowing, "Office document"))
        assertEquals(DocumentFormat.Hancom, FileFormats.resolve(hint(null, "Cacak.hwpx"), DocumentKind.Flowing, "Office document"))
    }

    @Test fun `told it is a PDF keeps F-05, and a name or a type of another format is another file`() {
        assertEquals(FileFormats.Told.ItIsAPdf, FileFormats.toldAbout(hint("application/pdf", null)))
        assertEquals("a pdf name and no type", FileFormats.Told.ItIsAPdf, FileFormats.toldAbout(hint(null, "Cacak.pdf")))
        assertEquals("a pdf name and a generic type", FileFormats.Told.ItIsAPdf, FileFormats.toldAbout(hint("application/octet-stream", "Cacak Cuprija.PDF")))
        assertEquals("the type wins over the name", FileFormats.Told.ItIsAPdf, FileFormats.toldAbout(hint("application/pdf", "Cacak.epub")))
        assertEquals(FileFormats.Told.ItIsAnother("EPUB"), FileFormats.toldAbout(hint("application/epub+zip", "Cacak.epub")))
        assertEquals("the type wins over the name", FileFormats.Told.ItIsAnother("EPUB"), FileFormats.toldAbout(hint("application/epub+zip", "Cacak.pdf")))
        assertEquals("a name only", FileFormats.Told.ItIsAnother("EPUB"), FileFormats.toldAbout(hint(null, "Cacak.epub")))
        assertEquals("a name and a generic type", FileFormats.Told.ItIsAnother("DOCX"), FileFormats.toldAbout(hint("application/octet-stream", "Sabac.docx")))
        assertEquals("a file F-98 says it cannot read is named too", FileFormats.Told.ItIsAnother("ODT"), FileFormats.toldAbout(hint("application/vnd.oasis.opendocument.text", null)))
        assertEquals(FileFormats.Told.ItIsAnother("ODT"), FileFormats.toldAbout(hint(null, "Zabalj.odt")))
        assertEquals(FileFormats.Told.ItIsAnother("WebP"), FileFormats.toldAbout(hint("image/webp", null)))
        assertEquals("a short word extension is named in capitals", FileFormats.Told.ItIsAnother("XYZZY"), FileFormats.toldAbout(hint(null, "Valjevo.xyzzy")))
        assertEquals("a type nobody can name still says it is another format, with no name", FileFormats.Told.ItIsAnother(null), FileFormats.toldAbout(hint("application/x-thing-we-never-heard-of", null)))
        assertEquals("neither a name nor a type", FileFormats.Told.Nothing, FileFormats.toldAbout(FormatHint.NONE))
        assertEquals("a generic type and no name", FileFormats.Told.Nothing, FileFormats.toldAbout(hint("application/octet-stream", null)))
        assertEquals("a name with no extension and no type", FileFormats.Told.Nothing, FileFormats.toldAbout(hint(null, "Cacak Cuprija")))
    }

    @Test fun `the types the app accepts are exactly the table, never a wildcard and never JPEG XR`() {
        val types = FileFormats.acceptedMimeTypes
        assertTrue("no wildcard type", types.none { it.contains('*') })
        for (jxr in listOf("image/vnd.ms-photo", "image/jxr")) assertTrue("$jxr is not accepted", jxr !in types)
        for (jxr in listOf("jxr", "wdp", "hdp")) assertTrue("$jxr is not accepted", jxr !in FileFormats.acceptedExtensions)
        for (odf in listOf("application/vnd.oasis.opendocument.text", "text/csv", "image/webp")) assertTrue("$odf is not readable", odf !in types)
        assertEquals("PDF and the table's types, 36 in all", 36, types.size)
        assertEquals(types.sorted(), types)
    }

    // ---------------------------------------------------------------- the type Share sends (cycle 65)

    private fun shared(format: DocumentFormat?, mime: String?, name: String?, head: ByteArray? = null) = FileFormats.shareTypeOf(format, FormatHint(mime, name), name, head)

    @Test fun `a PDF is sent as a PDF whatever its name says`() {
        assertEquals("application/pdf", shared(DocumentFormat.Pdf, null, "Cacak"))
        assertEquals("application/pdf", shared(DocumentFormat.Pdf, "application/octet-stream", "Cacak.epub"))
    }

    @Test fun `an e-book whose name has no ending is sent as that e-book, never as a PDF`() {
        assertEquals("application/epub+zip", shared(DocumentFormat.Epub, null, "Cacak Cuprija"))
        assertEquals("application/epub+zip", shared(DocumentFormat.Epub, null, null))
        assertEquals("application/x-mobipocket-ebook", shared(DocumentFormat.Mobi, "application/octet-stream", "Zabalj"))
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", shared(DocumentFormat.Word, null, "Sabac"))
    }

    @Test fun `a name that says pdf on a file that is an EPUB is sent as an EPUB`() {
        assertEquals("application/epub+zip", shared(DocumentFormat.Epub, null, "Cacak.pdf"))
        assertEquals("application/epub+zip", shared(DocumentFormat.Epub, "application/pdf", "Cacak.pdf"))
    }

    @Test fun `a format with several types is sent as the entry the file matched`() {
        assertEquals("application/xhtml+xml", shared(DocumentFormat.Html, null, "Cacak.xhtml"))
        assertEquals("text/html", shared(DocumentFormat.Html, null, "Cacak.htm"))
        assertEquals("application/xhtml+xml", shared(DocumentFormat.Html, "application/xhtml+xml", "Cacak"))
        assertEquals("application/x-cbt", shared(DocumentFormat.ComicArchive, null, "Sabac.cbt"))
        assertEquals("application/vnd.ms-xpsdocument", shared(DocumentFormat.Xps, "application/oxps", "Sabac"))
        assertEquals("image/gif", shared(DocumentFormat.Image, null, "Sabac.gif"))
        assertEquals("image/jpeg", shared(DocumentFormat.Image, "image/jpeg", "Sabac"))
        assertEquals("image/jp2", shared(DocumentFormat.Image, "image/jpx", "Sabac"))
    }

    @Test fun `a type of another format than the file is not taken`() {
        // an EPUB a provider calls text/plain is an EPUB
        assertEquals("application/epub+zip", shared(DocumentFormat.Epub, "text/plain", "Cacak.txt"))
    }

    @Test fun `a picture with no ending and no type is sent as what its first bytes say`() {
        fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        assertEquals("image/jpeg", shared(DocumentFormat.Image, null, "Sabac", bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10)))
        assertEquals("image/png", shared(DocumentFormat.Image, null, null, bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertEquals("image/gif", shared(DocumentFormat.Image, null, null, "GIF89a".toByteArray()))
        assertEquals("image/bmp", shared(DocumentFormat.Image, null, null, "BM".toByteArray() + ByteArray(8)))
        assertEquals("image/tiff", shared(DocumentFormat.Image, null, null, bytes(0x49, 0x49, 0x2A, 0x00)))
        assertEquals("image/tiff", shared(DocumentFormat.Image, null, null, bytes(0x4D, 0x4D, 0x00, 0x2A)))
        assertEquals("image/jp2", shared(DocumentFormat.Image, null, null, bytes(0, 0, 0, 0x0C, 0x6A, 0x50, 0x20, 0x20)))
        assertEquals("image/vnd.adobe.photoshop", shared(DocumentFormat.Image, null, null, "8BPS".toByteArray()))
        assertEquals("no signature, nothing known: the last resort", "application/octet-stream", shared(DocumentFormat.Image, null, "Sabac", "P6 1 1 255".toByteArray()))
        assertEquals("an empty file", "application/octet-stream", shared(DocumentFormat.Image, null, null, ByteArray(0)))
        assertEquals("the first bytes are truer than a wrong name or hint", "image/png", shared(DocumentFormat.Image, null, "Sabac.gif", bytes(0x89, 0x50, 0x4E, 0x47)))
        assertEquals("the first bytes are truer than a wrong hint", "image/jpeg", shared(DocumentFormat.Image, "image/png", "Sabac.png", bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("bytes that are no known signature: the hint's entry", "image/gif", shared(DocumentFormat.Image, "image/gif", "Sabac", "P6 1 1 255".toByteArray()))
    }

    @Test fun `an Office file with no one type is sent as the last resort, never as a PDF`() {
        assertEquals("application/octet-stream", shared(DocumentFormat.Office, "text/html", "Cacak"))
        assertEquals("application/octet-stream", shared(DocumentFormat.Office, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Cacak.docx"))
    }

    @Test fun `a format not known sends the name's type, else the last resort`() {
        assertEquals("application/epub+zip", shared(null, null, "Cacak.epub"))
        assertEquals("application/octet-stream", shared(null, null, "Cacak"))
        assertEquals("application/octet-stream", shared(null, null, null))
        assertEquals("a type no one knows is not guessed", "application/octet-stream", shared(null, null, "Cacak.odt"))
    }

    @Test fun `every format of the table has a type to send or the last resort, and only a PDF is a PDF`() {
        for (format in DocumentFormat.entries) {
            val type = shared(format, null, null)
            if (format == DocumentFormat.Pdf) assertEquals("application/pdf", type) else assertTrue("$format must not be sent as a PDF: $type", type != "application/pdf")
        }
    }

    @Test fun `the ending of a type is the first extension of its entry, and a type with none has none`() {
        assertEquals("epub", FileFormats.extensionForType("application/epub+zip"))
        assertEquals("docx", FileFormats.extensionForType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("pdf", FileFormats.extensionForType("application/pdf"))
        assertEquals("jpg", FileFormats.extensionForType("image/jpeg"))
        assertEquals("png", FileFormats.extensionForType("image/png"))
        assertEquals("tif", FileFormats.extensionForType("image/tiff"))
        assertEquals("html", FileFormats.extensionForType("text/html"))
        assertEquals("xhtml", FileFormats.extensionForType("application/xhtml+xml"))
        assertEquals("cbt", FileFormats.extensionForType("application/x-cbt"))
        assertNull("the last resort has no ending", FileFormats.extensionForType(FileFormats.OCTET_STREAM))
        assertNull(FileFormats.extensionForType("text/csv"))
        assertNull(FileFormats.extensionForType(""))
        for (type in FileFormats.acceptedMimeTypes) assertTrue("$type has an ending", FileFormats.extensionForType(type) != null)
    }
}
