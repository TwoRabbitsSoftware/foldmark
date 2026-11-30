// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import com.tworabbitssoftware.foldmark.feature.viewer.TouchKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **What annotate mode's overlay takes, and what it claims** (WO-18 with the handle fix's claim-first root; the architect's notes, rq-31a835c79407). The touch is decided in one place for [PageOverlay.touch],
 * [PageOverlay.wouldTake] and [PageOverlay.claims]: the table below asks the overlay's own three answers for every tool and a grid of touches, and they must agree (`wouldTake(t) == (touch(t) != null)`, and a
 * claimed touch is one it would take). The selected annotation's corner knobs are claimed (they are knobs like the text handles); the body, a tap elsewhere and a markup tool's drag are taken but not claimed;
 * what a contribution below claims (a text selection's knob) is not taken. (The claim root, `TouchRouter.claim`, is internal to the viewer: its handing of a knob to a contribution that claims and would take it is TouchRouterTest's.)
 */
@RunWith(AndroidJUnit4::class)
class AnnotateOverlayTouchTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        scope.cancel()
        resetApp(compose)
    }

    private fun twoLines() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    private fun controllerOf(session: DocumentSession): AnnotateController {
        var found: AnnotateController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().annotateOf(MAIN_WINDOW, session) }
        // annotate mode begins only once the engine has said what the author allows (enter() fails closed by itself)
        compose.blockingWithClock { found!!.refreshAnnotateAllowed() }
        return found!!
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    /** Touches over two pages: the middle of a page, its corners, the margins, and the place where the ink mark of these tests lies. */
    private val grid: List<PageTouch> = buildList {
        for (page in 0..1) for (x in listOf(2f, 40f, 150f, 240f, 290f)) for (y in listOf(2f, 25f, 60f, 200f, 395f)) add(PageTouch(page, x, y, TouchKind.Finger))
        add(PageTouch(0, 200f, 20f, TouchKind.Stylus, pressure = 0.5f))
        add(PageTouch(0, 240f, 35f, TouchKind.Mouse))
    }

    @Test fun wouldTakeAgreesWithTouchForEveryToolAndEveryTouchAndClaimsAreOnlyThingsItWouldTake() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val controller = controllerOf(session)
            val overlay = AnnotateOverlay(controller, scope) { 3f }
            // not in annotate mode: it takes nothing
            for (t in grid) {
                assertEquals("outside annotate mode, $t", false, overlay.wouldTake(t))
                assertNull(overlay.touch(t))
                assertFalse(overlay.claims(t))
            }
            onMain { controller.enter() }
            for (tool in ToolKind.entries) {
                onMain { controller.chooseTool(tool) }
                for (t in grid) {
                    val takes = overlay.touch(t) != null
                    assertEquals("tool $tool, $t: wouldTake and touch agree", takes, overlay.wouldTake(t))
                    if (overlay.claims(t)) assertTrue("tool $tool, $t: a claimed touch is a touch it would take", takes)
                }
            }
            // the shape of the table: a markup tool takes every touch, the pens and the eraser none (they are WO-20's), Select takes every touch (a tap, or the selected annotation's)
            val sample = PageTouch(0, 150f, 200f, TouchKind.Finger)
            for ((tool, takes) in listOf(ToolKind.Highlight to true, ToolKind.Underline to true, ToolKind.StrikeOut to true, ToolKind.Squiggly to true, ToolKind.Select to true, ToolKind.Pen to false, ToolKind.HighlighterPen to false, ToolKind.Eraser to false)) {
                onMain { controller.chooseTool(tool) }
                assertEquals("tool $tool", takes, overlay.wouldTake(sample))
                assertFalse("nothing is selected: no knob to claim", overlay.claims(sample))
            }
        }
    }

    @Test fun theSelectedAnnotationsCornerKnobsAreClaimedAndItsBodyAndATapElsewhereAreTakenButNotClaimed() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val id = AnnotationId("fm-claim-ink")
            compose.blockingWithClock {
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(100f, 100f), InkPoint(160f, 140f), InkPoint(220f, 100f))), 0xFF000000.toInt(), 3f, 1f, id))
            }
            val controller = controllerOf(session)
            onMain { controller.enter() }
            val overlay = AnnotateOverlay(controller, scope) { 3f }
            val info = compose.blockingWithClock { controller.tapAt(0, 160f, 140f) } // the apex of the stroke (100,100)-(160,140)-(220,100): the V itself is empty
            assertNotNull("the ink mark is selected by a tap on it", info)
            val b = info!!.bounds
            compose.waitFor("the overlay to know the selection") { overlay.claims(PageTouch(0, b.left, b.top, TouchKind.Finger)) }
            for ((x, y) in listOf(b.left to b.top, b.right to b.top, b.left to b.bottom, b.right to b.bottom)) {
                val knob = PageTouch(0, x, y, TouchKind.Finger)
                assertTrue("a corner knob at $x,$y is claimed", overlay.claims(knob))
                assertTrue(overlay.wouldTake(knob))
                assertNotNull(overlay.touch(knob))
            }
            val body = PageTouch(0, (b.left + b.right) / 2f, (b.top + b.bottom) / 2f, TouchKind.Finger)
            assertTrue("the body is taken (a drag moves it)", overlay.wouldTake(body))
            assertFalse("but it is not a knob: a control over the pages keeps a touch that lands on it", overlay.claims(body))
            val elsewhere = PageTouch(0, 20f, 380f, TouchKind.Finger)
            assertTrue("a tap elsewhere is annotate mode's (it asks the engine at the lift)", overlay.wouldTake(elsewhere))
            assertFalse(overlay.claims(elsewhere))
            val otherPage = PageTouch(1, b.left, b.top, TouchKind.Finger)
            assertFalse("a knob's place on ANOTHER page is not a knob", overlay.claims(otherPage))
        }
    }

    @Test fun whatAContributionBelowClaimsIsNotTakenByAnnotateMode() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val controller = controllerOf(session)
            onMain { controller.enter() }
            // a text selection's knob (a layer below) at the left edge, say: annotate mode yields to it, so the knob is dragged and not tapped away
            val overlay = AnnotateOverlay(controller, scope, yieldsTo = { it.x < 50f }) { 3f }
            val onKnob = PageTouch(0, 10f, 200f, TouchKind.Finger)
            val away = PageTouch(0, 150f, 200f, TouchKind.Finger)
            assertFalse(overlay.wouldTake(onKnob))
            assertNull(overlay.touch(onKnob))
            assertFalse(overlay.claims(onKnob))
            assertTrue(overlay.wouldTake(away))
            assertNotNull(overlay.touch(away))
            onMain { controller.chooseTool(ToolKind.Highlight) }
            assertFalse("also with a markup tool", overlay.wouldTake(onKnob))
            assertTrue(overlay.wouldTake(away))
        }
    }

    // ---------------------------------------------------------------- what a cancel does to a markup drag and to a move or resize (F-40, F-43, F-84; cycle 64)

    /** A Highlight drag over the first line from [x0] to [x1], then [end] is done to the gesture (the overlay is asked, as the driver asks it). Returns how many highlights lie on the line afterwards. */
    private fun dragAndEnd(end: (PageGesture, Float, Float) -> Unit): Int {
        var count = 0
        compose.withOpenDocument(context, twoLines()) { session ->
            val controller = controllerOf(session)
            onMain { controller.enter(); controller.chooseTool(ToolKind.Highlight) }
            val overlay = AnnotateOverlay(controller, scope) { 3f }
            val first = compose.wordRect(session, "Cacak")
            val last = compose.wordRect(session, "Djurdjevdan")
            val gesture = overlay.touch(PageTouch(0, first.left + 1f, first.centre.y, TouchKind.Finger))!!
            for (i in 1..6) gesture.moved(0, first.left + 1f + (last.right - first.left - 2f) * i / 6f, first.centre.y)
            end(gesture, last.right - 1f, first.centre.y)
            Thread.sleep(2_500) // the mark is made by a coroutine; give it its time before saying nothing was made
            compose.waitForIdle()
            count = compose.blockingWithClock { session.annotationsAt(0, first.centre.x, first.centre.y) }.count { it.kind == com.tworabbitssoftware.foldmark.core.model.AnnotationKind.Highlight }
        }
        return count
    }

    @Test fun aSystemCancelOfAMarkupDragMarksTheTextFromTheStartToTheLastPoint() {
        assertEquals("one highlight: the system's cancel (the screen left, a rebuild, a stylus's ACTION_CANCEL) completes the drag", 1, dragAndEnd { g, _, _ -> g.cancelledBySystem() })
    }

    @Test fun aDroppedCancelOfAMarkupDragMarksNothing() {
        assertEquals("a palm, the pen taking over, a second pointer, a finger's ACTION_CANCEL: nothing is marked", 0, dragAndEnd { g, _, _ -> g.cancelled() })
    }

    @Test fun anOrdinaryLiftOfAMarkupDragMarksTheText() {
        assertEquals(1, dragAndEnd { g, x, y -> g.ended(0, x, y) })
    }

    @Test fun aMoveOrAResizeIsAppliedOnlyAtTheLiftAndAnyCancelLeavesTheAnnotationWhereItWas() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val id = AnnotationId("fm-cancel-ink")
            compose.blockingWithClock {
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(100f, 100f), InkPoint(160f, 140f), InkPoint(220f, 100f))), 0xFF000000.toInt(), 3f, 1f, id))
            }
            val controller = controllerOf(session)
            onMain { controller.enter() }
            val overlay = AnnotateOverlay(controller, scope) { 3f }
            val info = compose.blockingWithClock { controller.tapAt(0, 160f, 140f) }!!
            compose.waitFor("the overlay to know the selection") { overlay.claims(PageTouch(0, info.bounds.left, info.bounds.top, TouchKind.Finger)) }
            val before = compose.blockingWithClock { session.annotation(id) }!!.bounds
            for (cancel in listOf<(PageGesture) -> Unit>({ it.cancelled() }, { it.cancelledBySystem() })) {
                // a move: the body is dragged, then cancelled
                val move = overlay.touch(PageTouch(0, 160f, 120f, TouchKind.Finger))!!
                for (i in 1..5) move.moved(0, 160f + 8f * i, 120f + 6f * i)
                cancel(move)
                // a resize: the lower right corner is dragged, then cancelled
                val resize = overlay.touch(PageTouch(0, before.right, before.bottom, TouchKind.Finger))!!
                for (i in 1..5) resize.moved(0, before.right + 6f * i, before.bottom + 6f * i)
                cancel(resize)
                Thread.sleep(1_000)
                compose.waitForIdle()
                assertEquals("a cancelled move or resize leaves the mark where it was", before, compose.blockingWithClock { session.annotation(id) }!!.bounds)
            }
            // and the same drag lifted is applied
            val move = overlay.touch(PageTouch(0, 160f, 120f, TouchKind.Finger))!!
            for (i in 1..5) move.moved(0, 160f + 8f * i, 120f + 6f * i)
            move.ended(0, 200f, 150f)
            compose.waitFor("the move to be applied at the lift") { compose.blockingWithClock { session.annotation(id) }!!.bounds.left > before.left + 20f }
        }
    }

    /** The mark of a system cancel does not depend on the screen's own scope (the Activity's, which a turn or a fold ends): the scope given to the overlay is ended right after the cancel, and the mark is made all the same. */
    @Test fun aSystemCancelMarksEvenWhenTheScreensOwnScopeEndsAtOnce() {
        var count = 0
        compose.withOpenDocument(context, twoLines()) { session ->
            val controller = controllerOf(session)
            onMain { controller.enter(); controller.chooseTool(ToolKind.Highlight) }
            val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            val overlay = AnnotateOverlay(controller, screenScope) { 3f }
            val first = compose.wordRect(session, "Cacak")
            val last = compose.wordRect(session, "Djurdjevdan")
            val gesture = overlay.touch(PageTouch(0, first.left + 1f, first.centre.y, TouchKind.Finger))!!
            for (i in 1..6) gesture.moved(0, first.left + 1f + (last.right - first.left - 2f) * i / 6f, first.centre.y)
            gesture.cancelledBySystem()
            screenScope.cancel() // the Activity is rebuilt: its scope ends while the engine is still being asked for the text
            Thread.sleep(2_500)
            compose.waitForIdle()
            count = compose.blockingWithClock { session.annotationsAt(0, first.centre.x, first.centre.y) }.count { it.kind == com.tworabbitssoftware.foldmark.core.model.AnnotationKind.Highlight }
        }
        assertEquals("the highlight is made on the controller's own scope", 1, count)
    }}
