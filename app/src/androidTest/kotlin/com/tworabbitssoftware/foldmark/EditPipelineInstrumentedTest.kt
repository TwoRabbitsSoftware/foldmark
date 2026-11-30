// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.feature.annotate.JournalReplay
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-3 against the real MuPDF engine in its own process: the word under a point, the highlight and its appearance, the new version written to a
 * private file (incremental, full rewrite, typed failures), and the journal put back after the engine is killed (F7).
 *
 * "How many highlights does the document hold" is read from a written new version, by opening it in this process with MuPDF.
 */
@RunWith(AndroidJUnit4::class)
class EditPipelineInstrumentedTest {
    private val engine get() = app().engine
    private val tool by lazy { HighlightTool(engine) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var work: File
    private val sessions = mutableListOf<DocumentSession>()

    @Before fun setUp() {
        resetApp()
        com.artifex.mupdf.fitz.Context.init()
        work = File(app().filesDir, "wo3-tests").also {
            it.deleteRecursively()
            it.mkdirs()
        }
    }

    @After fun tearDown() {
        runBlocking { sessions.forEach { runCatching { it.close() } } }
        scope.cancel()
        work.deleteRecursively()
        resetApp()
    }

    // ---------------------------------------------------------------- helpers

    private fun copyOf(name: String, as_: String = name): File = Fixtures.copyTo(app(), name, File(work, "docs")).let { copy ->
        File(work, "docs/$as_").also { if (it != copy) copy.renameTo(it) }
    }

    private fun ledger(name: String = "ledger") = FileEditLedger(DocumentId("doc"), File(work, name))

    /** A session over [file] read in place, with the real engine, the given ledger and the journal replay hook. */
    private fun session(file: File, ledger: FileEditLedger = ledger()): DocumentSession =
        DocumentSession(DocumentId("doc"), engine, scope, null, edits = ledger).also {
            it.reloadHook = JournalReplay(engine)
            sessions += it
        }

    private fun open(session: DocumentSession, file: File): OpenResult.Opened =
        runBlocking { session.open(fileSource(file), null) } as OpenResult.Opened

    /** The quad of the first hit of [word] on [page], found with MuPDF in this process; its centre is a point on the word. */
    private fun centreOf(file: File, page: Int, word: String): Pair<Float, Float> {
        val document = Document.openDocument(file.path)
        try {
            val p = document.loadPage(page)
            try {
                val hit = p.search(word).first().first()
                return Pair((hit.ul_x + hit.ur_x + hit.ll_x + hit.lr_x) / 4f, (hit.ul_y + hit.ur_y + hit.ll_y + hit.lr_y) / 4f)
            } finally {
                p.destroy()
            }
        } finally {
            document.destroy()
        }
    }

    /** How many highlights, and how many pages, a PDF file holds. */
    private fun highlightsIn(file: File): Pair<Int, Int> {
        val document = Document.openDocument(file.path)
        try {
            val pages = document.countPages()
            var count = 0
            for (i in 0 until pages) {
                val page = document.loadPage(i) as PDFPage
                try {
                    count += page.annotations.orEmpty().count { it.type == PDFAnnotation.TYPE_HIGHLIGHT }
                } finally {
                    page.destroy()
                }
            }
            return count to pages
        } finally {
            document.destroy()
        }
    }

    /** Finds the word at the centre of [word]'s first hit on [page] through the real engine, and highlights it. */
    private fun highlightWord(session: DocumentSession, source: File, page: Int, word: String): TextRange {
        val (x, y) = centreOf(source, page, word)
        val range = runBlocking { tool.selectWord(session, page, x, y) }
        assertNotNull("a word is found at the centre of $word", range)
        assertEquals(word, range!!.text)
        runBlocking { tool.highlight(session, range) }
        return range
    }

    private fun killEngineAndWaitForReload(session: DocumentSession) {
        val before = session.reloads.value
        Process.killProcess(enginePid()!!)
        waitUntil("the session reloaded") { session.reloads.value > before && session.state.value is SessionState.Open }
    }

    private fun waitUntil(what: String, timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun pending(name: String) = File(work, "pending-$name.pdf")

    private fun yellowPixels(bitmap: android.graphics.Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
    }

    // ---------------------------------------------------------------- wordAt and the highlight

    @Test fun wordAtFindsTheWordUnderAPointAndNothingInTheMargin() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val (x, y) = centreOf(file, 0, "needle1")
        val range = runBlocking { session.wordAt(0, x, y) }
        assertNotNull(range)
        assertEquals("needle1", range!!.text)
        assertEquals(1, range.quads.size)
        val q = range.quads.single()
        assertTrue("the shape surrounds the point", x > q.ulX && x < q.urX && y > q.ulY && y < q.llY)
        assertEquals(null, runBlocking { session.wordAt(0, 2f, 2f) })
        assertEquals("a page that does not exist is no word", null, runCatching { runBlocking { session.wordAt(99, x, y) } }.getOrNull())
    }

    @Test fun aHighlightIsDrawnYellowAndOtherPagesAreUntouched() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val tile = TileRequest(0, 1.5f, 0, 0, 512, 512)
        val before = runBlocking { session.renderTile(tile) }
        assertEquals("no yellow before", 0, yellowPixels(before))
        highlightWord(session, file, 0, "needle1")
        val after = runBlocking { session.renderTile(tile) }
        assertTrue("yellow after: ${yellowPixels(after)}", yellowPixels(after) > 60)
        // text under the highlight is still there: the highlight multiplies, it does not cover
        assertTrue("the word is still drawn dark", nonWhitePixels(after) >= nonWhitePixels(before))
        assertEquals(1, session.edits.unsavedCount.value)
        assertEquals(0, yellowPixels(runBlocking { session.renderTile(TileRequest(1, 1.5f, 0, 0, 512, 512)) }))
    }

