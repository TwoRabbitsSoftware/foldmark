// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * What the pages of a document are like (F-98, WO-27).
 * - [Pdf]: a PDF. The only kind that can be edited and saved.
 * - [Flowing]: the text is laid out into pages for the window (an e-book, text, Markdown, HTML, an Office file): the page count and the page size follow a [LayoutSpec].
 * - [Fixed]: the pages have their own size, as in a PDF (XPS, a comic archive, a picture, SVG).
 */
enum class DocumentKind { Pdf, Flowing, Fixed }

/**
 * The formats F-98 promises, with the kind each belongs to and the short name Home's badge shows for it ("EPUB", "DOCX", "TXT", "Image"; a PDF has none).
 * A file whose format neither MuPDF's own name for it nor the hint names gets the best guess its [DocumentKind] allows (a flowing file is HTML, a fixed one an image): the badge is then a guess.
 */
enum class DocumentFormat(val kind: DocumentKind, val badge: String?) {
    Pdf(DocumentKind.Pdf, null),
    Epub(DocumentKind.Flowing, "EPUB"),
    FictionBook(DocumentKind.Flowing, "FB2"),
    Mobi(DocumentKind.Flowing, "MOBI"),
    PlainText(DocumentKind.Flowing, "TXT"),
    Markdown(DocumentKind.Flowing, "MD"),
    Html(DocumentKind.Flowing, "HTML"),
    Word(DocumentKind.Flowing, "DOCX"),
    Excel(DocumentKind.Flowing, "XLSX"),
    PowerPoint(DocumentKind.Flowing, "PPTX"),
    Hancom(DocumentKind.Flowing, "HWPX"),

    /** An Office file whose kind the hint does not name (F-98, cycle 62): MuPDF names all four Office formats "Office document", so when no extension or type says which, the badge is "Office", never a guessed DOCX. */
    Office(DocumentKind.Flowing, "Office"),
    Xps(DocumentKind.Fixed, "XPS"),
    ComicArchive(DocumentKind.Fixed, "CBZ"),
    Image(DocumentKind.Fixed, "Image"),
    Svg(DocumentKind.Fixed, "SVG"),
    ;

    /** The Office formats: their layout is approximate (F-98: a notice the first time each file opens). */
    val isOffice: Boolean get() = this == Word || this == Excel || this == PowerPoint || this == Hancom || this == Office
}

/**
 * What the app knows about a file's type before it opens it: the MIME type the provider gave and the display name. Either may be null, and a MIME type may be generic
 * (`application/octet-stream`). Used by [FileFormats] to name the format and to tell MuPDF which handler to use.
 */
data class FormatHint(val mimeType: String?, val fileName: String?) {
    companion object {
        val NONE = FormatHint(null, null)
    }
}

/**
 * How a flowing document is laid out: the page is [widthPt] by [heightPt] points and the text is [emPt] points high (F-98: the page area less the margins at 1 dp = 1 pt; `em` from the
 * text size). Two layouts are the same only when all three numbers are.
 */
data class LayoutSpec(val widthPt: Float, val heightPt: Float, val emPt: Float) {
    init {
        require(widthPt.isFinite() && widthPt >= MIN_SIDE && widthPt <= MAX_SIDE) { "width out of range: $widthPt" }
        require(heightPt.isFinite() && heightPt >= MIN_SIDE && heightPt <= MAX_SIDE) { "height out of range: $heightPt" }
        require(emPt.isFinite() && emPt >= MIN_EM && emPt <= MAX_EM) { "em out of range: $emPt" }
    }

    companion object {
        const val MIN_SIDE = 50f
        const val MAX_SIDE = 5_000f
        const val MIN_EM = 4f
        const val MAX_EM = 100f

        /** What a flowing document is laid out at when no window is known yet (a phone's page area, the text at the default size). */
        val DEFAULT = LayoutSpec(360f, 640f, 12f)
    }
}

