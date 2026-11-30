// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import org.junit.After
import org.junit.Assert.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **S-03 in a window under 480 dp tall, at any width, on a window that really is sideways** (WO-18 fix round 1: the reviewer's MIN-1, the architect's MAJ-1; 06 rule 6 and its S-03 row): a phone held sideways is
 * Expanded or Medium wide and about 400 dp tall. The tools collapse to the active tool plus "more" at the start edge, Done, Undo and Redo are at the other edge, there is no top bar, and SH-02 is a sheet. The window
 * is turned with [SystemBarsEnvironment.setLandscape] before the launch and checked with `awaitOrientation` (a "sideways" test once ran in a portrait window and every check passed).
 */
@RunWith(AndroidJUnit4::class)
class AnnotateCompactHeightInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val env = SystemBarsEnvironment()

    @Before fun setUp() {
        env.begin()
        resetApp(compose)
    }

    @After fun tearDown() {
        try {
            resetApp(compose)
        } finally {
            env.end()
        }
    }

    private fun twoLines() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    private fun boundsOf(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow.let { Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt()) }

    /** The control's box in the screen's pixels (the system bars are given in them). */
    private fun screenBoundsOf(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().let { n -> Rect(n.positionOnScreen.x.toInt(), n.positionOnScreen.y.toInt(), n.positionOnScreen.x.toInt() + n.size.width, n.positionOnScreen.y.toInt() + n.size.height) }

    private fun present(tag: String) = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    @Test fun sidewaysTheToolsCollapseToTheActiveToolPlusMoreAndDoneUndoRedoAreAtTheOtherEdgeWithNoTopBar() {
        env.setLandscape(true)
        val provider = DeviceProvider(context, "normal", twoLines())
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            compose.waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("the document to be open") { session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
            compose.waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
            val root = compose.onRoot().fetchSemanticsNode().size
            val density = context.resources.displayMetrics.density
            assertTrue("the window is wider than high (${root.width} x ${root.height}): the sideways case", root.width > root.height)
            // a sideways window of the open fold is 852 dp tall: not this layout's case (the test is skipped there)
            org.junit.Assume.assumeTrue("the window is under 480 dp tall sideways (${root.height / density} dp)", root.height / density < 480f)
            // S-02 first: the bars are off while reading in this class; they are brought with the viewer's own state (what a tap on the page does, which the viewer's tests cover), then Annotate is tapped for real
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)!!.barsShownInCompactHeight = true }
            try {
                compose.waitFor("the Annotate button, usable (the engine has said what the author allows)") { present(AnnotateTags.ENTER) && !compose.onNodeWithTag(AnnotateTags.ENTER).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.StateDescription) }
            } catch (e: AssertionError) {
                // what was on the screen, so a failed run says why
                saveScreenshot("s03-compact-height-no-annotate-button")
                val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString(4000) }.getOrDefault("(no tree)")
                tree.chunked(900).forEachIndexed { i, part -> android.util.Log.e("TREE", "$i: $part") }
                throw AssertionError("${e.message}; the tree: ${tree.take(600)}", e)
            }
            RealTouch.tap(compose.onNodeWithTag(AnnotateTags.ENTER).fetchSemanticsNode())
            compose.waitFor("the compact-height strips") { present(AnnotateTags.COMPACT_START) && present(AnnotateTags.COMPACT_END) }
            saveScreenshot("s03-compact-height-sideways")
            assertFalse("no top bar", present(NavigationTags.TOP_BAR))
            // under 480 dp tall there is no status line in S-03 either (cycle 71), even with a change; it is back on Done
            runBlocking { app().sessions.peek(MAIN_WINDOW)!!.applyEdit(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) { } }
            Thread.sleep(1_500)
            compose.waitForIdle()
            assertFalse("no status line in the strips layout, with a change made", present(com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags.STATUS))
            assertFalse("no tool bar below the page and no rail beside it", present(AnnotateTags.TOOL_ROW) || present(AnnotateTags.RAIL))
            // everything of the two strips is on the screen, fully inside the window
            val window = Rect(0, 0, root.width, root.height)
            for (tag in listOf(AnnotateTags.ACTIVE_LINE, AnnotateTags.OPTIONS, AnnotateTags.MORE_TOOLS, AnnotateTags.DONE, AnnotateTags.UNDO, AnnotateTags.REDO)) {
                val b = boundsOf(tag)
                assertTrue("$tag $b lies inside the window $window", window.contains(b))
            }
            // and clear of the system bars: the status bar at the top, the gesture bar at the bottom, a bar or a cutout at a side (a control under a bar takes no touch: the real tap on Done found it)
            var bars: SystemBarsEnvironment.Bars? = null
            scenario.onActivity { bars = env.bars(it) }
            for (tag in listOf(AnnotateTags.ACTIVE_LINE, AnnotateTags.OPTIONS, AnnotateTags.MORE_TOOLS, AnnotateTags.DONE, AnnotateTags.UNDO, AnnotateTags.REDO)) env.assertClear(tag, screenBoundsOf(tag), bars!!, top = true)
            val start = boundsOf(AnnotateTags.COMPACT_START)
            val end = boundsOf(AnnotateTags.COMPACT_END)
            assertTrue("the tools strip is at the start edge and the other one at the end edge ($start, $end)", start.left < root.width / 4 && end.right > root.width * 3 / 4)
            // More tools: all eight, and the Pen chosen from it becomes the active tool, named by the strip
            compose.onNodeWithTag(AnnotateTags.MORE_TOOLS).performClick()
            compose.waitFor("the tools") { present(AnnotateTags.MORE_PANEL) }
            for (tool in ToolKind.entries) assertTrue("$tool is in More tools", present(AnnotateTags.tool(tool)))
            val panel = boundsOf(AnnotateTags.MORE_PANEL)
            assertTrue("the panel $panel lies inside the window $window", window.contains(panel))
            compose.onNodeWithTag(AnnotateTags.tool(ToolKind.Pen)).performClick()
            compose.waitFor("the Pen to be the active tool") { app().activeTool.tool == ToolKind.Pen && !present(AnnotateTags.MORE_PANEL) }
            val line = compose.onNodeWithTag(AnnotateTags.ACTIVE_LINE).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
            assertTrue("the active tool is named: $line", line.startsWith("Pen · "))
            // Options is a sheet over the page here (the side panel is off under 480 dp tall)
            compose.onNodeWithTag(AnnotateTags.OPTIONS).performClick()
            compose.waitFor("SH-02 as a sheet") { present(ToolOptionsTags.SHEET) }
            assertFalse("not as a side panel", present(ToolOptionsTags.PANEL))
            app().toolOptions.close()
            compose.waitFor("the sheet to close") { !present(ToolOptionsTags.SHEET) }
            // a real tap on Done (the system's input, so a control under something shows) leaves annotate mode
            RealTouch.tap(compose.onNodeWithTag(AnnotateTags.DONE).fetchSemanticsNode())
            compose.waitFor("annotate mode to end") { !present(AnnotateTags.COMPACT_START) }
            compose.waitFor("the status line is back on Done") { present(com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags.STATUS) }
            assertEquals(ToolKind.Select, app().activeTool.tool)
        }
    }
}
