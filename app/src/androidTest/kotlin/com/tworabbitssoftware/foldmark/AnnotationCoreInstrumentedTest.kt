// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-17 (M4a, the annotation core) against the real MuPDF engine in its own process: every operation saved to a file (left in `evidence/annotation-core/` for `check-pdf.ps1`, which runs
 * `qpdf --check` and Poppler on each file), the F-45 acceptance lines, a process death after two operations, and the annotations of other apps (F-43).
 *
 * What a saved file holds is read by opening it with MuPDF in this process; the ids are the `/NM` names.
 */
@RunWith(AndroidJUnit4::class)
class AnnotationCoreInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    private val engine get() = app().engine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var work: File
    private lateinit var evidence: File
    private val sessions = mutableListOf<DocumentSession>()

    private val yellow = 0xFFFFEB3B.toInt()
    private val red = 0xFFE53935.toInt()
    private val blue = 0xFF1E88E5.toInt()
    private val black = 0xFF000000.toInt()

    @Before fun setUp() {
        resetApp()
        com.artifex.mupdf.fitz.Context.init()
        work = File(app().filesDir, "wo17-tests").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        evidence = File(app().getExternalFilesDir("evidence"), "annotation-core").also { it.mkdirs() }
    }

    @After fun tearDown() {
        runBlocking { sessions.forEach { runCatching { it.close() } } }
        scope.cancel()
        work.deleteRecursively()
        resetApp()
    }

    companion object {
        /** The files of an earlier run are removed once, before the first test: every test leaves its own files, and the run script checks them all with `check-pdf.ps1`. */
        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "annotation-core").deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun copyOf(name: String, as_: String = name): File = Fixtures.copyTo(app(), name, File(work, "docs")).let { copy ->
        File(work, "docs/$as_").also { if (it != copy) copy.renameTo(it) }
    }

    private var ledgers = 0

    private fun session(): DocumentSession =
        DocumentSession(DocumentId("doc"), engine, scope, null, edits = FileEditLedger(DocumentId("doc"), File(work, "ledger-${ledgers++}"))).also {
            it.reloadHook = com.tworabbitssoftware.foldmark.feature.annotate.JournalReplay(engine)
            sessions += it
        }

    private fun open(file: File): DocumentSession = session().also { s -> assertTrue(runBlocking { s.open(fileSource(file), null) } is OpenResult.Opened) }

    private fun waitUntil(what: String, timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun killEngineAndWaitForReload(session: DocumentSession) {
        val before = session.reloads.value
        Process.killProcess(enginePid()!!)
        waitUntil("the session reloaded") { session.reloads.value > before && session.state.value is SessionState.Open }
    }

    private fun evidenceFile(name: String) = File(evidence, "$name.pdf")

    /** Writes the session's document as `evidence/annotation-core/<name>.pdf`; with [prefixOf] the file it grew from is kept as `<name>.prefix-of.pdf` (an incremental save must start with every byte of it). */
    private fun save(session: DocumentSession, name: String, prefixOf: File? = null): File {
        val out = evidenceFile(name)
        prefixOf?.let { File(evidence, "$name.prefix-of.pdf").writeBytes(it.readBytes()) }
        val written = runBlocking { session.writeNewVersion(out) }
        assertTrue("reopened and checked", written.write.reopenedOk)
        if (prefixOf != null) assertTrue("an incremental save: $name", written.write.incremental)
        return out
    }

    /** The shape of the first hit of [word] on [page], from the engine's own word finder. */
    private fun wordQuads(session: DocumentSession, file: File, page: Int, word: String): List<Quad> = wordRange(session, file, page, word).quads

    /** The word itself ([com.tworabbitssoftware.foldmark.engine.api.TextRange]: its page, text and shapes) of the first hit of [word] on [page], as a long press would find it. */
    private fun wordRange(session: DocumentSession, file: File, page: Int, word: String): com.tworabbitssoftware.foldmark.engine.api.TextRange {
        val document = Document.openDocument(file.path)
        try {
            val p = document.loadPage(page)
            try {
                val hit = p.search(word).first().first()
                val range = runBlocking { session.wordAt(page, (hit.ul_x + hit.ur_x) / 2f, (hit.ul_y + hit.ll_y) / 2f) }
                assertNotNull("a word at $word", range)
                return range!!
            } finally {
                p.destroy()
            }
        } finally {
            document.destroy()
        }
    }

    /** What a file holds, read with MuPDF in this process: per page, each annotation's type, name and rectangle. */
    private data class Found(val page: Int, val type: Int, val name: String?, val rect: List<Float>, val object_: Int)

    private fun annotationsIn(file: File): List<Found> {
        val document = Document.openDocument(file.path)
        try {
            val out = mutableListOf<Found>()
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.type == PDFAnnotation.TYPE_LINK || a.type == PDFAnnotation.TYPE_POPUP || a.type == PDFAnnotation.TYPE_WIDGET) continue
                        val b = a.bounds
                        out += Found(i, a.type, a.name, listOf(b.x0, b.y0, b.x1, b.y1), a.getObject().asIndirect())
                    }
                } finally {
                    page.destroy()
                }
            }
            return out
        } finally {
            document.destroy()
        }
    }

    private fun tile(session: DocumentSession, page: Int): IntArray {
        val bitmap = runBlocking { session.renderTile(TileRequest(page, 1.5f, 0, 0, 512, 512)) }
        return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    }

    private fun changedPixels(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }

    private fun stroke(vararg xy: Float) = xy.toList().chunked(2).map { InkPoint(it[0], it[1]) }

    private fun markup(session: DocumentSession, kind: MarkupKind, quads: List<Quad>, colour: Int, id: String): EditOp.AddMarkup =
        EditOp.AddMarkup(0, kind, quads, colour, if (kind == MarkupKind.Highlight) 0.4f else 1f, AnnotationId(id)).also { runBlocking { session.perform(it) } }

    private fun ink(session: DocumentSession, id: String, page: Int = 0, colour: Int = black, vararg xy: Float): EditOp.AddInk =
        EditOp.AddInk(page, listOf(stroke(*xy)), colour, 3f, 1f, AnnotationId(id)).also { runBlocking { session.perform(it) } }

    // ---------------------------------------------------------------- each operation, saved

    @Test fun eachKindOfMarkupIsSavedWithItsIdAndTheOtherPagesAreUntouched() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val colours = mapOf(MarkupKind.Highlight to yellow, MarkupKind.Underline to red, MarkupKind.StrikeOut to blue, MarkupKind.Squiggly to red)
        val types = mapOf(
            MarkupKind.Highlight to PDFAnnotation.TYPE_HIGHLIGHT, MarkupKind.Underline to PDFAnnotation.TYPE_UNDERLINE,
            MarkupKind.StrikeOut to PDFAnnotation.TYPE_STRIKE_OUT, MarkupKind.Squiggly to PDFAnnotation.TYPE_SQUIGGLY,
        )
        for ((kind, colour) in colours) {
            val s = open(original)
            val quads = wordQuads(s, original, 0, "needle1")
            val before = tile(s, 0)
            val otherBefore = tile(s, 1)
            markup(s, kind, quads, colour, "fm-${kind.name.lowercase()}")
            val out = save(s, "markup-${kind.name.lowercase()}", prefixOf = original)
            val found = annotationsIn(out)
            assertEquals("$kind: one annotation of the right type", types.getValue(kind), found.single().type)
            assertEquals("$kind: its id is written into the file", "fm-${kind.name.lowercase()}", found.single().name)
            assertTrue("$kind changes the picture of its page", changedPixels(before, tile(s, 0)) > 20)
            assertEquals("$kind: another page is not touched", 0, changedPixels(otherBefore, tile(s, 1)))
            // the saved file shows the same: open it again and compare
            val again = open(out)
            assertEquals(0, changedPixels(tile(s, 0), tile(again, 0)))
            assertEquals(MarkupKind.entries.first { it == kind }.let { AnnotationKind.entries.first { k -> k.markup == it } }, runBlocking { again.annotation(AnnotationId("fm-${kind.name.lowercase()}")) }!!.kind)
        }
    }

    @Test fun inkIsSavedAsAnInkAnnotationWithItsColourWidthAndId() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val before = tile(s, 0)
        ink(s, "fm-ink", 0, red, 100f, 100f, 150f, 140f, 220f, 120f)
        val out = save(s, "ink", prefixOf = original)
        val found = annotationsIn(out).single()
        assertEquals(PDFAnnotation.TYPE_INK, found.type)
        assertEquals("fm-ink", found.name)
        assertTrue("the stroke is drawn", changedPixels(before, tile(s, 0)) > 50)
        val read = runBlocking { open(out).annotation(AnnotationId("fm-ink")) }!!
        assertEquals(AnnotationKind.Ink, read.kind)
        assertEquals(red, read.colorArgb)
        assertEquals(3f, read.strokeWidthPt!!, 0.01f)
        assertEquals(3, read.strokes.single().size)
        assertTrue(read.movable)
    }

    /** The creation and the modification date of each mark in [file] (as MuPDF reads /CreationDate and /M), in milliseconds, null when the file has none. */
    private fun datesIn(file: File): List<Triple<Int, Long?, Long?>> {
        val document = Document.openDocument(file.path)
        try {
            val out = mutableListOf<Triple<Int, Long?, Long?>>()
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.type == PDFAnnotation.TYPE_LINK || a.type == PDFAnnotation.TYPE_POPUP || a.type == PDFAnnotation.TYPE_WIDGET) continue
                        out += Triple(a.type, a.creationDate?.time, a.modificationDate?.time)
                    }
                } finally {
                    page.destroy()
                }
            }
            return out
        } finally {
            document.destroy()
        }
    }

    /**
     * **Every mark the app adds has its dates, and a replay keeps the first one** (WO-18 follow-up, F-43): SH-07's Highlight (the M1 operation, `putHighlight`, which wrote no date), a markup and ink are made, then the
     * engine is killed ten seconds later and the session replays the journal into a new document: the saved file's /CreationDate and /M of each mark are the time it was MADE, not the time of the replay (a PDF date has
     * a second's resolution, hence the margin of two seconds and the ten seconds of waiting: a replay that stamped its own time would be 8 seconds outside it). **SH-07's Highlight is made through `HighlightTool`**, the real path of the selection menu (the reviewer's NIT of rq-3b596725d987), not through `perform`.
     */
    @Test fun everyMarkTheAppAddsHasItsDatesAndAReplayAfterAKillKeepsTheFirstOne() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val quads = wordQuads(s, original, 0, "needle1")
        val madeFrom = System.currentTimeMillis()
        runBlocking { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(engine).highlight(s, wordRange(s, original, 0, "needle1"), yellow) } // SH-07's Highlight, through the tool
        markup(s, MarkupKind.Underline, quads, red, "fm-u")
        ink(s, "fm-i", 0, black, 100f, 300f, 160f, 340f, 240f, 310f)
        val madeTo = System.currentTimeMillis()
        Thread.sleep(10_000)
        killEngineAndWaitForReload(s)
        val dates = datesIn(save(s, "dates-replayed", prefixOf = original))
        assertEquals("the highlight, the underline and the ink are in the file: $dates", 3, dates.size)
        for ((type, created, modified) in dates) {
            assertNotNull("type $type has /CreationDate", created)
            assertNotNull("type $type has /M", modified)
            assertTrue("type $type: the creation date is when it was made, not when it was replayed ($created, made $madeFrom..$madeTo)", created!! in (madeFrom - 2_000)..(madeTo + 2_000))
            assertTrue("type $type: /M is the same time ($modified)", modified!! in (madeFrom - 2_000)..(madeTo + 2_000))
        }
    }

    /** A move, a resize, a recolour and a delete each act on an annotation that an earlier save wrote: its id survives the save, and each leaves its own file. */
    @Test fun moveResizeRecolourAndDeleteWorkOnAnnotationsOfAnEarlierSave() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val first = open(original)
        val quads = wordQuads(first, original, 0, "needle1")
        ink(first, "fm-ink", 0, black, 100f, 300f, 160f, 340f, 240f, 310f)
        markup(first, MarkupKind.Highlight, quads, yellow, "fm-hl")
        val base = save(first, "base", prefixOf = original)
        val baseAnnotations = annotationsIn(base)
        assertEquals(2, baseAnnotations.size)
        val inkId = AnnotationId("fm-ink")
        val hlId = AnnotationId("fm-hl")

        fun act(name: String, op: EditOp, check: (List<Found>, List<Found>) -> Unit) {
            val s = open(base)
            val before = tile(s, 0)
            val otherBefore = tile(s, 1)
            runBlocking { s.perform(op) }
            assertNotEquals("$name changes the picture", 0, changedPixels(before, tile(s, 0)))
            assertEquals("$name leaves other pages alone", 0, changedPixels(otherBefore, tile(s, 1)))
            val out = save(s, name, prefixOf = base)
            check(baseAnnotations, annotationsIn(out))
        }

        act("move", EditOp.MoveAnnotation(0, inkId, 50f, 30f)) { was, now ->
            val a = was.first { it.name == "fm-ink" }.rect
            val b = now.first { it.name == "fm-ink" }.rect
            assertEquals(a[0] + 50f, b[0], 1.5f)
            assertEquals(a[1] + 30f, b[1], 1.5f)
            assertEquals("the highlight did not move", was.first { it.name == "fm-hl" }, now.first { it.name == "fm-hl" })
        }
        act("resize", EditOp.ResizeAnnotation(0, inkId, PageRect(100f, 300f, 240f, 340f), PageRect(100f, 300f, 340f, 420f))) { _, now ->
            assertEquals(2, now.size)
            // the annotation's own rectangle is a little wider than its stroke (the pen's width), so the points are read back from the saved file
            val points = runBlocking { open(evidenceFile("resize")).annotation(inkId) }!!.strokes.flatten()
            assertEquals(100f, points.minOf { it.x }, 0.5f)
            assertEquals(300f, points.minOf { it.y }, 0.5f)
            assertEquals(340f, points.maxOf { it.x }, 0.5f)
            assertEquals(420f, points.maxOf { it.y }, 0.5f)
        }
        act("recolour", EditOp.RecolourAnnotation(0, hlId, yellow, red, 0.4f, 0.4f)) { was, now -> assertEquals(was.map { it.name }, now.map { it.name }) }
        act("delete-ink", deleteOf(base, inkId)) { _, now -> assertEquals(listOf("fm-hl"), now.map { it.name }) }
        act("delete-markup", deleteOf(base, hlId)) { _, now -> assertEquals(listOf("fm-ink"), now.map { it.name }) }
    }

    @Test fun textMarkupCannotBeMovedOrResizedAndNothingIsJournaled() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        markup(s, MarkupKind.Underline, wordQuads(s, original, 0, "needle1"), red, "fm-u")
        assertThrows(IOException::class.java) { runBlocking { s.perform(EditOp.MoveAnnotation(0, AnnotationId("fm-u"), 10f, 10f)) } }
        assertThrows(IOException::class.java) { runBlocking { s.perform(EditOp.ResizeAnnotation(0, AnnotationId("fm-u"), PageRect(0f, 0f, 1f, 1f), PageRect(0f, 0f, 9f, 9f))) } }
        assertEquals("only the add is in the journal", 1, runBlocking { s.edits.entriesAfterBase() }.size)
    }

    @Test fun anOperationOnAnAnnotationThatIsNotThereIsNotFoundAndNotJournaled() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        assertThrows(AnnotationNotFoundException::class.java) { runBlocking { s.perform(EditOp.MoveAnnotation(0, AnnotationId("fm-nothing"), 1f, 1f)) } }
        assertEquals(0, runBlocking { s.edits.entriesAfterBase() }.size)
        assertNull(runBlocking { s.annotation(AnnotationId("fm-nothing")) })
    }

    // ---------------------------------------------------------------- F-45

    @Test fun threeStrokesAreUndoneAndRedone() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val ids = (1..3).map { AnnotationId("fm-s$it") }
        for ((n, id) in ids.withIndex()) ink(s, id.value, 0, black, 100f, 400f + n * 40, 220f, 420f + n * 40)
        repeat(3) { assertNotNull(runBlocking { s.undo() }) }
        for (id in ids) assertNull("$id is gone", runBlocking { s.annotation(id) })
        assertNull("a fourth undo has nothing to do", runBlocking { s.undo() })
        save(s, "undone-all", prefixOf = original).let { assertEquals("a file saved with all three undone holds none", 0, annotationsIn(it).size) }
        repeat(3) { assertNotNull(runBlocking { s.redo() }) }
        for (id in ids) assertNotNull("$id is back", runBlocking { s.annotation(id) })
        val out = save(s, "redone-all")
        assertEquals(ids.map { it.value }, annotationsIn(out).map { it.name })
        assertEquals("three adds, three deletes, three adds", 9, runBlocking { s.edits.entriesAfterBase() }.size)
    }

    /** Two strokes, then the window changes shape (an unfold: a wide window, then a narrow one and back), then Undo takes the last stroke away. */
    @Test fun undoAfterAnUnfoldRemovesTheLastStroke() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        ink(s, "fm-first", 0, black, 100f, 300f, 220f, 320f)
        ink(s, "fm-second", 0, red, 100f, 360f, 220f, 380f)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        var window by mutableStateOf(DpSize(400.dp, 800.dp)) // folded
        compose.setContent { FoldmarkTheme { Box(Modifier.size(window)) { ViewerScreen(s, viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        window = DpSize(800.dp, 600.dp) // unfolded
        compose.waitForIdle()
        window = DpSize(600.dp, 800.dp)
        compose.waitForIdle()
        assertTrue("the history is still there", s.canUndo.value)
        val entry = runBlocking { s.undo() }
        assertTrue(entry!!.op is EditOp.DeleteAnnotation)
        assertNull("the last stroke goes", runBlocking { s.annotation(AnnotationId("fm-second")) })
        assertNotNull("the first stays", runBlocking { s.annotation(AnnotationId("fm-first")) })
    }

    // ---------------------------------------------------------------- a process death

    @Test fun aProcessDeathAfterTwoOperationsReplaysBoth() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        markup(s, MarkupKind.Squiggly, wordQuads(s, original, 0, "needle1"), red, "fm-sq")
        ink(s, "fm-pen", 0, blue, 100f, 500f, 180f, 540f, 260f, 500f)
        killEngineAndWaitForReload(s)
        assertEquals(AnnotationKind.Squiggly, runBlocking { s.annotation(AnnotationId("fm-sq")) }!!.kind)
        assertEquals(AnnotationKind.Ink, runBlocking { s.annotation(AnnotationId("fm-pen")) }!!.kind)
        assertEquals("each once, not doubled", 2, annotationsIn(save(s, "after-kill", prefixOf = original)).size)
        // and undo still works on the new document
        runBlocking { s.undo() }
        assertNull(runBlocking { s.annotation(AnnotationId("fm-pen")) })
    }

    // ---------------------------------------------------------------- annotations of other apps (F-43)

    @Test fun anAnnotationOfAnotherAppGetsAnIdFromItsObjectNumberAndCanBeMovedDeletedAndUndone() {
        val original = copyOf(Fixtures.ANNOTATED)
        val others = annotationsIn(original)
        assertTrue("the fixture has annotations of other apps: $others", others.size >= 2)
        val s = open(original)
        // the first annotation that is not text markup: a note, a stamp, a shape
        val target = others.first { it.type !in listOf(PDFAnnotation.TYPE_HIGHLIGHT, PDFAnnotation.TYPE_UNDERLINE, PDFAnnotation.TYPE_STRIKE_OUT, PDFAnnotation.TYPE_SQUIGGLY) }
        val cx = (target.rect[0] + target.rect[2]) / 2f
        val cy = (target.rect[1] + target.rect[3]) / 2f
        val hit = runBlocking { s.annotationsAt(target.page, cx, cy) }.first { it.id == AnnotationId.ofObject(target.object_) }
        assertFalse("an id from the object number", hit.id.isOurs)
        assertTrue(hit.movable)
        runBlocking { s.perform(EditOp.MoveAnnotation(target.page, hit.id, 30f, 20f)) }
        val moved = save(s, "foreign-moved", prefixOf = original)
        val after = annotationsIn(moved)
        assertEquals("nothing else changed: the same annotations", others.map { it.object_ to it.type }, after.map { it.object_ to it.type })
        val b = after.first { it.object_ == target.object_ }.rect
        assertEquals(target.rect[0] + 30f, b[0], 1.5f)
        assertEquals(target.rect[1] + 20f, b[1], 1.5f)
        for ((was, now) in others.zip(after)) if (was.object_ != target.object_) assertEquals(was, now)
        // undo moves it back, and the id still finds it after the save
        runBlocking { s.undo() }
        val back = runBlocking { s.annotation(hit.id) }!!
        assertEquals(hit.bounds.left, back.bounds.left, 1.5f)
        // delete it: the user's Delete carries the object and the place the engine reports, and the object stays in the file (cycle 55)
        val deletedEntry = runBlocking { s.deleteAnnotation(hit.id) }
        assertEquals(EditOp.DeleteAnnotation(target.page, hit.id, target.object_, back.indexOnPage), deletedEntry.op)
        assertNull(runBlocking { s.annotation(hit.id) })
        assertTrue("the delete of another app's annotation can be undone (F-43)", s.canUndo.value)
        val deleted = save(s, "foreign-deleted")
        assertEquals(others.size - 1, annotationsIn(deleted).size)
    }

    /**
     * The id of another app's annotation is its object number, so it must stay the same across a save (the reviewer's note on the interface): after an incremental save and after a full
     * rewrite each annotation of the annotated fixture is in the file under the same object number, with the same type, and `obj-<n>` still finds it in a new session.
     */
    @Test fun objectNumbersOfAnotherAppsAnnotationsSurviveAnIncrementalSaveAndAFullRewrite() {
        val original = copyOf(Fixtures.ANNOTATED)
        val others = annotationsIn(original)
        assertTrue("the fixture has annotations of other apps: $others", others.size >= 2)
        val s = open(original)
        for (o in others) assertNotNull("obj-${o.object_} finds the annotation in the file as it is", runBlocking { s.annotation(AnnotationId.ofObject(o.object_)) })
        ink(s, "fm-objects", 0, black, 100f, 600f, 200f, 640f)

        fun check(file: File, what: String) {
            val found = annotationsIn(file).filter { it.name != "fm-objects" }
            assertEquals("$what: the same object numbers and types", others.map { it.object_ to it.type }, found.map { it.object_ to it.type })
            val again = open(file)
            for (o in others) assertNotNull("$what: obj-${o.object_} still finds its annotation in a new session", runBlocking { again.annotation(AnnotationId.ofObject(o.object_)) })
        }

        check(save(s, "objects-incremental", prefixOf = original), "after an incremental save")
        // a second write from the same open document is a full rewrite (the engine's base is no longer the file's old bytes)
        val rewritten = evidenceFile("objects-full-rewrite")
        val written = runBlocking { s.writeNewVersion(rewritten) }
        assertFalse("a full rewrite", written.write.incremental)
        assertTrue(written.write.reopenedOk)
        check(rewritten, "after a full rewrite")
    }

    @Test fun textMarkupOfAnotherAppCanBeDeletedAndRecolouredButNotMoved() {
        val original = copyOf(Fixtures.ANNOTATED)
        val markups = annotationsIn(original).filter { it.type in listOf(PDFAnnotation.TYPE_HIGHLIGHT, PDFAnnotation.TYPE_UNDERLINE, PDFAnnotation.TYPE_STRIKE_OUT, PDFAnnotation.TYPE_SQUIGGLY) }
        if (markups.isEmpty()) return // the fixture has none: nothing to prove here
        val target = markups.first()
        val s = open(original)
        val id = AnnotationId.ofObject(target.object_)
        val info = runBlocking { s.annotation(id) }!!
        assertFalse(info.movable)
        assertThrows(IOException::class.java) { runBlocking { s.perform(EditOp.MoveAnnotation(target.page, id, 5f, 5f)) } }
        runBlocking { s.perform(EditOp.RecolourAnnotation(target.page, id, info.colorArgb, blue, info.opacity, info.opacity)) }
        assertEquals(blue, runBlocking { s.annotation(id) }!!.colorArgb)
        runBlocking { s.deleteAnnotation(id) }
        assertNull(runBlocking { s.annotation(id) })
        runBlocking { s.undo() } // the delete's opposite: the same object back at its place
        val back = runBlocking { s.annotation(id) }!!
        assertEquals(target.object_, back.objectNumber)
        assertEquals(blue, back.colorArgb)
    }

    // ---------------------------------------------------------------- Delete keeps the object, Undo puts it back (cycle 55)

    private fun deleteOf(file: File, id: AnnotationId): EditOp.DeleteAnnotation {
        val info = runBlocking { open(file).annotation(id) }!!
        return EditOp.DeleteAnnotation(info.page, id, info.objectNumber, info.indexOnPage)
    }

    /** One entry of a page's `/Annots` list: its object number and its subtype. */
    private data class Entry(val obj: Int, val subtype: String)

    /** The `/Annots` list of page 1 of [file], in the order of the PDF array (pop-ups and all). */
    private fun annotsList(file: File): List<Entry> {
        val document = Document.openDocument(file.path)
        try {
            val page = document.loadPage(0) as PDFPage
            try {
                val array = page.getObject().get("Annots")?.resolve() ?: return emptyList()
                return (0 until array.size()).map { i ->
                    val entry = array.get(i)
                    Entry(entry.asIndirect(), entry.resolve().get("Subtype")?.asName() ?: "?")
                }
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
        }
    }

    /** A file as another app leaves it: a note with a pop-up, a stamp, a free text and a square, none of them touched by this app (no name of ours). */
    private fun otherAppsFile(): File {
        val source = copyOf(Fixtures.PLAIN_TEXT, "other-app.pdf")
        val out = File(work, "docs/other-app-saved.pdf")
        val document = Document.openDocument(source.path).asPDF()
        try {
            val page = document.loadPage(0) as PDFPage
            try {
                fun add(type: Int, rect: com.artifex.mupdf.fitz.Rect, setup: (PDFAnnotation) -> Unit) {
                    val a = page.createAnnotation(type)
                    a.setRect(rect)
                    setup(a)
                    a.update()
                    a.destroy()
                }
                add(PDFAnnotation.TYPE_TEXT, com.artifex.mupdf.fitz.Rect(60f, 200f, 84f, 224f)) {
                    it.setContents("Čačak Ćuprija")
                    it.setAuthor("Zrenjanin Tester")
                    it.setPopup(com.artifex.mupdf.fitz.Rect(300f, 200f, 480f, 300f))
                }
                add(PDFAnnotation.TYPE_STAMP, com.artifex.mupdf.fitz.Rect(120f, 200f, 220f, 250f)) {
                    it.setAuthor("Zrenjanin Tester")
                    it.setIcon("Approved")
                }
                add(PDFAnnotation.TYPE_FREE_TEXT, com.artifex.mupdf.fitz.Rect(60f, 270f, 260f, 300f)) {
                    it.setContents("Đurđevdan Šabac")
                    it.setAuthor("Zrenjanin Tester")
                    it.setDefaultAppearance("Helv", 12f, floatArrayOf(0f, 0f, 0f))
                }
                add(PDFAnnotation.TYPE_SQUARE, com.artifex.mupdf.fitz.Rect(280f, 150f, 330f, 190f)) {
                    it.setColor(floatArrayOf(0f, 0.5f, 0f))
                }
                page.update()
            } finally {
                page.destroy()
            }
            document.save(out.path, "")
        } finally {
            document.destroy()
        }
        return out
    }

    /**
     * The architect's cycle 55 test: another app's note with a pop-up, its stamp, its free text and its square, each deleted and undone, come back as the same object, at the same place in
     * `/Annots` (the pop-up right after its note), with the same author, date, colour and appearance (the page's picture is the same); the same after an incremental save, after a full rewrite
     * and after a kill (the replay); `obj-<n>` finds each again in each case.
     */
    @Test fun anotherAppsNoteStampFreeTextAndSquareAreDeletedAndUndoneAsTheSameObjectAtTheSamePlace() {
        val file = otherAppsFile()
        val before = annotsList(file)
        assertTrue("a note, its pop-up, a stamp, a free text and a square: $before", before.map { it.subtype }.containsAll(listOf("Text", "Popup", "Stamp", "FreeText", "Square")))
        val noteAt = before.indexOfFirst { it.subtype == "Text" }
        assertTrue("the pop-up is listed", before.any { it.subtype == "Popup" })
        for (target in before.filter { it.subtype != "Popup" }) {
            val id = AnnotationId.ofObject(target.obj)
            val s = open(file)
            val picture = tile(s, 0)
            val info = runBlocking { s.annotation(id) }
            assertNotNull("${target.subtype}: obj-${target.obj} finds the annotation", info)
            val deleted = runBlocking { s.deleteAnnotation(id) }
            assertEquals(EditOp.DeleteAnnotation(0, id, target.obj, before.indexOfFirst { it.obj == target.obj }), deleted.op)
            assertNull("${target.subtype}: it is gone from the list", runBlocking { s.annotation(id) })
            // a Save with the annotation deleted: the object is still in the file (no garbage is collected), only the list lost it
            val inBetween = save(s, "other-${target.subtype.lowercase()}-deleted", prefixOf = file)
            assertEquals("${target.subtype}: the saved list lacks it", before.filter { it.obj != target.obj && !(target.subtype == "Text" && it.subtype == "Popup") }, annotsList(inBetween))
            runBlocking { s.undo() }
            val back = runBlocking { s.annotation(id) }!!
            assertEquals("${target.subtype}: the same object", target.obj, back.objectNumber)
            assertEquals("${target.subtype}: the same place", before.indexOfFirst { it.obj == target.obj }, back.indexOnPage)
            assertEquals("${target.subtype}: the same author", info!!.author, back.author)
            assertEquals("${target.subtype}: the same date", info.dateMillis, back.dateMillis)
            assertEquals("${target.subtype}: the same colour", info.colorArgb, back.colorArgb)
            assertEquals("${target.subtype}: the same rectangle", info.bounds, back.bounds)
            assertEquals("${target.subtype}: the same picture", 0, changedPixels(picture, tile(s, 0)))
            assertNotNull("${target.subtype}: it is found by a touch again", runBlocking { s.annotationsAt(0, (info.bounds.left + info.bounds.right) / 2f, (info.bounds.top + info.bounds.bottom) / 2f) }.firstOrNull { it.id == id })
            // a second write from the same document is a full rewrite: the list is exactly as it was, with the same objects
            val rewritten = evidenceFile("other-${target.subtype.lowercase()}-restored")
            val written = runBlocking { s.writeNewVersion(rewritten) }
            assertFalse(written.write.incremental)
            assertEquals("${target.subtype}: after a full rewrite the list is as it was", before, annotsList(rewritten))
            val again = open(rewritten)
            assertNotNull("${target.subtype}: obj-${target.obj} finds it in a new session", runBlocking { again.annotation(id) })
        }
        assertEquals("the note stands where it stood", noteAt, before.indexOfFirst { it.subtype == "Text" })
    }

    /** The same after a kill: a delete and its undo are in the journal, the engine dies, the reload replays them and the object is back at its place. A delete alone replays too. */
    @Test fun aKillAfterADeleteAndAfterItsUndoReplaysToTheSameListAndTheSameObjects() {
        val file = otherAppsFile()
        val before = annotsList(file)
        val note = before.first { it.subtype == "Text" }
        val id = AnnotationId.ofObject(note.obj)
        val s = open(file)
        runBlocking { s.deleteAnnotation(id) }
        killEngineAndWaitForReload(s)
        assertNull("the delete is replayed", runBlocking { s.annotation(id) })
        runBlocking { s.undo() }
        killEngineAndWaitForReload(s)
        val back = runBlocking { s.annotation(id) }!!
        assertEquals("the restore is replayed: the same object", note.obj, back.objectNumber)
        assertEquals(before, annotsList(save(s, "other-after-kill", prefixOf = file)))
    }

    /**
     * The replay of the app's own marks on the real engine (cycle 55, round 3): MuPDF makes an annotation's appearance (an object too) only when a page is loaded or updated, so a replay may
     * number an annotation differently from the live run. Two marks on one page with the page drawn between them; the second is undone; the engine is killed; the reload replays the journal: it
     * succeeds, the document is not read-only, and the second mark is gone. The same with a redo after the undo: the second mark is back, once.
     */
    @Test fun theReplayOfTheAppsOwnMarksSucceedsAfterAnUndoAndAfterARedoThoughThePageWasDrawnBetweenThem() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        markup(s, MarkupKind.Highlight, wordQuads(s, original, 0, "needle1"), yellow, "fm-first")
        tile(s, 0) // the page is drawn between the two marks: the engine makes the appearance of the first now
        ink(s, "fm-second", 0, blue, 100f, 400f, 200f, 440f, 260f, 410f)
        tile(s, 0)
        runBlocking { s.undo() } // the second mark is deleted
        killEngineAndWaitForReload(s)
        assertFalse("the replay succeeded: the document is not read-only", s.readOnly.value)
        assertNotNull("the first mark is there", runBlocking { s.annotation(AnnotationId("fm-first")) })
        assertNull("the second mark is gone", runBlocking { s.annotation(AnnotationId("fm-second")) })
        runBlocking { s.redo() } // the same object comes back
        assertNotNull(runBlocking { s.annotation(AnnotationId("fm-second")) })
        killEngineAndWaitForReload(s)
        assertFalse("the replay of the redo succeeded", s.readOnly.value)
        assertNotNull("the second mark is back after the replay", runBlocking { s.annotation(AnnotationId("fm-second")) })
        val out = save(s, "replay-after-redo", prefixOf = original)
        assertEquals("each once", listOf("fm-first", "fm-second"), annotationsIn(out).map { it.name })
    }

    /**
     * The delete and the restore edit a PDF array by hand, so a mistake with the native objects shows as an entry that is wrong now and then. This repeats the cycle on every annotation of another
     * app's file, and on strokes of ours, many times (60 rounds) in one engine process, and checks the list after each round: the same objects, in the same order, every one found by its name or number.
     */
    @Test fun theDeleteAndTheUndoRepeatCleanlyManyTimesInOneEngineProcess() {
        val file = otherAppsFile()
        val before = annotsList(file)
        val s = open(file)
        ink(s, "fm-r1", 0, black, 100f, 600f, 160f, 640f)
        ink(s, "fm-r2", 0, red, 200f, 600f, 260f, 640f)
        val everyone = runBlocking { before.filter { it.subtype != "Popup" }.map { AnnotationId.ofObject(it.obj) } + AnnotationId("fm-r1") + AnnotationId("fm-r2") }
        val expected = runBlocking { everyone.map { id -> id to s.annotation(id)!!.objectNumber } }
        repeat(60) { round ->
            for (id in everyone) {
                runBlocking { s.deleteAnnotation(id) }
                assertNull("round $round: $id is gone", runBlocking { s.annotation(id) })
                runBlocking { s.undo() }
            }
            for ((id, obj) in expected) {
                val back = runBlocking { s.annotation(id) }
                assertNotNull("round $round: $id is found again", back)
                assertEquals("round $round: $id is the same object", obj, back!!.objectNumber)
            }
        }
        val out = evidenceFile("repeated-delete-undo")
        assertTrue(runBlocking { s.writeNewVersion(out) }.write.reopenedOk)
        assertEquals("the saved list is what the file had, and our two strokes", before.size + 2, annotsList(out).size)
        assertEquals(setOf("fm-r1", "fm-r2"), annotationsIn(out).mapNotNull { it.name?.takeIf { n -> n.startsWith("fm-") } }.toSet())
    }

    /**
     * The third case of the architect's round 3: a Save between the delete and its undo. The second mark is deleted (the undo of its add), the document is saved and swapped (the new document has
     * no entry in the session's map for the mark), the delete is undone again (a restore that names the object by the journalled number, which is the number in the saved file because no save
     * renumbers objects), the engine is killed, and the replay puts the mark back, once. **Run twice (the reviewer's NIT): with the save an incremental one and with a full rewrite**, since the
     * fallback rests on "no save renumbers" for both.
     */
    private fun saveBetweenTheDeleteAndItsRedo(fullRewrite: Boolean, userDelete: Boolean = false) {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        markup(s, MarkupKind.Highlight, wordQuads(s, original, 0, "needle1"), yellow, "fm-first")
        tile(s, 0)
        ink(s, "fm-second", 0, blue, 100f, 400f, 200f, 440f, 260f, 410f)
        tile(s, 0)
        // the second mark is deleted: by the undo of its add, or by the user's Delete (the reviewer's four variants, MIN-2 of rq-a62393eb35bb: each with each kind of save)
        if (userDelete) runBlocking { s.deleteAnnotation(AnnotationId("fm-second")) } else runBlocking { s.undo() }
        assertNull("the second mark is deleted", runBlocking { s.annotation(AnnotationId("fm-second")) })
        val tag = (if (fullRewrite) "full" else "incremental") + (if (userDelete) "-delete" else "")
        val saved = saveAndSwap(s, File(work, "docs/saved-between-$tag.pdf"), fullRewrite)
        assertNull("the saved file has the second mark deleted", runBlocking { s.annotation(AnnotationId("fm-second")) })
        // a restore with no entry in the map: the journalled object number names the object
        if (userDelete) runBlocking { s.undo() } else runBlocking { s.redo() }
        assertNotNull("the second mark is back", runBlocking { s.annotation(AnnotationId("fm-second")) })
        killEngineAndWaitForReload(s)
        assertFalse("the replay succeeded: the document is not read-only", s.readOnly.value)
        assertNotNull("the second mark is back after the replay", runBlocking { s.annotation(AnnotationId("fm-second")) })
        val out = save(s, "replay-after-save-between-$tag", prefixOf = saved)
        assertEquals("each once", listOf("fm-first", "fm-second"), annotationsIn(out).map { it.name })
    }

    /** What data/save does: write the document to [saved] (a full rewrite when [fullRewrite]: the first write of an open document is an incremental one, a second a full rewrite), Match, the swap. */
    private fun saveAndSwap(s: DocumentSession, saved: File, fullRewrite: Boolean): File {
        if (fullRewrite) assertTrue(runBlocking { s.writeNewVersion(File(work, "docs/first-write-${saved.name}")) }.write.incremental)
        val written = runBlocking { s.writeNewVersion(saved) }
        assertEquals(if (fullRewrite) "a full rewrite" else "an incremental save", !fullRewrite, written.write.incremental)
        runBlocking { s.edits.markSavedNotSwapped(written.coveredSeq, com.tworabbitssoftware.foldmark.core.model.OpenRecord(saved.length(), saved.lastModified(), written.write.sha256)) }
        assertTrue(runBlocking { s.swapBase(fileSource(saved), saved, written.coveredSeq) } is OpenResult.Opened)
        return saved
    }

    @Test fun theReplayAfterAnIncrementalSaveBetweenTheDeleteAndItsRedoRestoresTheMarkWithTheJournalledObjectNumber() = saveBetweenTheDeleteAndItsRedo(fullRewrite = false)

    @Test fun theReplayAfterAFullRewriteBetweenTheDeleteAndItsRedoRestoresTheMarkWithTheJournalledObjectNumber() = saveBetweenTheDeleteAndItsRedo(fullRewrite = true)

    @Test fun theReplayAfterAnIncrementalSaveBetweenTheUsersDeleteAndItsUndoRestoresTheMarkWithTheJournalledObjectNumber() = saveBetweenTheDeleteAndItsRedo(fullRewrite = false, userDelete = true)

    @Test fun theReplayAfterAFullRewriteBetweenTheUsersDeleteAndItsUndoRestoresTheMarkWithTheJournalledObjectNumber() = saveBetweenTheDeleteAndItsRedo(fullRewrite = true, userDelete = true)

    // ---------------------------------------------------------------- annotations stored with a generation above 0 (MIN-1 of rq-a62393eb35bb)

    /**
     * A file as a producer that reuses object numbers leaves it: the page's `/Annots` is `[5 1 R 6 2 R 7 0 R]`, three squares whose objects have generation 1, 2 and 0 in the cross-reference
     * table. A reader that checks generations drops a reference whose generation is not the object's own (`5 0 R` for the object `5 1 obj`); MuPDF does not check, so the tests read the
     * references' text. Written by hand with the offsets counted, since MuPDF would not write a generation above 0 itself.
     */
    private fun generationsFile(): File {
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = mutableMapOf<Int, Int>()
        fun obj(number: Int, generation: Int, body: String) {
            offsets[number] = out.length
            out.append("$number $generation obj\n$body\nendobj\n")
        }
        obj(1, 0, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, 0, "<< /Type /Pages /Kids [3 0 R] /Count 1 >>")
        obj(3, 0, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 300] /Contents 4 0 R /Resources << /Font << /F1 8 0 R >> >> /Annots [5 1 R 6 2 R 7 0 R] >>")
        val text = "BT /F1 14 Tf 20 250 Td (Cacak Cuprija Djurdjevdan Sabac Zabalj) Tj ET"
        obj(4, 0, "<< /Length ${text.length} >>\nstream\n$text\nendstream")
        obj(5, 1, "<< /Type /Annot /Subtype /Square /Rect [20 20 80 80] /C [1 0 0] /F 4 >>")
        obj(6, 2, "<< /Type /Annot /Subtype /Square /Rect [100 20 160 80] /C [0 0.5 0] /F 4 >>")
        obj(7, 0, "<< /Type /Annot /Subtype /Square /Rect [180 20 240 80] /C [0 0 1] /F 4 >>")
        obj(8, 0, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        val xref = out.length
        out.append("xref\n0 9\n0000000000 65535 f \n")
        for (n in 1..8) {
            val generation = mapOf(5 to 1, 6 to 2).getOrDefault(n, 0)
            out.append("%010d %05d n \n".format(offsets.getValue(n), generation))
        }
        out.append("trailer\n<< /Size 9 /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return File(work, "docs/generations.pdf").also { it.parentFile!!.mkdirs(); it.writeBytes(out.toString().toByteArray(Charsets.ISO_8859_1)) }
    }

    /** The text of each reference in the `/Annots` of page 1 of [file] (`5 1 R`), in the order of the array. */
    private fun annotsReferences(file: File): List<String> {
        val document = Document.openDocument(file.path)
        try {
            val page = document.loadPage(0) as PDFPage
            try {
                val array = page.getObject().get("Annots")?.resolve() ?: return emptyList()
                return (0 until array.size()).map { array.get(it).toString().trim() }
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
        }
    }

    private val generationsBefore = listOf("5 1 R", "6 2 R", "7 0 R")

    /** Each of the three, deleted and undone in one session: the list as saved (an incremental save, then a full rewrite) holds the same references, generations and all. */
    @Test fun anAnnotationStoredWithAGenerationAbove0IsDeletedAndUndoneAndTheListKeepsEveryGeneration() {
        val file = generationsFile()
        assertEquals(generationsBefore, annotsReferences(file))
        for (target in listOf(5, 6, 7)) {
            val id = AnnotationId.ofObject(target)
            val s = open(file)
            runBlocking { s.deleteAnnotation(id) }
            assertNull("obj-$target is gone", runBlocking { s.annotation(id) })
            runBlocking { s.undo() }
            assertEquals("obj-$target is back as the same object", target, runBlocking { s.annotation(id) }!!.objectNumber)
            val incremental = save(s, "generations-$target-incremental", prefixOf = file)
            assertEquals("object $target: the list after an incremental save", generationsBefore, annotsReferences(incremental))
            val full = evidenceFile("generations-$target-full")
            assertFalse(runBlocking { s.writeNewVersion(full) }.write.incremental)
            assertEquals("object $target: the list after a full rewrite", generationsBefore, annotsReferences(full))
            assertEquals("object $target: all three are found by a reader", 3, annotationsIn(full).size)
        }
    }

    /**
     * The same with a Save between the delete and its undo (the new document has nothing in memory of the delete: the generation is read from the file), and then a kill and the replay (a new
     * engine: the journalled object number is all it has). Run with an incremental save and with a full rewrite.
     */
    private fun generationAfterASaveBetween(fullRewrite: Boolean) {
        val file = generationsFile()
        for (target in listOf(5, 6)) {
            val id = AnnotationId.ofObject(target)
            val s = open(file)
            runBlocking { s.deleteAnnotation(id) }
            val tag = "generations-$target-between-${if (fullRewrite) "full" else "incremental"}"
            val saved = saveAndSwap(s, File(work, "docs/$tag.pdf"), fullRewrite)
            assertEquals("object $target: the saved list lacks it", generationsBefore.filter { !it.startsWith("$target ") }, annotsReferences(saved))
            runBlocking { s.undo() }
            assertEquals("obj-$target is back", target, runBlocking { s.annotation(id) }!!.objectNumber)
            killEngineAndWaitForReload(s)
            assertFalse("the replay succeeded: the document is not read-only", s.readOnly.value)
            assertNotNull("obj-$target is there after the replay", runBlocking { s.annotation(id) })
            val out = save(s, "$tag-out", prefixOf = saved)
            assertEquals("object $target: every generation is kept", generationsBefore, annotsReferences(out).sortedBy { it.substringBefore(' ').toInt() })
        }
    }

    @Test fun theGenerationIsKeptWhenAnIncrementalSaveComesBetweenTheDeleteAndItsUndo() = generationAfterASaveBetween(fullRewrite = false)

    @Test fun theGenerationIsKeptWhenAFullRewriteComesBetweenTheDeleteAndItsUndo() = generationAfterASaveBetween(fullRewrite = true)

    /** A kill after the delete and after its undo: the replay (a new engine) puts the object back with its generation. */
    @Test fun aKillAfterTheDeleteAndTheUndoOfAnAnnotationWithAGenerationAbove0KeepsTheGeneration() {
        val file = generationsFile()
        val id = AnnotationId.ofObject(5)
        val s = open(file)
        runBlocking { s.deleteAnnotation(id) }
        runBlocking { s.undo() }
        killEngineAndWaitForReload(s)
        assertFalse("the replay succeeded", s.readOnly.value)
        assertEquals(5, runBlocking { s.annotation(id) }!!.objectNumber)
        assertEquals(generationsBefore, annotsReferences(save(s, "generations-after-kill", prefixOf = file)))
    }

    @Test fun aDeleteOfAnOurAnnotationIsUndoneByTheRestoreOfTheSameObjectAndRedoDeletesItAgain() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val picture = tile(s, 0)
        ink(s, "fm-redo", 0, red, 100f, 100f, 180f, 140f)
        val drawn = tile(s, 0)
        val obj = runBlocking { s.annotation(AnnotationId("fm-redo")) }!!.objectNumber
        runBlocking { s.undo() }
        assertEquals("undone: the page looks as before", 0, changedPixels(picture, tile(s, 0)))
        runBlocking { s.redo() }
        assertEquals("redone: the same stroke, drawn the same", 0, changedPixels(drawn, tile(s, 0)))
        assertEquals("the same object, not a second one with the same name", obj, runBlocking { s.annotation(AnnotationId("fm-redo")) }!!.objectNumber)
        val out = save(s, "undo-redo-same-object", prefixOf = original)
        assertEquals(listOf("fm-redo"), annotationsIn(out).map { it.name })
    }
}
