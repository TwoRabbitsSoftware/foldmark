// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.feature.ink.InkOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import com.tworabbitssoftware.foldmark.feature.viewer.TouchKind
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-20 round 4, NIT-1 of the round 3 review: the overlay's own copy of a saved stroke waits until the viewer says the page's new picture is drawn (the limit is 2 s), **and ends at once when the document
 * itself changed** (a Discard, a reload, a new open: the counts the viewer reports start over, so the one the copy waits for would never come). No screen is involved: an overlay over a session of its own
 * has no viewer, so no picture is ever reported, which is the case a document change leaves behind.
 */
@RunWith(AndroidJUnit4::class)
class InkHoldInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder get() = File(context.cacheDir, "ink-hold")
    private var session: DocumentSession? = null

    @Before fun setUp() {
        resetApp()
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        runBlocking { session?.close() }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Select }
        folder.deleteRecursively()
        resetApp()
    }

    private fun open(): DocumentSession {
        val file = File(folder, "Cacak.pdf").also { it.writeBytes(TestPdf.build(pages = 2)) }
        val id = DocumentId("ink-hold-${System.nanoTime()}") // a journal of its own: nothing of an earlier run is replayed into it
        val s = DocumentSession(id, app().engine, scope, null, edits = app().editLedgers.forDocument(id))
        session = s
        runBlocking { s.open(FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }, null) }
        assertTrue(s.state.value is SessionState.Open)
        return s
    }

    private fun overlayOver(s: DocumentSession) = InkOverlay(app().activeTool, app().toolStyles, app().stylusPrefs, sessionOf = { s }, scope = scope, offer = app().stylusOffer)

    /** Draws one stroke with a pen through the overlay's own touch API (no screen), and waits until it is in the document. */
    private fun draw(overlay: InkOverlay, s: DocumentSession) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Pen }
        val gesture = checkNotNull(overlay.touch(PageTouch(0, 100f, 200f, TouchKind.Stylus, 0.5f, false))) { "the overlay took the touch" }
        for (i in 1..8) gesture.moved(0, 100f + i * 20f, 200f, 0.5f)
        gesture.ended(0, 260f, 200f)
        val end = SystemClock.uptimeMillis() + 20_000
        while (s.edits.lastSeq.value == 0L || (s.pageRevisions.value[0] ?: 0) == 0) {
            check(SystemClock.uptimeMillis() < end) { "the stroke never reached the document" }
            Thread.sleep(10)
        }
    }

    private fun waitUntilNoHeldCopy(overlay: InkOverlay, millis: Long): Long {
        val start = SystemClock.uptimeMillis()
        while (overlay.strokesHeldForPicture > 0) {
            if (SystemClock.uptimeMillis() - start > millis) return -1
            Thread.sleep(5)
        }
        return SystemClock.uptimeMillis() - start
    }

    @Test fun theHeldCopyEndsAtOnceWhenTheDocumentChangesUnderIt() {
        val s = open()
        val overlay = overlayOver(s)
        draw(overlay, s)
        assertEquals("no viewer draws the page, so the copy is still held", 1, overlay.strokesHeldForPicture)
        s.pagesChanged() // the document's revision moves (a Discard or a reload does it): the counts the viewer reports start over
        val took = waitUntilNoHeldCopy(overlay, 1_000)
        android.util.Log.i("FOLDMARK-E2E", "ink hold: the copy ended $took ms after the document's revision moved")
        assertTrue("the copy ended within a second of the document's change (took $took ms), not after the 2 s limit", took in 0..1_000)
    }

    @Test fun withNoChangeAndNoPictureTheHeldCopyEndsAtTheLimit() {
        val s = open()
        val overlay = overlayOver(s)
        draw(overlay, s)
        val took = waitUntilNoHeldCopy(overlay, 6_000)
        android.util.Log.i("FOLDMARK-E2E", "ink hold: with no viewer and no change the copy ended after $took ms")
        assertTrue("the limit still ends the wait (took $took ms)", took in 1_000..5_000)
    }
}
