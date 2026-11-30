// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.EngineReplay
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.sign.PlaceOutcome
import com.tworabbitssoftware.foldmark.feature.sign.ResourceTextWidth
import com.tworabbitssoftware.foldmark.feature.sign.SessionSignaturePlacer
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-22 (M5b, the signature appearance) against the real MuPDF engine in its own process, with the bundled fonts: a typed signature is a FreeText annotation with **our own appearance** (the fonts
 * embedded and subset, plainly named, no path of the app in the file); a drawn one is ink; a signature in a field fits inside it; a move, a resize and a recolour keep our appearance; Undo works; a dead
 * engine finds it again from the journal. **Every file is left in `evidence/signature-appearance/`** for `scripts\pdf-checks\check-pdf.ps1` (qpdf, pdffonts, pdftotext, pdftoppm). Sample text uses place names.
 */
@RunWith(AndroidJUnit4::class)
class SignatureAppearanceInstrumentedTest {
    private val engine get() = app().engine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var work: File
    private lateinit var evidence: File
    private val sessions = mutableListOf<DocumentSession>()
    private val placer = SessionSignaturePlacer({ current }, ResourceTextWidth(app()))
    private var current: DocumentSession? = null

    @Before fun setUp() {
        resetApp()
        com.artifex.mupdf.fitz.Context.init()
        work = File(app().filesDir, "wo22-tests").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        evidence = File(app().getExternalFilesDir("evidence"), "signature-appearance").also { it.mkdirs() }
    }

    @After fun tearDown() {
        runBlocking { sessions.forEach { runCatching { it.close() } } }
        scope.cancel()
        work.deleteRecursively()
        resetApp()
    }

