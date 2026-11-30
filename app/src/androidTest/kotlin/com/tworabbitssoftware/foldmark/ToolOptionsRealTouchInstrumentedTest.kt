// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.data.store.RecentPrefs
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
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
 * WO-19, real touch (plan section 5: a real touch for every tappable control): the touches here go through the system's input (`input tap`), not through Compose, so a bar or a window edge that covers
 * a control shows. **A colour, a thickness and an opacity** in SH-02, its close button and Back; and the S-06 row "Draw with stylus only", with the setting kept after a restart.
 */
@RunWith(AndroidJUnit4::class)
class ToolOptionsRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    /** A control scrolled into view, then touched for real: the touch lands on the screen, inside the window. */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        // the touch point lies inside the window that is in front (the activity, or the sheet that is a window of its own): `input tap` reaches what the person would reach
        val x = node.positionOnScreen.x + node.size.width / 2f
        val y = node.positionOnScreen.y + node.size.height / 2f
        val window = android.graphics.Rect().also { instrumentation.uiAutomation.rootInActiveWindow?.getBoundsInScreen(it) }
        assertTrue("$tag lies at $x,$y, inside the window in front ($window)", window.isEmpty || (x >= window.left && x <= window.right && y >= window.top && y <= window.bottom))
        RealTouch.tap(node)
        compose.waitForIdle()
    }

    private fun openOptionsFor(tool: ToolKind) {
        onMain { app().activeTool.tool = tool }
        var opened = false
        onMain { opened = app().toolOptions.open() }
        assertTrue(opened)
        waitFor("SH-02") { present(ToolOptionsTags.SHEET) || present(ToolOptionsTags.PANEL) }
        waitFor("its colours") { present(ToolOptionsTags.colour(ToolPalette.coloursOf(tool).first().key)) }
        Thread.sleep(600) // a sheet has finished moving in
    }

    private fun withDocument(block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            block()
        }
    }

    @Test fun aColourAThicknessAndAnOpacityAreChosenWithRealTouches() {
        withDocument {
            openOptionsFor(ToolKind.HighlighterPen)
            // a colour
            tapForReal(ToolOptionsTags.colour("teal"))
            waitFor("the colour") { app().toolStyles.styleOf(ToolKind.HighlighterPen).colorArgb == ToolPalette.markupColours.first { it.key == "teal" }.argb }
            // a thickness
            tapForReal(ToolOptionsTags.thickness(3))
            waitFor("the thickness") { app().toolStyles.styleOf(ToolKind.HighlighterPen).thicknessPt == 16f }
            // an opacity: a touch on the slider's track at 70 % of its way (the track runs from the thumb's radius at each end)
            compose.waitForIdle()
            runCatching { compose.onNodeWithTag(ToolOptionsTags.OPACITY).performScrollTo() }
            compose.waitForIdle()
            val slider = compose.onNodeWithTag(ToolOptionsTags.OPACITY).fetchSemanticsNode()
            val density = app().resources.displayMetrics.density
            val trackStart = slider.positionOnScreen.x + 10f * density
            val trackEnd = slider.positionOnScreen.x + slider.size.width - 10f * density
            val x = (trackStart + (trackEnd - trackStart) * ((0.7f - 0.1f) / 0.9f)).toInt()
            val y = (slider.positionOnScreen.y + slider.size.height / 2f).toInt()
            RealTouch.shell("input tap $x $y")
            waitFor("the opacity") { abs(app().toolStyles.styleOf(ToolKind.HighlighterPen).opacity - 0.7f) < 0.101f && app().toolStyles.styleOf(ToolKind.HighlighterPen).opacity != 0.5f }
            val chosen = app().toolStyles.styleOf(ToolKind.HighlighterPen)
            assertEquals("the colour was kept by the later choices", ToolPalette.markupColours.first { it.key == "teal" }.argb, chosen.colorArgb)
            assertEquals("and the thickness", 16f, chosen.thicknessPt)
            assertEquals("the slider tells what it holds", "${Math.round(chosen.opacity * 100)}%", compose.onNodeWithTag(ToolOptionsTags.OPACITY).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        }
    }

    @Test fun thePensThirdColourIsChosenWithARealTouchAndKeptForARestart() {
        withDocument {
            openOptionsFor(ToolKind.Pen)
            val third = ToolPalette.penColours[2]
            tapForReal(ToolOptionsTags.colour(third.key))
            waitFor("the colour") { app().toolStyles.styleOf(ToolKind.Pen).colorArgb == third.argb }
            app().home.toolStyles.flush() // the write follows the choice on its own thread
            val restarted = com.tworabbitssoftware.foldmark.data.store.FileToolStyles(RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")))
            assertEquals(third.argb, restarted.styleOf(ToolKind.Pen).colorArgb)
        }
    }

    @Test fun theCloseButtonAndBackCloseItWithRealTouches() {
        withDocument {
            openOptionsFor(ToolKind.Pen)
            tapForReal(ToolOptionsTags.CLOSE)
            waitFor("SH-02 to go") { !app().toolOptions.shown && !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) }
            openOptionsFor(ToolKind.Underline)
            RealTouch.back()
            waitFor("SH-02 to go") { !app().toolOptions.shown && !present(ToolOptionsTags.SHEET) && !present(ToolOptionsTags.PANEL) }
            assertTrue("the document is still open", present(ViewerTags.page(0)))
        }
    }

    // ---------------------------------------------------------------- the S-06 row

    @Test fun theStylusRowIsOffByDefaultAndATouchTurnsItOnAndAnotherOff() {
        ActivityScenario.launch<MainActivity>(Intent(app(), MainActivity::class.java)).use {
            onMain { app().settings.open() }
            waitFor("S-06") { present(SettingsTags.SCREEN) && present(SettingsTags.STYLUS_ONLY) }
            assertFalse("off by default", app().stylusPrefs.drawWithStylusOnly)
            assertFalse(RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")).drawWithStylusOnly)
            tapForReal(SettingsTags.STYLUS_ONLY)
            waitFor("the setting on") { app().stylusPrefs.drawWithStylusOnly }
            // kept: a restart reads the file again
            assertTrue(RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")).drawWithStylusOnly)
            tapForReal(SettingsTags.STYLUS_ONLY)
            waitFor("the setting off") { !app().stylusPrefs.drawWithStylusOnly }
            assertFalse(RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")).drawWithStylusOnly)
        }
    }
}
