// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-3 step 6: Save a copy of a repaired file, with the real engine, the real ledger and the app's own save. WO-1's damaged fixtures (a broken index, a
 * cut-off file) are opened from the fake documents provider; the copy is written into a new file of that provider. The copy is left in the evidence folder
 * for `scripts/pdf-checks/check-pdf.ps1` (qpdf --check clean, the fonts, Poppler draws it; a full rewrite, so there is no prefix rule). The user's file is
 * never written: its bytes and its modified time are as they were, and the provider saw no write session on it at all.
 */
@RunWith(AndroidJUnit4::class)
class SaveACopyOfRepairedFileInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun highlightFirst(session: DocumentSession, word: String, fixture: String) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), fixture, File(app().cacheDir, "step6"))
        val x: Float
        val y: Float
        try {
            val document = Document.openDocument(copy.path)
            try {
                val hit = document.loadPage(0).search(word).first().first()
                x = (hit.ul_x + hit.lr_x) / 2f
                y = (hit.ul_y + hit.lr_y) / 2f
            } finally {
                document.destroy()
            }
        } finally {
            copy.delete()
        }
        val range = runBlocking { session.wordAt(0, x, y) }
        assertNotNull("a word was found at ($x, $y)", range)
        runBlocking { HighlightTool(app().engine).highlight(session, range!!) }
    }

    private fun annotationsOnPage1(bytes: ByteArray): Int {
        com.artifex.mupdf.fitz.Context.init()
        val file = File(app().cacheDir, "step6-count.pdf").also { it.writeBytes(bytes) }
        try {
            val document = Document.openDocument(file.path)
            try {
                return (document.loadPage(0) as PDFPage).annotations.size
            } finally {
                document.destroy()
            }
        } finally {
            file.delete()
        }
    }

    /** Opens [fixture] from the provider, saves a copy of it, and checks that the user's file was not written. Returns the copy's bytes. */
    private fun saveACopyOf(fixture: String, evidenceName: String, highlightWord: String? = null, evidenceFolder: String = "evidence"): ByteArray {
        val original = context.assets.open("fixtures/$fixture").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", original)
        val modifiedBefore = provider.modified()
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        assertTrue("$fixture is reported as repaired", session.wasRepaired.value)
        if (highlightWord != null) {
            highlightFirst(session, highlightWord, fixture)
            assertEquals(1, session.edits.unsavedCount.value)
        }
        val copyAddress = provider.newDocument("repaired-copy")
        val outcome = runBlocking { app().saverOf(MAIN_WINDOW)!!.saveACopy(copyAddress) }
        assertEquals("the copy of $fixture was saved and read back", SaveOutcome.CopySaved, outcome)
        val copy = provider.bytesOf(copyAddress)
        assertTrue("the copy is a PDF", copy.size > 100 && String(copy, 0, 5, Charsets.ISO_8859_1) == "%PDF-")
        // the user's file was never written
        assertArrayEquals("the user's file has the same bytes", original, provider.bytes())
        assertEquals("the user's file has the same modified time", modifiedBefore, provider.modified())
        assertEquals("the provider never opened the user's file for writing", 0, provider.writeSessions())
        context.getExternalFilesDir(evidenceFolder)?.let {
            it.mkdirs()
            File(it, "step6-$evidenceName.pdf").writeBytes(copy)
        }
        return copy
    }

    @Test fun aCopyOfAFileWithABrokenIndexIsAGoodPdfAndTheOriginalIsNotWritten() {
        saveACopyOf(Fixtures.BROKEN_XREF, "save-a-copy-broken-xref")
    }

    /**
     * The cut-off fixture lost objects (fonts, resources) with the end of the file, and a copy cannot bring them back: qpdf warns about the missing ones.
     * So its copy is not given to check-pdf.ps1 (its own folder); what is checked is that the copy opens with all the pages and the original is not written.
     */
    @Test fun aCopyOfACutOffFileOpensWithAllItsPagesAndTheOriginalIsNotWritten() {
        val copy = saveACopyOf(Fixtures.TRUNCATED, "save-a-copy-truncated", evidenceFolder = "evidence-known-damaged")
        com.artifex.mupdf.fitz.Context.init()
        val file = File(app().cacheDir, "step6-truncated-copy.pdf").also { it.writeBytes(copy) }
        try {
            val document = Document.openDocument(file.path)
            try {
                assertEquals("all the pages of the repaired file are in the copy", 10, document.countPages())
            } finally {
                document.destroy()
            }
        } finally {
            file.delete()
        }
    }

    @Test fun aHighlightMadeInARepairedFileIsInTheCopyAndTheOriginalIsNotWritten() {
        val copy = saveACopyOf(Fixtures.BROKEN_XREF, "save-a-copy-broken-xref-highlighted", highlightWord = "Damage")
        assertTrue("the copy holds the highlight as an annotation", annotationsOnPage1(copy) >= 1)
    }
}
