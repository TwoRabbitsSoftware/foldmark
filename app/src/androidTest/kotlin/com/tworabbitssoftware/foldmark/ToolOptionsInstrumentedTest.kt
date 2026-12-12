// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import com.tworabbitssoftware.foldmark.data.store.FileToolStyles
import com.tworabbitssoftware.foldmark.data.store.RecentPrefs
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsController
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * SH-02 Tool options (F-44, WO-19) over a real open document: the options of the active tool only, the colours with their spoken names, the thickness and opacity, the choices kept per tool and after
 * a restart, the way out (the close button, Back, another tool with no options), and the Accessibility Test Framework checks. On a Compact window SH-02 is a sheet, on a wider one an aside: the same
 * tests run on both (`pdf-phone`, `pdf-fold` unfolded).
 */
@RunWith(AndroidJUnit4::class)
class ToolOptionsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private val optionTools = listOf(ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen)

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun chooseTool(tool: ToolKind) = onMain { app().activeTool.tool = tool }

    private fun openOptions(): Boolean {
        var opened = false
        onMain { opened = app().toolOptions.open() }
        return opened
    }

    private fun shown(): Boolean = app().toolOptions.shown

    private fun withDocument(block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            block()
        }
    }

    /** Opens SH-02 for [tool] and waits for it (a sheet or an aside, whichever the window gives). */
    private fun openFor(tool: ToolKind) {
        chooseTool(tool)
        assertTrue("$tool has options", openOptions())
        waitFor("SH-02 for $tool") { present(ToolOptionsTags.SHEET) || present(ToolOptionsTags.PANEL) }
        waitFor("its title") { present(ToolOptionsTags.TITLE) }
    }

    private fun closeOptions() {
        onMain { app().toolOptions.close() }
        waitFor("SH-02 to go") { !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) }
    }

    private fun description(tag: String): String? = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")

    private fun isSelected(tag: String): Boolean = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) == true

    private fun styles() = app().toolStyles

    private fun prefsFile() = File(app().noBackupFilesDir, "home/prefs.kv")

    // ---------------------------------------------------------------- only the options that apply to the tool

    @Test fun eachToolShowsOnlyTheOptionsThatApplyToIt() {
        withDocument {
            for (tool in optionTools) {
                openFor(tool)
                for (colour in ToolPalette.coloursOf(tool)) assertTrue("$tool: ${colour.key}", present(ToolOptionsTags.colour(colour.key)))
                assertEquals("$tool: eight colours", 8, ToolPalette.coloursOf(tool).size)
                val hasThickness = ToolPalette.thicknessFamilyOf(tool) != null
                for (i in 0 until 5) assertEquals("$tool: thickness $i", hasThickness, present(ToolOptionsTags.thickness(i)))
                assertEquals("$tool: opacity", ToolPalette.hasOpacity(tool), present(ToolOptionsTags.OPACITY))
                assertTrue("$tool: a preview", present(ToolOptionsTags.PREVIEW))
                if (tool in listOf(ToolKind.Highlight, ToolKind.Pen, ToolKind.HighlighterPen)) saveScreenshot("sh02-${tool.name.lowercase()}-options")
                closeOptions()
            }
        }
    }

    @Test fun selectAndTheEraserHaveNoOptions() {
        withDocument {
            for (tool in listOf(ToolKind.Select, ToolKind.Eraser)) {
                chooseTool(tool)
                assertFalse("$tool opens nothing", openOptions())
                Thread.sleep(300)
                assertFalse(present(ToolOptionsTags.SHEET) || present(ToolOptionsTags.PANEL))
            }
        }
    }

    @Test fun theTitleNamesTheToolAndThePenAndTheHighlighterHaveTheirOwnColourLists() {
        withDocument {
            openFor(ToolKind.Pen)
            compose.onNodeWithTag(ToolOptionsTags.TITLE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }.let { assertEquals("Pen options", it) }
            assertTrue("black is a pen colour", present(ToolOptionsTags.colour("black")))
            assertFalse("yellow is not", present(ToolOptionsTags.colour("yellow")))
            closeOptions()
            openFor(ToolKind.HighlighterPen)
            assertEquals("Highlighter pen options", compose.onNodeWithTag(ToolOptionsTags.TITLE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text })
            assertTrue(present(ToolOptionsTags.colour("yellow")))
            assertFalse(present(ToolOptionsTags.colour("black")))
        }
    }

    // ---------------------------------------------------------------- the spoken names (F-44: TalkBack reads a colour's name)

    @Test fun talkBackReadsAColoursNameWithItsTool() {
        withDocument {
            openFor(ToolKind.Highlight)
            assertEquals("Highlight, yellow", description(ToolOptionsTags.colour("yellow")))
            assertEquals("Highlight, teal", description(ToolOptionsTags.colour("teal")))
            closeOptions()
            openFor(ToolKind.Pen)
            assertEquals("Pen, black", description(ToolOptionsTags.colour("black")))
            assertEquals("Pen, purple", description(ToolOptionsTags.colour("purple")))
            closeOptions()
            openFor(ToolKind.HighlighterPen)
            assertEquals("Highlighter pen, pink", description(ToolOptionsTags.colour("pink")))
        }
    }

    @Test fun everyColourOfEveryToolHasASpokenNameAndEveryThicknessHasItsNameAndPoints() {
        withDocument {
            val expectedThickness = listOf("Extra fine", "Fine", "Medium", "Bold", "Extra bold")
            for (tool in optionTools) {
                openFor(tool)
                for (colour in ToolPalette.coloursOf(tool)) {
                    val spoken = description(ToolOptionsTags.colour(colour.key)).orEmpty()
                    assertTrue("$tool, ${colour.key}: '$spoken'", spoken.lowercase().endsWith(", ${colour.key}") && spoken.isNotBlank())
                }
                ToolPalette.thicknessFamilyOf(tool)?.let { family ->
                    val steps = ToolPalette.thicknessSteps(family)
                    for (i in 0 until 5) {
                        val points = if (steps[i] % 1f == 0f) steps[i].toInt().toString() else steps[i].toString()
                        assertEquals("$tool, thickness $i", "${expectedThickness[i]}, $points point", description(ToolOptionsTags.thickness(i)))
                    }
                }
                closeOptions()
            }
        }
    }

    @Test fun theChosenColourIsToldBySelectionAndNotOnlyByItsRing() {
        withDocument {
            openFor(ToolKind.Pen)
            val default = ToolStyleDefaults.of(ToolKind.Pen)
            val defaultKey = ToolOptionsController.colourKeyOf(ToolKind.Pen, default)!!
            assertTrue("the default is the selected one", isSelected(ToolOptionsTags.colour(defaultKey)))
            for (colour in ToolPalette.penColours.filter { it.key != defaultKey }) assertFalse(colour.key, isSelected(ToolOptionsTags.colour(colour.key)))
        }
    }

    @Test fun thePreviewIsDescribed() {
        withDocument {
            openFor(ToolKind.Pen)
            assertEquals("Preview: black, medium", description(ToolOptionsTags.PREVIEW))
            closeOptions()
            openFor(ToolKind.Highlight)
            assertEquals("the Highlight has no thickness, and starts at 40 %", "Preview: yellow, 40%", description(ToolOptionsTags.PREVIEW))
            closeOptions()
            openFor(ToolKind.HighlighterPen)
            assertEquals("Preview: yellow, medium, 50%", description(ToolOptionsTags.PREVIEW))
        }
    }

    // ---------------------------------------------------------------- the choices

    @Test fun aColourChoiceIsKeptForThatToolOnly() {
        withDocument {
            openFor(ToolKind.Pen)
            compose.onNodeWithTag(ToolOptionsTags.colour("blue")).performClick()
            waitFor("the pen to be blue") { styles().styleOf(ToolKind.Pen).colorArgb == ToolPalette.penColours.first { it.key == "blue" }.argb }
            waitFor("blue to be the selected one") { isSelected(ToolOptionsTags.colour("blue")) }
            assertEquals("the pen's thickness is as it was", ToolStyleDefaults.of(ToolKind.Pen).thicknessPt, styles().styleOf(ToolKind.Pen).thicknessPt)
            assertEquals("the highlighter pen did not change", ToolStyleDefaults.of(ToolKind.HighlighterPen), styles().styleOf(ToolKind.HighlighterPen))
            closeOptions()
            openFor(ToolKind.Highlight)
            compose.onNodeWithTag(ToolOptionsTags.colour("pink")).performClick()
            waitFor("the highlight to be pink") { styles().styleOf(ToolKind.Highlight).colorArgb == ToolPalette.markupColours.first { it.key == "pink" }.argb }
            assertEquals("the pen is still blue", ToolPalette.penColours.first { it.key == "blue" }.argb, styles().styleOf(ToolKind.Pen).colorArgb)
        }
    }

    @Test fun thePensThirdColourIsStillThereAfterARestart() {
        withDocument {
            val third = ToolPalette.penColours[2]
            openFor(ToolKind.Pen)
            compose.onNodeWithTag(ToolOptionsTags.colour(third.key)).performClick()
            waitFor("the pen to have its third colour") { styles().styleOf(ToolKind.Pen).colorArgb == third.argb }
            // a restart reads the settings file again: a new store over the same file
            app().home.toolStyles.flush() // the write follows the choice on its own thread
            val restarted = FileToolStyles(RecentPrefs(prefsFile()))
            assertEquals("red, the pen's third colour", "red", third.key)
            assertEquals(third.argb, restarted.styleOf(ToolKind.Pen).colorArgb)
            // and SH-02 shows it as the chosen one when it is opened again
            closeOptions()
            openFor(ToolKind.Pen)
            assertTrue(isSelected(ToolOptionsTags.colour(third.key)))
        }
    }

    @Test fun aThicknessAndAnOpacityAreChosenAndKept() {
        withDocument {
            openFor(ToolKind.HighlighterPen)
            compose.onNodeWithTag(ToolOptionsTags.thickness(4)).performClick()
            waitFor("the thickness") { styles().styleOf(ToolKind.HighlighterPen).thicknessPt == 22f }
            assertTrue(isSelected(ToolOptionsTags.thickness(4)))
            compose.onNodeWithTag(ToolOptionsTags.OPACITY).performSemanticsAction(SemanticsActions.SetProgress) { it(0.7f) }
            waitFor("the opacity") { abs(styles().styleOf(ToolKind.HighlighterPen).opacity - 0.7f) < 0.001f }
            app().home.toolStyles.flush()
            assertEquals("a restart reads both", 22f to 0.7f, FileToolStyles(RecentPrefs(prefsFile())).styleOf(ToolKind.HighlighterPen).let { it.thicknessPt to it.opacity })
            assertEquals("the colour is as it was", ToolStyleDefaults.of(ToolKind.HighlighterPen).colorArgb, styles().styleOf(ToolKind.HighlighterPen).colorArgb)
        }
    }

    @Test fun theOpacityOfTheHighlightGoesInStepsOfTenFromTenToAHundred() {
        withDocument {
            openFor(ToolKind.Highlight)
            assertEquals("40 %", "40%", compose.onNodeWithTag(ToolOptionsTags.OPACITY).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            for (percent in listOf(10, 100, 30)) {
                compose.onNodeWithTag(ToolOptionsTags.OPACITY).performSemanticsAction(SemanticsActions.SetProgress) { it(percent / 100f) }
                waitFor("the opacity $percent %") { abs(styles().styleOf(ToolKind.Highlight).opacity - percent / 100f) < 0.001f }
            }
            compose.onNodeWithTag(ToolOptionsTags.OPACITY).performSemanticsAction(SemanticsActions.SetProgress) { it(0.34f) } // between two steps: the nearest one
            waitFor("the nearest step") { abs(styles().styleOf(ToolKind.Highlight).opacity - 0.3f) < 0.001f }
        }
    }

    // ---------------------------------------------------------------- the way out

    @Test fun theCloseButtonClosesIt() {
        withDocument {
            openFor(ToolKind.Underline)
            compose.onNodeWithTag(ToolOptionsTags.CLOSE).performClick()
            waitFor("SH-02 to go") { !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) && !shown() }
        }
    }

    @Test fun backClosesItAndTheDocumentStaysOpen() {
        withDocument {
            openFor(ToolKind.Pen)
            RealTouch.back()
            waitFor("SH-02 to go") { !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) && !shown() }
            assertTrue("the first Back closed SH-02 only", present(ViewerTags.page(0)))
        }
    }

    @Test fun anotherToolWithOptionsMakesItShowThatToolsOptionsAndOneWithNoneClosesIt() {
        withDocument {
            openFor(ToolKind.Pen)
            chooseTool(ToolKind.Highlight)
            waitFor("the highlight's options") { present(ToolOptionsTags.colour("yellow")) }
            assertFalse("the pen's colours went", present(ToolOptionsTags.colour("black")))
            chooseTool(ToolKind.Select)
            waitFor("SH-02 to go") { !shown() && !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) }
        }
    }

    // ---------------------------------------------------------------- accessibility (the Accessibility Test Framework, Android 14 and later)

    private fun dumpWindow(node: android.view.accessibility.AccessibilityNodeInfo?, depth: Int) {
        if (node == null) return
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        android.util.Log.i("SH02-ATF", "${" ".repeat(depth)}${node.className} $bounds click=${node.isClickable} desc=${node.contentDescription} text=${node.text} id=${node.viewIdResourceName}")
        for (i in 0 until node.childCount) dumpWindow(node.getChild(i), depth + 1)
    }

    /**
     * Waits until the sheet (or the side panel) has stopped moving **and the accessibility tree has caught up with it**. A Galaxy Z Flip6 failed the check on "an item 31 dp high": a strip of scrim, left between the sheet's
     * outer box and its contents while they were still on their way up. The outer box (the test tag's) does not move at all, so the **title** is watched, which does: it must be at the same height in two looks 300 ms apart,
     * and the title the accessibility service reports must be at that height too.
     */
    private fun awaitTheSheetsBoxToSettle() {
        val words = compose.onNodeWithTag(ToolOptionsTags.TITLE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
        fun onScreen(): Int = compose.onNodeWithTag(ToolOptionsTags.TITLE).fetchSemanticsNode().positionOnScreen.y.toInt()
        fun inTheTree(): Int? {
            if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
            fun find(node: android.view.accessibility.AccessibilityNodeInfo?): Int? {
                if (node == null) return null
                if (node.text?.toString() == words) return android.graphics.Rect().also { node.getBoundsInScreen(it) }.top
                for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                return null
            }
            return find(instrumentation.uiAutomation.rootInActiveWindow)
        }
        val end = android.os.SystemClock.uptimeMillis() + 15_000
        var last = onScreen()
        var tree: Int? = null
        while (android.os.SystemClock.uptimeMillis() < end) {
            Thread.sleep(300)
            compose.waitForIdle()
            val now = onScreen()
            tree = inTheTree()
            if (kotlin.math.abs(now - last) <= 2 && tree != null && kotlin.math.abs(tree - now) <= 2) {
                android.util.Log.i("SH02-ATF", "settled: \"$words\" at $now px, in the accessibility tree at $tree px")
                return
            }
            last = now
        }
        throw AssertionError("SH-02 did not settle in 15 s: \"$words\" is at $last px on the screen and at $tree px in the accessibility tree")
    }

    private fun checkAccessibilityOfOptions() {
        if (android.os.Build.VERSION.SDK_INT < ACCESSIBILITY_CHECKS_FROM_API) return
        compose.enableAccessibilityChecks()
        val tag = if (present(ToolOptionsTags.SHEET)) ToolOptionsTags.SHEET else ToolOptionsTags.PANEL
        try {
            compose.onNodeWithTag(tag).tryPerformAccessibilityChecks()
        } catch (e: Throwable) {
            // which nodes the failing check meant, in every window of the test (the sheet is a window of its own)
            runCatching { dumpWindow(instrumentation.uiAutomation.rootInActiveWindow, 0) }
            throw e
        }
    }

    @Test fun theAccessibilityChecksPassOnSh02ForEveryTool() {
        withDocument {
            for (tool in optionTools) {
                openFor(tool)
                awaitTheSheetsBoxToSettle()
                checkAccessibilityOfOptions()
                closeOptions()
            }
        }
    }
}
