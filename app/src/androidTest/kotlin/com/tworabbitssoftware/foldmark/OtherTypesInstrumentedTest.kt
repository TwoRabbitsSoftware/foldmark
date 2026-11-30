// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FormatReadOnlyException
import com.tworabbitssoftware.foldmark.core.session.PlaceNoteStore
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * WO-27 (F-98), at the engine and the session, against the real MuPDF in its own process, with WO-29's samples: every format opens with the right kind, format and page count (whichever way the app names
 * it: the MIME type, the extension, or nothing), a plain text file with no name and no type cannot be opened and with `text/plain` it opens, a flowing file is read-only and laid out again at another window size
 * keeps the bookmarked text on the shown page, and the Arabic line of the font check shows. No screen is involved. Sample text is place names.
 */
@RunWith(AndroidJUnit4::class)
class OtherTypesInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine get() = app().engine
    private val folder get() = File(context.cacheDir, "other-types")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val opened = mutableListOf<com.tworabbitssoftware.foldmark.engine.api.DocumentHandle>()
    private val sessions = mutableListOf<DocumentSession>()

    @Before fun setUp() {
        resetApp()
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        runBlocking {
            sessions.forEach { runCatching { it.close() } }
            opened.forEach { runCatching { engine.close(it) } }
            engine.trimMemory() // MuPDF's store (fonts, images) is emptied, as the app does when its UI is hidden: the memory-budget tests that run after these must not start with it
        }
        folder.deleteRecursively()
        resetApp()
    }

    private fun provider(file: File) = FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }

    /** One format of F-98's table, as WO-29's samples: the asset, its extension and MIME type, what the app must report, and the pages it has at least. */
    private class Sample(val asset: String, val extension: String, val mime: String, val format: DocumentFormat, val pages: Int = 1)

    private val samples = listOf(
        Sample("sample.epub", "epub", "application/epub+zip", DocumentFormat.Epub),
        Sample("sample.fb2", "fb2", "application/x-fictionbook", DocumentFormat.FictionBook),
        Sample("sample.mobi", "mobi", "application/x-mobipocket-ebook", DocumentFormat.Mobi),
        Sample("sample.txt", "txt", "text/plain", DocumentFormat.PlainText),
        Sample("sample.md", "md", "text/markdown", DocumentFormat.Markdown),
        Sample("sample.html", "html", "text/html", DocumentFormat.Html),
        Sample("sample.xhtml", "xhtml", "application/xhtml+xml", DocumentFormat.Html),
        Sample("sample.docx", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", DocumentFormat.Word),
        Sample("sample.xlsx", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", DocumentFormat.Excel),
        Sample("sample.pptx", "pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", DocumentFormat.PowerPoint),
        Sample("sample.hwpx", "hwpx", "application/vnd.hancom.hwpx", DocumentFormat.Hancom),
        Sample("sample.xps", "xps", "application/vnd.ms-xpsdocument", DocumentFormat.Xps),
        Sample("sample.cbz", "cbz", "application/vnd.comicbook+zip", DocumentFormat.ComicArchive, pages = 2),
        Sample("sample.cbt", "cbt", "application/x-cbt", DocumentFormat.ComicArchive, pages = 2),
        Sample("sample.png", "png", "image/png", DocumentFormat.Image),
        Sample("sample.jpg", "jpg", "image/jpeg", DocumentFormat.Image),
        Sample("sample.tiff", "tiff", "image/tiff", DocumentFormat.Image, pages = 2),
        Sample("sample.bmp", "bmp", "image/bmp", DocumentFormat.Image),
        Sample("sample.gif", "gif", "image/gif", DocumentFormat.Image),
        Sample("sample.jp2", "jp2", "image/jp2", DocumentFormat.Image),
        Sample("sample.j2k", "j2k", "image/jp2", DocumentFormat.Image),
        Sample("sample.psd", "psd", "image/vnd.adobe.photoshop", DocumentFormat.Image),
        Sample("sample.pbm", "pbm", "image/x-portable-bitmap", DocumentFormat.Image),
        Sample("sample.pgm", "pgm", "image/x-portable-graymap", DocumentFormat.Image),
        Sample("sample.ppm", "ppm", "image/x-portable-pixmap", DocumentFormat.Image),
        Sample("sample.pnm", "pnm", "image/x-portable-anymap", DocumentFormat.Image),
        Sample("sample.pam", "pam", "image/x-portable-arbitrarymap", DocumentFormat.Image),
        Sample("sample.pfm", "pfm", "image/x-portable-floatmap", DocumentFormat.Image),
        Sample("sample.pkm", "pkm", "image/x-pkm", DocumentFormat.Image),
        Sample("sample.jb2", "jb2", "image/x-jbig2", DocumentFormat.Image),
        Sample("sample.svg", "svg", "image/svg+xml", DocumentFormat.Svg),
    )

    private fun open(file: File, hint: FormatHint, layout: LayoutSpec? = null): OpenResult =
        runBlocking { engine.open(provider(file), null, hint, layout) }.also { if (it is OpenResult.Opened) opened += it.handle }

    // ---------------------------------------------------------------- every format

    @Test fun everySampleOpensWithTheRightKindFormatAndPageCountWhicheverWayTheAppNamesIt() {
        val failures = mutableListOf<String>()
        for (s in samples) {
            val file = Fixtures.copyOtherTo(context, s.asset, folder, asName = "blob") // the file is a copy with NO name of its own: only the hint says what it is
            val ways = listOf(
                "by the MIME type" to FormatHint(s.mime, null),
                "by the extension" to FormatHint(null, "Cacak Cuprija.${s.extension}"),
                "by a generic MIME type and the extension" to FormatHint("application/octet-stream", "Cacak.${s.extension.uppercase()}"),
            )
            for ((how, hint) in ways) {
                val r = open(file, hint)
                if (r !is OpenResult.Opened) {
                    failures += "${s.asset} $how: $r"
                    continue
                }
                if (r.format != s.format) failures += "${s.asset} $how: the format is ${r.format}, wanted ${s.format}"
                if (r.kind != s.format.kind) failures += "${s.asset} $how: the kind is ${r.kind}, wanted ${s.format.kind}"
                if (r.pageCount < s.pages) failures += "${s.asset} $how: ${r.pageCount} pages, wanted at least ${s.pages}"
                val size = runCatching { runBlocking { engine.pageSize(r.handle, 0) } }.getOrNull()
                if (size == null || size.widthPt <= 0f || size.heightPt <= 0f) failures += "${s.asset} $how: the first page has no size"
            }
        }
        assertTrue("these opens went wrong:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun everySampleThatMuPdfRecognisesFromItsContentOpensWithNoHintAtAllExceptPlainText() {
        val failures = mutableListOf<String>()
        for (s in samples) {
            val file = Fixtures.copyOtherTo(context, s.asset, folder, asName = "blob")
            val r = open(file, FormatHint.NONE)
            if (s.format == DocumentFormat.PlainText) {
                if (r !is OpenResult.Failed) failures += "${s.asset}: plain text with no name and no type must not open, got $r"
                continue
            }
            if (r !is OpenResult.Opened) {
                failures += "${s.asset}: $r"
                continue
            }
            if (r.kind != s.format.kind) failures += "${s.asset}: the kind is ${r.kind}, wanted ${s.format.kind}"
            if (r.pageCount < s.pages) failures += "${s.asset}: ${r.pageCount} pages, wanted at least ${s.pages}"
            // with no hint at all MuPDF's own name for the file says what it is (the four Office formats share one name: any of them is Office)
            if (s.format.isOffice) { if (!r.format.isOffice) failures += "${s.asset}: the format is ${r.format}, wanted an Office format" } else if (r.format != s.format) failures += "${s.asset}: the format is ${r.format}, wanted ${s.format}"
        }
        assertTrue("these opens went wrong:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun plainTextWithNoNameAndNoTypeCannotBeOpenedAndWithTextPlainOrItsExtensionItOpens() {
        val file = Fixtures.copyOtherTo(context, "sample.txt", folder, asName = "blob")
        assertTrue("no name, no type", open(file, FormatHint.NONE) is OpenResult.Failed)
        assertTrue("a generic type and no name", open(file, FormatHint("application/octet-stream", null)) is OpenResult.Failed)
        assertTrue("the old open that passes nothing", runBlocking { engine.open(provider(file), null) } is OpenResult.Failed)
        val byType = open(file, FormatHint("text/plain", null)) as OpenResult.Opened
        assertEquals(DocumentKind.Flowing, byType.kind)
        assertEquals(DocumentFormat.PlainText, byType.format)
        val byName = open(file, FormatHint(null, "Cuprija.txt")) as OpenResult.Opened
        assertEquals(DocumentKind.Flowing, byName.kind)
        assertTrue(byName.pageCount >= 1)
    }

    @Test fun aPdfOpensAsBeforeWithAnyHint() {
        val file = Fixtures.copyTo(context, Fixtures.PLAIN_TEXT, folder)
        for (hint in listOf(FormatHint.NONE, FormatHint("application/pdf", null), FormatHint(null, "Cacak.pdf"), FormatHint("application/octet-stream", "x"))) {
            val r = open(file, hint) as OpenResult.Opened
            assertEquals("$hint", DocumentKind.Pdf, r.kind)
            assertEquals("$hint", DocumentFormat.Pdf, r.format)
            assertEquals("$hint", 3, r.pageCount)
        }
    }

    @Test fun aFileOfAFormatTheAppDoesNotReadIsRefusedAndTheEngineGoesOn() {
        val junk = File(folder, "Sabac.odt").also { it.writeBytes("PK\u0003\u0004 not an OpenDocument file the engine knows".toByteArray()) }
        assertTrue(open(junk, FormatHint("application/vnd.oasis.opendocument.text", "Sabac.odt")) is OpenResult.Failed)
        val empty = File(folder, "empty.txt").also { it.writeBytes(ByteArray(0)) }
        open(empty, FormatHint("text/plain", "empty.txt")) // an empty text file may open as an empty page or be refused: either way the engine must go on
        val good = Fixtures.copyOtherTo(context, "sample.epub", folder, asName = "blob")
        assertTrue("the engine still opens a file after the refusals", open(good, FormatHint("application/epub+zip", null)) is OpenResult.Opened)
    }

    // ---------------------------------------------------------------- the session

    private var counter = 0

    private fun session(id: String = "doc-flow-${counter++}", notes: PlaceNoteStore? = null): DocumentSession =
        DocumentSession(DocumentId(id), engine, scope, notes).also { sessions += it }

    @Test fun aSessionOverAnEpubIsReadOnlyForGoodAndRefusesEveryEditAndSave() = runBlocking {
        val file = Fixtures.copyOtherTo(context, "sample.epub", folder, asName = "blob")
        val s = session()
        val r = s.open(provider(file), null, hint = FormatHint("application/epub+zip", "Cacak.epub"), layout = LayoutSpec(360f, 640f, 12f))
        assertTrue(r is OpenResult.Opened)
        assertEquals(DocumentKind.Flowing, s.kind.value)
        assertEquals(DocumentFormat.Epub, s.format.value)
        assertTrue(s.readOnly.value)
        assertEquals("the held-back note's condition is false: the reason is the format", ReadOnlyReason.Format, s.readOnlyReason.value)
        val ink = EditOp.AddInk(0, listOf(listOf(InkPoint(5f, 5f), InkPoint(15f, 25f))), 0xFF1E88E5.toInt(), 2f, 1f, AnnotationId("fm-ink"))
        try {
            s.perform(ink)
            fail("an edit of an EPUB must be refused")
        } catch (_: FormatReadOnlyException) {
        }
        try {
            s.writeNewVersion(File(folder, "new.pdf"))
            fail("a save of an EPUB must be refused")
        } catch (_: FormatReadOnlyException) {
        }
        assertFalse("no file was written", File(folder, "new.pdf").exists())
        // it is still read: the first page draws
        val tile = s.renderTile(TileRequest(0, 1f, 0, 0, 200, 200))
        assertTrue("the page is drawn", nonWhite(tile) > 100)
    }

    private fun longEpub(file: File, paragraphs: Int = 150): File = longEpubFile(file, paragraphs)

    private val epubHint = FormatHint("application/epub+zip", "Cacak.epub")
    private val wordPattern = Regex("w\\d{4}")

    /** The words of page [page] that are ours ("w0123"), in the order MuPDF reads them. */
    private suspend fun DocumentSession.wordsOf(page: Int): List<String> = pageText(page).blocks.flatMap { b -> b.lines.flatMap { l -> l.words.map { it.text } } }.filter { wordPattern.matches(it) }

    @Test fun anEpubLaidOutAtTwoWindowSizesKeepsTheBookmarkedTextOnTheShownPage() = runBlocking {
        val file = longEpub(File(folder, "long.epub"))
        val s = session()
        val phone = LayoutSpec(360f, 640f, 12f)
        val unfolded = LayoutSpec(560f, 760f, 18f)
        s.open(provider(file), null, hint = epubHint, layout = phone)
        val pagesPhone = (s.state.value as SessionState.Open).pageCount
        assertTrue("the book fills many pages on the phone ($pagesPhone)", pagesPhone >= 8)
        val reading = pagesPhone / 2
        val firstWord = s.wordsOf(reading).first() // the text at the top of the page the reader is on
        s.updatePlace(Place(reading, 0.5f, 0f, 1f))
        val pagesUnfolded = s.layOut(unfolded)
        assertNotEquals("another layout, another number of pages", pagesPhone, pagesUnfolded)
        val shown = s.place.value.page
        assertTrue("the place is on a page of the new layout", shown in 0 until pagesUnfolded)
        assertTrue("the page shown holds the text that was at the top ($firstWord) in the new layout: ${s.wordsOf(shown)}", firstWord in s.wordsOf(shown))
        // and back again: the text of the top of the unfolded page is on the page shown on the phone
        val topUnfolded = s.wordsOf(shown).first()
        s.layOut(phone)
        assertTrue("back at the phone's layout the page holds $topUnfolded", topUnfolded in s.wordsOf(s.place.value.page))
        assertEquals(phone, s.currentLayout.value)
        // the pictures are of the new layout: the page draws, and the page sizes are the new ones
        val tile = s.renderTile(TileRequest(s.place.value.page, 1f, 0, 0, 200, 200))
        assertTrue(nonWhite(tile) > 100)
    }

    /** WO-27 round 2 (MIN-1): the chapter place is plain numbers the real engine can say and take back: each page has a chapter, a place in it and the chapter's page count; the pages of the chapters add up to the book's; a place maps back to its own page in the same layout and into the same chapter in another. */
    @Test fun theRealEngineSaysWhereAPageIsInItsChapterAndFindsThatPlaceInAnotherLayout() = runBlocking {
        val file = longEpub(File(folder, "chapters.epub"))
        val r = engine.open(provider(file), null, epubHint, LayoutSpec(360f, 640f, 12f)) as OpenResult.Opened
        opened += r.handle
        val positions = (0 until r.pageCount).map { checkNotNull(engine.flowPosition(r.handle, it)) { "page $it has no place" } }
        val chapters = positions.map { it.chapter }.distinct()
        assertTrue("the book has its three chapters (and maybe a contents page): $chapters", chapters.size >= 3)
        assertEquals("the pages of the chapters add up to the pages of the book", r.pageCount, chapters.sumOf { c -> positions.first { it.chapter == c }.chapterPages })
        for ((page, position) in positions.withIndex()) assertEquals("a place maps back to its own page in the same layout", page, engine.pageOf(r.handle, position))
        val where = positions[r.pageCount * 2 / 3]
        val laid = engine.layout(r.handle, LayoutSpec(560f, 760f, 18f))
        assertTrue("another layout, another page count", laid != r.pageCount)
        val now = engine.pageOf(r.handle, where)
        assertEquals("the same place is in the same chapter of the other layout", where.chapter, engine.flowPosition(r.handle, now)?.chapter)
        assertEquals("a page that is not there has no place", null, engine.flowPosition(r.handle, laid + 5))
        Unit
    }

    /** WO-27 round 2 (MIN-3): what the file really is wins over what it is called (the reviewer's three rows, with the real engine and MuPDF's own names). */
    @Test fun theFormatComesFromTheContentWhenMuPdfNamesIt() {
        val epubFile = longEpub(File(folder, "called-text.epub"))
        val docx = Fixtures.copyOtherTo(context, "sample.docx", folder, asName = "called-html")
        val rows = listOf(
            "an EPUB called text/plain" to (open(epubFile, FormatHint("text/plain", null)) to DocumentFormat.Epub),
            "an EPUB named .docx" to (open(epubFile, FormatHint(null, "Sabac.docx")) to DocumentFormat.Epub),
            "a DOCX called text/html (the hint names no Office format: the general Office)" to (open(docx, FormatHint("text/html", null)) to DocumentFormat.Office),
            "a DOCX with a .docx name: Word" to (open(docx, FormatHint(null, "Sabac.docx")) to DocumentFormat.Word),
        )
        val wrong = rows.mapNotNull { (name, got) -> val result = got.first as? OpenResult.Opened; if (result == null) "$name: $result" else if (result.format != got.second) "$name: ${result.format}, wanted ${got.second}" else null }
        assertTrue("the content must win:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** The names MuPDF gives the formats, for the record (and for [FileFormats.formatOfEngineName]): written to the evidence folder. In the test's own process: the library is the engine's. */
    @Test fun theNamesMuPdfGivesTheFormatsAreRecorded() {
        com.artifex.mupdf.fitz.Context.init()
        val lines = mutableListOf<String>()
        for (s in samples) {
            val file = Fixtures.copyOtherTo(context, s.asset, folder, asName = "blob")
            val name = runCatching { val d = com.artifex.mupdf.fitz.Document.openDocument(file.readBytes(), s.mime); try { d.getMetaData(com.artifex.mupdf.fitz.Document.META_FORMAT) } finally { d.destroy() } }.getOrElse { "(did not open: $it)" }
            lines += "${s.asset}\t${s.format}\t$name"
        }
        val evidence = File(context.getExternalFilesDir(null), "evidence/other-types").also { it.mkdirs() }
        File(evidence, "mupdf-format-names.txt").writeText(lines.joinToString("\n") + "\n")
        android.util.Log.i("FOLDMARK-E2E", "MuPDF's names of the formats: " + lines.joinToString(" | "))
    }

    @Test fun aFixedFileOrAPdfIsNotLaidOutAndKeepsItsPageCount() = runBlocking {
        val png = Fixtures.copyOtherTo(context, "sample.cbz", folder, asName = "blob")
        val s = session()
        s.open(provider(png), null, hint = FormatHint("application/vnd.comicbook+zip", null))
        assertEquals(DocumentKind.Fixed, s.kind.value)
        assertEquals(2, s.layOut(LayoutSpec(500f, 500f, 20f)))
        assertTrue(s.readOnly.value)
        val pdf = Fixtures.copyTo(context, Fixtures.PLAIN_TEXT, folder)
        val p = session()
        p.open(provider(pdf), null)
        assertEquals(3, p.layOut(LayoutSpec(500f, 500f, 20f)))
        assertFalse(p.readOnly.value)
    }

    @Test fun theFlowingPlaceNoteKeepsTheBookmarkAndAnotherLayoutOpensOnTheSameText() = runBlocking {
        val file = longEpub(File(folder, "note.epub"))
        val notes = PlaceNoteStore(File(folder, "notes"))
        val first = session("doc-note", notes)
        first.open(provider(file), null, hint = epubHint, layout = LayoutSpec(360f, 640f, 12f))
        val page = (first.state.value as SessionState.Open).pageCount * 2 / 3
        val word = first.wordsOf(page).first()
        first.updatePlace(Place(page, 0.5f, 0f, 1f))
        first.saveNoteNow()
        first.close()
        val second = session("doc-note", notes)
        second.open(provider(file), null, hint = epubHint, layout = LayoutSpec(560f, 760f, 18f))
        val shown = second.place.value.page
        assertTrue("the note was taken in another layout, so the bookmark is used: page $shown holds $word: ${second.wordsOf(shown)}", word in second.wordsOf(shown))
    }

    // ---------------------------------------------------------------- the Arabic line of WO-29's font check

    @Test fun theArabicLineOfTheFontCheckShowsItsLetters() = runBlocking {
        val file = Fixtures.copyOtherTo(context, "fontcheck.txt", folder, asName = "blob")
        val r = engine.open(provider(file), null, FormatHint("text/plain", "fontcheck.txt"), LayoutSpec(420f, 720f, 14f)) as OpenResult.Opened
        opened += r.handle
        // the line is found by its text (the text is in the file whatever the fonts), then drawn: the picture of that word must hold ink
        val arabic = "\u0627\u0644\u0642\u0627\u0647\u0631\u0629"
        var page = -1
        var quads: List<com.tworabbitssoftware.foldmark.core.model.Quad> = emptyList()
        for (p in 0 until r.pageCount) {
            val found = engine.search(r.handle, p, arabic, SearchOptions())
            if (found.hits.isNotEmpty()) {
                page = p
                quads = found.hits.first().quads
                break
            }
        }
        assertTrue("the Arabic word is found in the text of the font check", quads.isNotEmpty())
        // the whole line across the page (the hit's box may hold one word of it), at a scale that fits a tile
        val scale = 1.2f
        val minY = quads.minOf { minOf(it.ulY, it.urY) }
        val maxY = quads.maxOf { maxOf(it.llY, it.lrY) }
        val top = (minY * scale).toInt() - 8
        val height = ((maxY - minY) * scale).toInt() + 16
        val tile = engine.renderTile(r.handle, TileRequest(page, scale, 0, maxOf(top, 0), 504, height.coerceIn(8, 512)))
        val evidence = File(context.getExternalFilesDir(null), "evidence/other-types").also { it.mkdirs() }
        java.io.FileOutputStream(File(evidence, "arabic-line.png")).use { tile.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("the Arabic line is drawn (ink pixels: ${nonWhite(tile)})", nonWhite(tile) > 400)
    }

    /**
     * WO-27 step 5 (a measurement, not a promise): does MuPDF's own log (`Context.setLog`, the warnings it writes) say that a letter had no font? The probe opens a text file with letters most phones have no font for
     * (Egyptian hieroglyphs, Ugaritic, a private-use letter, a code point no font has) beside ones every phone has, draws the page, and writes what the log said to the evidence folder. It asserts only that the page draws.
     * It runs in the test's own process (the MuPDF library is the same one the engine process loads).
     */
    @Test fun missingGlyphProbeWritesWhatMuPdfsLogSaid() {
        com.artifex.mupdf.fitz.Context.init()
        val said = java.util.Collections.synchronizedList(mutableListOf<String>())
        com.artifex.mupdf.fitz.Context.setLog(object : com.artifex.mupdf.fitz.Context.Log {
            override fun error(message: String) { said += "error: $message" }
            override fun warning(message: String) { said += "warning: $message" }
        })
        val lines = mutableListOf<String>()
        try {
            val samples = mapOf(
                "latin and cyrillic (every phone has them)" to "Cacak Cuprija \u010Ca\u010Dak \u040B\u0443\u043F\u0440\u0438\u0458\u0430",
                "hieroglyphs U+13000" to "Cacak \uD80C\uDC00\uD80C\uDC01 Sabac",
                "Ugaritic U+10380" to "Cacak \uD800\uDF80\uD800\uDF81 Sabac",
                "private use U+E000" to "Cacak \uE000\uE001 Sabac",
                "a code point no font has U+10FFFD" to "Cacak \uDBFF\uDFFD Sabac",
            )
            // the control: a damaged PDF makes MuPDF write to its log, so an empty answer for the letters below means "MuPDF did not say anything" and not "the hook does not work"
            said.clear()
            runCatching { com.artifex.mupdf.fitz.Document.openDocument("%PDF-1.4\n1 0 obj << /Type /Nothing >> endobj\ntrailer << /Root 9 0 R >>\n".toByteArray(), "application/pdf").destroy() }
            lines += "control (a damaged PDF): MuPDF's log said ${said.size} thing(s): ${said.toList().take(3)}"
            for ((name, text) in samples) {
                said.clear()
                var pages = 0
                val doc = com.artifex.mupdf.fitz.Document.openDocument(text.toByteArray(Charsets.UTF_8), "text/plain")
                try {
                    doc.layout(360f, 640f, 12f)
                    pages = doc.countPages()
                    val page = doc.loadPage(0)
                    try {
                        val bitmap = Bitmap.createBitmap(360, 200, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(-1)
                        val device = com.artifex.mupdf.fitz.android.AndroidDrawDevice(bitmap, 0, 0)
                        try {
                            page.run(device, com.artifex.mupdf.fitz.Matrix(1f), null)
                            device.close()
                        } finally {
                            device.destroy()
                        }
                        assertTrue("the page draws ($name)", nonWhite(bitmap) > 50)
                    } finally {
                        page.destroy()
                    }
                } finally {
                    doc.destroy()
                }
                lines += "$name: $pages page(s); MuPDF's log said ${said.size} thing(s): ${said.toList()}"
            }
        } finally {
            com.artifex.mupdf.fitz.Context.setLog(null)
        }
        val evidence = File(context.getExternalFilesDir(null), "evidence/other-types").also { it.mkdirs() }
        File(evidence, "missing-glyph-log.txt").writeText(lines.joinToString("\n") + "\n")
        android.util.Log.i("FOLDMARK-E2E", "missing glyph probe: " + lines.joinToString(" | "))
    }

    private fun nonWhite(b: Bitmap): Int {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.count { (it and 0xFFFFFF) != 0xFFFFFF }
    }
}