    // ---------------------------------------------------------------- writeNewVersion

    @Test fun anIncrementalWriteKeepsTheOldBytesAndHoldsTheHighlight() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        val out = pending("a")
        val written = runBlocking { session.writeNewVersion(out) }
        Log.i("FOLDMARK-WO3", "incremental write: ${written.write} covers seq ${written.coveredSeq}")
        assertTrue("incremental", written.write.incremental)
        assertTrue("reopened and checked", written.write.reopenedOk)
        assertEquals(1L, written.coveredSeq)
        assertEquals(out.length(), written.write.sizeBytes)
        val old = file.readBytes()
        val new = out.readBytes()
        assertTrue("longer than the old file", new.size > old.size)
        assertTrue("starts with the old bytes", new.copyOf(old.size).contentEquals(old))
        assertEquals(sha256(new), written.write.sha256)
        assertEquals(1 to 3, highlightsIn(out))
    }

    @Test fun aRepairedFileIsRewrittenInFullAndThenOpensWithoutRepair() {
        val file = copyOf(Fixtures.BROKEN_XREF)
        val session = session(file)
        val opened = open(session, file)
        assertTrue(opened.wasRepaired)
        highlightWord(session, file, 0, "damagepage1")
        val out = pending("repaired")
        val written = runBlocking { session.writeNewVersion(out) }
        assertFalse("a repaired file is never appended to", written.write.incremental)
        assertTrue("the new file opens without repair and has all 10 pages", written.write.reopenedOk)
        assertEquals(1 to 10, highlightsIn(out))
        // and the file itself opens as a good file
        val again = session(out)
        assertFalse("the written copy is not repaired", open(again, out).wasRepaired)
    }

    @Test fun aSecondWriteFromTheSameOpenDocumentIsAFullRewriteWithEverything() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        val first = runBlocking { session.writeNewVersion(pending("one")) }
        assertTrue(first.write.incremental)
        highlightWord(session, file, 1, "needle2")
        val second = runBlocking { session.writeNewVersion(pending("two")) }
        assertFalse("the engine's base is not the file's old bytes any more", second.write.incremental)
        assertTrue(second.write.reopenedOk)
        assertEquals(2L, second.coveredSeq)
        assertEquals("both highlights, not only the newer one", 2 to 3, highlightsIn(pending("two")))
    }

    @Test fun aWriteWithoutEditsIsStillAGoodFile() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val written = runBlocking { session.writeNewVersion(pending("empty")) }
        assertTrue(written.write.reopenedOk)
        assertEquals(0L, written.coveredSeq)
        assertEquals(0 to 3, highlightsIn(pending("empty")))
    }

    @Test fun aWriteToAPlaceThatCannotBeWrittenIsATypedFailureAndLeavesNoFile() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val bad = File("/system/foldmark-test-never.pdf")
        val failure = assertThrows(WriteFailedException::class.java) { runBlocking { session.writeNewVersion(bad) } }
        Log.i("FOLDMARK-WO3", "write to a read-only place: ${failure.reason} ${failure.message}")
        assertEquals(WriteFailure.ReadOnly, failure.reason)
        assertFalse(bad.exists())
        // the document is still fine and writable elsewhere
        assertTrue(runBlocking { session.writeNewVersion(pending("after-failure")) }.write.reopenedOk)
        assertFalse("the session did not treat the failed write as a death", session.state.value is SessionState.Reloading)
    }

    @Test fun aWriteToAFolderThatIsNotThereIsMadeAndWorks() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val out = File(work, "new-folder/deeper/out.pdf")
        assertTrue(runBlocking { session.writeNewVersion(out) }.write.reopenedOk)
        assertTrue(out.isFile)
    }

    /**
     * Leaves three written versions in `files/wo3-evidence/` (an incremental one, a full rewrite after a repair, and one after an engine kill) so the
     * two independent checkers on the host (`qpdf --check`, and Poppler's render, which draws the appearance) can look at what the engine wrote. Not deleted
     * by the test; the run script pulls them.
     */
    @Test fun writtenVersionsAreLeftForTheHostCheckers() {
        val evidence = File(app().filesDir, "wo3-evidence").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        highlightWord(session, file, 1, "needle2")
        assertTrue(runBlocking { session.writeNewVersion(File(evidence, "incremental.pdf")) }.write.incremental)
        killEngineAndWaitForReload(session)
        assertTrue("after a reload the document is the working file again, so an incremental write is right", runBlocking { session.writeNewVersion(File(evidence, "after-kill.pdf")) }.write.incremental)
        val broken = copyOf(Fixtures.BROKEN_XREF)
        val repaired = session(broken, ledger("ledger-repaired"))
        open(repaired, broken)
        highlightWord(repaired, broken, 0, "damagepage1")
        assertFalse(runBlocking { repaired.writeNewVersion(File(evidence, "repaired-full-rewrite.pdf")) }.write.incremental)
        File(app().filesDir, "wo3-evidence/old-plain-text.pdf").writeBytes(file.readBytes())
    }

    // ---------------------------------------------------------------- F7: the journal after an engine restart

    @Test fun aKillWithUnsavedHighlightsShowsThemAgainAfterTheReloadEachOnce() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val ledger = ledger()
        val session = session(file, ledger)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        highlightWord(session, file, 1, "needle2")
        killEngineAndWaitForReload(session)
        assertEquals("the reader still counts two unsaved changes", 2, ledger.unsavedCount.value)
        val written = runBlocking { session.writeNewVersion(pending("after-kill")) }
        assertEquals(2L, written.coveredSeq)
        assertEquals("each highlight once: not lost, not doubled", 2 to 3, highlightsIn(pending("after-kill")))
        // and it is drawn
        assertTrue(yellowPixels(runBlocking { session.renderTile(TileRequest(0, 1.5f, 0, 0, 512, 512)) }) > 60)
    }

    @Test fun aKillRightAfterASuccessfulSwapShowsEachHighlightOnce() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val ledger = ledger()
        val session = session(file, ledger)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        highlightWord(session, file, 1, "needle2")
        // what data/save does: write, Match (the mark), the swap
        val saved = pending("saved")
        val written = runBlocking { session.writeNewVersion(saved) }
        runBlocking { ledger.markSavedNotSwapped(written.coveredSeq, OpenRecord(saved.length(), saved.lastModified(), written.write.sha256)) }
        val swap = runBlocking { session.swapBase(fileSource(saved), saved, written.coveredSeq) }
        assertTrue("the swap worked: $swap", swap is OpenResult.Opened)
        assertEquals(0, ledger.unsavedCount.value)
        highlightWord(session, saved, 2, "needle3") // an edit after the save
        killEngineAndWaitForReload(session)
        val after = pending("after-swap-kill")
        val second = runBlocking { session.writeNewVersion(after) }
        assertEquals(3L, second.coveredSeq)
        assertEquals("each highlight once: the two saved ones are in the new base, the third was replayed", 3 to 3, highlightsIn(after))
        assertEquals("only the third is unsaved", 1, ledger.unsavedCount.value)
    }

    @Test fun aKillAfterAFailedSwapStillShowsTheSavedHighlightsAndDoesNotOfferThemAsUnsaved() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val ledger = ledger()
        val session = session(file, ledger)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        highlightWord(session, file, 1, "needle2")
        val saved = pending("saved")
        val written = runBlocking { session.writeNewVersion(saved) }
        runBlocking { ledger.markSavedNotSwapped(written.coveredSeq, OpenRecord(saved.length(), saved.lastModified(), written.write.sha256)) }
        val brokenSwap = runBlocking { session.swapBase(FdProvider { throw IOException("the saved copy cannot be read") }, saved, written.coveredSeq) }
        assertTrue("the swap failed: $brokenSwap", brokenSwap is OpenResult.Failed)
        assertTrue("the old document goes on", session.state.value is SessionState.Open)
        assertEquals("no mark moved", 0L, ledger.baseUpToSeq.value)
        killEngineAndWaitForReload(session)
        val after = pending("after-failed-swap-kill")
        runBlocking { session.writeNewVersion(after) }
        assertEquals("the saved highlights show again (replayed onto the old base)", 2 to 3, highlightsIn(after))
        assertEquals("D-03 does not offer them back as unsaved", 0, ledger.unsavedCount.value)
    }

    @Test fun aKillBetweenMatchAndTheSwapThenANewProcessShowsThemOnceAndCountsNoChanges() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val first = ledger()
        val session1 = session(file, first)
        open(session1, file)
        highlightWord(session1, file, 0, "needle1")
        val saved = pending("saved")
        val written = runBlocking { session1.writeNewVersion(saved) }
        runBlocking { first.markSavedNotSwapped(written.coveredSeq, OpenRecord(saved.length(), saved.lastModified(), written.write.sha256)) }
        runBlocking { session1.close() } // the app process dies here; what is left is on disk
        // the next start: new objects over the same files
        val second = ledger()
        assertEquals("the status line says no changes", 0, second.unsavedCount.value)
        assertEquals(written.coveredSeq, runBlocking { second.savedNotSwappedUpTo() })
        val session2 = session(file, second)
        open(session2, file) // the old base: the journal puts the saved highlight back
        val after = pending("next-start")
        runBlocking { session2.writeNewVersion(after) }
        assertEquals(1 to 3, highlightsIn(after))
    }

    @Test fun aReplayThatCannotAddAnEntryEndsTheSessionFailedNotOpen() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val ledger = ledger()
        val session = session(file, ledger)
        open(session, file)
        // an entry for a page the document does not have: the replay cannot add it
        runBlocking { ledger.append(EditOp.AddHighlight(99, listOf(com.tworabbitssoftware.foldmark.core.model.Quad(1f, 1f, 9f, 1f, 1f, 9f, 9f, 9f)), 1)) }
        Process.killProcess(enginePid()!!)
        waitUntil("the session ended Failed") { session.state.value is SessionState.Failed }
        assertEquals(0, session.reloads.value)
    }

    @Test fun theJournalIsOnDiskThreeSecondsAfterAnEdit() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        highlightWord(session, file, 0, "needle1")
        Thread.sleep(3_000)
        // what a restart sees: a new ledger object over the same folder
        val restarted = ledger()
        val entries = runBlocking { restarted.entriesAfterBase() }
        assertEquals(1, entries.size)
        assertTrue(entries.single().op is EditOp.AddHighlight)
        assertEquals(1, restarted.unsavedCount.value)
    }

    // ---------------------------------------------------------------- the seq a write covers, with the real engine

    @Test fun anEditRacingAWriteIsAlwaysEitherInTheFileAndCoveredOrAfterItAndUnsaved() {
        val file = copyOf(Fixtures.PLAIN_TEXT)
        val session = session(file)
        open(session, file)
        val words = listOf(0 to "needle1", 1 to "needle2", 2 to "needle3")
        val centres = words.map { (page, word) -> Triple(page, word, centreOf(file, page, word)) }
        val ranges = centres.map { (page, _, c) -> runBlocking { session.wordAt(page, c.first, c.second) }!! }
        runBlocking {
            repeat(12) { round ->
                val range = ranges[round % ranges.size]
                // start the edit and the write at (nearly) the same moment, on different threads
                val edit = scope.async { tool.highlight(session, range) }
                val write = scope.async { session.writeNewVersion(pending("race-$round")) }
                val written = withTimeout(60_000) { write.await() }
                withTimeout(60_000) { edit.await() }
                val inFile = highlightsIn(pending("race-$round")).first
                assertEquals("round $round: the highlights in the file equal the seq it covers", written.coveredSeq.toInt(), inFile)
            }
        }
        assertEquals(12, session.edits.lastSeq.value.toInt())
    }

    private fun sha256(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