/**
 * **Where a page is in a flowing document, in numbers that outlive the layout and the engine process** (F-98, cycle 59): the [chapter] (an EPUB's spine item; the other flowing formats are one chapter, 0),
 * the page within it and how many pages that chapter has **in the layout the position was taken in**. A chapter does not change with the layout; the page inside it does, so the position of a page in another layout is the same
 * proportion of the chapter. Plain numbers: no MuPDF pointer is involved (a MuPDF bookmark is a pointer into one open document and is never kept).
 */
data class FlowPosition(val chapter: Int, val pageInChapter: Int, val chapterPages: Int) {
    init {
        require(chapter >= 0 && chapterPages >= 1 && pageInChapter in 0 until chapterPages) { "not a place in a chapter: $chapter, $pageInChapter of $chapterPages" }
    }
}

/**
 * Where a reader was in a flowing document, in a form that survives a new layout **and a new process** (F-98, the place note, cycle 59): the layout the note was taken in, how many pages that layout had, the
 * [chapter] place (the chapter, the page within it and that chapter's page count) and, when the page has words, **the first words of the page** ([anchor]). **The layout and the chapter place are always kept; the words are
 * optional** (a page of only a picture has none). A [chapter] of -1 says the chapter is not known (the note was written before the engine could say): [pageInChapter] and [chapterPages] are then the page and the page count of
 * the whole document, and the place is found by that proportion.
 */
data class FlowPlace(val layout: LayoutSpec, val pageCount: Int, val chapter: Int, val pageInChapter: Int, val chapterPages: Int, val anchor: String?) {
    init {
        require(pageCount >= 1 && chapterPages >= 1 && pageInChapter in 0 until chapterPages) { "not a flow place" }
    }

    /** The position in the chapter, or null when the chapter is not known. */
    val position: FlowPosition? get() = if (chapter >= 0) FlowPosition(chapter, pageInChapter, chapterPages) else null
}

/**
 * Names the format of a file from its MIME type or its extension, and the type to tell MuPDF (F-98 "Opening", cycle 57). Pure: no Android.
 *
 * The rule: the MIME type if the provider gave one that is in F-98's table; otherwise (missing, generic like `application/octet-stream`, or not in the table) the file name's extension if it is in
 * the table; otherwise nothing, and MuPDF recognises the file from its content (every format but plain text).
 */
object FileFormats {
    private class Entry(val format: DocumentFormat, val magic: String, val mimeTypes: List<String>, val extensions: List<String>)

