// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentReadOnlyException
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-3 round 2, through the app's own open path: every open puts the journal's highlight back (once, counted once); a file that cannot take it opens
 * read-only instead of failing.
 */
@RunWith(AndroidJUnit4::class)
class JournalOpenInstrumentedTest {
    private val uri get() = FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT)
    /** The document id the app gives this file: one id for one file, whatever address it came through (the file registry's identity). */
    private val id get() = com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.idOf(com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.of(uri.toString()))
    private val ledger get() = app().editLedgers.forDocument(id)

    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun yellow(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    /** Closes the window's session the way the end of a process would leave things: the ledger and the remembered address stay. */
    private fun closeSessionKeepingJournal() = runBlocking {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun tileYellow(session: DocumentSession) = yellow(runBlocking { session.renderTile(TileRequest(0, 1.5f, 0, 0, 512, 512)) })

    /** One highlight made through the app's own open and tool, then the session closed (as if the app went away). */
    private fun makeOneHighlight() {
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "journal-open"))
        val document = Document.openDocument(copy.path)
        val x: Float
        val y: Float
        try {
            val hit = document.loadPage(0).search("needle1").first().first()
            x = (hit.ul_x + hit.lr_x) / 2f
            y = (hit.ul_y + hit.lr_y) / 2f
        } finally {
            document.destroy()
            copy.delete()
        }
        val range = runBlocking { session.wordAt(0, x, y) }
        assertNotNull(range)
        runBlocking { HighlightTool(app().engine).highlight(session, range!!) }
        assertTrue("the highlight is drawn in the open document", tileYellow(session) > 60)
        closeSessionKeepingJournal()
    }

    /** WO-11, opt-in replay (technical-approach section 4, cycle 23): a FRESH open (the picker) holds the entries for D-03, read-only, and Restore replays them once. */
    @Test fun aFreshOpenHoldsTheJournalsHighlightUntilRestoreThenShowsItOnceAndCountsItOnce() {
        makeOneHighlight()
        app().openDocument(MAIN_WINDOW, uri) // the picker: not a restore
        val session = openedSession()
        waitUntil("the question is asked") { session.awaitingAnswer.value }
        assertEquals("nothing was put into the document yet", 0, tileYellow(session))
        assertTrue("read-only until it is answered", session.readOnly.value)
        assertEquals("counted as held", 1, session.unreplayedCount.value)
        runBlocking { session.restoreHeld() }
        assertTrue("the highlight is back", tileYellow(session) > 60)
        assertFalse(session.readOnly.value)
        assertEquals("counted once as an unsaved change", 1, ledger.unsavedCount.value)
        assertEquals(listOf(1L), runBlocking { ledger.entriesAfterBase() }.map { it.seq })
    }

    @Test fun restoreDocumentShowsTheJournalsHighlightToo() {
        makeOneHighlight()
        app().restoreDocument(MAIN_WINDOW) // the Activity came back after Android closed the app
        val session = openedSession()
        assertTrue("the highlight is back", tileYellow(session) > 60)
        assertFalse(session.readOnly.value)
        assertEquals(1, ledger.unsavedCount.value)
    }

    @Test fun aMissingWorkingCopyOpensThePickedFileReadOnlyWithoutReplayingAndKeepsTheJournal() {
        val wide = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)
        runBlocking {
            ledger.append(EditOp.AddHighlight(0, listOf(wide), 0xFFFFFF00.toInt())) // seq 1, inside the base
            ledger.append(EditOp.AddHighlight(0, listOf(wide), 0xFFFFFF00.toInt())) // seq 2, after it
            ledger.commitSwap(File(app().filesDir, "working-copy-that-is-gone.pdf"), 1, promoteSaved = false) // a copy that does not exist
        }
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        assertEquals(SessionState.Open(3), session.state.value)
        assertTrue("read-only: the picked file is the wrong base for these entries", session.readOnly.value)
        assertEquals("nothing was replayed onto the picked file", 0, tileYellow(session))
        assertEquals("the journal is unchanged", listOf(2L), runBlocking { ledger.entriesAfterBase() }.map { it.seq })
        assertEquals(1L, ledger.baseUpToSeq.value)
        val refused = runCatching { runBlocking { session.applyEdit(EditOp.AddHighlight(0, emptyList(), 1)) { } } }.exceptionOrNull()
        assertTrue("no edit is accepted: $refused", refused is DocumentReadOnlyException)
    }

    @Test fun aPendingMarkWithNoWorkingCopyAddressOpensTheUsersFileReadOnlyWithoutReplaying() {
        val wide = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)
        runBlocking {
            ledger.append(EditOp.AddHighlight(0, listOf(wide), 0xFFFFFF00.toInt()))
            // a save reached Match and the process died before the first swap recorded a working copy: a mark, and no address
            ledger.markSavedNotSwapped(1, OpenRecord(sizeBytes = 10, modifiedMillis = 5, sha256 = "ab"))
        }
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        assertTrue("read-only: the user's file already holds what was saved", session.readOnly.value)
        assertEquals("nothing was replayed onto it", 0, tileYellow(session))
        assertEquals("the pending mark is unchanged", 1L, runBlocking { ledger.savedNotSwappedUpTo() })
        assertEquals("and so is the journal", listOf(1L), runBlocking { ledger.entriesAfter(0) }.map { it.seq })
    }

    @Test fun aJournalEntryForAPageTheFileDoesNotHaveOpensReadOnlyAndIsNotFailed() {
        // a file that was replaced by one with fewer pages: the journal asks for page 99
        runBlocking { ledger.append(EditOp.AddHighlight(99, listOf(Quad(1f, 1f, 9f, 1f, 1f, 9f, 9f, 9f)), 1)) }
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        assertEquals(SessionState.Open(3), session.state.value)
        assertTrue(session.readOnly.value)
        assertEquals("the journal is unchanged", listOf(1L), runBlocking { ledger.entriesAfterBase() }.map { it.seq })
        assertEquals(1, ledger.unsavedCount.value)
        val refused = runCatching { runBlocking { session.applyEdit(EditOp.AddHighlight(0, emptyList(), 1)) { } } }.exceptionOrNull()
        assertTrue("no edit is accepted: $refused", refused is DocumentReadOnlyException)
        // Discard drops it, and the file opens clean
        runBlocking { session.discardUnsaved() }
        assertFalse(session.readOnly.value)
        assertEquals(0, ledger.unsavedCount.value)
    }
}
