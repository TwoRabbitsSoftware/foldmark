// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import kotlinx.coroutines.runBlocking
import com.tworabbitssoftware.foldmark.core.model.EditOp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * **The page stays still under a stroke** (spec 04 "Reading place" and "The save status line", 07 "The page stays still under a stroke"; F-41's acceptance line; cycles 60 and 61), with real touch.
 *
 * A stroke that is drawn while the "N changes, not saved yet" line is about to come in (the line comes in late: the engine is another process) used to have the page moved under the pen by the line's height, and the
 * stroke bent by it. Now nothing above the pages changes the page area's layout while a stroke is in progress: the line comes in after the lift, or after the system's cancel.
 *
 * Every test draws (or drags) slowly with real touch, makes the change that brings the line in while it is going (an edit through the session, so the moment is fixed and no race decides the test), and reads the page's top and the
 * status line after every move. On the code before this change all three fail with the line coming in under the stroke.
 */
@RunWith(AndroidJUnit4::class)
class PageStillUnderStrokeInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private val density get() = context.resources.displayMetrics.density

    @Before fun setUp() {
        resetApp(compose)
        instrumentation.runOnMainSync {
            app().activeTool.tool = ToolKind.Select
            app().stylusPrefs.drawWithStylusOnly = false
            app().stylusOffer.notNow()
        }
        context.getSharedPreferences("foldmark_ink", Context.MODE_PRIVATE).edit().putBoolean("stylus_offer_shown", true).commit()
    }

    @After fun tearDown() {
        try {
            instrumentation.runOnMainSync { app().activeTool.tool = ToolKind.Select }
        } finally {
            resetApp(compose)
        }
    }

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    private fun doc() = SearchSelectSupport.small(2, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    private fun chooseTool(tool: ToolKind) = instrumentation.runOnMainSync { app().activeTool.tool = tool }

    private fun statusText(): String = compose.onNodeWithTag(RecoveryTags.STATUS).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }

    private fun statusShown() = compose.present(RecoveryTags.STATUS)

    private fun pageTop() = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y

    private fun screenOf(session: DocumentSession, xPt: Float, yPt: Float) = compose.screenPointOf(session, 0, xPt, yPt)

    private class Finger(val x: Float, val y: Float, val tool: Int)

    private var downTime = 0L

    private fun inject(action: Int, at: Finger) {
        val props = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = at.tool })
        val coords = arrayOf(MotionEvent.PointerCoords().also { it.x = at.x; it.y = at.y; it.pressure = 1f; it.size = 0.1f })
        val stylus = at.tool == MotionEvent.TOOL_TYPE_STYLUS
        val source = if (stylus) InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, source, 0)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /**
     * **The change that brings the status line in** ("1 change, not saved yet"): an edit journalled by the session, the same path a stroke's commit takes, made while the stroke under test is going (the line comes in late in real use; here
     * the moment is fixed, so the test does not depend on a race). An edit with nothing to do in the engine: it makes the line, nothing is drawn.
     */
    private fun makeAChange(session: DocumentSession) {
        runBlocking { session.applyEdit(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) { } }
    }

    private enum class Ending { Lift, Cancel }

    private class Watched(val lineSeenDuringTheStroke: Boolean, val topsMovedBy: Float, val lineWasThereAtTheStart: Boolean)

    /**
     * The stroke under test: a stylus along a row of the page, in 48 moves (about 1.5 seconds), [ending] as given. **After the eighth move [makeAChange] is called**, so the line is due while the stroke goes on. The page's top and the status line
     * are read after every move (the line is not allowed to show, nor the page to move, until the stroke is over). Returns what was seen while it was going.
     */
    private fun slowStroke(session: DocumentSession, from: Offset, to: Offset, top0: Float, ending: Ending): Watched {
        var seen = false
        var moved = 0f
        downTime = SystemClock.uptimeMillis()
        fun at(i: Int) = Finger(from.x + (to.x - from.x) * i / 48f, from.y, MotionEvent.TOOL_TYPE_STYLUS)
        inject(MotionEvent.ACTION_DOWN, at(0))
        val lineAtStart = statusShown()
        for (i in 1..48) {
            Thread.sleep(30)
            inject(MotionEvent.ACTION_MOVE, at(i))
            if (i == 8) makeAChange(session)
            if (statusShown()) seen = true
            moved = maxOf(moved, abs(pageTop() - top0))
        }
        Thread.sleep(30)
        inject(if (ending == Ending.Lift) MotionEvent.ACTION_UP else MotionEvent.ACTION_CANCEL, at(48))
        return Watched(seen, moved, lineAtStart)
    }

    private fun inkAt(session: DocumentSession, xPt: Float, yPt: Float) =
        compose.blockingWithClock { session.annotationsAt(0, xPt, yPt) }.filter { it.kind == AnnotationKind.Ink }

    /** After the stroke: the line comes in, the pages move down by its height (04: the pages move by exactly its height), and the stroke is on the page where the pen went. */
    private fun afterTheStroke(session: DocumentSession, topBefore: Float, what: String) {
        compose.waitFor("the save status line, after $what") { statusShown() }
        Thread.sleep(400)
        compose.waitForIdle()
        // the reviewer's NIT-1 of page-still: by exactly the line's own height (its box in the tree), within a pixel or two, not just "more than 10 dp"
        val lineHeight = compose.onNodeWithTag(RecoveryTags.STATUS_LINE).fetchSemanticsNode().size.height.toFloat()
        assertEquals("the pages moved down by the line's own height ($lineHeight px) once the stroke was over (was ${pageTop() - topBefore} px)", lineHeight, pageTop() - topBefore, 2f)
        compose.waitFor("the stroke on the page at the row it was drawn on (400 points), whatever the line did after") { inkAt(session, 300f, 400f).isNotEmpty() }
    }

    // ---------------------------------------------------------------- the pen

    /**
     * F-41's line: with the Pen, and no unsaved changes, **the page does not move under the pen during the stroke** (it moved about 56 dp when the line came in under the pen) and the status line is there after the lift.
     */
    @Test fun withThePenAndNoUnsavedChangesThePageDoesNotMoveUnderTheStrokeAndTheLineComesInAfterTheLift() {
        compose.withOpenDocument(context, doc()) { session ->
            chooseTool(ToolKind.Pen)
            Thread.sleep(600)
            compose.waitForIdle()
            assertFalse("no unsaved changes: no line yet", statusShown())
            val top0 = pageTop()
            val (b0, b1) = screenOf(session, 100f, 400f) to screenOf(session, 500f, 400f)
            val watched = slowStroke(session, b0, b1, top0, Ending.Lift)
            assertFalse("setup: the line was there when the stroke began (the test would prove nothing)", watched.lineWasThereAtTheStart)
            assertFalse("the status line stayed out while the stroke was drawn", watched.lineSeenDuringTheStroke)
            assertEquals("the page stood still under the pen for the whole stroke (px it moved)", 0f, watched.topsMovedBy, 0.5f)
            afterTheStroke(session, top0, "the lift")
        }
    }

    /** The system cancels the touch (a stylus's ACTION_CANCEL: a gesture, a lost focus): the stroke is over, and the line comes in after the cancel (nothing waits for a lift that never comes). */
    @Test fun aCancelledStrokeAlsoLetsTheLineComeInAfterTheCancel() {
        compose.withOpenDocument(context, doc()) { session ->
            chooseTool(ToolKind.Pen)
            Thread.sleep(600)
            compose.waitForIdle()
            val top0 = pageTop()
            val (b0, b1) = screenOf(session, 100f, 400f) to screenOf(session, 500f, 400f)
            val watched = slowStroke(session, b0, b1, top0, Ending.Cancel)
            assertFalse("setup: the line was there when the stroke began", watched.lineWasThereAtTheStart)
            assertFalse("the status line stayed out while the stroke was drawn", watched.lineSeenDuringTheStroke)
            assertEquals("the page stood still under the pen until the cancel (px it moved)", 0f, watched.topsMovedBy, 0.5f)
            afterTheStroke(session, top0, "the cancel") // a stylus's cancel completes the stroke (WO-20 round 4)
        }
    }

    // ---------------------------------------------------------------- a markup drag

    private fun wordCentre(session: DocumentSession, word: String): Offset = compose.wordRect(session, word).centre

    /**
     * A markup drag (a selection's handle: the drag that makes a markup's range): the finger drags the end handle along the line; **the change that brings the line in is made while the drag is going** ([makeAChange]), and the page
     * does not move until the finger lifts.
     */
    @Test fun aMarkupDragIsHeldTheSameWayTheLineComesInAfterTheLift() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = selectionOf(session)
            val centre = screenOf(session, wordCentre(session, "Cuprija").x, wordCentre(session, "Cuprija").y)
            val end = compose.run {
                val automationShell = automation.executeShellCommand("input swipe ${centre.x.toInt()} ${centre.y.toInt()} ${centre.x.toInt()} ${centre.y.toInt()} 1500")
                automationShell.close()
                waitFor("the selection of Cuprija") { selection.selection?.text == "Cuprija" }
                waitFor("the menu") { present(SelectionTags.MENU) }
                Thread.sleep(2_200) // the long press' own finger is up again
                val part = selection.selection!!.parts.filter { it.quads.isNotEmpty() }.last()
                val q = part.quads.last()
                screenPointOf(session, part.page, q.lrX, q.lrY).let { Offset(it.x, it.y + 8f * this@PageStillUnderStrokeInstrumentedTest.density) }
            }
            assertFalse("no unsaved changes: no line yet", statusShown())
            val top0 = pageTop()
            downTime = SystemClock.uptimeMillis()
            fun at(i: Int) = Finger(end.x + 3f * density * i, end.y, MotionEvent.TOOL_TYPE_FINGER)
            inject(MotionEvent.ACTION_DOWN, at(0))
            for (i in 1..4) {
                Thread.sleep(40)
                inject(MotionEvent.ACTION_MOVE, at(i))
            }
            compose.waitFor("the handle to be dragged") { selection.dragging }
            makeAChange(session) // the change that brings the line in, while the finger drags
            var seen = false
            var moved = 0f
            for (i in 5..44) {
                Thread.sleep(30)
                inject(MotionEvent.ACTION_MOVE, at(minOf(i, 8)))
                if (statusShown()) seen = true
                moved = maxOf(moved, abs(pageTop() - top0))
            }
            assertTrue("the handle was still being dragged", selection.dragging)
            assertFalse("the status line stayed out while the handle was dragged", seen)
            assertEquals("the page stood still under the finger for the whole drag (px it moved)", 0f, moved, 0.5f)
            inject(MotionEvent.ACTION_UP, at(8))
            compose.waitFor("the save status line, after the lift") { statusShown() }
            Thread.sleep(400)
            compose.waitForIdle()
            val lineHeight = compose.onNodeWithTag(RecoveryTags.STATUS_LINE).fetchSemanticsNode().size.height.toFloat()
            assertEquals("the pages moved down by the line's own height ($lineHeight px) once the drag was over (was ${pageTop() - top0} px)", lineHeight, pageTop() - top0, 2f)
        }
    }

    // ---------------------------------------------------------------- annotate mode's markup drag (WO-18 on page-still)

    /**
     * **Annotate mode's own drags are strokes too** (the lead's tk-77a81c26714b, item 21): with Highlight chosen from the tool row and a finger dragging across the text, the change that brings the line in is made while the
     * drag goes, and the pages do not move until the finger lifts (the drag is counted as a stroke by the same driver as the pen's: `followOverlayGesture` raises `StrokeInProgress` for every gesture that takes drags).
     * **In annotate mode the status line is the second line of the top bar and is always there** (cycle 71): it does not come in at the lift, so the pages do not move at all, and its text changes in place ("No changes", then "1 change, not saved yet"). The highlight is on the line that was dragged over.
     */
    @Test fun aMarkupToolsDragInAnnotateModeIsHeldTheSameWayAndTheLineComesInAfterTheLift() {
        compose.withOpenDocument(context, doc()) { session ->
            var controller: com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController? = null
            instrumentation.runOnMainSync { controller = app().annotateOf(MAIN_WINDOW, session) }
            compose.blockingWithClock { controller!!.refreshAnnotateAllowed() } // enter() fails closed until the engine has said yes
            instrumentation.runOnMainSync {
                controller!!.enter()
                controller!!.chooseTool(ToolKind.Highlight)
            }
            compose.waitFor("the tools of annotate mode") { compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL) }
            // the bar of annotate mode makes the page area shorter: wait until the page has stopped moving
            var last = pageTop()
            var still = 0
            repeat(30) {
                if (still >= 3) return@repeat
                Thread.sleep(400)
                compose.waitForIdle()
                val now = pageTop()
                if (now == last) still++ else { still = 0; last = now }
            }
            assertTrue("annotate mode: the status line is the second line of the top bar, there from the start", statusShown())
            assertFalse("and it says there are no changes yet", statusText().contains("not saved yet"))
            val top0 = pageTop()
            val a = compose.wordRect(session, "Cacak")
            val b = compose.wordRect(session, "Djurdjevdan")
            // from the SECOND word, well away from the window's left edge: the page is fitted to the width, so even the middle of the first word is about 27 dp from the edge, where a drag to the right starts the system's back gesture
            // (seen in the log: startBackNavigation 35 ms after the touch, and the gesture then finished with 'mTriggerBack == true': Back, which ended annotate mode)
            val from = screenOf(session, compose.wordRect(session, "Cuprija").centre.x, a.centre.y)
            val to = screenOf(session, b.right - 1f, b.centre.y)
            downTime = SystemClock.uptimeMillis()
            fun at(i: Int) = Finger(from.x + (to.x - from.x) * i / 48f, from.y + (to.y - from.y) * i / 48f, MotionEvent.TOOL_TYPE_FINGER)
            inject(MotionEvent.ACTION_DOWN, at(0))
            var moved = 0f
            val trace = StringBuilder() // where the page moved and what the line was then (said in the failure)
            for (i in 1..48) {
                Thread.sleep(30)
                inject(MotionEvent.ACTION_MOVE, at(i))
                if (i == 8) makeAChange(session)
                val delta = pageTop() - top0
                if (abs(delta) > 0.5f && trace.length < 400) trace.append("[$i: moved $delta, line ${runCatching { compose.onNodeWithTag(RecoveryTags.STATUS_LINE).fetchSemanticsNode().size.height }.getOrNull()} px, '${runCatching { statusText() }.getOrNull()}']")
                moved = maxOf(moved, abs(delta))
            }
            Thread.sleep(30)
            inject(MotionEvent.ACTION_UP, at(48))
            assertEquals("the page stood still under the finger for the whole drag (px it moved; the first moves: $trace)", 0f, moved, 0.5f)
            // the dummy change and (when the drag was not cancelled by the system) the highlight itself: one or more changes
            compose.waitFor("the second line to count the changes, after the lift") { Regex("""\d+ changes?, not saved yet""").containsMatchIn(statusText()) }
            Thread.sleep(400)
            compose.waitForIdle()
            fun sizeOf(tag: String) = runCatching { compose.onNodeWithTag(tag).fetchSemanticsNode().size }.getOrNull()
            assertEquals("the pages did not move when the text changed (px: ${pageTop() - top0}; the line ${sizeOf(RecoveryTags.STATUS_LINE)} '${statusText()}', the top bar ${sizeOf(NavigationTags.TOP_BAR)}, the tool row ${sizeOf(AnnotateTags.TOOL_ROW)}, the notice ${sizeOf(AnnotateTags.NOTICE)})", 0f, pageTop() - top0, 2f)
            compose.waitFor("the highlight on the dragged line, whatever the line did after") {
                compose.blockingWithClock { session.annotationsAt(0, b.centre.x, b.centre.y) }.any { it.kind == AnnotationKind.Highlight }
            }
        }
    }
}