    private val entries = listOf(
        Entry(DocumentFormat.Pdf, "application/pdf", listOf("application/pdf"), listOf("pdf")),
        Entry(DocumentFormat.Epub, "application/epub+zip", listOf("application/epub+zip"), listOf("epub")),
        Entry(DocumentFormat.FictionBook, "application/x-fictionbook", listOf("application/x-fictionbook"), listOf("fb2")),
        Entry(DocumentFormat.Mobi, "application/x-mobipocket-ebook", listOf("application/x-mobipocket-ebook"), listOf("mobi", "prc", "pdb")),
        Entry(DocumentFormat.PlainText, "text/plain", listOf("text/plain"), listOf("txt", "text", "log")),
        Entry(DocumentFormat.Markdown, "text/markdown", listOf("text/markdown"), listOf("md")),
        Entry(DocumentFormat.Html, "text/html", listOf("text/html"), listOf("html", "htm")),
        Entry(DocumentFormat.Html, "application/xhtml+xml", listOf("application/xhtml+xml"), listOf("xhtml")),
        Entry(DocumentFormat.Word, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"), listOf("docx")),
        Entry(DocumentFormat.Excel, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", listOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"), listOf("xlsx")),
        Entry(DocumentFormat.PowerPoint, "application/vnd.openxmlformats-officedocument.presentationml.presentation", listOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"), listOf("pptx")),
        Entry(DocumentFormat.Hancom, "application/vnd.hancom.hwpx", listOf("application/vnd.hancom.hwpx", "application/haansofthwpx"), listOf("hwpx")),
        Entry(DocumentFormat.Xps, "application/vnd.ms-xpsdocument", listOf("application/vnd.ms-xpsdocument", "application/oxps", "application/xps"), listOf("xps", "oxps")),
        Entry(DocumentFormat.ComicArchive, "application/vnd.comicbook+zip", listOf("application/vnd.comicbook+zip", "application/x-cbz"), listOf("cbz")),
        Entry(DocumentFormat.ComicArchive, "application/x-cbt", listOf("application/x-cbt"), listOf("cbt")),
        Entry(DocumentFormat.Svg, "image/svg+xml", listOf("image/svg+xml"), listOf("svg")),
    )

    /** The images, each with the type MuPDF is told for it (the PNM family has one type per member). */
    private val images: List<Triple<String, List<String>, List<String>>> = listOf(
        Triple("image/png", listOf("image/png"), listOf("png")),
        Triple("image/jpeg", listOf("image/jpeg"), listOf("jpg", "jpeg", "jfif")),
        Triple("image/tiff", listOf("image/tiff"), listOf("tif", "tiff")),
        Triple("image/bmp", listOf("image/bmp"), listOf("bmp")),
        Triple("image/gif", listOf("image/gif"), listOf("gif")),
        Triple("image/jp2", listOf("image/jp2", "image/jpx"), listOf("jp2", "jpx", "j2k")),
        Triple("image/vnd.adobe.photoshop", listOf("image/vnd.adobe.photoshop"), listOf("psd")),
        Triple("image/x-jbig2", listOf("image/x-jbig2"), listOf("jb2", "jbig2")),
        Triple("image/x-portable-bitmap", listOf("image/x-portable-bitmap"), listOf("pbm")),
        Triple("image/x-portable-graymap", listOf("image/x-portable-graymap"), listOf("pgm")),
        Triple("image/x-portable-pixmap", listOf("image/x-portable-pixmap"), listOf("ppm")),
        Triple("image/x-portable-anymap", listOf("image/x-portable-anymap"), listOf("pnm")),
        Triple("image/x-portable-arbitrarymap", listOf("image/x-portable-arbitrarymap"), listOf("pam")),
        Triple("image/x-portable-floatmap", listOf("image/x-portable-floatmap"), listOf("pfm")),
        Triple("image/x-pkm", listOf("image/x-pkm"), listOf("pkm")),
    )

    /** One answer: the format and the type to give MuPDF. */
    class Named(val format: DocumentFormat, val magic: String)

    private val byMime: Map<String, Named>
    private val byExtension: Map<String, Named>

    init {
        val mime = HashMap<String, Named>()
        val ext = HashMap<String, Named>()
        for (e in entries) {
            val named = Named(e.format, e.magic)
            e.mimeTypes.forEach { mime[it] = named }
            e.extensions.forEach { ext[it] = named }
        }
        for ((magic, mimeTypes, extensions) in images) {
            val named = Named(DocumentFormat.Image, magic)
            mimeTypes.forEach { mime[it] = named }
            extensions.forEach { ext[it] = named }
        }
        byMime = mime
        byExtension = ext
    }

    /** The file name's extension, lower case, without the dot, or null when there is none ("report.final.TXT" gives "txt"; a name that ends in a dot, or has only a leading dot, has none). */
    fun extensionOf(fileName: String?): String? {
        val name = fileName?.substringAfterLast('/')?.trim() ?: return null
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return null
        return name.substring(dot + 1).lowercase()
    }

    /** The MIME type without its parameters ("text/plain; charset=utf-8" gives "text/plain"), lower case, or null when it is blank. */
    private fun cleanMime(mimeType: String?): String? = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /**
     * The format [hint] names and the type to give MuPDF, or null when the hint names none: nothing is passed then. The MIME type wins when it is in the table; a generic or unknown one
     * does not stop the extension from being used.
     */
    fun named(hint: FormatHint): Named? {
        cleanMime(hint.mimeType)?.let { byMime[it] }?.let { return it }
        return extensionOf(hint.fileName)?.let { byExtension[it] }
    }

    /** The format [hint] names, or null. */
    fun formatOf(hint: FormatHint): DocumentFormat? = named(hint)?.format

    /**
     * **Every MIME type the app accepts** (F-98's table and PDF): what the intent filters and the file picker take, nothing wider (never a wildcard type; JPEG XR is not in it). The manifest's filters are checked against this list.
     */
    val acceptedMimeTypes: List<String> get() = byMime.keys.sorted()

    /** Every extension the app tells apart, lower case, for the providers that give no type (the manifest's path filters are checked against this list). */
    val acceptedExtensions: List<String> get() = byExtension.keys.sorted()

    /** What the app was told about a file that MuPDF could not read, for D-04 (F-98 "Opening", WO-28 step 8): see [toldAbout]. */
    sealed interface Told {
        /** The type or the name says it is a PDF (`application/pdf`; or no type, or a generic one such as `application/octet-stream`, and a `.pdf` name): F-05's "not a PDF" is true. */
        data object ItIsAPdf : Told

        /** The name or the type says it is another format: "Foldmark can't open this [typeName] file", or the general text when no short name is known ([typeName] null). */
        data class ItIsAnother(val typeName: String?) : Told

        /** Neither a name nor a type: the general text, "Foldmark can't open this file." */
        data object Nothing : Told
    }

    /**
     * **What the app was told about a file** (the one rule of "told it is a PDF", from [named]): the MIME type wins when it is in the table, a missing or generic one lets the extension speak. A PDF is [Told.ItIsAPdf];
     * a format of the table or one the app knows by name (OpenDocument, the old Office files, RTF, CSV, WebP, comic RAR...) is [Told.ItIsAnother] with its short name; **a name or a type of anything else is
     * [Told.ItIsAnother] with no name** (a short word extension is shown in capitals); neither a name nor a type is [Told.Nothing].
     */
    fun toldAbout(hint: FormatHint): Told {
        named(hint)?.let { return if (it.format == DocumentFormat.Pdf) Told.ItIsAPdf else Told.ItIsAnother(it.format.badge) }
        val mime = cleanMime(hint.mimeType)
        val extension = extensionOf(hint.fileName)
        // a type we know by name, then an extension we know, then a short word extension
        mime?.let { otherTypesByMime[it] }?.let { return Told.ItIsAnother(it) }
        extension?.let { otherTypesByExtension[it] }?.let { return Told.ItIsAnother(it) }
        if (extension != null && extension.length in 2..5 && extension.all { it in 'a'..'z' }) return Told.ItIsAnother(extension.uppercase())
        if (mime != null && mime !in GENERIC_TYPES) return Told.ItIsAnother(null)
        return Told.Nothing
    }

    /** Types that say nothing about the file (what a provider gives when it does not know). */
    private val GENERIC_TYPES = setOf("application/octet-stream", "binary/octet-stream", "application/x-unknown", "application/unknown", "*/*")

    /** The formats F-98 names as **not readable**, by extension (their short names), and by MIME type. */
    private val otherTypesByExtension = mapOf(
        "odt" to "ODT", "ods" to "ODS", "odp" to "ODP", "odg" to "ODG", "doc" to "DOC", "xls" to "XLS", "ppt" to "PPT", "rtf" to "RTF", "csv" to "CSV", "webp" to "WebP",
        "cbr" to "CBR", "rar" to "RAR", "zip" to "ZIP", "gz" to "GZ", "tgz" to "TGZ", "7z" to "7Z",
    )
    private val otherTypesByMime = mapOf(
        "application/vnd.oasis.opendocument.text" to "ODT", "application/vnd.oasis.opendocument.spreadsheet" to "ODS", "application/vnd.oasis.opendocument.presentation" to "ODP",
        "application/msword" to "DOC", "application/vnd.ms-excel" to "XLS", "application/vnd.ms-powerpoint" to "PPT", "application/rtf" to "RTF", "text/rtf" to "RTF",
        "text/csv" to "CSV", "image/webp" to "WebP", "application/vnd.comicbook-rar" to "CBR", "application/x-cbr" to "CBR", "application/vnd.rar" to "RAR",
        "application/zip" to "ZIP", "application/gzip" to "GZ", "application/x-7z-compressed" to "7Z",
    )

    /** The formats one MuPDF handler reads (HTML pages, Markdown and plain text become HTML first): its own name for the format cannot tell them apart, so the hint may. */
    private val sameHandler = setOf(DocumentFormat.Html, DocumentFormat.Markdown, DocumentFormat.PlainText)

    /**
     * **The format of a document that opened** (F-98, cycle 59, the reviewer's MIN-3): **what MuPDF says it is wins** when its name is one we know (an EPUB a provider calls `text/plain` is an EPUB, a Word file called
     * `text/html` is Word, and a book named `.docx` gets no Office notice). The hint is for opening (plain text needs it) and tells apart the formats one MuPDF handler reads (HTML, Markdown, plain text) or names a format
     * MuPDF does not name. A PDF is a PDF whatever the hint says. With neither, the best guess the [kind] allows (a flowing file is HTML, a fixed one an image).
     */
    fun resolve(hint: FormatHint?, kind: DocumentKind, engineName: String?): DocumentFormat {
        if (kind == DocumentKind.Pdf) return DocumentFormat.Pdf
        val byContent = formatOfEngineName(engineName)
        val byHint = hint?.let { formatOf(it) }
        return when {
            byContent != null && byContent in sameHandler && byHint != null && byHint in sameHandler -> byHint
            // the four Office formats have one name for MuPDF (the general [DocumentFormat.Office]): the hint says which when it names an Office format; a book named .docx is no Office file, but a DOCX called text/html is
            byContent == DocumentFormat.Office && byHint != null && byHint.isOffice -> byHint
            byContent != null -> byContent
            byHint != null && byHint.kind == kind -> byHint
            else -> when (kind) {
                DocumentKind.Flowing -> DocumentFormat.Html
                else -> DocumentFormat.Image
            }
        }
    }

    /** The type to give MuPDF for [hint] (the type MuPDF opens a stream with), or null: pass nothing. */
    fun magicOf(hint: FormatHint): String? = named(hint)?.magic

    /** The type of a file that is nothing in particular: what Share sends when it does not know the type, and never `application/pdf` for a file that is not a PDF (F-98, cycle 65). */
    const val OCTET_STREAM = "application/octet-stream"

    /**
     * **The type Share sends** (F-98 "Read only", cycle 65): the exact type the file was recognised as, by what the app opened ([format]), not by the name alone. A PDF is `application/pdf` whatever its name says;
     * [DocumentFormat.Office] (a format with no one type) is [OCTET_STREAM]. For the others: the table's type of the entry the [hint] named, when that entry is of this format; else the entry the [fileName]'s extension
     * names, when it is of this format; else the format's only type (an EPUB is `application/epub+zip` whatever it is called); else [OCTET_STREAM]. **A picture is typed by its first bytes ([head]) first** (MuPDF's own name for a picture is "image", whichever of the eleven it is).
     * [DocumentFormat.Office] is [OCTET_STREAM] always: a provider's Office type makes the format Word, Excel, PowerPoint or Hancom (they have their own table types), so `Office` is left only when the provider gave no type, a generic one or a wrong one, which is never passed on (cycle 62: never guess DOCX).
     * **[format] null** (not known): the name's extension only, else [OCTET_STREAM].
     */
    fun shareTypeOf(format: DocumentFormat?, hint: FormatHint?, fileName: String?, head: ByteArray?): String {
        val byName = named(FormatHint(null, fileName))
        if (format == null) return byName?.magic ?: OCTET_STREAM
        if (format == DocumentFormat.Pdf) return "application/pdf"
        if (format == DocumentFormat.Office) return OCTET_STREAM
        // a picture is one of eleven types and MuPDF names them all "image": its first bytes say which one it is, and they are truer than a hint that may be wrong
        if (format == DocumentFormat.Image) head?.let { imageTypeOfBytes(it) }?.let { return it }
        hint?.let { named(it) }?.takeIf { it.format == format }?.let { return it.magic }
        byName?.takeIf { it.format == format }?.let { return it.magic }
        entries.filter { it.format == format }.singleOrNull()?.let { return it.magic }
        return OCTET_STREAM
    }

    /**
     * **The ending a file of [type] is given when its name has none** (Share, cycle 66): the first extension of the table's entry of that type (`application/epub+zip` gives "epub", `image/jpeg` "jpg", `image/png` "png",
     * a Word file's type "docx"), or null when the type is no entry's (`application/octet-stream`, the general Office kind): such a file gets no ending at all, never a guessed one. A PDF's is "pdf".
     */
    fun extensionForType(type: String): String? {
        val clean = cleanMime(type) ?: return null
        val magic = byMime[clean]?.magic ?: clean // a type the table knows under another name (image/jpx, application/oxps) is its entry's
        entries.firstOrNull { it.magic == magic }?.let { return it.extensions.first() }
        return images.firstOrNull { it.first == magic }?.third?.first()
    }

    /** The picture type the first bytes of a file say (JPEG, PNG, GIF, BMP, TIFF, JPEG 2000, Photoshop), or null: the others (the PNM family and so on) have no signature that tells them apart here. */
    fun imageTypeOfBytes(head: ByteArray): String? {
        fun starts(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { (head[it].toInt() and 0xFF) == bytes[it] }
        return when {
            starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            starts(0x89, 0x50, 0x4E, 0x47) -> "image/png"
            starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
            starts(0x42, 0x4D) -> "image/bmp"
            starts(0x49, 0x49, 0x2A, 0x00) || starts(0x4D, 0x4D, 0x00, 0x2A) -> "image/tiff"
            starts(0x38, 0x42, 0x50, 0x53) -> "image/vnd.adobe.photoshop"
            starts(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20) || starts(0xFF, 0x4F, 0xFF, 0x51) -> "image/jp2"
            else -> null
        }
    }

    /** The format for the name MuPDF gives a document's `format` metadata ("EPUB", "FictionBook2", "XPS", "CBZ", "MOBI", "PNG" ...), for a file opened without a hint. Null when it is not one we know. */
    fun formatOfEngineName(name: String?): DocumentFormat? {
        val n = name?.trim()?.lowercase() ?: return null
        return when {
            n.startsWith("pdf") -> DocumentFormat.Pdf
            n.startsWith("epub") -> DocumentFormat.Epub
            n.startsWith("fictionbook") || n == "fb2" -> DocumentFormat.FictionBook
            n.startsWith("mobi") -> DocumentFormat.Mobi
            n.startsWith("xps") || n.startsWith("oxps") -> DocumentFormat.Xps
            n.startsWith("cbz") || n.startsWith("cbt") || n.startsWith("comic") || n == "zip" || n == "tar" -> DocumentFormat.ComicArchive // MuPDF calls a comic archive by its container: zip or tar
            n.startsWith("svg") -> DocumentFormat.Svg
            // MuPDF names all four Office formats "Office document" (measured on the phone: .docx, .xlsx, .pptx and .hwpx alike): the general Office, and [resolve] lets the hint choose among them
            n == "office document" -> DocumentFormat.Office
            n.startsWith("docx") || n.contains("wordprocessing") -> DocumentFormat.Word
            n.startsWith("xlsx") || n.contains("spreadsheet") -> DocumentFormat.Excel
            n.startsWith("pptx") || n.contains("presentation") -> DocumentFormat.PowerPoint
            n.startsWith("hwpx") -> DocumentFormat.Hancom
            n.startsWith("html") || n.startsWith("xhtml") -> DocumentFormat.Html
            n.startsWith("markdown") || n.startsWith("md") -> DocumentFormat.Markdown
            n == "text" || n.startsWith("plain") || n.startsWith("txt") -> DocumentFormat.PlainText
            n == "image" || n in IMAGE_NAMES -> DocumentFormat.Image
            else -> null
        }
    }

    private val IMAGE_NAMES = setOf("png", "jpeg", "jpg", "tiff", "bmp", "gif", "jpeg 2000", "jp2", "psd", "pnm", "pbm", "pgm", "ppm", "pam", "pfm", "pkm", "jbig2")
}
