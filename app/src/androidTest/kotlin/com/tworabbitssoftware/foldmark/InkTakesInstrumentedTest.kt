// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-20 round 4, the architect's and the reviewers' notes on the shared touch loop (no screen is involved: an overlay over a session of its own, driven through its own touch API):
 *  - **`wouldTake(t)` is `touch(t) != null`** for every tool, every kind of touch, both stylus-only settings and a document that is open, read-only or none: the handle fix asks `wouldTake` before another contribution's
 *    claim, so a touch ink refuses (a read-only document: no stroke) must not block a handle's claim;
 *  - **a stroke stays on its page**: a point in the gap below the page, or past its edges, is put on the edge, so the saved line never lies off the page (a stroke that begins in the gap belongs to the page above).
 */
@RunWith(AndroidJUnit4::class)
class InkTakesInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder get() = File(context.cacheDir, "ink-takes")
    private val sessions = mutableListOf<DocumentSession>()
    private val savedStylusOnly = app().stylusPrefs.drawWithStylusOnly

    @Before fun setUp() {
        resetApp()
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        runBlocking { sessions.forEach { runCatching { it.close() } } }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            app().activeTool.tool = ToolKind.Select
            app().stylusPrefs.drawWithStylusOnly = savedStylusOnly
        }
        folder.deleteRecursively()
        resetApp()
    }

    private fun open(replayJournal: Boolean = true): DocumentSession {
        val file = File(folder, "Cacak-${sessions.size}.pdf").also { it.writeBytes(TestPdf.build(pages = 2)) }
        val id = DocumentId("ink-takes-${sessions.size}-${System.nanoTime()}") // a journal of its own: nothing of an earlier run is replayed into it
        val s = DocumentSession(id, app().engine, scope, null, edits = app().editLedgers.forDocument(id))
        sessions += s
        runBlocking { s.open(FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }, null, replayJournal = replayJournal) }
        return s
    }

    private fun overlayOver(s: DocumentSession?) = InkOverlay(app().activeTool, app().toolStyles, app().stylusPrefs, sessionOf = { s }, scope = scope, offer = app().stylusOffer)

    @Test fun wouldTakeIsExactlyWhetherTouchTakesItForEveryToolKindSettingAndDocument() {
        val editable = open()
        val readOnly = open(replayJournal = false) // the document is read-only: the session would refuse a stroke
        assertTrue("the second session is read-only", readOnly.readOnly.value)
        val documents = listOf("no document" to null, "an editable document" to editable, "a read-only document" to readOnly)
        val rows = mutableListOf<String>()
        for ((name, session) in documents) {
            val overlay = overlayOver(session)
            for (tool in ToolKind.entries) {
                for (stylusOnly in listOf(false, true)) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        app().activeTool.tool = tool
                        app().stylusPrefs.drawWithStylusOnly = stylusOnly
                    }
                    for (kind in TouchKind.entries) {
                        for (eraser in listOf(false, true)) {
                            val t = PageTouch(0, 100f, 100f, kind, if (kind == TouchKind.Stylus) 0.5f else null, eraser)
                            val would = overlay.wouldTake(t)
                            val gesture = overlay.touch(t)
                            gesture?.cancelled()
                            if (would != (gesture != null)) rows += "$name, $tool, stylus only $stylusOnly, $kind, eraser end $eraser: wouldTake $would but touch gave ${gesture != null}"
                        }
                    }
                }
            }
        }
        assertTrue("wouldTake differs from touch in these rows:\n" + rows.joinToString("\n"), rows.isEmpty())
        // and the rows that matter are as they should be
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            app().activeTool.tool = ToolKind.Pen
            app().stylusPrefs.drawWithStylusOnly = false
        }
        val stylus = PageTouch(0, 100f, 100f, TouchKind.Stylus, 0.5f, false)
        assertTrue("an editable document with the pen chosen: ink takes a stylus touch", overlayOver(editable).wouldTake(stylus))
        assertTrue("a read-only document: ink takes nothing, so a handle's claim is not blocked", !overlayOver(readOnly).wouldTake(stylus))
        assertTrue("no document: ink takes nothing", !overlayOver(null).wouldTake(stylus))
    }

    /** A pen stroke along the page's bottom edge (a stroke that begins in the gap is clamped onto the edge), in a session of its own; returns the page height. */
    private fun strokeAlongTheBottomEdge(s: DocumentSession, overlay: InkOverlay, xFrom: Float = 100f, xTo: Float = 440f): Float {
        val size = runBlocking { s.pageSize(0) }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Pen }
        val stroke = checkNotNull(overlay.touch(PageTouch(0, xFrom, size.heightPt + 24f, TouchKind.Stylus, 0.5f, false)))
        for (i in 1..8) stroke.moved(0, xFrom + (xTo - xFrom) * i / 8f, size.heightPt + 24f, 0.5f)
        stroke.ended(0, xTo, size.heightPt + 24f)
        val end = System.currentTimeMillis() + 20_000
        while (runBlocking { s.edits.entriesAfterBase() }.none { it.op is EditOp.AddInk }) {
            check(System.currentTimeMillis() < end) { "the stroke never reached the document" }
            Thread.sleep(20)
        }
        return size.heightPt
    }

    private fun deletes(s: DocumentSession) = runBlocking { s.edits.entriesAfterBase() }.count { it.op is EditOp.DeleteAnnotation }

    /**
     * WO-20 round 4 (spec cycle 61, F-84): **the eraser's points beyond the page's edge erase nothing** (dropped, not put on the edge: a drawn stroke is clamped onto the edge, so an eraser that was put there too would erase every stroke
     * that lies along it). A stroke along the bottom edge; the eraser starts inside the page well clear of it and is swept off the edge into the gap, three points beyond it.
     */
    @Test fun anEraserSweptOffThePageIntoTheGapDoesNotEraseAStrokeAlongTheEdge() {
        val s = open()
        val overlay = overlayOver(s)
        val h = strokeAlongTheBottomEdge(s, overlay)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Eraser }
        val sweep = checkNotNull(overlay.touch(PageTouch(0, 250f, h - 80f, TouchKind.Stylus, 0.5f, false))) // inside the page, far from the stroke
        sweep.moved(0, 250f, h + 3f, 0.5f) // beyond the edge: nothing
        sweep.moved(0, 250f, h + 8f, 0.5f)
        sweep.ended(0, 250f, h + 40f)
        runBlocking { overlay.drain() }
        assertEquals("the stroke along the edge was not erased by an eraser that is off the page", 0, deletes(s))
    }

    /**
     * The reviewer's path (rq-7683d0afc1a8): the stroke runs along the bottom edge from x 200 to 400 points. The eraser goes **down off the page at x 100** (away from the stroke), then **sideways through the gap** to x 500, passing under the
     * whole stroke three points beyond the edge, then lifts. Its points never touch the page, so the stroke survives; the raw points would erase it (they are within the eraser's reach of the edge).
     */
    @Test fun anEraserGoingDownOffThePageAtASideAndThenSidewaysThroughTheGapDoesNotEraseTheEdgeStroke() {
        val s = open()
        val overlay = overlayOver(s)
        val h = strokeAlongTheBottomEdge(s, overlay, xFrom = 200f, xTo = 400f)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Eraser }
        val sweep = checkNotNull(overlay.touch(PageTouch(0, 100f, h - 80f, TouchKind.Stylus, 0.5f, false))) // inside the page, at x 100
        sweep.moved(0, 100f, h - 40f, 0.5f)
        sweep.moved(0, 100f, h + 3f, 0.5f) // down off the page, away from the stroke
        var x = 100f
        while (x < 500f) { // sideways through the gap, under the stroke
            x += 20f
            sweep.moved(0, x, h + 3f, 0.5f)
        }
        sweep.ended(0, 500f, h + 3f)
        runBlocking { overlay.drain() }
        assertEquals("the stroke along the edge survives an eraser that never touched the page", 0, deletes(s))
    }

    @Test fun anEraserInsideThePageStillErasesAStrokeAlongTheEdge() {
        val s = open()
        val overlay = overlayOver(s)
        val h = strokeAlongTheBottomEdge(s, overlay)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Eraser }
        val sweep = checkNotNull(overlay.touch(PageTouch(0, 250f, h - 80f, TouchKind.Stylus, 0.5f, false)))
        sweep.moved(0, 250f, h - 3f, 0.5f) // inside the page, three points from the stroke
        sweep.ended(0, 250f, h - 3f)
        runBlocking { overlay.drain() }
        assertEquals("an eraser inside the page erases it", 1, deletes(s))
    }

    @Test fun aStrokeThatBeginsInTheGapOrLeavesThePageStaysOnThePage() {
        val s = open()
        val size = runBlocking { s.pageSize(0) } // the viewer has asked for the page's size by the time anything is drawn on it
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Pen }
        val overlay = overlayOver(s)
        // begins in the gap below the page (the page above owns it: y past its height), runs left past the page's edge and back, and ends beyond the right edge
        val stroke = checkNotNull(overlay.touch(PageTouch(0, 100f, size.heightPt + 24f, TouchKind.Stylus, 0.5f, false)))
        stroke.moved(0, -40f, size.heightPt - 30f, 0.5f)
        stroke.moved(0, 200f, size.heightPt + 80f, 0.5f)
        stroke.moved(0, size.widthPt + 60f, size.heightPt - 10f, 0.5f)
        stroke.ended(0, size.widthPt + 90f, -20f)
        val end = System.currentTimeMillis() + 20_000
        var ops: List<EditOp> = emptyList()
        while (System.currentTimeMillis() < end) {
            ops = runBlocking { s.edits.entriesAfterBase() }.map { it.op }
            if (ops.any { it is EditOp.AddInk }) break
            Thread.sleep(20)
        }
        val ink = ops.filterIsInstance<EditOp.AddInk>().singleOrNull()
        assertNotNull("the stroke reached the journal", ink)
        val points = ink!!.strokes.flatten()
        assertTrue("the stroke has points", points.size >= 2)
        val outside = points.filter { it.x < 0f || it.x > size.widthPt || it.y < 0f || it.y > size.heightPt }
        assertTrue("no point lies off the page (${size.widthPt} x ${size.heightPt}): $outside", outside.isEmpty())
        assertEquals("the stroke belongs to the page it began on", 0, ink.page)
    }
}
