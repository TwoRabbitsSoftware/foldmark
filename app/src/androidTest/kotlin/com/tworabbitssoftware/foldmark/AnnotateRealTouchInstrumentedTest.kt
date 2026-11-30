// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-18 (m4b-annotate-mode), real touch (plan section 5: a real touch for every tappable control): the touches go through the system's input (`input tap`, `input swipe`), not through Compose, so a bar
 * or a gesture area that covers a control shows. **Annotate, each tool, Options, a drag with Highlight, a tap that selects, SH-06's Delete, Undo, Redo and Done.**
 */
@RunWith(AndroidJUnit4::class)
class AnnotateRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** S-03's tools are shown: the bar below the page on a Compact window, the rail beside it on a Medium or Expanded one (the open fold). */
    private fun toolsShown() = compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL)

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun twoLines() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    private fun tap(tag: String) = RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())

    /** Annotate, once the button is usable (it is unavailable until the engine has said what the author allows). */
    private fun tapEnter() {
        compose.waitFor("the Annotate button to be usable") { compose.present(AnnotateTags.ENTER) && !compose.onNodeWithTag(AnnotateTags.ENTER).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) }
        tap(AnnotateTags.ENTER)
    }

    private fun tapPoint(p: Offset) {
        RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
    }

    /**
     * A real one-finger drag from [from] to [to] (pixels): `input swipe` of 600 ms. **Not waited for in the shell:** the Compose test clock must tick while the finger is down, so this starts it and waits
     * with the clock running until the finger is up again.
     */
    private fun swipe(from: Offset, to: Offset) {
        val fingerUp = System.currentTimeMillis() + 900
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 600").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= fingerUp }
    }

    /**
     * The reader's place once it has stopped moving (the same twice, 600 ms apart): the tool bar that comes with annotate mode makes the page area shorter, and the place (the point at the middle of what is
     * shown) settles a moment later. A place read before that is not the place the drag starts from.
     */
    private fun settledPlace(session: DocumentSession): com.tworabbitssoftware.foldmark.core.model.Place {
        var last = session.place.value
        repeat(30) {
            Thread.sleep(600)
            compose.waitForIdle()
            val now = session.place.value
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun marks(session: DocumentSession, at: Offset): List<AnnotationInfo> = compose.blockingWithClock { session.annotationsAt(0, at.x, at.y) }

    private fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)

    @Test fun annotateAndDoneWorkWithRealTouchesAndEachToolIsChosenByOne() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val before = session.place.value
            tapEnter()
            compose.waitFor("the tools (the bar below the page, or the rail on a wide window)") { toolsShown() }
            // all eight, the Pen, the Highlighter pen and the Eraser (WO-20's input) included: each one's button sets the active tool, which the ink overlay reads
            for (tool in listOf(ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen, ToolKind.Eraser, ToolKind.Select)) {
                tap(AnnotateTags.tool(tool))
                compose.waitFor("$tool to be the active tool") { app().activeTool.tool == tool }
            }
            tap(AnnotateTags.DONE)
            compose.waitFor("the tool row to go") { !toolsShown() }
            assertEquals("Done returns to the same place", before.page, session.place.value.page)
            assertEquals(ToolKind.Select, app().activeTool.tool)
        }
    }

    /**
     * **The pen's entry point** (WO-18 with WO-20's input): the Pen is chosen from the tool row by a real tap, a real one-finger drag on the page makes an ink stroke (WO-20's overlay takes the touch;
     * annotate mode's own overlay declines it), Undo (annotate mode's top bar) takes it back, and Done leaves the tool at Select so that no stroke can be drawn while reading.
     */
    @Test fun thePenChosenFromTheToolRowDrawsInkWithARealDragAndUndoTakesItBackAndDoneEndsTheTool() {
        compose.withOpenDocument(context, twoLines()) { session ->
            tapEnter()
            compose.waitFor("the tools (the bar below the page, or the rail on a wide window)") { toolsShown() }
            settledPlace(session)
            tap(AnnotateTags.tool(ToolKind.Pen))
            compose.waitFor("the Pen") { app().activeTool.tool == ToolKind.Pen }
            // a short line near the top of the first page, below its two lines of text and clear of the Back gesture zone at the screen's edge: high up, because on the unfolded fold the page is scaled up to the window's width and a point further down is below the screen
            val middlePt = Offset(160f, 110f)
            // The first touch after a cold start of the app can reach the viewer before the page sizes are known: the viewer then does not offer it to ink and scrolls the page (found by WO-20 on the unfolded
            // fold, whose own tests send it again; the overlay counts the touches it takes). A touch the overlay took is never repeated; the screen points are worked out again for each try.
            val overlay = app().inkOverlays[MAIN_WINDOW]
            for (attempt in 1..3) {
                val taken = overlay?.touchesTaken ?: 0
                swipe(compose.screenPointOf(session, 0, 100f, 100f), compose.screenPointOf(session, 0, 220f, 120f))
                val end = System.currentTimeMillis() + 8_000
                while (overlay != null && overlay.touchesTaken == taken && System.currentTimeMillis() < end) { Thread.sleep(50); compose.waitForIdle() }
                if (overlay == null || overlay.touchesTaken != taken) break
                android.util.Log.w("FOLDMARK-INK", "the drag ${attempt} was not offered to ink (the viewer had it): sent again")
                Thread.sleep(1_500)
                settledPlace(session)
            }
            compose.waitFor("the ink stroke") { marks(session, middlePt).any { it.kind == AnnotationKind.Ink } }
            compose.waitFor("Undo to be offered") { !disabled(AnnotateTags.UNDO) }
            tap(AnnotateTags.UNDO)
            compose.waitFor("the stroke to be taken back") { marks(session, middlePt).none { it.kind == AnnotationKind.Ink } }
            tap(AnnotateTags.DONE)
            compose.waitFor("the tool row to go") { !toolsShown() }
            assertEquals("Done puts the tool back to Select: nothing draws while reading", ToolKind.Select, app().activeTool.tool)
        }
    }

    @Test fun optionsOpensTheToolOptionsOfTheActiveToolAndBackClosesThem() {
        compose.withOpenDocument(context, twoLines()) { _ ->
            tapEnter()
            compose.waitFor("the tools (the bar below the page, or the rail on a wide window)") { toolsShown() }
            tap(AnnotateTags.tool(ToolKind.Highlight))
            compose.waitFor("Highlight") { app().activeTool.tool == ToolKind.Highlight }
            tap(AnnotateTags.OPTIONS)
            compose.waitFor("SH-02") { compose.present(ToolOptionsTags.SHEET) || compose.present(ToolOptionsTags.PANEL) }
            assertTrue("SH-02 is about the active tool", app().toolOptions.shown)
            RealTouch.back()
            compose.waitFor("SH-02 to close") { !compose.present(ToolOptionsTags.SHEET) && !compose.present(ToolOptionsTags.PANEL) }
            // a second Back leaves the options closed and annotate mode open (Back closes one thing at a time)
            assertTrue("annotate mode is still on", toolsShown())
            RealTouch.back()
            compose.waitFor("annotate mode to end") { !toolsShown() }
        }
    }

    @Test fun aRealDragWithHighlightMarksTheLineATapSelectsItAndDeleteUndoAndRedoWorkWithRealTouches() {
        compose.withOpenDocument(context, twoLines()) { session ->
            tapEnter()
            compose.waitFor("the tools (the bar below the page, or the rail on a wide window)") { toolsShown() }
            // the tool bar makes the page area shorter and the pages move on the screen for a moment: the touches are aimed once the place has stopped (viewer-flakes)
            settledPlace(session)
            tap(AnnotateTags.tool(ToolKind.Highlight))
            compose.waitFor("Highlight") { app().activeTool.tool == ToolKind.Highlight }
            // the drag starts at the second word, not the first: the first word is about 20 points (70 px) from the screen's left edge, inside the system's Back gesture zone on a phone with gesture
            // navigation, where the system takes the swipe for Back and ends it (found in a whole suite: the drag ended 5 points after it began)
            val a = compose.wordRect(session, "Cuprija")
            val b = compose.wordRect(session, "Djurdjevdan")
            val start = compose.screenPointOf(session, 0, a.left + 1f, a.centre.y)
            val end = compose.screenPointOf(session, 0, b.right - 1f, b.centre.y)
            val placeBefore = settledPlace(session)
            swipe(start, end)
            compose.waitFor("the highlight") { marks(session, a.centre).any { it.kind == AnnotationKind.Highlight } }
            // An edit makes the viewer ask for the pages' sizes again, and for a moment lays them out at an estimate: the place read at once can be off (this document's pages are not A4). It is read when it has
            // settled; what the drag must not do is move the page for good.
            val placeAfter = settledPlace(session)
            android.util.Log.i("FOLDMARK-ANNOTATE", "place before $placeBefore, after $placeAfter")
            assertEquals("the drag marked and did not scroll", placeBefore.page, placeAfter.page)
            assertEquals("the drag marked and did not scroll", placeBefore.centerY, placeAfter.centerY, 0.001f)
            tap(AnnotateTags.tool(ToolKind.Select))
            compose.waitFor("Select") { app().activeTool.tool == ToolKind.Select }
            tapPoint(compose.screenPointOf(session, 0, a.centre.x, a.centre.y))
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            tap(AnnotateTags.SHEET_DELETE)
            compose.waitFor("the mark to be deleted") { marks(session, a.centre).isEmpty() }
            compose.waitFor("Undo to be offered") { !disabled(AnnotateTags.UNDO) }
            tap(AnnotateTags.UNDO)
            compose.waitFor("the mark to come back") { marks(session, a.centre).isNotEmpty() }
            compose.waitFor("Redo to be offered") { !disabled(AnnotateTags.REDO) }
            tap(AnnotateTags.REDO)
            compose.waitFor("the mark to go again") { marks(session, a.centre).isEmpty() }
            assertFalse("nothing is selected any more", compose.present(AnnotateTags.SHEET))
        }
    }
}
