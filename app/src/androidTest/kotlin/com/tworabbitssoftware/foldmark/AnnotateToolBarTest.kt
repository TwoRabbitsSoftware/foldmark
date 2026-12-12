// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.InMemoryToolStyles
import com.tworabbitssoftware.foldmark.core.model.SimpleActiveTool
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateCompactEnd
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateCompactStart
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateToolBar
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateToolRail
import com.tworabbitssoftware.foldmark.feature.viewer.DocumentMenuButton
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ZoomState
import com.tworabbitssoftware.foldmark.feature.viewer.annotateMenuRow
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-18, S-03's tool bar and rail in a box of a **given width** (lesson `process/compose-window-change-test-use-a-sized-box-not-device-rotation`: no rotation, no display override): one row of tools at 400 dp
 * and wider, two rows of four below it, 48 x 48 dp tools, a 166 dp bar (C2); the rail's 72 dp width and labels (C3); the tools in the fixed order; the pens and the eraser hidden until WO-20. The
 * box is made **wider than the window with `requiredWidth`** where it must be (the Android 10 phone's window is 392 dp wide). No document is open: the bar needs only the tool switch and the styles.
 */
@RunWith(AndroidJUnit4::class)
class AnnotateToolBarTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private fun controller(): AnnotateController =
        AnnotateController(DocumentSession(DocumentId("tool-bar-test"), app().engine, scope), SimpleActiveTool(), InMemoryToolStyles())

    private val widthState = androidx.compose.runtime.mutableIntStateOf(360)

    /** Sets the content once (a rule can set it once per test) in a box of the width in [widthState]; [setWidth] changes the width and waits for the layout. */
    private fun host(widthDp: Int, content: @Composable () -> Unit) {
        widthState.intValue = widthDp
        compose.setContent { FoldmarkTheme { Box(Modifier.requiredWidth(widthState.intValue.dp)) { content() } } }
        compose.waitForIdle()
    }

    private fun setWidth(widthDp: Int) {
        compose.runOnIdle { widthState.intValue = widthDp }
        compose.waitForIdle()
    }

    private val all = listOf(ToolKind.Select, ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen, ToolKind.Eraser)

    private fun rowsOf(tools: List<ToolKind>): List<List<ToolKind>> {
        val nodes = tools.map { it to compose.onNodeWithTag(AnnotateTags.tool(it)).fetchSemanticsNode() }
        return nodes.groupBy { it.second.positionInRoot.y }.toSortedMap().values.map { row -> row.sortedBy { it.second.positionInRoot.x }.map { it.first } }
    }

    @Test fun belowFourHundredDpTheEightToolsStandInTwoRowsOfFourAndTheBarIs166DpHigh() {
        val c = controller()
        host(360) { AnnotateToolBar(c, onOptions = {}) }
        for (width in listOf(280, 360, 399)) {
            setWidth(width)
            assertEquals("$width dp: two rows of four", listOf(all.subList(0, 4), all.subList(4, 8)), rowsOf(all))
            val density = compose.density()
            val bar = compose.onNodeWithTag(AnnotateTags.TOOL_ROW).fetchSemanticsNode()
            assertEquals("$width dp: the bar is 166 dp high", 166f, bar.size.height / density, 1f)
            for (tool in all) {
                val node = compose.onNodeWithTag(AnnotateTags.tool(tool)).fetchSemanticsNode()
                assertTrue("$tool is at least 48 x 48 dp", node.size.width / density >= 47.5f && node.size.height / density >= 47.5f)
            }
            // four equal columns, 4 dp between the rows
            val xs = rowsOf(all).map { row -> row.map { compose.onNodeWithTag(AnnotateTags.tool(it)).fetchSemanticsNode().positionInRoot.x } }
            assertEquals("$width dp: the two rows use the same four columns", xs[0], xs[1])
            val y0 = compose.onNodeWithTag(AnnotateTags.tool(all[0])).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
            val y1 = compose.onNodeWithTag(AnnotateTags.tool(all[4])).fetchSemanticsNode().positionInRoot.y
            assertEquals("$width dp: 4 dp between the rows", 4f, (y1 - y0) / density, 1f)
        }
    }

    @Test fun atFourHundredDpAndWiderTheEightToolsStandInOneRow() {
        val c = controller()
        host(400) { AnnotateToolBar(c, onOptions = {}) }
        for (width in listOf(400, 411, 700)) {
            setWidth(width)
            assertEquals("$width dp: one row of eight, in the fixed order", listOf(all), rowsOf(all))
        }
    }

    @Test fun thePensAndTheEraserAreInTheRowAndChoosingOneNamesItInTheActiveToolLine() {
        val c = controller()
        host(411) { AnnotateToolBar(c, onOptions = {}) }
        fun line() = compose.onNodeWithTag(AnnotateTags.ACTIVE_LINE).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        for ((tool, name) in listOf(ToolKind.Pen to "Pen", ToolKind.HighlighterPen to "Highlighter pen", ToolKind.Eraser to "Eraser")) {
            assertTrue("$tool is in the row", compose.onAllNodesWithTag(AnnotateTags.tool(tool)).fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithTag(AnnotateTags.tool(tool)).performClick()
            compose.waitUntil(5_000) { c.tools.tool == tool && line().startsWith(name) }
        }
    }

    @Test fun theActiveToolLineNamesTheToolItsColourAndItsDetailAndOptionsIsOfferedOnlyWhereThereAreOptions() {
        val c = controller()
        host(411) { AnnotateToolBar(c, onOptions = {}) }
        fun line() = compose.onNodeWithTag(AnnotateTags.ACTIVE_LINE).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertEquals("Select · tap a mark to change it", line())
        assertTrue("Select has no options", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config.contains(SemanticsProperties.StateDescription))
        // Options is spoken "Options for Select" and, where it is unavailable, says why (and a tap shows the same line)
        assertEquals("Options for Select", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString())
        assertEquals("This tool has no options", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Highlight)).performClick()
        compose.waitUntil(5_000) { line() == "Highlight · Yellow · 40% opacity" }
        assertFalse("Highlight has options", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config.contains(SemanticsProperties.StateDescription))
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Underline)).performClick()
        compose.waitUntil(5_000) { line() == "Underline · Red" } // the text markups have no thickness and no opacity: the colour only (cycle 64 round 2)
        // a colour chosen in SH-02 shows at once (the line reads the styles again when their version moves)
        c.styles.setStyle(ToolKind.Underline, c.styles.styleOf(ToolKind.Underline).copy(colorArgb = 0xFF1E88E5.toInt()))
        compose.waitUntil(5_000) { line() == "Underline · Blue" }
    }

    @Test fun theActiveToolLineGivesEachToolsOwnDetailAndTheEraserIsNamedOnlyAndOptionsForTheEraserIsUnavailable() {
        val c = controller()
        host(411) { AnnotateToolBar(c, onOptions = {}) }
        fun line() = compose.onNodeWithTag(AnnotateTags.ACTIVE_LINE).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Pen)).performClick()
        compose.waitUntil(5_000) { line().startsWith("Pen · ") }
        assertTrue("the Pen shows its thickness: ${line()}", line().endsWith("Medium") && !line().contains("opacity"))
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.HighlighterPen)).performClick()
        compose.waitUntil(5_000) { line().startsWith("Highlighter pen · ") }
        assertTrue("the Highlighter pen shows its colour, thickness and opacity: ${line()}", line().split(" · ").size == 4 && line().endsWith("% opacity"))
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Eraser)).performClick()
        compose.waitUntil(5_000) { line() == "Eraser" }
        assertEquals("This tool has no options", compose.onNodeWithTag(AnnotateTags.OPTIONS).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        // a tap on the unavailable Options says why (the notice of the controller; the screen shows it above the page)
        compose.onNodeWithTag(AnnotateTags.OPTIONS).performClick()
        assertEquals(com.tworabbitssoftware.foldmark.feature.annotate.AnnotateNotice.NoOptions, c.notice.value)
    }

    @Test fun theOptionsButtonCallsTheSlot() {
        var opened = 0
        val c = controller()
        c.chooseTool(ToolKind.Highlight)
        host(411) { AnnotateToolBar(c, onOptions = { opened++ }) }
        compose.onNodeWithTag(AnnotateTags.OPTIONS).performClick()
        assertEquals(1, opened)
    }

    @Test fun theRailIs72DpWideAndHoldsTheToolsInOneColumnInTheFixedOrder() {
        val c = controller()
        host(120) { AnnotateToolRail(c, windowHeightDp = 800f, fontScale = 1f) }
        val density = compose.density()
        val rail = compose.onNodeWithTag(AnnotateTags.RAIL).fetchSemanticsNode()
        assertTrue("the rail is at least 72 dp wide", rail.size.width / density >= 71.5f)
        // the tools stand in one column: their middles are on one line (a tool with a label under its icon is wider than one without)
        fun middle(tool: ToolKind) = compose.onNodeWithTag(AnnotateTags.tool(tool)).fetchSemanticsNode().let { it.positionInRoot.x + it.size.width / 2f }
        for (tool in all) assertEquals("$tool is in the rail, in one column", middle(all[0]), middle(tool), 1.5f)
        val order = all.map { compose.onNodeWithTag(AnnotateTags.tool(it)).fetchSemanticsNode().positionInRoot.y }
        assertEquals("top to bottom in the fixed order", order.sorted(), order)
    }

    /**
     * **The rail fits from 480 dp tall with no scrolling** (06 rule 6; the reviewer's MIN-1, the architect's MIN-4): under the 64 dp top bar of a 480 dp window it has 416 dp, and the eight tools, 48 dp each and 4 dp apart,
     * need 412. Nothing else stands in it (the active tool is named at the top of its options panel; Options is the swatch of the top bar).
     */
    @Test fun theIconOnlyRailFitsIn416DpAndEveryToolIsInsideIt() {
        val c = controller()
        compose.setContent { FoldmarkTheme { Box(Modifier.requiredSize(120.dp, 416.dp)) { AnnotateToolRail(c, windowHeightDp = 480f, fontScale = 1f, modifier = Modifier.fillMaxHeight()) } } }
        compose.waitForIdle()
        val density = compose.density()
        for (tool in all) {
            val node = compose.onNodeWithTag(AnnotateTags.tool(tool)).fetchSemanticsNode()
            val bottom = (node.positionInRoot.y + node.size.height) / density
            // each of the eight buttons is rounded to whole pixels, so the last may end up to half a pixel per button past the 416 dp on a screen whose density is not a whole number (the open fold: 416.82 dp, first run 2026-11-28)
            assertTrue("$tool ends at $bottom dp, inside the 416 dp the rail has", bottom <= 416f + all.size * 0.5f / density)
            compose.onNodeWithTag(AnnotateTags.tool(tool)).assertIsDisplayed()
        }
    }

    /**
     * **The rail's tools scroll when they do not fit** (item 7 of fix round 2; the reviewer's second verdict, the architect's NIT-1): in a box 400 dp tall (a 480 dp window with a three-button bar leaves about 408)
     * the eighth tool is below the box until the column is scrolled; it can then be scrolled to and tapped, and becomes the active tool.
     */
    @Test fun inABoxTooShortForTheRailTheToolsScrollAndTheLastOneCanBeReachedAndTapped() {
        val c = controller()
        compose.setContent { FoldmarkTheme { Box(Modifier.requiredSize(120.dp, 400.dp)) { AnnotateToolRail(c, windowHeightDp = 480f, fontScale = 1f, modifier = Modifier.fillMaxHeight()) } } }
        compose.waitForIdle()
        val density = compose.density()
        val before = compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Eraser)).fetchSemanticsNode()
        assertTrue("setup: the last tool is below the 400 dp box before scrolling (bottom ${(before.positionInRoot.y + before.size.height) / density} dp)", (before.positionInRoot.y + before.size.height) / density > 400.5f)
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Eraser)).performScrollTo().performClick()
        compose.waitUntil(5_000) { c.tools.tool == ToolKind.Eraser }
        val after = compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Eraser)).fetchSemanticsNode()
        assertTrue("after scrolling the last tool lies inside the box (bottom ${(after.positionInRoot.y + after.size.height) / density} dp)", (after.positionInRoot.y + after.size.height) / density <= 400.5f)
    }

    /** Each icon-only rail tool shows its name on a long press (06 rule 6, 07). */
    @Test fun anIconOnlyRailToolShowsItsNameOnALongPress() {
        val c = controller()
        host(120) { AnnotateToolRail(c, windowHeightDp = 480f, fontScale = 1f) }
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Squiggly)).performTouchInput { longClick() }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(AnnotateTags.TOOL_NAME_TIP)).fetchSemanticsNodes().isNotEmpty() }
        // the tooltip is hidden from the merged tree on purpose (the tool button speaks its name itself): it is found in the unmerged one
        compose.onNodeWithText("Squiggly", useUnmergedTree = true).assertExists()
    }

    /**
     * **Under 480 dp tall the tools collapse** (06 rule 6 and its S-03 row; the frame `S-03_compact-height`): the strip at the start edge has the active tool, its swatch (Options) and More tools, the one at the end
     * Done, Undo and Redo; all of it lies inside a window 400 dp tall and 360 dp wide, or 420 dp tall and 900 dp wide, with no scrolling; More tools lists all eight tools, and choosing one makes it the active tool.
     */
    private fun compactHeightLayoutIn(widthDp: Int, heightDp: Int) {
        val c = controller()
        compose.setContent {
            FoldmarkTheme {
                Box(Modifier.requiredSize(widthDp.dp, heightDp.dp).testTag("compact-host")) {
                    Row(Modifier.fillMaxHeight()) {
                        AnnotateCompactStart(c, onOptions = {}, modifier = Modifier.fillMaxHeight())
                        Spacer(Modifier.weight(1f))
                        AnnotateCompactEnd(c, Modifier.fillMaxHeight())
                    }
                }
            }
        }
        compose.waitForIdle()
        val density = compose.density()
        val host = compose.onNodeWithTag("compact-host").fetchSemanticsNode()
        for (tag in listOf(AnnotateTags.ACTIVE_LINE, AnnotateTags.OPTIONS, AnnotateTags.MORE_TOOLS, AnnotateTags.DONE, AnnotateTags.UNDO, AnnotateTags.REDO)) {
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val left = (node.positionInRoot.x - host.positionInRoot.x) / density
            val top = (node.positionInRoot.y - host.positionInRoot.y) / density
            val right = left + node.size.width / density
            val bottom = top + node.size.height / density
            assertTrue("$tag lies inside the $widthDp x $heightDp dp window (left $left, top $top, right $right, bottom $bottom)", left >= -0.5f && top >= -0.5f && right <= widthDp + 0.5f && bottom <= heightDp + 0.5f)
        }
        assertEquals("the end strip is Done, Undo, Redo from the top", listOf(AnnotateTags.DONE, AnnotateTags.UNDO, AnnotateTags.REDO), listOf(AnnotateTags.DONE, AnnotateTags.UNDO, AnnotateTags.REDO).sortedBy { compose.onNodeWithTag(it).fetchSemanticsNode().positionInRoot.y })
        assertTrue("the tools are not in the strip itself: they come with More tools", compose.onAllNodes(hasTestTag(AnnotateTags.tool(ToolKind.Eraser))).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(AnnotateTags.MORE_TOOLS).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(AnnotateTags.MORE_PANEL)).fetchSemanticsNodes().isNotEmpty() }
        for (tool in all) compose.onNodeWithTag(AnnotateTags.tool(tool)).assertIsDisplayed()
        compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Eraser)).performClick()
        compose.waitUntil(5_000) { c.tools.tool == ToolKind.Eraser && compose.onAllNodes(hasTestTag(AnnotateTags.MORE_PANEL)).fetchSemanticsNodes().isEmpty() }
        assertEquals("the active tool is named by the strip", "Eraser", compose.onNodeWithTag(AnnotateTags.ACTIVE_LINE).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString())
    }

    @Test fun inAWindow360DpWideAnd400DpTallTheCompactHeightStripsHoldEverythingInsideIt() = compactHeightLayoutIn(360, 400)

    @Test fun inAWindow900DpWideAnd420DpTallTheCompactHeightStripsHoldEverythingInsideIt() = compactHeightLayoutIn(900, 420)

    /**
     * **The Annotate row's states** (04 S-03, cycle 64; in the Document menu since the operator's change of 2026-12-09): usable for a file that can be annotated (also a read-only one), and a touch enters and closes the
     * menu; **unavailable with its reason on a second line** when earlier changes are held back or the author restricts changes (spoken too; a touch does not enter); **checking**, before the engine has said what the
     * author allows: unavailable with no reason, and a touch asks again and keeps the menu open (so the reason, or the way in, shows without opening the menu again); **no row** for another file type.
     */
    @Test fun theAnnotateRowIsUsableUnavailableWithItsReasonCheckingOrAbsentByTheStateOfTheFile() {
        assertEquals("the tag the other tests use", ANNOTATE_ROW, MenuTags.row(DocumentMenuRowId.Annotate))
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val state = androidx.compose.runtime.mutableStateOf(AnnotateAvailability.Available)
        var entered = 0
        var checked = 0
        compose.setContent {
            FoldmarkTheme {
                Box {
                    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    DocumentMenuButton(
                        expanded = expanded, onExpandedChange = { expanded = it }, zoom = ZoomState(),
                        rows = listOfNotNull(annotateMenuRow(context, state.value, onEnter = { entered++ }, onCheckAgain = { checked++ })),
                    )
                }
            }
        }
        fun menuOpen() = compose.onAllNodes(hasTestTag(MenuTags.MENU)).fetchSemanticsNodes().isNotEmpty()
        fun open() {
            if (!menuOpen()) compose.onNodeWithTag(MenuTags.BUTTON).performClick()
            compose.waitForIdle()
        }
        fun row() = compose.onNodeWithTag(ANNOTATE_ROW).fetchSemanticsNode()
        fun spoken() = row().config[SemanticsProperties.ContentDescription].joinToString()
        // usable: plain "Annotate", a touch enters and the menu closes
        open()
        assertFalse("usable: not disabled", row().config.contains(SemanticsProperties.Disabled))
        assertEquals("usable: read as Annotate", "Annotate", spoken())
        compose.onNodeWithTag(ANNOTATE_ROW).performClick()
        compose.waitForIdle()
        assertEquals("a touch enters", 1, entered)
        assertFalse("and the menu closes", menuOpen())
        // checking: unavailable, no reason; a touch asks again, does not enter, and the menu stays open
        compose.runOnIdle { state.value = AnnotateAvailability.Checking }
        open()
        assertEquals("checking: spoken as unavailable, with no reason", "Annotate, Unavailable", spoken())
        assertTrue("checking: no reason is shown", compose.onAllNodes(androidx.compose.ui.test.hasText("author", substring = true)).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(ANNOTATE_ROW).performClick()
        compose.waitForIdle()
        assertEquals("checking: a touch asks again", 1, checked)
        assertEquals("checking: and does not enter", 1, entered)
        assertTrue("checking: the menu stays open", menuOpen())
        // the engine says no: the reason is shown on the row (the menu is still open), spoken, and a touch does nothing
        for ((availability, reason) in listOf(
            AnnotateAvailability.HeldBack to "Earlier unsaved changes can't be shown on this file",
            AnnotateAvailability.Restricted to "The author of this document does not allow changes to it",
        )) {
            compose.runOnIdle { state.value = availability }
            compose.waitForIdle()
            assertTrue("$availability: unavailable", row().config.contains(SemanticsProperties.Disabled))
            assertEquals("$availability: the reason is spoken", "Annotate, Unavailable. $reason", spoken())
            assertTrue("$availability: the reason is shown on the row", compose.onAllNodes(androidx.compose.ui.test.hasText(reason)).fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithTag(ANNOTATE_ROW).performClick()
            compose.waitForIdle()
            assertEquals("$availability: a touch does not enter", 1, entered)
            assertEquals("$availability: and does not ask again", 1, checked)
        }
        // asked again and the engine says yes: the row is usable in the same open menu
        compose.runOnIdle { state.value = AnnotateAvailability.Checking }
        compose.waitForIdle()
        compose.onNodeWithTag(ANNOTATE_ROW).performClick()
        compose.runOnIdle { state.value = AnnotateAvailability.Available }
        compose.waitForIdle()
        assertEquals("read as Annotate once the engine said yes", "Annotate", spoken())
        // another file type: no row
        compose.runOnIdle { state.value = AnnotateAvailability.Hidden }
        compose.waitForIdle()
        assertTrue("another file type: no Annotate row", compose.onAllNodes(hasTestTag(ANNOTATE_ROW)).fetchSemanticsNodes().isEmpty())
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.density(): Float {
        var d = 1f
        runOnUiThread { d = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density }
        return d
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTag(tag: String) = onAllNodes(androidx.compose.ui.test.hasTestTag(tag))
}