    companion object {
        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "signature-appearance").deleteRecursively()
        }

        private const val NAVY = 0xFF14213D.toInt()
    }

    // ---------------------------------------------------------------- helpers

    private fun copyOf(name: String): File = Fixtures.copyTo(app(), name, File(work, "docs"))

    private var ledgers = 0

    private fun open(file: File): DocumentSession =
        DocumentSession(DocumentId("doc"), engine, scope, null, edits = FileEditLedger(DocumentId("doc"), File(work, "ledger-${ledgers++}"))).also {
            it.reloadHook = EngineReplay(engine)
            sessions += it
            assertTrue(runBlocking { it.open(fileSource(file), null) } is OpenResult.Opened)
            current = it
        }

    private fun place(art: SignatureArt, target: SignTarget = SignTarget(null)): PlaceOutcome = runBlocking { placer.place(art, target) }

    /** The newest typed signature or ink the journal holds: where it was placed. */
    private fun lastOp(session: DocumentSession): EditOp = runBlocking { session.edits.entriesAfterBase() }.last().op

    private fun boxOf(op: EditOp): PageRect = when (op) {
        is EditOp.AddTypedSignature -> op.rect
        is EditOp.AddInk -> PageRect(op.strokes.flatten().minOf { it.x }, op.strokes.flatten().minOf { it.y }, op.strokes.flatten().maxOf { it.x }, op.strokes.flatten().maxOf { it.y })
        else -> throw AssertionError("not a signature: $op")
    }

    private fun idOf(op: EditOp): AnnotationId = when (op) {
        is EditOp.AddTypedSignature -> op.id
        is EditOp.AddInk -> op.id
        else -> throw AssertionError("not a signature: $op")
    }

    private fun save(session: DocumentSession, name: String, prefixOf: File? = null): File {
        val out = File(evidence, "$name.pdf")
        prefixOf?.let { File(evidence, "$name.prefix-of.pdf").writeBytes(it.readBytes()) }
        val written = runBlocking { session.writeNewVersion(out) }
        assertTrue("reopened and checked", written.write.reopenedOk)
        if (prefixOf != null) assertTrue("an incremental save: $name", written.write.incremental)
        return out
    }

    /** The whole file as text (every byte one character), for what must and must not be in it. */
    private fun text(file: File) = String(file.readBytes(), Charsets.ISO_8859_1)

    /** What the saved file holds for the annotation [id], read with MuPDF in this process. */
    private class Saved(val type: Int, val contents: String?, val style: String?, val rect: List<Float>, val colour: List<Float>)

    private fun savedAnnotation(file: File, id: AnnotationId): Saved {
        val document = Document.openDocument(file.path)
        try {
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.name != id.value) continue
                        val style = a.getObject().get("FMSignatureStyle")?.takeIf { it.isName }?.asName()
                        val b = a.bounds
                        return Saved(a.type, a.contents, style, listOf(b.x0, b.y0, b.x1, b.y1), a.color?.toList().orEmpty())
                    }
                } finally {
                    page.destroy()
                }
            }
        } finally {
            document.destroy()
        }
        throw AssertionError("the file has no annotation named $id")
    }

    private fun assertOurs(what: String, file: File) {
        val body = text(file)
        assertFalse("$what: MuPDF's own font was used for the text: it is not our appearance", body.contains("Nimbus"))
        assertFalse("$what: a path of the app is in the file", body.contains("signature-fonts") || body.contains("/data/user") || body.contains("/data/data") || body.contains("cache/"))
    }

    private fun annotationAt(session: DocumentSession, box: PageRect) =
        runBlocking { session.annotationsAt(0, (box.left + box.right) / 2f, (box.top + box.bottom) / 2f) }.firstOrNull()

    // ---------------------------------------------------------------- a typed signature

    @Test fun aTypedCacakInCaveatIsAFreeTextWithOurAppearanceAndTheFontsEmbeddedAndSubset() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Typed("Čačak", TypeStyle.Caveat)))
        val op = lastOp(s) as EditOp.AddTypedSignature
        val found = annotationAt(s, op.rect)
        assertNotNull("the signature is under its own centre", found)
        assertEquals(AnnotationKind.Other, found!!.kind)
        val file = save(s, "typed-cacak-caveat", prefixOf = original)
        val body = text(file)
        assertTrue("the font is embedded under a plain name", Regex("[A-Z]{6}\\+Caveat").containsMatchIn(body))
        assertOurs("Čačak", file)
        val saved = savedAnnotation(file, op.id)
        assertEquals(PDFAnnotation.TYPE_FREE_TEXT, saved.type)
        assertEquals("Čačak", saved.contents)
        assertEquals("caveat", saved.style)
        val grown = file.length() - original.length()
        assertTrue("a subset, not the whole 400 KB font: the file grew by $grown bytes", grown in 1..120_000)
    }

    @Test fun aGreekPlaceNameIsDrawnInOpenSansAndItsTextIsKept() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Typed("Αθήνα Θεσσαλονίκη", TypeStyle.DancingScript)))
        val op = lastOp(s) as EditOp.AddTypedSignature
        val file = save(s, "typed-greek-open-sans", prefixOf = original)
        val body = text(file)
        assertTrue("Open Sans is embedded for the Greek letters: ${Regex("[A-Z]{6}\\+[A-Za-z]+").findAll(body).map { it.value }.distinct().toList()}", Regex("[A-Z]{6}\\+OpenSans").containsMatchIn(body))
        assertOurs("Greek", file)
        assertEquals("Αθήνα Θεσσαλονίκη", savedAnnotation(file, op.id).contents)
    }

    @Test fun aNameOfLatinAndCyrillicLettersUsesBothFontsAndSavesOneSignature() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Typed("Novi Sad Нови Сад", TypeStyle.DancingScript)))
        val file = save(s, "typed-latin-cyrillic", prefixOf = original)
        val body = text(file)
        assertTrue(Regex("[A-Z]{6}\\+DancingScript").containsMatchIn(body) && Regex("[A-Z]{6}\\+OpenSans").containsMatchIn(body))
        assertOurs("Latin and Cyrillic", file)
    }

    @Test fun aJapaneseNameIsRefusedWholeAndNothingIsChanged() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val before = runBlocking { s.edits.unsavedCount.value }
        val error = assertThrows(IOException::class.java) {
            runBlocking { s.perform(EditOp.AddTypedSignature(0, PageRect(100f, 100f, 300f, 150f), "丽江 Jiangsu", TypeStyle.Caveat, NAVY, AnnotationId("fm-jp"))) }
        }
        assertTrue("the letters no font has are named, none is dropped: ${error.message}", error.message!!.contains("丽") && error.message!!.contains("江"))
        assertEquals("nothing was journalled", before, runBlocking { s.edits.unsavedCount.value })
        assertEquals("the placer says so", PlaceOutcome.Failed, place(SignatureArt.Typed("丽江", TypeStyle.Caveat)))
        assertEquals(null, annotationAt(s, PageRect(0f, 0f, 595f, 842f)))
    }

    // ---------------------------------------------------------------- move, resize, recolour keep our appearance

    @Test fun aMovedResizedAndRecolouredTypedSignatureKeepsOurAppearance() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript))
        val op = lastOp(s) as EditOp.AddTypedSignature
        runBlocking { s.perform(EditOp.MoveAnnotation(0, op.id, 30f, 20f)) }
        val moved = PageRect(op.rect.left + 30f, op.rect.top + 20f, op.rect.right + 30f, op.rect.bottom + 20f)
        runBlocking { s.perform(EditOp.ResizeAnnotation(0, op.id, moved, PageRect(moved.left, moved.top, moved.left + 120f, moved.top + 70f))) }
        runBlocking { s.perform(EditOp.RecolourAnnotation(0, op.id, NAVY, 0xFFB71C1C.toInt(), 1f, 1f)) }
        val file = save(s, "typed-moved-resized-recoloured", prefixOf = original)
        assertOurs("moved, resized, recoloured", file)
        assertTrue(Regex("[A-Z]{6}\\+DancingScript").containsMatchIn(text(file)))
        val saved = savedAnnotation(file, op.id)
        assertEquals("Čačak Ćuprija", saved.contents)
        assertEquals("dancing_script", saved.style)
        listOf(moved.left, moved.top, moved.left + 120f, moved.top + 70f).forEachIndexed { i, expected -> assertEquals("the new place and size, number $i", expected, saved.rect[i], 0.15f) }
        assertEquals("the new colour is the annotation's own", 0xB7 / 255f, saved.colour[0], 0.01f)
        // what is on the page: the red of the recolour, drawn by our appearance, not the navy of the first colour
        val tile = runBlocking { s.renderTile(TileRequest(0, 1.5f, 0, 0, 512, 512)) }
        val pixels = IntArray(tile.width * tile.height).also { tile.getPixels(it, 0, tile.width, 0, 0, tile.width, tile.height) }
        assertTrue("some pixel is red (the signature is drawn)", pixels.any { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; r > 150 && g < 80 })
    }

    @Test fun undoTakesATypedSignatureAndADrawnOneBackAndRedoPutsThemBack() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        place(SignatureArt.Typed("Čačak", TypeStyle.Caveat))
        val typed = lastOp(s) as EditOp.AddTypedSignature
        place(SignatureArt.Drawn(listOf(listOf(StrokePoint(10f, 300f), StrokePoint(500f, 40f), StrokePoint(990f, 330f)))), SignTarget(null))
        val ink = lastOp(s) as EditOp.AddInk
        assertNotNull(annotationAt(s, boxOf(typed)))
        runBlocking { s.undo() }
        runBlocking { s.undo() }
        assertEquals("both are gone", null, runBlocking { s.annotation(typed.id) })
        assertEquals(null, runBlocking { s.annotation(ink.id) })
        runBlocking { s.redo() }
        runBlocking { s.redo() }
        assertNotNull("the typed one is back, the same one", runBlocking { s.annotation(typed.id) })
        assertNotNull(runBlocking { s.annotation(ink.id) })
        val file = save(s, "undo-redo")
        assertOurs("after undo and redo", file)
        assertEquals("Čačak", savedAnnotation(file, typed.id).contents)
    }

    // ---------------------------------------------------------------- a drawn signature, and a field

    @Test fun aDrawnSignatureIsInkInsideItsBoxWithADotAndSavesWithoutFonts() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val strokes = listOf(
            listOf(StrokePoint(60f, 250f), StrokePoint(220f, 60f), StrokePoint(380f, 300f), StrokePoint(560f, 90f), StrokePoint(930f, 210f)),
            listOf(StrokePoint(700f, 340f)), // a dot
        )
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Drawn(strokes)))
        val op = lastOp(s) as EditOp.AddInk
        val box = boxOf(op)
        assertTrue("inside the page: $box", box.left >= 0f && box.top >= 0f && box.right <= 595.5f && box.bottom <= 842.5f)
        assertEquals("both strokes, the dot as a short line", 2, op.strokes.size)
        val file = save(s, "drawn", prefixOf = original)
        assertFalse("a drawing needs no font", text(file).contains("/FontFile"))
        assertEquals(PDFAnnotation.TYPE_INK, savedAnnotation(file, op.id).type)
    }

    @Test fun aTypedAndADrawnSignatureInASignatureFieldFitInsideIt() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val field = PageRect(300f, 600f, 500f, 650f) // 200 by 50 points
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Typed("Čačak Ćuprija Đurđevdan", TypeStyle.Caveat), SignTarget("“Tenant's signature” on page 1", page = 0, field = field)))
        val typed = boxOf(lastOp(s))
        assertTrue("typed, inside the field: $typed", typed.left >= field.left && typed.right <= field.right && typed.top >= field.top && typed.bottom <= field.bottom)
        assertEquals((field.left + field.right) / 2f, (typed.left + typed.right) / 2f, 0.1f)
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Drawn(listOf(listOf(StrokePoint(0f, 0f), StrokePoint(1000f, 400f)))), SignTarget(null, page = 0, field = field)))
        val drawn = boxOf(lastOp(s))
        assertTrue("drawn, inside the field: $drawn", drawn.left >= field.left - 0.5f && drawn.right <= field.right + 0.5f && drawn.top >= field.top - 0.5f && drawn.bottom <= field.bottom + 0.5f)
        val file = save(s, "in-a-field", prefixOf = original)
        assertOurs("in a field", file)
    }

    @Test fun aWindowWithNoOpenDocumentHasNothingToPlaceWith() {
        current = null
        assertEquals(PlaceOutcome.NotAvailable, place(SignatureArt.Typed("Čačak", TypeStyle.Caveat)))
    }

    // ---------------------------------------------------------------- the engine dies, the file is saved twice

    @Test fun aTypedSignatureIsFoundAgainFromTheJournalWhenTheEngineDiesAndSavesWithOurAppearance() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("Čačak", TypeStyle.Caveat))
        val op = lastOp(s) as EditOp.AddTypedSignature
        val reloads = s.reloads.value
        Process.killProcess(enginePid()!!)
        val end = System.currentTimeMillis() + 30_000
        while (!(s.reloads.value > reloads && s.state.value is SessionState.Open)) {
            if (System.currentTimeMillis() > end) throw AssertionError("The session did not reload")
            Thread.sleep(50)
        }
        assertNotNull("replayed into the new engine", runBlocking { s.annotation(op.id) })
        val file = save(s, "typed-after-engine-death", prefixOf = original)
        assertOurs("after the engine died", file)
        assertEquals("Čačak", savedAnnotation(file, op.id).contents)
    }

    @Test fun twoSavesInOneSessionBothKeepOurFonts() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("Čačak", TypeStyle.Caveat))
        val first = save(s, "two-saves-first", prefixOf = original)
        val firstOp = lastOp(s) as EditOp.AddTypedSignature
        place(SignatureArt.Typed("Šabac", TypeStyle.HomemadeApple))
        val secondOp = lastOp(s) as EditOp.AddTypedSignature
        val second = save(s, "two-saves-second")
        assertOurs("the second save", second)
        assertEquals("Čačak", savedAnnotation(second, firstOp.id).contents)
        assertEquals("Šabac", savedAnnotation(second, secondOp.id).contents)
        assertTrue(first.length() > 0)
    }

    // ---------------------------------------------------------------- the user's own fonts are never touched (round 2, the review's MAJ)

    /**
     * A user's file with its OWN embedded TrueType fonts: Inter Regular is used by the page text and by a form field's appearance, Inter Bold is only in the form's /DR (for what is typed into the field
     * later). A typed signature is placed and the file saved incrementally. **`subsetFonts()` on the user's document used to cut Inter Regular from 411 KB to 7 KB** (only "Hello" had a glyph left: a letter
     * typed into the field later drew a box). Now our fonts are subset in a scratch document and grafted in: **every object of the user's fonts is byte for byte what it was** (an incremental save only
     * appends, and what it appends names none of their objects), and our font is embedded, subset and plainly named.
     */
    /** The reviewer's probe file: a user's own embedded Inter fonts, used by the page and by a form field. */
    private fun usersOwnFontsDocument(): Triple<File, ByteArray, ByteArray> {
        fun fontBytes(name: String): ByteArray {
            val id = app().resources.getIdentifier(name, "font", app().packageName)
            assertTrue("the font $name is in the app", id != 0)
            return app().resources.openRawResource(id).use { it.readBytes() }
        }
        val regular = fontBytes("inter_regular")
        val bold = fontBytes("inter_bold")
        val out = java.io.ByteArrayOutputStream()
        val offsets = HashMap<Int, Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(n: Int, body: String) { offsets[n] = out.size(); w("$n 0 obj\n$body\nendobj\n") }
        fun stream(n: Int, dict: String, data: ByteArray) { offsets[n] = out.size(); w("$n 0 obj\n<< $dict /Length ${data.size} >>\nstream\n"); out.write(data); w("\nendstream\nendobj\n") }
        val widths = (32..126).joinToString(" ") { "600" }
        w("%PDF-1.7\n%\u00e2\u00e3\u00cf\u00d3\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R /AcroForm 9 0 R >>")
        obj(2, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        obj(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> /Annots [10 0 R] >>")
        stream(4, "", "BT /F1 24 Tf 72 700 Td (Hello) Tj ET".toByteArray(Charsets.ISO_8859_1))
        obj(5, "<< /Type /Font /Subtype /TrueType /BaseFont /InterRegular /FirstChar 32 /LastChar 126 /Widths [$widths] /Encoding /WinAnsiEncoding /FontDescriptor 6 0 R >>")
        obj(6, "<< /Type /FontDescriptor /FontName /InterRegular /Flags 32 /FontBBox [-200 -300 1200 1000] /ItalicAngle 0 /Ascent 969 /Descent -242 /CapHeight 727 /StemV 80 /FontFile2 7 0 R >>")
        stream(7, "/Length1 ${regular.size}", regular)
        obj(8, "<< /Type /Font /Subtype /TrueType /BaseFont /InterBold /FirstChar 32 /LastChar 126 /Widths [$widths] /Encoding /WinAnsiEncoding /FontDescriptor 11 0 R >>")
        obj(9, "<< /Fields [10 0 R] /DR << /Font << /F1 5 0 R /F2 8 0 R >> >> /DA (/F2 12 Tf 0 g) >>")
        obj(10, "<< /Type /Annot /Subtype /Widget /FT /Tx /T (City) /V (Hello) /DA (/F1 12 Tf 0 g) /Rect [72 600 300 630] /P 3 0 R /F 4 /AP << /N 13 0 R >> >>")
        obj(11, "<< /Type /FontDescriptor /FontName /InterBold /Flags 32 /FontBBox [-200 -300 1200 1000] /ItalicAngle 0 /Ascent 969 /Descent -242 /CapHeight 727 /StemV 120 /FontFile2 12 0 R >>")
        stream(12, "/Length1 ${bold.size}", bold)
        stream(13, "/Type /XObject /Subtype /Form /BBox [0 0 228 30] /Resources << /Font << /F1 5 0 R >> >>", "/Tx BMC BT /F1 12 Tf 2 9 Td (Hello) Tj ET EMC".toByteArray(Charsets.ISO_8859_1))
        val xref = out.size()
        w("xref\n0 14\n0000000000 65535 f \n")
        for (n in 1..13) w(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", offsets.getValue(n)))
        w("trailer\n<< /Size 14 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        val original = File(File(work, "docs").also { it.mkdirs() }, "users-own-fonts.pdf").also { it.writeBytes(out.toByteArray()) }
        return Triple(original, regular, bold)
    }

    @Test fun aTypedSignatureNeverRewritesTheUsersOwnEmbeddedFontsOrTheFormFieldThatUsesThem() {
        val (original, regular, bold) = usersOwnFontsDocument()
        val s = open(original)
        assertEquals(PlaceOutcome.Placed, place(SignatureArt.Typed("\u0160abac", TypeStyle.Caveat)))
        val file = save(s, "users-own-fonts-saved", prefixOf = original)
        val bytes = file.readBytes()
        val originalBytes = original.readBytes()
        assertTrue("an incremental save starts with the user's file, unchanged", bytes.size > originalBytes.size && bytes.copyOfRange(0, originalBytes.size).contentEquals(originalBytes))
        // what the save appended names none of the objects of the user's fonts, their descriptors, their font programs or the form field's font entry
        val appended = String(bytes, originalBytes.size, bytes.size - originalBytes.size, Charsets.ISO_8859_1)
        for (number in listOf(5, 6, 7, 8, 11, 12)) {
            assertFalse("the save rewrote the user's object $number", Regex("(^|\n)$number 0 obj").containsMatchIn(appended))
        }
        assertFalse("no font program of Inter was appended (they are 411 KB and 421 KB; a rewrite would be one of them cut)", appended.contains("/Length1 ${regular.size}") || appended.contains("/Length1 ${bold.size}"))
        // our font: embedded, subset, plainly named, no path of the app
        assertTrue("our font is embedded and subset", Regex("[A-Z]{6}[+]Caveat").containsMatchIn(appended))
        assertOurs("the user's own fonts", file)
        assertTrue("the save grew by what one subset costs, not by a whole font: ${bytes.size - originalBytes.size} bytes", bytes.size - originalBytes.size < 120_000)
    }

    /**
     * MIN-1 of the full review: a move, a resize or a recolour of a typed signature in a LATER session (the file reopened) writes the appearance again and used to embed the font WHOLE (the flag that asked
     * for the subset was set only by the first placing). Now every appearance, the first or a written-again one, gets its fonts subset in a scratch document and grafted in: the file grows by a few tens of KB,
     * not by hundreds, and the user's own fonts stay byte for byte as they were.
     */
    @Test fun aSignatureMovedResizedAndRecolouredInALaterSessionStaysSmallAndLeavesTheUsersFontsAlone() {
        val (original, regular, bold) = usersOwnFontsDocument()
        val first = open(original)
        place(SignatureArt.Typed("\u0160abac \u0106uprija", TypeStyle.Caveat))
        val op = lastOp(first) as EditOp.AddTypedSignature
        val saved = save(first, "later-session-first", prefixOf = original)
        runBlocking { first.close() }
        // a new session over the saved file: nothing in it knows that a signature was placed before
        val later = open(saved)
        runBlocking { later.perform(EditOp.MoveAnnotation(0, op.id, 25f, 15f)) }
        val moved = PageRect(op.rect.left + 25f, op.rect.top + 15f, op.rect.right + 25f, op.rect.bottom + 15f)
        runBlocking { later.perform(EditOp.ResizeAnnotation(0, op.id, moved, PageRect(moved.left, moved.top, moved.left + 150f, moved.top + 60f))) }
        runBlocking { later.perform(EditOp.RecolourAnnotation(0, op.id, NAVY, 0xFF1B5E20.toInt(), 1f, 1f)) }
        val second = save(later, "later-session-second", prefixOf = saved)
        val savedBytes = saved.readBytes()
        val bytes = second.readBytes()
        assertTrue("incremental: starts with the first save", bytes.copyOfRange(0, savedBytes.size).contentEquals(savedBytes))
        val grew = bytes.size - savedBytes.size
        assertTrue("three appearances written again, each with its subset fonts: the file grew by $grew bytes, not by hundreds of KB", grew in 1..30_000)
        val appended = String(bytes, savedBytes.size, bytes.size - savedBytes.size, Charsets.ISO_8859_1)
        for (number in listOf(5, 6, 7, 8, 11, 12)) assertFalse("the later save rewrote the user's object $number", Regex("(^|[\r\n])$number 0 obj").containsMatchIn(appended))
        assertFalse("no whole Inter font program", appended.contains("/Length1 ${regular.size}") || appended.contains("/Length1 ${bold.size}"))
        assertFalse("no font program at all: the signature keeps the subset it was placed with (a rewrite never changes the letters)", appended.contains("/FontFile2"))
        assertOurs("the later session", second)
        assertEquals("\u0160abac \u0106uprija", savedAnnotation(second, op.id).contents)
    }

    /** NIT-1 of the full review: MuPDF gives a new FreeText a callout line (`/CL`) from the page's corner; a signature has none. */
    @Test fun aTypedSignatureCarriesNoCalloutLine() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("\u010Ca\u010Dak", TypeStyle.Caveat))
        val op = lastOp(s) as EditOp.AddTypedSignature
        runBlocking { s.perform(EditOp.MoveAnnotation(0, op.id, 10f, 10f)) } // written again: still none
        val file = save(s, "no-callout-line", prefixOf = original)
        val document = Document.openDocument(file.path)
        try {
            val page = document.loadPage(0) as PDFPage
            try {
                val annotation = page.annotations.orEmpty().first { it.name == op.id.value }
                assertEquals("no /CL in the annotation", null, annotation.getObject().get("CL")?.takeIf { !it.isNull })
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
        }
    }

    /**
     * The review's MIN-1 of round 2: a move, a resize or a recolour never changes the letters, so the annotation keeps its subset fonts and only lays the appearance out again. Before, each edit grafted a NEW
     * subset and left the old one unreferenced in the file (5 font programs where 3 were reachable). Place, move three times, resize, recolour, save: **one font program per font of the signature**.
     */
    @Test fun aSignatureEditedManyTimesInOneSessionHoldsOneFontProgramAndTheFileStaysSmall() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("\u010Ca\u010Dak \u0106uprija", TypeStyle.Caveat))
        val op = lastOp(s) as EditOp.AddTypedSignature
        var at = op.rect
        repeat(3) {
            runBlocking { s.perform(EditOp.MoveAnnotation(0, op.id, 12f, 9f)) }
            at = PageRect(at.left + 12f, at.top + 9f, at.right + 12f, at.bottom + 9f)
        }
        val bigger = PageRect(at.left, at.top, at.left + 170f, at.top + 66f)
        runBlocking { s.perform(EditOp.ResizeAnnotation(0, op.id, at, bigger)) }
        runBlocking { s.perform(EditOp.RecolourAnnotation(0, op.id, NAVY, 0xFF880E4F.toInt(), 1f, 1f)) }
        val file = save(s, "edited-many-times", prefixOf = original)
        val appended = String(file.readBytes(), original.length().toInt(), (file.length() - original.length()).toInt(), Charsets.ISO_8859_1)
        assertEquals("one font program: the subset the signature was placed with", 1, Regex("/FontFile2").findAll(appended).count())
        assertTrue("five edits and a placing: the file grew by ${file.length() - original.length()} bytes", file.length() - original.length() in 1..60_000)
        assertOurs("edited many times", file)
        val saved = savedAnnotation(file, op.id)
        assertEquals("the last place and size", listOf(bigger.left, bigger.top, bigger.right, bigger.bottom).map { Math.round(it) }, saved.rect.map { Math.round(it) })
    }

    @Test fun aNameWithTwoFontsKeepsBothOfThemThroughEdits() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        place(SignatureArt.Typed("Novi Sad \u041D\u043E\u0432\u0438 \u0421\u0430\u0434", TypeStyle.DancingScript))
        val op = lastOp(s) as EditOp.AddTypedSignature
        runBlocking { s.perform(EditOp.MoveAnnotation(0, op.id, 20f, 20f)) }
        runBlocking { s.perform(EditOp.RecolourAnnotation(0, op.id, NAVY, 0xFF880E4F.toInt(), 1f, 1f)) }
        val file = save(s, "two-fonts-edited", prefixOf = original)
        val appended = String(file.readBytes(), original.length().toInt(), (file.length() - original.length()).toInt(), Charsets.ISO_8859_1)
        assertEquals("the style's font and Open Sans, once each", 2, Regex("/FontFile2").findAll(appended).count())
        assertTrue(Regex("[A-Z]{6}[+]DancingScript").containsMatchIn(appended) && Regex("[A-Z]{6}[+]OpenSans").containsMatchIn(appended))
    }

    // ---------------------------------------------------------------- the reuse of the subset fonts (the WO-22 review's NIT-1)

    /** Places "Cacak" in Caveat, saves, and gives the saved file, the signature's op and a copy of the file that [change] has altered (a change made by another app, saved incrementally). */
    private fun placedThenChangedByAnotherApp(change: (com.artifex.mupdf.fitz.PDFDocument, PDFAnnotation) -> Unit): Triple<File, EditOp.AddTypedSignature, File> {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val first = open(original)
        place(SignatureArt.Typed("Cacak", TypeStyle.Caveat))
        val op = lastOp(first) as EditOp.AddTypedSignature
        val saved = save(first, "reuse-saved", prefixOf = original)
        runBlocking { first.close() }
        val changed = File(evidence, "reuse-changed.pdf")
        changed.writeBytes(saved.readBytes())
        val document = Document.openDocument(changed.path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            val page = document.loadPage(0) as PDFPage
            val annotation = page.annotations.orEmpty().first { it.name == op.id.value }
            change(document, annotation)
            document.save(changed.path, "incremental")
            page.destroy()
        } finally {
            document.destroy()
        }
        return Triple(saved, op, changed)
    }

    /** What a move writes after the change: the bytes appended to [changed] by the second save. */
    private fun appendedByAMove(changed: File, op: EditOp.AddTypedSignature, name: String): String {
        val later = open(changed)
        runBlocking { later.perform(EditOp.MoveAnnotation(0, op.id, 10f, 10f)) }
        val second = save(later, name, prefixOf = changed)
        return String(second.readBytes(), changed.length().toInt(), (second.length() - changed.length()).toInt(), Charsets.ISO_8859_1)
    }

    @Test fun aMoveOfAnUntouchedSignatureReusesItsSubsetFonts() {
        val (_, op, unchanged) = placedThenChangedByAnotherApp { _, _ -> }
        val appended = appendedByAMove(unchanged, op, "reuse-untouched")
        assertFalse("the same text and our own subset fonts: no new font program", appended.contains("/FontFile2"))
    }

    @Test fun aMoveAfterAnotherAppChangedTheTextMakesAFreshSubsetForTheNewLetters() {
        val (_, op, changed) = placedThenChangedByAnotherApp { _, it -> it.setContents("Šabac Žabalj") }
        val appended = appendedByAMove(changed, op, "reuse-new-text")
        assertEquals("the old subset has no Š: a new one was made", 1, Regex("/FontFile2").findAll(appended).count())
        assertEquals("Šabac Žabalj", savedAnnotation(File(evidence, "reuse-new-text.pdf"), op.id).contents)
    }

    @Test fun aMoveWhenTheFontsInTheAnnotationAreNotOursMakesAFreshSubset() {
        val (_, op, changed) = placedThenChangedByAnotherApp { document, it ->
            // our style key and our text, but the font of F1 is somebody else's (a name that is not XXXXXX+Caveat)
            it.getObject().get("DR").get("Font").get("F1").put("BaseFont", document.newName("Arial-BoldMT"))
        }
        val appended = appendedByAMove(changed, op, "reuse-foreign-font")
        assertEquals("a fresh subset of our font was made", 1, Regex("/FontFile2").findAll(appended).count())
        assertTrue("and it is ours: a subset of Caveat", Regex("[A-Z]{6}[+]Caveat").containsMatchIn(appended))
    }
}
