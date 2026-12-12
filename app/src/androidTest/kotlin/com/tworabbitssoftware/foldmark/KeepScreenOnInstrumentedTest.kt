// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * F-99 "Keep screen on while reading": the window's keep-screen-on flag, read from the window itself (its attributes), never from the app's own state. Each acceptance line of F-99 is one test, with the review's
 * two lines (a rebuilt Activity, a sheet or a menu over the viewer). The setting is turned off again after each test (it is off by default).
 */
@RunWith(AndroidJUnit4::class)
class KeepScreenOnInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val typeLookupBefore = app().typeLookup
    private val nameLookupBefore = app().nameLookup

    @Before fun setUp() {
        resetApp(compose)
        app().settings.setKeepScreenOn(false)
    }

    @After fun tearDown() {
        app().settings.setKeepScreenOn(false)
        app().typeLookup = typeLookupBefore
        app().nameLookup = nameLookupBefore
        resetApp(compose)
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    /** The flag as the window has it. */
    private fun flagOf(scenario: ActivityScenario<MainActivity>): Boolean {
        var set = false
        scenario.onActivity { set = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 }
        return set
    }

    private fun expectFlag(scenario: ActivityScenario<MainActivity>, expected: Boolean, what: String) {
        compose.waitUntil(10_000) { flagOf(scenario) == expected }
        assertTrue("$what: the window's keep-screen-on flag is ${if (expected) "set" else "clear"}", flagOf(scenario) == expected)
    }

    /** Opens [name] of the fixtures and runs [block] with the viewer on the screen. */
    private fun withPdf(name: String = Fixtures.PLAIN_TEXT, block: (ActivityScenario<MainActivity>) -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(name)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            compose.waitForIdle()
            block(scenario)
        }
    }

    // ---------------------------------------------------------------- the test run's own hold (KeepTheScreenOnListener)

    /** The setting is off, and the system still holds the screen for the test: the runner found the listener, so a phone cannot dim while a real-touch test waits. After a collection, as late in a long run. */
    @Test fun theTestRunItselfHoldsTheScreenOn() {
        Runtime.getRuntime().gc() // the framework holds the listener's callback only weakly
        withPdf { scenario ->
            expectFlag(scenario, false, "the app's own flag, with the setting off")
            compose.waitUntil(10_000) { RealTouch.shell("dumpsys power").lineSequence().any { "SCREEN_BRIGHT_WAKE_LOCK" in it && "WindowManager" in it } }
        }
    }

    // ---------------------------------------------------------------- the acceptance lines

    @Test fun withTheSettingOnAndADocumentOpenTheFlagIsSet() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario -> expectFlag(scenario, true, "a PDF open in the viewer") }
    }

    @Test fun leavingTheViewerClearsTheFlagAndComingBackSetsItAgain() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario ->
            expectFlag(scenario, true, "the viewer")
            onMain { app().settings.open() }
            expectFlag(scenario, false, "Settings opened from the document")
            onMain { app().settings.close() }
            expectFlag(scenario, true, "back in the viewer from Settings")
            onMain { app().help.open() }
            expectFlag(scenario, false, "Help opened from the document")
            onMain { app().help.close() }
            expectFlag(scenario, true, "back in the viewer from Help")
            scenario.moveToState(Lifecycle.State.CREATED) // the app in the background (stopped)
            expectFlag(scenario, false, "the app in the background")
            scenario.moveToState(Lifecycle.State.RESUMED)
            expectFlag(scenario, true, "the app in front again")
            onMain { app().closeDocument(MAIN_WINDOW) }
            compose.waitUntil(20_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it == null || it is SessionState.Closed } }
            expectFlag(scenario, false, "back on Home")
        }
    }

    /**
     * The review's MIN-1 (rq-decd45e2b3ff): the flag is cleared the moment the Activity stops, with NO frame in between. The test's Compose clock is paused (a real app's frames pause when it stops, so nothing
     * that waits for a recomposition happens in the background); the flag is read straight after the stop, without waiting. It is set again when the Activity starts again.
     */
    @Test fun theFlagIsClearedTheMomentTheAppStopsWithNoFrameInBetween() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario ->
            expectFlag(scenario, true, "the viewer")
            compose.mainClock.autoAdvance = false
            try {
                scenario.moveToState(Lifecycle.State.CREATED) // stopped: the app in the background
                assertFalse("the flag is cleared at the stop itself, not at a later frame", flagOf(scenario))
                scenario.moveToState(Lifecycle.State.RESUMED)
                assertTrue("and set again at the start itself", flagOf(scenario))
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    @Test fun withTheSettingOffTheDefaultTheFlagIsNeverSet() {
        withPdf { scenario ->
            expectFlag(scenario, false, "the viewer with the setting off")
            val annotate = annotateController()
            compose.waitUntil(20_000) { annotate.availability() == AnnotateAvailability.Available }
            onMain { annotate.enter() }
            compose.waitUntil(10_000) { annotate.active.value }
            expectFlag(scenario, false, "annotate mode with the setting off")
            onMain { annotate.done() }
            onMain { app().closeDocument(MAIN_WINDOW) }
            expectFlag(scenario, false, "Home with the setting off")
        }
    }

    @Test fun anEpubOpenSetsTheFlagAsAPdfDoes() {
        app().settings.setKeepScreenOn(true)
        val bytes = Fixtures.copyOtherTo(context, "sample.epub", File(context.cacheDir, "keep-screen-on"), asName = "blob").readBytes()
        val provider = DeviceProvider(context, "normal", bytes, displayName = "Sabac stories.epub")
        app().typeLookup = { "application/epub+zip" }
        app().nameLookup = { "Sabac stories.epub" }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            assertTrue("the e-book is open", app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open)
            expectFlag(scenario, true, "an EPUB open in the viewer")
        }
    }

    @Test fun annotateModeKeepsTheFlagSet() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario ->
            val annotate = annotateController()
            compose.waitUntil(20_000) { annotate.availability() == AnnotateAvailability.Available }
            onMain { annotate.enter() }
            compose.waitUntil(10_000) { annotate.active.value }
            expectFlag(scenario, true, "annotate mode")
            onMain { annotate.done() }
        }
    }

    @Test fun switchingTheSettingOffWhileADocumentIsOpenClearsTheFlagAtOnce() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario ->
            expectFlag(scenario, true, "the viewer with the setting on")
            app().settings.setKeepScreenOn(false)
            expectFlag(scenario, false, "the setting switched off while the document is open")
        }
    }

    @Test fun theSettingIsKeptAfterARestartAndResetAllTurnsItOff() {
        app().settings.setKeepScreenOn(true)
        assertTrue("a new start reads it from the file", HomeData(app()).prefs.keepScreenOn)
        compose.waitUntil(10_000) { app().settings.state.value.keepScreenOn }
        app().settings.resetAll()
        assertFalse("Reset all settings turns it off", HomeData(app()).prefs.keepScreenOn)
        compose.waitUntil(10_000) { !app().settings.state.value.keepScreenOn }
    }

    // ---------------------------------------------------------------- the review's two lines

    @Test fun aRebuiltActivityTurnOrFoldKeepsTheFlag() {
        app().settings.setKeepScreenOn(true)
        withPdf { scenario ->
            expectFlag(scenario, true, "before the Activity is rebuilt")
            scenario.recreate()
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            expectFlag(scenario, true, "after the Activity was rebuilt (as a turn or a fold rebuilds it)")
        }
    }

    @Test fun aMenuOrASheetOverTheViewerKeepsTheFlag() {
        app().settings.setKeepScreenOn(true)
        withPdf(Fixtures.LINKS_OUTLINE) { scenario ->
            expectFlag(scenario, true, "the viewer")
            compose.waitUntil(10_000) { present(MenuTags.BUTTON) }
            compose.onNodeWithTag(MenuTags.BUTTON).performClick()
            compose.waitUntil(10_000) { present(MenuTags.MENU) }
            expectFlag(scenario, true, "the document menu open over the viewer")
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            compose.waitUntil(10_000) { !present(MenuTags.MENU) }
            compose.waitUntil(10_000) { present(ContentsTags.BUTTON) }
            compose.onNodeWithTag(ContentsTags.BUTTON).performClick()
            compose.waitUntil(10_000) { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
            expectFlag(scenario, true, "the contents sheet open over the viewer")
        }
    }

    private fun annotateController(): com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController {
        var found: com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController? = null
        onMain { found = app().annotateOf(MAIN_WINDOW, app().sessions.peek(MAIN_WINDOW)!!) }
        return found!!
    }
}
