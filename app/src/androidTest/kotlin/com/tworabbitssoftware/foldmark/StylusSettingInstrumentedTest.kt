// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** F-84's setting in S-06 with the real app (WO-19): the row "Draw with stylus only" under "Marking up", off by default, kept, and reset with "Reset all settings" together with the tools' styles (10-settings). */
@RunWith(AndroidJUnit4::class)
class StylusSettingInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun withSettings(block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(Intent(app(), MainActivity::class.java)).use {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().settings.open() }
            waitFor("S-06") { present(SettingsTags.SCREEN) && present(SettingsTags.STYLUS_ONLY) }
            block()
        }
    }

    @Test fun theRowIsUnderMarkingUpWithItsWordsAndIsOffByDefault() {
        withSettings {
            compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).performScrollTo()
            // the section heading is above the row (the scroll puts the row at the top of the list, so the heading may be just out of sight)
            compose.onNodeWithText("MARKING UP").assertExists()
            assertTrue("the section title comes before its row (section titles are drawn in capitals)", compose.onNodeWithText("MARKING UP").fetchSemanticsNode().positionInRoot.y < compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).fetchSemanticsNode().positionInRoot.y)
            compose.onNodeWithText("Draw with stylus only", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Your finger scrolls and zooms", substring = true).assertIsDisplayed()
            val toggle = compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState)
            assertEquals("off by default", ToggleableState.Off, toggle)
            assertFalse(app().stylusPrefs.drawWithStylusOnly)
            saveScreenshot("s06-marking-up-stylus-row")
        }
    }

    @Test fun theSwitchFollowsTheStoredSettingAndTheStoreFollowsTheSwitch() {
        withSettings {
            compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).performScrollTo()
            app().home.prefs.drawWithStylusOnly = true // a test (or another screen) sets it directly: S-06 reads it again
            waitFor("the switch to be on") { compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().settings.setDrawWithStylusOnly(false) }
            waitFor("the switch to be off") { compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.Off }
            assertFalse(app().stylusPrefs.drawWithStylusOnly)
        }
    }

    @Test fun resetAllSettingsTurnsItOffAndResetsTheToolStylesToo() {
        withSettings {
            val pen = app().toolStyles.styleOf(ToolKind.Pen).copy(colorArgb = ToolPalette.penColours[2].argb, thicknessPt = 6f)
            app().toolStyles.setStyle(ToolKind.Pen, pen)
            app().stylusPrefs.drawWithStylusOnly = true
            assertEquals(pen, app().toolStyles.styleOf(ToolKind.Pen))
            val before = app().toolStyles.styleVersion.value
            app().settings.resetAll()
            waitFor("the defaults") { !app().stylusPrefs.drawWithStylusOnly && app().toolStyles.styleOf(ToolKind.Pen) == ToolStyleDefaults.of(ToolKind.Pen) }
            assertTrue("a screen that shows a style is told", app().toolStyles.styleVersion.value > before)
        }
    }

    @Test fun theAccessibilityChecksPassOnS06WithTheNewRow() {
        withSettings {
            compose.onNodeWithTag(SettingsTags.STYLUS_ONLY).performScrollTo()
            compose.waitForIdle()
            compose.checkAccessibility()
        }
    }
}
