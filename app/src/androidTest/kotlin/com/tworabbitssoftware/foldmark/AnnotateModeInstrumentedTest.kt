// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-18 (m4b-annotate-mode), S-03 and SH-06 on the real screen: F-40's and F-43's acceptance lines (a drag with a markup tool marks the text it crosses, exactly, and does not scroll the page; a tap
 * selects an annotation, a second tap on the same spot the next one underneath; ink moves and resizes; Delete asks nothing and Undo brings the same annotation back; Colour), SH-07's Underline,
 * Strike-out and Squiggly rows, the order in which a touch is offered (annotate mode before the search marks and before the selection), the order of the tools, and the accessibility checks.
 * The saved files are checked with `check-pdf.ps1` by the run script. Sample text uses place names.
 */
@RunWith(AndroidJUnit4::class)
class AnnotateModeInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** S-03's tools are shown: the bar below the page on a Compact window, the rail beside it on a Medium or Expanded one (the open fold). */
    private fun toolsShown() = compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL)

    @Before fun setUp() {
        resetApp(compose)
        stylusOfferOff()
    }

    /** The one-time stylus offer (a dialog) is off: a test with a stylus would raise it, and it covers the tests after it (the reviewer's lesson -stylus-probe-leaves-the-stylus-offer-for-the-next-tests). */
    private fun stylusOfferOff() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            app().stylusPrefs.drawWithStylusOnly = false
            app().stylusOffer.notNow()
        }
        context.getSharedPreferences("foldmark_ink", Context.MODE_PRIVATE).edit().putBoolean("stylus_offer_shown", true).commit()
    }

    @After fun tearDown() = resetApp(compose)

    companion object {
        /** The files of an earlier run are removed once, before the first test: every test leaves its own files, and the run script checks them all with `check-pdf.ps1`. */
        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "annotate-mode").deleteRecursively()
        }
    }

    private val first = "Cacak Cuprija Djurdjevdan"
    private val second = "Sabac Zabalj Zrenjanin"

    /** Pages of 300 x 400 points: a shape a wide window (the open fold) shows in proportion, so a point of a page is where the one scale puts it (the 300 x 150 pages of the other tests are drawn inside a box there). */
    private fun twoLines(pages: Int = 3) = SearchSelectSupport.small(pages, secondLine = { second }, height = 400) { first }

    private fun evidence(name: String) = File(app().getExternalFilesDir("evidence"), "annotate-mode").also { it.mkdirs() }.let { File(it, "$name.pdf") }

    // ---------------------------------------------------------------- helpers

    /**
     * Enters annotate mode. **With [settle] (the default) it then brings page 1 to the middle of the window and waits until the page has stopped moving:** the tool bar that comes with annotate mode makes the
     * page area shorter, so the reader's place (the point at the middle of what is shown) moves the pages on the screen for a moment; a drag aimed at points read before that lands beside the text, and the SH-06
     * card (over the page's bottom) must not lie over the page that is being touched (viewer-flakes: both seen once in a whole suite). A test of "the place does not change" passes false.
     */
    private fun enterAnnotateMode(settle: Boolean = true) {
        // the row is unavailable (no reason) until the engine has said what the author allows (fail closed, cycle 64 round 2): tapped only when it is usable
        compose.enterAnnotateModeThroughTheMenu()
        compose.waitFor("the tools (the bar below the page, or the rail on a wide window)") { toolsShown() }
        if (settle) settlePage()
    }

    /** Waits until the first page has stopped moving on the screen (the same place and size twice, 400 ms apart): a bar, a rail or a panel that has just come changes the page area. */
    private fun settlePage() {
        fun box() = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().let { it.positionOnScreen to it.size }
        var last = box()
        var equal = 0
        repeat(30) {
            Thread.sleep(400)
            compose.waitForIdle()
            val now = box()
            if (now == last) {
                if (++equal >= 3) return
            } else {
                equal = 0
                last = now
            }
        }
    }

    private fun choose(tool: ToolKind) {
        compose.onNodeWithTag(AnnotateTags.tool(tool)).performClick()
        compose.waitFor("$tool to be the active tool") { app().activeTool.tool == tool }
    }

    private fun annotateController(session: DocumentSession): AnnotateController {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return app().annotateOf(MAIN_WINDOW, session) // a wait's condition runs on the main thread
        var found: AnnotateController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().annotateOf(MAIN_WINDOW, session) }
        return found!!
    }

    /**
     * A drag with one finger from a point of [page] to another, in PDF points. The touch is injected **on the page's own node, with points relative to it** (as WO-16's long press is), so it does not depend
     * on where the node is in the window: on the open fold the tool rail stands beside the page and a point worked out from the node's place in the root was off by the rail's width.
     */
    private fun drag(session: DocumentSession, from: Offset, to: Offset, page: Int = 0) {
        val a = compose.pointInPageBox(session, page, from.x, from.y)
        val b = compose.pointInPageBox(session, page, to.x, to.y)
        compose.onNodeWithTag(ViewerTags.page(page)).performTouchInput { swipe(a, b, durationMillis = 500) }
    }

    private fun tap(session: DocumentSession, at: Offset, page: Int = 0) {
        val p = compose.pointInPageBox(session, page, at.x, at.y)
        compose.onNodeWithTag(ViewerTags.page(page)).performTouchInput { click(p) }
    }

    /** A real tap (through the system's input) at a point of [page] in PDF points: for the tests of the order in which touches are offered, where Compose's own injection did not reach the viewer while another overlay was open. */
    private fun realTap(session: DocumentSession, at: Offset, page: Int = 0) {
        val p = compose.screenPointOf(session, page, at.x, at.y)
        RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
    }

    /** A real drag (`input swipe`, 600 ms), waited for with the Compose clock running (a blocking shell call would stop it). */
    private fun realDrag(session: DocumentSession, from: Offset, to: Offset, page: Int = 0) {
        val a = compose.screenPointOf(session, page, from.x, from.y)
        val b = compose.screenPointOf(session, page, to.x, to.y)
        val fingerUp = System.currentTimeMillis() + 900
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${a.x.toInt()} ${a.y.toInt()} ${b.x.toInt()} ${b.y.toInt()} 600").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= fingerUp }
    }

    private fun annotationsAt(session: DocumentSession, at: Offset, page: Int = 0): List<AnnotationInfo> = compose.blockingWithClock { session.annotationsAt(page, at.x, at.y) }

    private fun marks(session: DocumentSession, at: Offset): List<AnnotationInfo> = annotationsAt(session, at)

    /** The middle of the first line's [word]... as a point to start or end a drag; [word] is on the first line of page 1. */
    private fun firstLine(session: DocumentSession) = compose.wordRect(session, "Cacak")

    private fun endOfFirstLine(session: DocumentSession) = compose.wordRect(session, "Djurdjevdan")

    private fun startOfSecondLine(session: DocumentSession) = compose.wordRect(session, "Sabac")

    private fun endOfSecondLine(session: DocumentSession) = compose.wordRect(session, "Zrenjanin")

    // ---------------------------------------------------------------- S-03

    @Test fun annotateModeStartsWithSelectAndDoneLeavesAtTheSamePlace() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val before = session.place.value
            enterAnnotateMode(settle = false)
            assertEquals(ToolKind.Select, app().activeTool.tool)
            // the eight tools of S-03, in the fixed order (the Pen, the Highlighter pen and the Eraser are WO-20's input, whose entry point this tool row is)
            for (tool in ToolKind.entries) assertTrue("the tool $tool", compose.present(AnnotateTags.tool(tool)))
            // the active-tool line is the Compact window's (above the tool row); the rail of a wider window holds the tools only and its Options is the swatch of the top bar (06 rule 6, cycle 64)
            assertTrue("the active-tool line (Compact) or the rail", compose.present(AnnotateTags.ACTIVE_LINE) || compose.present(AnnotateTags.RAIL))
            assertTrue("Options", compose.present(AnnotateTags.OPTIONS))
            assertTrue("Undo, Redo and Done", compose.present(AnnotateTags.UNDO) && compose.present(AnnotateTags.REDO) && compose.present(AnnotateTags.DONE))
            // the tools take room (the bar below the page, the rail beside it), so the page the middle of the window falls on can change while the pages move: the zoom is what must stay, and Done must bring
            // the place back
            assertEquals("the zoom does not change", before.zoom, session.place.value.zoom, 0f)
            compose.onNodeWithTag(AnnotateTags.DONE).performClick()
            compose.waitFor("the tool row to go") { !toolsShown() }
            compose.waitFor("Done returns to S-02 at the same place") { session.place.value.page == before.page }
            assertEquals(before.zoom, session.place.value.zoom, 0f)
        }
    }

    @Test fun undoAndRedoAreUnavailableWithNothingToUndoOrRedo() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val controller = annotateController(session)
            fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            assertTrue("Undo is unavailable at first", disabled(AnnotateTags.UNDO))
            assertTrue("Redo is unavailable at first", disabled(AnnotateTags.REDO))
            choose(ToolKind.Highlight)
            drag(session, firstLine(session).let { Offset(it.left + 1f, it.centre.y) }, endOfFirstLine(session).let { Offset(it.right - 1f, it.centre.y) })
            compose.waitFor("a mark") { compose.blockingWithClock { session.annotationsAt(0, firstLine(session).centre.x, firstLine(session).centre.y) }.isNotEmpty() }
            compose.waitFor("Undo to be available") { !disabled(AnnotateTags.UNDO) }
            assertTrue("Redo still is not", disabled(AnnotateTags.REDO))
            compose.onNodeWithTag(AnnotateTags.UNDO).performClick()
            compose.waitFor("the mark to go") { compose.blockingWithClock { session.annotationsAt(0, firstLine(session).centre.x, firstLine(session).centre.y) }.isEmpty() }
            compose.waitFor("Redo to be available") { !disabled(AnnotateTags.REDO) }
            assertTrue("and Undo is unavailable again", disabled(AnnotateTags.UNDO))
            assertNotNull(controller)
        }
    }

    // ---------------------------------------------------------------- F-40: the markup tools

    @Test fun aDragWithHighlightAcrossTwoLinesHighlightsBothLinesExactlyAndTheSavedFilePasses() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            val a = firstLine(session)
            val b = endOfSecondLine(session)
            val placeBefore = session.place.value
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            val at = a.centre
            compose.waitFor("the highlight") { marks(session, at).any { it.kind == AnnotationKind.Highlight } }
            val mark = marks(session, at).first { it.kind == AnnotationKind.Highlight }
            assertEquals("both lines are highlighted, one shape each", 2, mark.quads.size)
            // the shapes cover both lines: the first starts at the first word and the second ends at the last one
            val top = mark.quads.minBy { it.ulY }
            val bottom = mark.quads.maxBy { it.ulY }
            assertTrue("the first shape starts at the first line's first word", top.ulX <= a.left + 2f)
            assertTrue("the second shape ends at the second line's last word", bottom.urX >= b.right - 2f)
            assertEquals("the mark has the highlight's colour and opacity", app().toolStyles.styleOf(ToolKind.Highlight).colorArgb, mark.colorArgb)
            assertEquals(0.4f, mark.opacity, 0.01f)
            assertEquals("the drag marked: it did not scroll the page", placeBefore.page, session.place.value.page)
            assertEquals(placeBefore.centerY, session.place.value.centerY, 0.001f)
            val out = evidence("highlight-two-lines")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
        }
    }

    @Test fun underlineStrikeOutAndSquigglyEachMarkTheDraggedTextAndTheSavedFilePasses() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            val kinds = mapOf(ToolKind.Underline to AnnotationKind.Underline, ToolKind.StrikeOut to AnnotationKind.StrikeOut, ToolKind.Squiggly to AnnotationKind.Squiggly)
            for ((tool, kind) in kinds) {
                choose(tool)
                drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
                compose.waitFor("the $kind") { marks(session, a.centre).any { it.kind == kind } }
                val mark = marks(session, a.centre).first { it.kind == kind }
                assertEquals("$kind has its own tool's colour", app().toolStyles.styleOf(tool).colorArgb, mark.colorArgb)
                assertFalse("$kind is text markup: it cannot be moved", mark.movable)
            }
            val out = evidence("underline-strikeout-squiggly")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
        }
    }

    @Test fun withAMarkupToolAOneFingerDragMarksRatherThanScrollsAndWithSelectItScrolls() {
        compose.withOpenDocument(context, twoLines(pages = 12)) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val at = a.centre
            val before = session.place.value
            choose(ToolKind.Highlight)
            // a long drag downward across the page: with the tool on, it marks (the text on the first line), the page stays
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(a.left + 100f, a.centre.y + 140f))
            Thread.sleep(800)
            assertEquals("a markup tool's drag does not scroll", before.page, session.place.value.page)
            assertEquals(before.centerY, session.place.value.centerY, 0.001f)
            choose(ToolKind.Select)
            // the same drag with Select moves the pages: the reader's place changes
            val from = compose.rootPointOf(session, 0, a.left, a.centre.y + 60f)
            compose.onRoot().performTouchInput { swipe(from, Offset(from.x, from.y - 500f), durationMillis = 400) }
            compose.waitFor("the page to scroll") { session.place.value.page != before.page || session.place.value.centerY != before.centerY }
            assertNotNull(at)
        }
    }

    // ---------------------------------------------------------------- F-43 and SH-06: select and edit

    @Test fun aTapSelectsTheMarkUnderItASecondTapOnTheSameSpotTheNextOneUnderneathAndSH06SaysWhatIsSelected() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            // a highlight, then an underline over the same words: two marks on one spot
            for (tool in listOf(ToolKind.Highlight, ToolKind.Underline)) {
                choose(tool)
                drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            }
            compose.waitFor("both marks") { marks(session, a.centre).map { it.kind }.containsAll(listOf(AnnotationKind.Highlight, AnnotationKind.Underline)) }
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            val firstType = typeShown()
            assertTrue("a highlight or an underline: $firstType", firstType == "Highlight" || firstType == "Underline")
            tap(session, a.centre)
            compose.waitFor("the next one underneath") { typeShown() != firstType }
            val secondType = typeShown()
            assertEquals("the two marks, one after the other", setOf("Highlight", "Underline"), setOf(firstType, secondType))
            // SH-06 says the type, the colour by name and the date in ONE line (the frame's "Highlight · Yellow · today, 21:30"); the author comes last and only when there is one (cycle 64)
            val line = fullLine()
            assertEquals("one line of three parts: the type, the colour, the date ($line)", 3, line.split(" · ").size)
            assertTrue("the colour is named in it ($line)", line.contains("Yellow") || line.contains("Teal") || line.contains("Red") || line.contains("Blue") || line.contains("Green"))
            assertTrue("a mark made now says today ($line)", line.contains("today, "))
            assertEquals("no author", 0, compose.onAllNodesWithTextCount("Author"))
            assertEquals("not the zero date", 0, compose.onAllNodesWithTextCount("1970"))
            // a tap on nothing lets go of the selection
            tap(session, Offset(150f, 200f))
            compose.waitFor("SH-06 to go") { !compose.present(AnnotateTags.SHEET) }
        }
    }

    /** SH-06's one line: "Highlight · Yellow · today, 21:30". */
    private fun fullLine(): String =
        compose.onNodeWithTag(AnnotateTags.SHEET_TYPE).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }

    private fun typeShown(): String = fullLine().substringBefore(" · ")

    @Test fun deleteAsksNothingAndUndoBringsTheSameMarkBack() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            val id = marks(session, a.centre).first().id
            val objectBefore = marks(session, a.centre).first().objectNumber
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
            compose.waitFor("the mark to be deleted") { marks(session, a.centre).isEmpty() }
            assertFalse("no question was asked: SH-06 is gone and nothing else is open", compose.present(AnnotateTags.SHEET))
            compose.waitFor("Undo is offered") { !compose.onNodeWithTag(AnnotateTags.UNDO).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
            compose.onNodeWithTag(AnnotateTags.UNDO).performClick()
            compose.waitFor("the mark to come back") { marks(session, a.centre).isNotEmpty() }
            val back = marks(session, a.centre).first()
            assertEquals("the same annotation", id, back.id)
            assertEquals("the same object", objectBefore, back.objectNumber)
            val out = evidence("delete-and-undo")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
        }
    }

    @Test fun colourRecoloursTheSelectedMarkByNameAndTheSavedFilePasses() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            assertTrue("SH-06 names the colour in its one line (${fullLine()})", sheetNamesColour("Yellow"))
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the colours") { compose.present(AnnotateTags.colour("blue")) }
            compose.onNodeWithTag(AnnotateTags.colour("blue")).performClick()
            val blue = ToolPalette.markupColours.first { it.key == "blue" }.argb
            compose.waitFor("the mark to be blue") { marks(session, a.centre).firstOrNull()?.colorArgb == blue }
            compose.waitFor("SH-06 to say Blue") { sheetNamesColour("Blue") }
            val out = evidence("recoloured")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
        }
    }

    private fun nodeText(tag: String): String =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }

    /**
     * **Annotate mode's top bar** (cycle 71, the lead's decisions): the title is "Annotate" in place of the file name; the second line is the save status line: on a Compact window the status alone ("No changes", then
     * "1 change, not saved yet"), in a window with the rail the tool and its colour first ("Highlight · Yellow · 1 change, not saved yet"). Checked on pdf-phone (Compact) and pdf-fold (open: the rail).
     */
    @Test fun theTopBarOfAnnotateModeSaysAnnotateAndTheSaveStatusWithTheToolWhereTheRailIs() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            assertEquals("the title is Annotate, not the file name", "Annotate", nodeText(NavigationTags.TOP_BAR_NAME))
            val withRail = compose.present(AnnotateTags.RAIL)
            choose(ToolKind.Highlight)
            compose.waitFor("the status line, even with no changes") { compose.present(RecoveryTags.STATUS) }
            val before = nodeText(RecoveryTags.STATUS)
            saveScreenshot(if (withRail) "annotate-topbar-rail-no-changes" else "annotate-topbar-compact-no-changes")
            if (withRail) {
                assertTrue("with the rail the tool and its colour come first ($before)", before.startsWith("Highlight · ") && before.endsWith("No changes"))
            } else {
                assertEquals("on Compact the status alone", "No changes", before)
            }
            val a = compose.wordRect(session, "Cacak")
            val b = compose.wordRect(session, "Cuprija")
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the status to count the change") { nodeText(RecoveryTags.STATUS).contains("1 change, not saved yet") }
            val after = nodeText(RecoveryTags.STATUS)
            saveScreenshot(if (withRail) "annotate-topbar-rail-one-change" else "annotate-topbar-compact-one-change")
            if (withRail) assertTrue("tool, colour, status ($after)", after.startsWith("Highlight · ") && after.endsWith("· 1 change, not saved yet")) else assertEquals("1 change, not saved yet", after)
            assertEquals("still Annotate", "Annotate", nodeText(NavigationTags.TOP_BAR_NAME))
            assertFalse("no Save button in annotate mode's top bar (Undo, Redo and Done only; the person saves after Done)", compose.present(RecoveryTags.SAVE_BUTTON))
        }
    }

    /** SH-06's one line ("Highlight · Yellow · today, 21:30") names [colour] (the colour is its second part). */
    private fun sheetNamesColour(colour: String): Boolean =
        compose.onAllNodes(androidx.compose.ui.test.hasTestTag(AnnotateTags.SHEET_TYPE)).fetchSemanticsNodes().any { n ->
            n.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }.split(" · ").getOrNull(1) == colour
        }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size

    @Test fun anInkMarkMovesAndResizesWithTheDragAndATextMarkShowsNoHandles() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val id = AnnotationId("fm-ink-test")
            compose.blockingWithClock {
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(200f, 20f), InkPoint(240f, 50f), InkPoint(280f, 20f))), 0xFF000000.toInt(), 3f, 1f, id))
            }
            enterAnnotateMode()
            val info = compose.blockingWithClock { session.annotation(id) }!!
            assertTrue("ink can move", info.movable)
            // the engine finds ink where its stroke is, not anywhere in its box: the lowest point of the V
            val centre = Offset(240f, 50f)
            tap(session, centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            // a drag from the body moves it
            drag(session, centre, Offset(centre.x - 30f, centre.y + 40f))
            compose.waitFor("the ink to move") { compose.blockingWithClock { session.annotation(id) }!!.bounds.left < info.bounds.left - 20f }
            val moved = compose.blockingWithClock { session.annotation(id) }!!
            assertEquals("it moved by what the finger moved", info.bounds.left - 30f, moved.bounds.left, 6f)
            assertEquals(info.bounds.top + 40f, moved.bounds.top, 6f)
            assertEquals("its size did not change", info.bounds.width, moved.bounds.width, 1f)
            // a drag from the lower right corner resizes it
            val corner = Offset(moved.bounds.right, moved.bounds.bottom)
            drag(session, corner, Offset(corner.x + 20f, corner.y + 15f))
            compose.waitFor("the ink to grow") { compose.blockingWithClock { session.annotation(id) }!!.bounds.width > moved.bounds.width + 10f }
            val grown = compose.blockingWithClock { session.annotation(id) }!!
            assertEquals("it grew by what the finger moved", moved.bounds.width + 20f, grown.bounds.width, 6f)
            assertEquals("the upper left corner stayed", moved.bounds.left, grown.bounds.left, 2f)
            val out = evidence("ink-moved-resized")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
            // Undo takes the resize back, then the move
            compose.onNodeWithTag(AnnotateTags.UNDO).performClick()
            compose.waitFor("the resize to be undone") { compose.blockingWithClock { session.annotation(id) }!!.bounds.width < grown.bounds.width - 10f }
        }
    }

    @Test fun anAnnotationOfAnotherAppCanBeSelectedAndDeletedAndUndone() {
        val file = File(context.cacheDir, "annotate-other-app").also { it.deleteRecursively(); it.mkdirs() }
        val original = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(context, com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.ANNOTATED, file)
        compose.withOpenDocument(context, original.readBytes()) { session ->
            enterAnnotateMode()
            val controller = annotateController(session)
            // find one of the other app's annotations on page 1: the engine lists what lies at a point; scan a grid of the page
            val size = compose.blockingWithClock { session.pageSize(0) }
            var found: AnnotationInfo? = null
            var y = 10f
            while (found == null && y < size.heightPt) {
                var x = 10f
                while (found == null && x < size.widthPt) {
                    found = compose.blockingWithClock { session.annotationsAt(0, x, y) }.firstOrNull { it.kind == AnnotationKind.Other } // the sticky note (about x 480-498): the Colour check below is then really reached
                    x += 20f
                }
                y += 20f
            }
            assertNotNull("the fixture has an annotation on page 1", found)
            val target = found!!
            val at = Offset((target.bounds.left + target.bounds.right) / 2f, (target.bounds.top + target.bounds.bottom) / 2f)
            compose.goToPage(session, 0)
            tap(session, at)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            assertEquals(target.id, controller.selected.value?.id)
            run {
                assertEquals("the mark is another app's (the fixture's sticky note), so its Colour is checked", AnnotationKind.Other, target.kind)
                assertEquals("Colour is unavailable and speaks why", "The colour of a mark made in another app cannot be changed here.", compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
                assertTrue("Colour of another app's mark is marked unavailable", compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.StateDescription))
                compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
                compose.waitFor("the reason") { compose.onAllNodesWithTextCount("The colour of a mark made in another app cannot be changed here.") > 0 }
            }
            compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
            compose.waitFor("the delete") { compose.blockingWithClock { session.annotation(target.id) } == null }
            compose.onNodeWithTag(AnnotateTags.UNDO).performClick()
            compose.waitFor("the undo") { compose.blockingWithClock { session.annotation(target.id) } != null }
            assertEquals("the same object", target.objectNumber, compose.blockingWithClock { session.annotation(target.id) }!!.objectNumber)
        }
    }

    // ---------------------------------------------------------------- SH-07: the three rows

    private fun longPressOn(session: DocumentSession, word: String) {
        val at = compose.wordRect(session, word).centre
        compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(compose.pointInPageBox(session, 0, at.x, at.y)) }
    }

    @Test fun underlineStrikeOutAndSquigglyOfTheSelectionMenuEachMarkTheSelectedText() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val selection = selectionOf(session)
            val kinds = listOf(SelectionActionId.Underline to AnnotationKind.Underline, SelectionActionId.StrikeOut to AnnotationKind.StrikeOut, SelectionActionId.Squiggly to AnnotationKind.Squiggly)
            val word = compose.wordRect(session, "Cuprija")
            for ((row, kind) in kinds) {
                longPressOn(session, "Cuprija")
                compose.waitFor("the selection") { selection.selection != null }
                compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
                compose.onNodeWithTag(SelectionTags.action(row)).performClick()
                compose.waitFor("the $kind") { marks(session, word.centre).any { it.kind == kind } }
                compose.waitFor("the menu to close") { !compose.present(SelectionTags.MENU) }
                val mark = marks(session, word.centre).first { it.kind == kind }
                assertEquals("the mark is over the word", word.centre.x, (mark.bounds.left + mark.bounds.right) / 2f, 6f)
            }
            val out = evidence("sh07-rows")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
        }
    }

    // ---------------------------------------------------------------- the order in which a touch is offered

    @Test fun aTapOnAnAnnotationSelectsItBeforeASearchMarkTakesTheTap() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val search = searchOf(session)
            enterAnnotateMode()
            val word = compose.wordRect(session, "Cuprija")
            choose(ToolKind.Highlight)
            drag(session, Offset(word.left + 1f, word.centre.y), Offset(word.right - 1f, word.centre.y))
            compose.waitFor("the mark") { marks(session, word.centre).isNotEmpty() }
            choose(ToolKind.Select)
            // the search is run without opening S-04 (its soft keyboard would take the room of the page on a phone, and annotate mode's top bar has no way into S-04): its marks are drawn all the same
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                search.model.accepting = true
                search.model.setQuery("Cuprija")
                search.model.submit()
            }
            compose.waitFor("a search mark on the word") { search.model.state.hits.isNotEmpty() }
            settlePage()
            tap(session, word.centre)
            compose.waitFor("the annotation to be selected") { compose.present(AnnotateTags.SHEET) }
            assertEquals("Highlight", typeShown())
        }
    }

    /**
     * A selected annotation (SH-06) and selected text (SH-07) never stand together: both dock at the bottom and would lie over each other (a real drag at the edge of one reached the other's controls and
     * struck out text). Selecting text lets go of the annotation; selecting an annotation lets go of the text. (The order in which a touch is offered to an annotation's handles and to the text's
     * handles is `TouchRouterTest`'s.) After it a markup tool still marks.
     */
    @Test fun aSelectedAnnotationAndSelectedTextExcludeEachOtherAndAMarkupToolAfterwardsStillMarks() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val id = AnnotationId("fm-ink-order")
            compose.blockingWithClock {
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(40f, 220f), InkPoint(80f, 250f), InkPoint(120f, 220f))), 0xFF000000.toInt(), 3f, 1f, id))
            }
            enterAnnotateMode()
            val selection = selectionOf(session)
            tap(session, Offset(80f, 250f)) // on the stroke: its lowest point
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { selection.selectAllOnPage(0) }
            compose.waitFor("the text to be selected") { selection.selection != null }
            compose.waitFor("SH-06 to go: the text has the bottom of the screen") { !compose.present(AnnotateTags.SHEET) }
            assertNull("the annotation was let go", annotateController(session).selected.value)
            // and the other way: selecting the annotation lets go of the text. (Not by a tap on the stroke: with the text selected, SH-07's menu docks at the bottom of the window and a tap there is the menu's.)
            compose.blockingWithClock { annotateController(session).tapAt(0, 80f, 250f) }
            compose.waitFor("SH-06 again") { compose.present(AnnotateTags.SHEET) }
            compose.waitFor("the text to be let go") { selection.selection == null }
            // a markup tool still marks
            choose(ToolKind.Underline)
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the underline") { marks(session, a.centre).any { it.kind == AnnotationKind.Underline } }
        }
    }
    @Test fun theToolsAreInTheFixedOrderOfTheToolRowAndOfTalkBack() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val order = listOf(ToolKind.Select, ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen, ToolKind.Eraser)
            val boxes = order.map { compose.onNodeWithTag(AnnotateTags.tool(it)).fetchSemanticsNode() }
            // the traversal order of the semantics is the layout order: left to right, row by row
            val ordered = boxes.sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            assertEquals("the tools stand in the fixed order", boxes.map { it.id }, ordered.map { it.id })
            val spoken = boxes.map { it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString() }
            assertEquals(listOf("Select", "Highlight", "Underline", "Strike-out", "Squiggly", "Pen", "Highlighter pen", "Eraser"), spoken)
            assertNotEquals(boxes[0].id, boxes[1].id)
        }
    }

    // ---------------------------------------------------------------- accessibility

    @Test fun theAccessibilityChecksPassOnTheToolRowAndOnSH06() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            compose.checkAccessibility()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            compose.checkAccessibility()
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the colours") { compose.present(AnnotateTags.colour("blue")) }
            compose.checkAccessibility()
            assertEveryColourIsAWholeTarget("the markup colours", ToolPalette.markupColours.map { it.key })
            // the Pen's own colours (a Pen stroke): the same row, the same targets (narrow-360, finding B)
            compose.onNodeWithTag(AnnotateTags.SHEET_CLOSE).performClick()
            compose.waitFor("SH-06 to close") { !compose.present(AnnotateTags.SHEET) }
            choose(ToolKind.Pen)
            val c = startOfSecondLine(session)
            val d = endOfSecondLine(session)
            val below = c.bottom + (c.bottom - c.top) * 1.5f
            drag(session, Offset(c.left, below), Offset(d.right, below))
            compose.waitFor("the Pen stroke") { marks(session, Offset((c.left + d.right) / 2f, below)).any { it.kind == AnnotationKind.Ink } }
            choose(ToolKind.Select)
            tap(session, Offset((c.left + d.right) / 2f, below))
            compose.waitFor("SH-06 for the stroke") { compose.present(AnnotateTags.SHEET) }
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the Pen's colours") { compose.present(AnnotateTags.colour("black")) }
            compose.checkAccessibility()
            assertEveryColourIsAWholeTarget("the Pen's colours", ToolPalette.penColours.map { it.key })
        }
    }

    /**
     * SH-06's colours (narrow-360, finding B): each is a touch target at least 48 dp wide and high, and no two share any of it. At 360 dp the eight side by side were 41 dp apart, so the middle six had
     * 41 dp of touch each; they now go in two rows of four when the card is under 384 dp inside.
     */
    private fun assertEveryColourIsAWholeTarget(which: String, keys: List<String>) {
        val min = 48f * context.resources.displayMetrics.density - 1f
        val bounds = keys.map { key -> key to compose.onNodeWithTag(AnnotateTags.colour(key)).fetchSemanticsNode().boundsInRoot }
        for ((key, r) in bounds) assertTrue("$which: $key is a target of ${r.width} x ${r.height} px, under 48 dp ($min px) ($bounds)", r.width >= min && r.height >= min)
        for (i in bounds.indices) for (j in i + 1 until bounds.size) {
            val (k1, r1) = bounds[i]
            val (k2, r2) = bounds[j]
            val overlap = minOf(r1.right, r2.right) - maxOf(r1.left, r2.left) > 1f && minOf(r1.bottom, r2.bottom) - maxOf(r1.top, r2.top) > 1f
            assertFalse("$which: $k1 $r1 and $k2 $r2 share their touch area", overlap)
        }
        val sheet = compose.onNodeWithTag(AnnotateTags.SHEET).fetchSemanticsNode().boundsInRoot
        for ((key, r) in bounds) assertTrue("$which: $key $r is inside SH-06 $sheet", r.left >= sheet.left - 1f && r.right <= sheet.right + 1f)
    }

    // ---------------------------------------------------------------- spec cycle 58: a drawing or marking tool clears the selection; SH-06's card keeps clear of the knobs

    /**
     * **F-31, cycle 58 (the lead's decision): choosing a drawing or marking tool clears the text selection and closes SH-07**, so no handle is shown that cannot be dragged (with such a tool a one-finger drag
     * draws or marks). For each of the seven tools (Pen, Highlighter pen, Eraser, Highlight, Underline, Strike-out, Squiggly): a word is selected with a real long press, SH-07 shows, the tool is chosen; the
     * selection and the card are gone. Choosing the Select tool afterwards does not bring them back.
     */
    @Test fun choosingADrawingOrMarkingToolClearsTheTextSelectionAndClosesSH07AndSelectDoesNotBringItBack() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val selection = selectionOf(session)
            enterAnnotateMode()
            for (tool in listOf(ToolKind.Pen, ToolKind.HighlighterPen, ToolKind.Eraser, ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly)) {
                choose(ToolKind.Select)
                longPressOn(session, "Cuprija")
                compose.waitFor("a word to be selected (before $tool)") { selection.selection != null }
                compose.waitFor("SH-07 to show (before $tool)") { compose.present(SelectionTags.MENU) }
                choose(tool)
                compose.waitFor("the selection to be cleared by $tool (no handle)") { selection.selection == null }
                compose.waitFor("SH-07 to close with $tool") { !compose.present(SelectionTags.MENU) }
                assertFalse("no selection is active with $tool", selection.active)
                choose(ToolKind.Select)
                Thread.sleep(600)
                compose.waitForIdle()
                assertNull("Select does not bring the selection back", selection.selection)
                assertFalse("nor SH-07", compose.present(SelectionTags.MENU))
            }
        }
    }

    /**
     * **SH-06's card keeps clear of the selected annotation's corner knobs, by the same placement function as SH-07** (docked at the bottom edge; at the top one when a knob lies there; or between the knobs).
     * An ink mark is put at several heights of the first page; each is selected by a tap; every knob that is on the screen is at least the clearance (44 dp) from the card, wherever the card is. At the lowest
     * heights the knobs lie in the bottom edge's place, so the card must have moved away from it at least once.
     */
    @Test fun theSelectedAnnotationsCardKeepsClearOfItsKnobs() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            settlePage()
            val controller = annotateController(session)
            val density = context.resources.displayMetrics.density
            val clearance = 44f * density
            var moved = false
            for ((n, y) in listOf(120f, 220f, 280f, 320f, 350f).withIndex()) {
                val id = AnnotationId("fm-card-ink-$n")
                compose.blockingWithClock {
                    session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(100f, y), InkPoint(160f, y + 20f), InkPoint(220f, y))), 0xFF000000.toInt(), 3f, 1f, id))
                }
                val info = compose.blockingWithClock { controller.tapAt(0, 160f, y + 20f) }
                assertNotNull("the ink mark at $y is selected", info)
                compose.waitFor("SH-06 for the mark at $y") { compose.present(AnnotateTags.SHEET) }
                Thread.sleep(800)
                compose.waitForIdle()
                val b = info!!.bounds
                val card = compose.onNodeWithTag(AnnotateTags.SHEET).fetchSemanticsNode()
                val cardTop = card.positionOnScreen.y
                val cardBottom = cardTop + card.size.height
                val knobYs = listOf(b.left to b.top, b.right to b.top, b.left to b.bottom, b.right to b.bottom).map { (x, py) -> compose.screenPointOf(session, 0, x, py).y }
                val rootHeight = compose.onRoot().fetchSemanticsNode().size.height
                val onScreen = knobYs.filter { it > 0f && it < rootHeight }
                for (k in onScreen) assertTrue("the card ($cardTop..$cardBottom) is at least ${clearance.toInt()} px from the knob at $k (mark at $y pt, knobs $knobYs)", k < cardTop - clearance + 1f || k > cardBottom + clearance - 1f)
                if (cardTop < rootHeight / 3f) moved = true
                saveScreenshot("sh06-card-clear-of-knobs-$n")
                controller.deselect()
                compose.waitFor("SH-06 to close") { !compose.present(AnnotateTags.SHEET) }
            }
            assertTrue("with the knobs low on the page the card left the bottom edge at least once", moved)
        }
    }

    // ---------------------------------------------------------------- fix round 1 (the lead's tk-77a81c26714b, cycle 64)

    /**
     * The mark's date and author (the reviewer's MIN-2; cycle 64 round 2): a mark the app makes has the date of the moment (`/CreationDate` and `/M`) and no author; SH-06 shows the date (not 1 January 1970), has no
     * author line and no Thickness; a recolour moves the modification date; and the saved file has both dates and no `/T`.
     */
    @Test fun aMarkTheAppMakesHasTheDateOfTheMomentAndNoAuthorAndSH06ShowsTheDateAndNoAuthorLineAndNoThicknessAndTheSavedFileHasTheDatesAndNoT() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            val startedAt = System.currentTimeMillis()
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            val made = marks(session, a.centre).first()
            assertNull("the app writes no author", made.author)
            val date = made.dateMillis
            assertNotNull("the mark has a date", date)
            assertTrue("and it is the date of the moment (now ${System.currentTimeMillis()}, made $date, drag began $startedAt)", date!! in (startedAt - 120_000L)..(System.currentTimeMillis() + 120_000L))
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            assertEquals("no author line for a mark Foldmark made", 0, compose.onAllNodesWithTextCount("Author"))
            assertEquals("no Thickness in SH-06 (cycle 64)", 0, compose.onAllNodesWithTextCount("Thickness"))
            val dateLine = fullLine()
            assertTrue("the line has a real date, not the zero date: $dateLine", dateLine.contains("today, ") && !dateLine.contains("1970"))
            // a recolour changes the modification date (the creation date stays)
            Thread.sleep(1_100) // a PDF date has a second's resolution
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the colours") { compose.present(AnnotateTags.colour("blue")) }
            compose.onNodeWithTag(AnnotateTags.colour("blue")).performClick()
            val blue = ToolPalette.markupColours.first { it.key == "blue" }.argb
            compose.waitFor("the mark to be blue") { marks(session, a.centre).firstOrNull()?.colorArgb == blue }
            val recoloured = marks(session, a.centre).first().dateMillis
            assertTrue("the modification date moved with the recolour ($date -> $recoloured)", recoloured != null && recoloured > date)
            val out = evidence("dates")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
            val text = String(out.readBytes(), Charsets.ISO_8859_1)
            assertTrue("the saved file has /CreationDate", Regex("/CreationDate\\s*\\(D:").containsMatchIn(text))
            assertTrue("and /M", Regex("/M\\s*\\(D:").containsMatchIn(text))
            assertFalse("and no author, /T", Regex("/T\\s*[(<]").containsMatchIn(text))
        }
    }

    /**
     * F-43's second acceptance line, the other half of the test above: with "Šabac Studio" in the setting "Author name for annotations", a mark the app makes has that author (`/T` in the saved file, read back
     * by the engine), and SH-06 shows the author at the end of its one line ("Highlight · Yellow · today, 21:30 · Šabac Studio"). The name goes to the engine the way Settings sends it; the engine is also told directly so the drag that follows cannot be earlier.
     */
    @Test fun withAnAuthorNameInSettingsAMarkHasThatAuthorAndSH06ShowsTheAuthorLineAndTheSavedFileHasItInT() {
        app().settings.setAuthorName("Šabac Studio")
        compose.blockingWithClock { app().engine.setAuthorName("Šabac Studio") }
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            assertEquals("the engine reads the author back", "Šabac Studio", marks(session, a.centre).first().author)
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            // SH-06 is one line now ("Highlight · Yellow · today, 21:30"): the author comes last, and only when there is one
            val line = fullLine()
            assertTrue("SH-06 shows the author at the end of its line: $line", line.endsWith(" · Šabac Studio"))
            val out = evidence("author-shown")
            assertTrue(compose.blockingWithClock { session.writeNewVersion(out) }.write.reopenedOk)
            assertTrue("the saved file has the author in /T", Regex("/T\\s*<feff", RegexOption.IGNORE_CASE).containsMatchIn(String(out.readBytes(), Charsets.ISO_8859_1)))
        }
    }

    /** SH-06's Delete says "Mark deleted" with Undo (cycle 64), as well as the top bar's Undo; the message's Undo brings the same mark back and the message goes. */
    @Test fun deleteShowsMarkDeletedWithAnUndoThatBringsTheMarkBack() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            val id = marks(session, a.centre).first().id
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
            compose.waitFor("the message Mark deleted") { compose.present(AnnotateTags.NOTICE) && compose.onAllNodesWithTextCount("Mark deleted") > 0 }
            compose.onNodeWithTag(AnnotateTags.NOTICE_UNDO).performClick()
            compose.waitFor("the mark to come back") { marks(session, a.centre).any { it.id == id } }
            compose.waitFor("the message to go") { !compose.present(AnnotateTags.NOTICE) }
        }
    }

    /** The colours SH-06 names and offers for an ink mark (the architect's MIN-9): a Pen stroke from the Pen's list, a Highlighter-pen stroke (an opacity under 1) from the markup list. */
    @Test fun aHighlighterPenStrokeIsNamedAndRecolouredFromTheMarkupColoursAndAPenStrokeFromThePensColours() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val pen = AnnotationId("fm-ink-pen-colours")
            val highlighter = AnnotationId("fm-ink-highlighter-colours")
            compose.blockingWithClock {
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(40f, 220f), InkPoint(80f, 250f), InkPoint(120f, 220f))), 0xFF000000.toInt(), 3f, 1f, pen))
                session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(160f, 300f), InkPoint(200f, 330f), InkPoint(240f, 300f))), ToolPalette.markupColours.first { it.key == "yellow" }.argb, 12f, 0.5f, highlighter))
            }
            enterAnnotateMode()
            val controller = annotateController(session)
            compose.blockingWithClock { controller.tapAt(0, 80f, 250f) }
            compose.waitFor("SH-06 for the Pen stroke") { compose.present(AnnotateTags.SHEET) }
            compose.waitFor("the Pen stroke named Black") { sheetNamesColour("Black") }
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the Pen's colours") { compose.present(AnnotateTags.colour("grey")) }
            controller.deselect()
            compose.waitFor("SH-06 to close") { !compose.present(AnnotateTags.SHEET) }
            compose.blockingWithClock { controller.tapAt(0, 200f, 330f) }
            compose.waitFor("SH-06 for the Highlighter-pen stroke") { compose.present(AnnotateTags.SHEET) }
            compose.waitFor("the Highlighter-pen stroke named Yellow") { sheetNamesColour("Yellow") }
            compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
            compose.waitFor("the markup colours") { compose.present(AnnotateTags.colour("yellow")) }
            assertFalse("not the Pen's grey", compose.present(AnnotateTags.colour("grey")))
        }
    }

    /** The Options button of a tool that has none (Select, the Eraser): a tap shows "This tool has no options" (cycle 64), the button is spoken "Options for Select". */
    @Test fun optionsOfSelectAndTheEraserIsUnavailableAndATapSaysWhyAndOptionsOfAMarkupToolOpensTheOptions() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            for (tool in listOf(ToolKind.Select, ToolKind.Eraser)) {
                choose(tool)
                val config = compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config
                assertEquals("This tool has no options", config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
                compose.onNodeWithTag(AnnotateTags.OPTIONS).performClick()
                compose.waitFor("the reason for $tool") { compose.present(AnnotateTags.NOTICE) && compose.onAllNodesWithTextCount("This tool has no options") > 0 }
                annotateController(session).clearNotice()
            }
            choose(ToolKind.Highlight)
            assertFalse("Highlight has options", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.StateDescription))
        }
    }

    /**
     * The keyboard shortcuts P (Pen) and E (Eraser) (07; the architect's NIT-1), with real key events: they choose the tool in annotate mode, and **a shortcut is the reader's choice**, so choosing the Pen with P
     * lets go of the text selection and closes SH-07 (cycle 64: the tool row, the rail or a shortcut).
     */
    @Test fun thePAndEKeysChooseThePenAndTheEraserAndAShortcutClearsTheTextSelection() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val selection = selectionOf(session)
            enterAnnotateMode()
            RealTouch.shell("input keyevent KEYCODE_P")
            compose.waitFor("the Pen to be chosen by P") { app().activeTool.tool == ToolKind.Pen }
            RealTouch.shell("input keyevent KEYCODE_E")
            compose.waitFor("the Eraser to be chosen by E") { app().activeTool.tool == ToolKind.Eraser }
            RealTouch.shell("input keyevent KEYCODE_V")
            compose.waitFor("Select to be chosen by V") { app().activeTool.tool == ToolKind.Select }
            longPressOn(session, "Cuprija")
            compose.waitFor("a word to be selected") { selection.selection != null }
            compose.waitFor("SH-07 to show") { compose.present(SelectionTags.MENU) }
            RealTouch.shell("input keyevent KEYCODE_P")
            compose.waitFor("the Pen to be chosen by P") { app().activeTool.tool == ToolKind.Pen }
            compose.waitFor("the selection to be cleared by the shortcut") { selection.selection == null }
            compose.waitFor("SH-07 to close") { !compose.present(SelectionTags.MENU) }
        }
    }

    /**
     * **A tap aimed at a point of the page is injected where the page has that point** (tk-436aa8663cef): the helpers of `SearchSelectSupport` took the page's box on the screen for the page's own width, but the box is the room the
     * page area gives (`constraints.maxWidth`) and the page is `pageW` wide: on an open fold, or with the rail of annotate mode beside the page, the two differ, the scale was too large and a tap aimed at y = 33 pt landed at 55 or 67 pt
     * (on a text line only by luck). The point is compared with the one the app itself works out (`ViewerState.pointInRoot`, what the selection's card is placed by), on the plain page and in annotate mode.
     */
    @Test fun aTapAimedAtAPointOfThePageIsInjectedWhereThePageHasThatPoint() {
        compose.withOpenDocument(context, twoLines()) { session ->
            settlePage()
            assertAimIsTrue(session, "the plain page")
            enterAnnotateMode()
            assertAimIsTrue(session, "annotate mode (the bar or the rail beside the page)")
        }
    }

    /**
     * **A tap aimed at a word lands on that word as the app itself sees it** (tk-436aa8663cef): the tap is injected the way the tests do it, and the app's own log of the touch (`FOLDMARK-ANNOTATE: touch page 0 at x,y`, the point
     * of the page in PDF points that its overlay works out) is read back. Run in the three states the reading-mode test goes through: the plain page, annotate mode, and reading mode after Done.
     */
    @Test fun aTapAimedAtAWordIsSeenByTheAppAtThatWordOnThePlainPage() {
        compose.withOpenDocument(context, twoLines()) { session ->
            settlePage()
            assertTrue("the app saw the tap elsewhere than aimed", assertTheAppSeesTheTap(session, "the plain page") == null)
        }
    }

    /** The same, when Contents opens and closes beside the pages (a window with room for a side panel: the page area changes width each time; on a phone Contents is a sheet and the pages do not move). */
    @Test fun aTapAimedAtAWordIsSeenByTheAppAtThatWordWhileContentsOpensAndClosesBesideThePages() {
        val c = context.resources.configuration
        org.junit.Assume.assumeTrue("a side panel (a window 600 dp wide and 480 dp high)", c.screenWidthDp >= 600 && c.screenHeightDp >= 480)
        compose.withOpenDocument(context, twoLines()) { session ->
            settlePage()
            val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
            InstrumentationRegistry.getInstrumentation().runOnMainSync { viewer.contentsOpen = true }
            compose.waitFor("the side panel") { compose.present(ContentsTags.PANEL) }
            settlePage()
            assertTrue("the app saw the tap elsewhere than aimed", assertTheAppSeesTheTap(session, "Contents open beside the pages") == null)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { viewer.contentsOpen = false }
            compose.waitFor("the side panel to close") { !compose.present(ContentsTags.PANEL) }
            // the page is wider again and taller (1728 -> 2152 px on the open fold) and the reader keeps the place of the middle of what is shown, so the first line may now be above the list: bring it back
            compose.goToPage(session, 0)
            settlePage()
            assertTrue("the app saw the tap elsewhere than aimed", assertTheAppSeesTheTap(session, "Contents closed again") == null)
        }
    }

    @Test fun aTapAimedAtAWordIsSeenByTheAppAtThatWordInAnnotateMode() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            assertTrue("the app saw the tap elsewhere than aimed", assertTheAppSeesTheTap(session, "annotate mode") == null)
        }
    }

    @Test fun aTapAimedAtAWordIsSeenByTheAppAtThatWordInReadingModeAfterDone() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.onNodeWithTag(AnnotateTags.DONE).performClick()
            compose.waitFor("reading mode") { compose.readingBarShown() }
            settlePage()
            assertTrue("the app saw the tap elsewhere than aimed", assertTheAppSeesTheTap(session, "reading mode after Done") == null)
            // F-43 (cycle marks-in-reading): the word it taps lies in the highlight made above, so in reading mode the tap now selects the mark (the new order of a tap: a link, a mark, the bars)
            compose.waitFor("the tapped mark to be selected, in reading mode") { annotateController(session).selected.value != null && compose.present(AnnotateTags.SHEET) }
            assertFalse(annotateController(session).active.value)
        }
    }

    /** The app's last logged touch of page 1, with the time it was logged (so that two touches at the same point still differ), or null. */
    private fun lastAppTouch(): Pair<String, Pair<Float, Float>>? {
        val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "epoch", "-t", "60", "-s", "FOLDMARK-ANNOTATE:I"))
        val text = process.inputStream.bufferedReader().readText()
        val last = Regex("^\\s*(\\d+\\.\\d+).*touch page 0 at (\\d+),(\\d+) ", RegexOption.MULTILINE).findAll(text).lastOrNull() ?: return null
        return last.groupValues[1] to (last.groupValues[2].toFloat() to last.groupValues[3].toFloat())
    }

    private fun assertTheAppSeesTheTap(session: DocumentSession, where: String): String? {
        val at = firstLine(session).centre
        val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
        fun seen(which: String, inject: () -> Unit): Pair<Float, Float> {
            val before = lastAppTouch()?.first
            inject()
            try {
                compose.waitFor("the app to log the touch ($where, $which)") { lastAppTouch()?.first.let { it != null && it != before } }
            } catch (e: AssertionError) {
                // what the screen and the app's own mapping say at the moment the touch was lost (tk-436aa8663cef)
                val n = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
                saveScreenshot("aim-lost-" + where.replace(' ', '-') + "-" + which.replace(' ', '-'))
                throw AssertionError("${e.message}; the page node is at ${n.positionInRoot} (bounds ${n.boundsInRoot}), the app puts ($at) at ${viewer.pointInRoot(0, at.x, at.y)}, the list begins at ${viewer.listOriginInRoot}", e)
            }
            return lastAppTouch()!!.second.also { compose.waitForIdle(); settlePage() }
        }
        val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
        val onNode = seen("injected on the page node") { tap(session, at) }
        val node2 = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
        val root = viewer.pointInRoot(0, at.x, at.y)!!
        val atRoot = seen("injected at the root point") { compose.onRoot().performTouchInput { click(root) } }
        android.util.Log.i("FOLDMARK-AIM", "$where: aimed at (${at.x.toInt()}, ${at.y.toInt()}) pt; injected on the page node: the app saw (${onNode.first.toInt()}, ${onNode.second.toInt()}); injected at the root point $root: the app saw (${atRoot.first.toInt()}, ${atRoot.second.toInt()}); the page node is at ${node.positionInRoot} (bounds ${node.boundsInRoot}) size ${node.size}, after the first tap at ${node2.positionInRoot} (bounds ${node2.boundsInRoot})")
        fun off(saw: Pair<Float, Float>) = kotlin.math.abs(at.x - saw.first) > 2f || kotlin.math.abs(at.y - saw.second) > 2f
        val said = listOfNotNull(
            if (off(atRoot)) "injected at the root point, the app saw (${atRoot.first}, ${atRoot.second}) pt" else null,
            if (off(onNode)) "injected on the page node, the app saw (${onNode.first}, ${onNode.second}) pt" else null,
        )
        return if (said.isEmpty()) null else "$where: aimed at (${at.x}, ${at.y}) pt: ${said.joinToString("; ")}"
    }

    private fun assertAimIsTrue(session: DocumentSession, where: String) {
        val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
        val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
        val pageWidthPt = compose.blockingWithClock { session.pageSize(0) }.widthPt
        val pageScale = (viewer.pointInRoot(0, pageWidthPt, 0f)!!.x - viewer.pointInRoot(0, 0f, 0f)!!.x) / pageWidthPt
        android.util.Log.i("FOLDMARK-AIM", "$where: the page box is ${node.size.width} px wide, the page's own scale is $pageScale px per pt (the box says ${node.size.width / pageWidthPt}); the box is at ${node.positionInRoot}")
        for ((x, y) in listOf(100f to 33f, 300f to 200f)) {
            val aimed = compose.pointInPageBox(session, 0, x, y)
            val real = viewer.pointInRoot(0, x, y)!! - node.positionInRoot
            assertEquals("$where: x of the point ($x, $y) pt (the page box is ${node.size.width} px wide)", real.x, aimed.x, 1.5f)
            assertEquals("$where: y of the point ($x, $y) pt (the page box is ${node.size.width} px wide)", real.y, aimed.y, 1.5f)
        }
    }

    /**
     * **F-43, cycle marks-in-reading** (this test's halves changed with it, round 2 NIT-2): in reading mode (S-02) a tap on a mark selects it and SH-06 shows, in reading mode, and the bars don't show or hide; a
     * long press on a word inside the mark selects the word (SH-07, not SH-06), and SH-07 offers "Change mark", which selects the mark with SH-06.
     */
    @Test fun inReadingModeATapOnAMarkSelectsItAndALongPressOffersChangeMark() {
        compose.withOpenDocument(context, twoLines()) { session ->
            enterAnnotateMode()
            val a = firstLine(session)
            val b = endOfFirstLine(session)
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            val mark = marks(session, a.centre).first()
            compose.onNodeWithTag(AnnotateTags.DONE).performClick()
            compose.waitFor("reading mode") { compose.readingBarShown() }
            settlePage()
            val barsBefore = compose.present(NavigationTags.TOP_BAR)
            tap(session, a.centre)
            compose.waitFor("SH-06 in reading mode") { compose.present(AnnotateTags.SHEET) }
            assertEquals("the mark is selected", mark.id, annotateController(session).selected.value?.id)
            assertFalse("still reading mode", annotateController(session).active.value)
            assertEquals("the bars did not show or hide", barsBefore, compose.present(NavigationTags.TOP_BAR))
            InstrumentationRegistry.getInstrumentation().runOnMainSync { annotateController(session).deselect() }
            compose.waitFor("the mark let go") { !compose.present(AnnotateTags.SHEET) }
            settlePage()
            val selection = selectionOf(session)
            longPressOn(session, "Cuprija")
            compose.waitFor("the word to be selected") { selection.selection != null }
            assertFalse("a long press selects the word, not the mark", compose.present(AnnotateTags.SHEET))
            compose.waitFor("SH-07's Change mark") { compose.present(com.tworabbitssoftware.foldmark.feature.search.SelectionTags.action(com.tworabbitssoftware.foldmark.core.model.SelectionActionId.ChangeMark)) }
            compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.search.SelectionTags.action(com.tworabbitssoftware.foldmark.core.model.SelectionActionId.ChangeMark)).performClick()
            compose.waitFor("SH-06 for the mark") { compose.present(AnnotateTags.SHEET) && annotateController(session).selected.value?.id == mark.id }
            assertNull("the text selection is cleared", selection.selection)
        }
    }

    /**
     * **The author's restriction** (04 S-03 "States"; F-04): the file forbids annotating ("modify annotations: not allowed"). The Document menu's Annotate row is there, unavailable, says why (a second line, and spoken),
     * and annotate mode is not entered.
     */
    @Test fun aFileTheAuthorRestrictedHasAnUnavailableAnnotateRowThatSaysWhyAndDoesNotEnterAnnotateMode() {
        val file = File(context.cacheDir, "annotate-restricted").also { it.deleteRecursively(); it.mkdirs() }
        val restricted = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(context, com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.OWNER_RESTRICTED, file)
        compose.withOpenDocument(context, restricted.readBytes()) { session ->
            val reason = "The author of this document does not allow changes to it"
            compose.waitFor("the engine to have said what the author allows") { annotateController(session).annotateAllowed.value == false }
            compose.openTheDocumentMenu()
            compose.waitFor("the Annotate row") { compose.present(ANNOTATE_ROW) }
            val row = compose.onNodeWithTag(ANNOTATE_ROW).fetchSemanticsNode()
            assertTrue("unavailable", row.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled))
            assertEquals("spoken as unavailable, with the author's reason", "Annotate, Unavailable. $reason", row.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString())
            assertTrue("the reason is shown on the row", compose.onAllNodesWithTextCount(reason) > 0)
            compose.onNodeWithTag(ANNOTATE_ROW).performClick()
            compose.waitForIdle()
            assertFalse("annotate mode was not entered", annotateController(session).active.value)
            assertFalse("and no tools are shown", toolsShown())
        }
    }

    /**
     * **Annotate is in the Document menu, not in the top bar** (the operator's change of 2026-12-09): the reading bar has no "Annotate" of its own; the menu's first row is Annotate, and it enters annotate mode and closes
     * the menu. It is read by a screen reader as "Annotate".
     */
    @Test fun annotateIsTheFirstRowOfTheDocumentMenuAndTheReadingBarHasNoAnnotateButton() {
        compose.withOpenDocument(context, com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf.build(pages = 2)) { session ->
            compose.waitFor("the reading bar") { compose.readingBarShown() }
            compose.waitFor("the engine to have said what the author allows") { annotateController(session).annotateAllowed.value == true }
            assertEquals("the reading bar has no Annotate", 0, compose.onAllNodesWithTextCount("Annotate"))
            menuPicture("menu-annotate-1-the-reading-bar")
            compose.openTheDocumentMenu()
            compose.waitFor("the Annotate row, usable") { compose.annotateRowUsable() }
            Thread.sleep(600) // the menu has stopped growing
            menuPicture("menu-annotate-2-the-menu")
            val rows = com.tworabbitssoftware.foldmark.feature.viewer.MenuTags.let { listOf(ANNOTATE_ROW, it.ZOOM_IN) + listOf("menu-row-SaveACopy", "menu-row-Share", "menu-row-Settings", "menu-row-Help").filter { tag -> compose.present(tag) } }
            val tops = rows.map { compose.onNodeWithTag(it).fetchSemanticsNode().positionOnScreen.y }
            assertTrue("Annotate is above every other row: $rows at $tops", tops.drop(1).all { it > tops.first() })
            compose.onNodeWithTag(ANNOTATE_ROW).performClick()
            compose.waitFor("annotate mode") { annotateController(session).active.value }
            compose.waitFor("the menu closed") { !compose.present(com.tworabbitssoftware.foldmark.feature.viewer.MenuTags.MENU) }
        }
    }

    /**
     * **The Document menu as a screen reader gets it** (the platform's accessibility tree, which is what TalkBack reads): the first thing in it that can be touched is "Annotate"; the Page colours choices are radio
     * buttons and the chosen one is selected; the announcement of the choice is a live region whose description says it, and there is **no text** saying it.
     */
    @Test fun theDocumentMenuAsTheAccessibilityTreeShowsItStartsWithAnnotateAndPageColoursIsAnnouncedWithoutAVisibleLine() {
        app().settings.setPageColors(com.tworabbitssoftware.foldmark.core.model.PageColors.Night)
        compose.withOpenDocument(context, com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf.build(pages = 2)) { session ->
            compose.waitFor("the engine to have said what the author allows") { annotateController(session).annotateAllowed.value == true }
            compose.openTheDocumentMenu()
            compose.waitFor("the Annotate row, usable") { compose.annotateRowUsable() }
            KeyboardProbe.ask(null) // makes the list of windows available to this test
            val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
            fun all(node: android.view.accessibility.AccessibilityNodeInfo, out: MutableList<android.view.accessibility.AccessibilityNodeInfo> = ArrayList()): List<android.view.accessibility.AccessibilityNodeInfo> {
                out += node
                for (i in 0 until node.childCount) node.getChild(i)?.let { all(it, out) }
                return out
            }
            val menu = automation.windows.mapNotNull { it.root }.map { all(it) }.firstOrNull { nodes -> nodes.any { it.contentDescription?.toString() == "Annotate" } }
            assertNotNull("the menu's window is in the accessibility tree", menu)
            // Compose gives each row several nodes (a touchable container, one with the words, the text, the role): what a reader meets first, in order, is the first node with words
            val withWords = menu!!.filter { it.contentDescription != null || it.text != null }
            val named = withWords.map { it.contentDescription?.toString() ?: it.text?.toString() }
            android.util.Log.i("FOLDMARK-MENU", "in the order a reader meets them: $named")
            assertEquals("the first thing a reader meets in the menu is Annotate", "Annotate", named.first())
            val annotate = menu.first { it.contentDescription?.toString() == "Annotate" }
            val annotateButton = menu.first { it.className.toString() == "android.widget.Button" && sameBounds(it, annotate) }
            assertTrue("Annotate is a button, and enabled", annotateButton.isEnabled)
            // what a reader says about a choice: Compose gives a radio button's "selected" as its state text ("Selected" / "Not selected"), on every node of that button; Android 11 and later have it (earlier ones read the role only)
            fun stateOf(choice: String): String? {
                val named = menu.first { it.contentDescription?.toString() == choice }
                return menu.filter { sameBounds(it, named) }.mapNotNull { if (android.os.Build.VERSION.SDK_INT >= 30) it.stateDescription?.toString() else null }.firstOrNull()
            }
            assertTrue("Night, Dim and Normal are radio buttons", listOf("Normal", "Dim", "Night").all { choice -> menu.any { it.className.toString() == "android.widget.RadioButton" && sameBounds(it, menu.first { n -> n.contentDescription?.toString() == choice }) } })
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                assertEquals("Night is read as selected", "Selected", stateOf("Night"))
                assertEquals("Normal is read as not selected", "Not selected", stateOf("Normal"))
            }
            val announcement = menu.first { it.contentDescription?.toString() == "Page colours: Night" }
            assertTrue("the announcement is a live region", announcement.liveRegion != android.view.View.ACCESSIBILITY_LIVE_REGION_NONE)
            assertTrue("and no text says the choice", menu.none { it.text?.toString()?.contains("Page colours:") == true })
        }
    }

    /** A picture of the screen, for the report. */
    private fun menuPicture(name: String) {
        val folder = File(context.getExternalFilesDir("evidence"), "menu-annotate").also { it.mkdirs() }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> File(folder, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) } }
    }

    private fun sameBounds(a: android.view.accessibility.AccessibilityNodeInfo, b: android.view.accessibility.AccessibilityNodeInfo): Boolean {
        val x = android.graphics.Rect().also { a.getBoundsInScreen(it) }
        val y = android.graphics.Rect().also { b.getBoundsInScreen(it) }
        return x == y
    }

    /** What the system's input does with a palm that rests while the Pen (chosen from the tool row) draws in annotate mode: one gesture of ONE device, as on a phone with a pen (the palm's pointer is cancelled by nobody on Android 10). */
    private class Pointer(val id: Int, val x: Float, val y: Float, val tool: Int)

    private var gestureDownTime = 0L

    private fun inject(action: Int, pointers: List<Pointer>, mixedSources: Boolean = false) {
        val props = pointers.map { p -> android.view.MotionEvent.PointerProperties().also { it.id = p.id; it.toolType = p.tool } }.toTypedArray()
        val coords = pointers.map { p -> android.view.MotionEvent.PointerCoords().also { it.x = p.x; it.y = p.y; it.pressure = 1f; it.size = 0.1f } }.toTypedArray()
        val stylusIn = pointers.any { it.tool == android.view.MotionEvent.TOOL_TYPE_STYLUS }
        // one device: every event of the gesture says stylus + touchscreen; the reviewer's probe said touchscreen alone until the stylus came (mixedSources)
        val source = if (!mixedSources || stylusIn) android.view.InputDevice.SOURCE_STYLUS or android.view.InputDevice.SOURCE_TOUCHSCREEN else android.view.InputDevice.SOURCE_TOUCHSCREEN
        val event = android.view.MotionEvent.obtain(gestureDownTime, android.os.SystemClock.uptimeMillis(), action, pointers.size, props, coords, 0, 0, 1f, 1f, 0, 0, source, 0)
        try {
            assertTrue("the system took the injected event", InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun palmThenPen(session: DocumentSession, mixedSources: Boolean): Triple<Float, Int, Int> {
        enterAnnotateMode()
        choose(ToolKind.Pen)
        Thread.sleep(600)
        val top0 = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y
        val palm0 = compose.screenPointOf(session, 0, 60f, 330f)
        val penFrom = compose.screenPointOf(session, 0, 60f, 250f)
        val penTo = compose.screenPointOf(session, 0, 240f, 250f)
        gestureDownTime = android.os.SystemClock.uptimeMillis()
        val finger = android.view.MotionEvent.TOOL_TYPE_FINGER
        val stylus = android.view.MotionEvent.TOOL_TYPE_STYLUS
        fun palm(i: Int) = Pointer(0, palm0.x + i * 3f, palm0.y - i * 6f, finger)
        fun pen(i: Int) = Pointer(1, penFrom.x + (penTo.x - penFrom.x) * i / 12f, penFrom.y, stylus)
        inject(android.view.MotionEvent.ACTION_DOWN, listOf(palm(0)), mixedSources)
        Thread.sleep(60)
        inject(android.view.MotionEvent.ACTION_POINTER_DOWN or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(palm(0), pen(0)), mixedSources)
        for (i in 1..12) { Thread.sleep(30); inject(android.view.MotionEvent.ACTION_MOVE, listOf(palm(i), pen(i)), mixedSources) }
        Thread.sleep(30)
        inject(android.view.MotionEvent.ACTION_POINTER_UP or (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(palm(12), pen(12)), mixedSources)
        Thread.sleep(60)
        inject(android.view.MotionEvent.ACTION_UP, listOf(palm(12)), mixedSources)
        Thread.sleep(1_200)
        compose.waitForIdle()
        val top1 = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y
        val inkOnPen = annotationsAt(session, Offset(150f, 250f)).count { it.kind == AnnotationKind.Ink }
        val inkOnPalm = annotationsAt(session, Offset(66f, 318f)).count { it.kind == AnnotationKind.Ink }
        return Triple(top1 - top0, inkOnPen, inkOnPalm)
    }

    /**
     * **Palm first, then the Pen, in annotate mode** (the reviewer's probe, check 3; item 15 of the fix round): a finger lands first and rests (and slides a little), the stylus joins and draws a line. As ONE device's gesture
     * (what a phone with a pen sends: every event is stylus + touchscreen) the stylus's stroke is saved, the palm draws nothing and the page does not scroll, on every phone including API 37.
     */
    @Test fun aPalmThatRestsFirstDoesNotStopThePensStrokeInAnnotateModeAndNothingScrolls() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val (moved, inkOnPen, inkOnPalm) = palmThenPen(session, mixedSources = false)
            // in annotate mode the status line is the second line of the top bar and was there before the stroke (cycle 71), and under 480 dp tall (no top bar) there is no status line at all: either way nothing comes in
            // after the stroke and the page does not move, not even by the height of a line
            assertEquals("the page did not scroll under the resting palm (it moved $moved px)", 0f, moved, 2f)
            assertEquals("the pen's stroke is saved", 1, inkOnPen)
            assertEquals("the palm drew nothing", 0, inkOnPalm)
        }
    }

    /**
     * The reviewer's own sequence: the same, but the finger's events say "touchscreen" and the stylus's "stylus + touchscreen" (two sources in one gesture, which no phone sends: Android 10 refuses it, and on API 37
     * the system may take them for two devices). Logged, not asserted: it says what the system does with an impossible stream.
     */
    @Test fun theReviewersMixedSourceSequenceIsLoggedForTheRecord() {
        compose.withOpenDocument(context, twoLines()) { session ->
            val result = runCatching { palmThenPen(session, mixedSources = true) }
            android.util.Log.i("FOLDMARK-E2E", "palm first with mixed sources in annotate mode (SDK ${android.os.Build.VERSION.SDK_INT}): $result")
        }
    }

    // ---------------------------------------------------------------- fix round 2 (the lead's tk-23654877bf07)

    /**
     * **A markup drag that the screen is rebuilt under** (a turn or a fold; F-40's acceptance line, the reviewer's MIN-1): the finger goes down, drags over "Cacak" and into "Cuprija", the Activity is rebuilt
     * (`scenario.recreate()`), the finger goes on and lifts: the text dragged over **up to the rebuild** is marked, **once**, and one Undo takes it back. (The new Activity sees no DOWN for the finger, so the lift
     * after the rebuild is nobody's: nothing is marked twice.) Before the fix the mark was made on the screen's own scope, which the rebuild ended while the engine was still being asked for the text.
     */
    @Test fun aMarkupDragThatTheScreenIsRebuiltUnderMarksTheWordsDraggedOverUpToTheRebuildOnceAndOneUndoTakesItBack() = rebuildUnderAMarkupDrag(android.view.MotionEvent.TOOL_TYPE_FINGER)

    @Test fun aMarkupDragWithAStylusThatTheScreenIsRebuiltUnderMarksTheWordsDraggedOverUpToTheRebuildOnceAndOneUndoTakesItBack() = rebuildUnderAMarkupDrag(android.view.MotionEvent.TOOL_TYPE_STYLUS)

    private fun rebuildUnderAMarkupDrag(pointerTool: Int) {
        val provider = DeviceProvider(context, "normal", twoLines())
        val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("the document to be open") { session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
            compose.waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            val a = firstLine(session)
            val second = compose.wordRect(session, "Cuprija")
            val last = endOfFirstLine(session)
            val y = a.centre.y
            // from the middle of the first word, not from the line's start: that is at the window's left edge, where a stylus down starts the system's back gesture, which cancels it (the diagnostic of turn 4: one move, then a cancel at once)
            val from = compose.screenPointOf(session, 0, compose.wordRect(session, "Cacak").centre.x, y)
            val mid = compose.screenPointOf(session, 0, second.centre.x, y)
            val end = compose.screenPointOf(session, 0, last.right - 1f, y)
            val finger = pointerTool
            gestureDownTime = android.os.SystemClock.uptimeMillis()
            inject(android.view.MotionEvent.ACTION_DOWN, listOf(Pointer(0, from.x, from.y, finger)))
            for (i in 1..8) { Thread.sleep(40); inject(android.view.MotionEvent.ACTION_MOVE, listOf(Pointer(0, from.x + (mid.x - from.x) * i / 8f, from.y, finger))) }
            Thread.sleep(200)
            scenario.recreate() // the turn or the fold: the Activity is rebuilt under the finger
            for (i in 1..4) { Thread.sleep(40); inject(android.view.MotionEvent.ACTION_MOVE, listOf(Pointer(0, mid.x + (end.x - mid.x) * i / 4f, from.y, finger))) }
            inject(android.view.MotionEvent.ACTION_UP, listOf(Pointer(0, end.x, from.y, finger)))
            compose.waitFor("the mark of the drag up to the rebuild") { marks(session, a.centre).any { it.kind == AnnotationKind.Highlight } }
            Thread.sleep(2_500) // a second mark, if there were one, would be in by now
            val highlights = marks(session, a.centre).filter { it.kind == AnnotationKind.Highlight }
            assertEquals("exactly one highlight (the cancel's, not a second one from the late lift)", 1, highlights.size)
            val mark = highlights.single()
            assertTrue("it covers the words from the start point to part of 'Cuprija' and stops before the end of the line (right edge ${mark.bounds.right}, 'Cuprija' ${second.left}..${second.right}, the line ends ${last.right})", mark.bounds.right > second.left && mark.bounds.right < last.right - 5f)
            compose.blockingWithClock { session.undo() }
            compose.waitFor("one Undo takes the whole mark back") { marks(session, a.centre).none { it.kind == AnnotationKind.Highlight } }
        }
    }

    /**
     * **Copy on a copy-restricted file that can still be annotated** (the reviewer's file, `Fixtures.COPY_RESTRICTED`): SH-06's Copy is unavailable BEFORE a tap and **speaks the author's reason** (as the Annotate
     * button does), not just "Unavailable".
     */
    @Test fun copyOnACopyRestrictedFileIsUnavailableBeforeATapAndSpeaksTheAuthorsReason() {
        val folder = File(context.cacheDir, "annotate-copy-restricted").also { it.deleteRecursively(); it.mkdirs() }
        val restricted = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(context, com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.COPY_RESTRICTED, folder)
        compose.withOpenDocument(context, restricted.readBytes()) { session ->
            enterAnnotateMode()
            val a = compose.wordRect(session, "Plain")
            val b = compose.wordRect(session, "sample")
            choose(ToolKind.Highlight)
            drag(session, Offset(a.left + 1f, a.centre.y), Offset(b.right - 1f, b.centre.y))
            compose.waitFor("the mark") { marks(session, a.centre).isNotEmpty() }
            choose(ToolKind.Select)
            tap(session, a.centre)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            val reason = "The author of this document does not allow copying."
            compose.waitFor("Copy to speak the author's reason once the engine has said no") {
                compose.onNodeWithTag(AnnotateTags.SHEET_COPY).fetchSemanticsNode().config.let { c -> if (c.contains(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)) c[androidx.compose.ui.semantics.SemanticsProperties.StateDescription] else null } == reason
            }
            compose.onNodeWithTag(AnnotateTags.SHEET_COPY).performClick()
            compose.waitFor("the reason on the screen too") { compose.onAllNodesWithTextCount(reason) > 0 }
        }
    }

    /**
     * **SH-07 on a file whose author forbids annotating** (the reviewer's pre-existing point 1; F-04, 04 "Restricted by author"): Highlight, Underline, Strike-out and Squiggly are unavailable, and a tap on
     * Highlight gives the author's reason (D-12's dialog). Copy and Search for this are as before.
     */
    @Test fun onAFileTheAuthorRestrictedSH07sHighlightAndMarkupRowsAreUnavailableWithTheAuthorsReason() {
        val folder = File(context.cacheDir, "annotate-restricted-sh07").also { it.deleteRecursively(); it.mkdirs() }
        val restricted = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(context, com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.OWNER_RESTRICTED, folder)
        compose.withOpenDocument(context, restricted.readBytes()) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "restrictedpage1")
            compose.waitFor("the selection") { selection.selection != null }
            compose.waitFor("SH-07") { compose.present(SelectionTags.MENU) }
            compose.waitFor("the engine to have said what the author allows") { annotateController(session).annotateAllowed.value == false }
            for (id in listOf(SelectionActionId.Highlight, SelectionActionId.Underline, SelectionActionId.StrikeOut, SelectionActionId.Squiggly)) {
                compose.waitFor("$id to be unavailable") { compose.onNodeWithTag(SelectionTags.action(id)).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
            }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Highlight)).performClick()
            compose.waitFor("the reason") { compose.present(SelectionTags.DIALOG) }
            compose.onNodeWithText("The author of this document does not allow changes to it.", substring = true).assertExists()
            compose.onNodeWithTag(SelectionTags.DIALOG_OK).performClick()
        }
    }}
