// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * D-01 in the protected recovered copy's flow, with a real touch, clear of the bars (04, "System bars and insets"), in 3-button portrait and landscape (the Activity really turned): a recovered protected
 * entry's Save a copy asks for the password with D-01's form; a wrong password says so, clears the field and lets the person try again; Cancel opens no picker and writes nothing; the right password opens the
 * system "Save as" picker (backed out: nothing is written either).
 */
@RunWith(AndroidJUnit4::class)
class RecoveryM6cRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(name: String) = context.assets.open("fixtures/$name").use { it.readBytes() }

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() }
            Thread.sleep(100)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun waitForTag(tag: String) = compose.waitUntil(20_000) { exists(tag) }

    private fun gone(tag: String) = compose.waitUntil(20_000) { !exists(tag) }

    private fun settle() {
        compose.waitForIdle()
        Thread.sleep(700)
        compose.waitForIdle()
    }

    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /** A protected document with an unsaved change, whose folder nothing names any more: Home shows a recovered entry. */
    private fun protectedRecoveredEntry(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", fixture(Fixtures.PASSWORD_USER))
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitUntil("the file asks for its password") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        compose.blockingWithClock { session.submitPassword(Fixtures.PASSWORD) }
        waitUntil("the document is open") { session.state.value is SessionState.Open }
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        val id = idOf(provider.address)
        compose.blockingWithClock { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)), 0xFFFFFF00.toInt())) }
        compose.blockingWithClock {
            session.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        app().registry.remove(id)
        app().resetHome()
        compose.blockingWithClock { app().home.refresh() }
        waitUntil("Home lists the recovered entry") { app().home.state.value.items.any { it.entry.id == id && it.recovered != null } }
        return provider to id
    }

    /** The password field takes the focus and the keyboard comes up, which in landscape covers most of the screen: it is put away before anything is measured or touched (lesson bars-tests-scroll-and-keyboard-traps). */
    private fun hideKeyboard(scenario: ActivityScenario<MainActivity>) {
        Thread.sleep(1_500)
        scenario.onActivity { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
        waitUntil("the keyboard is gone") {
            var shown = true
            scenario.onActivity { shown = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true }
            !shown
        }
        Thread.sleep(800)
    }

    /** The card scrolls when the window is too low for it (landscape): a real swipe from the middle brings the control into the safe area (lesson bars-tests-scroll-and-keyboard-traps). */
    private fun scrollIntoSafeArea(what: String, tag: String, safe: RealTouch.Safe) {
        var rounds = 0
        while (true) {
            val n = node(tag)
            val top = n.positionOnScreen.y
            val bottom = top + n.size.height
            if (bottom <= safe.bottom && top >= safe.top) return
            if (++rounds > 15) throw AssertionError("$what could not be scrolled into the safe area: it is at $top to $bottom, the safe area is ${safe.top} to ${safe.bottom}")
            val x = (safe.left + safe.right) / 2
            val middle = (safe.top + safe.bottom) / 2
            val quarter = (safe.bottom - safe.top) / 4
            val (from, to) = if (bottom > safe.bottom) (middle + quarter) to (middle - quarter) else (middle - quarter) to (middle + quarter)
            RealTouch.shell("input swipe $x $from $x $to 500")
            Thread.sleep(1_000)
        }
    }

    /** A control of D-01: scrolled into the safe area, checked clear of every bar, then touched for real. */
    private fun touchD01(what: String, tag: String, safe: RealTouch.Safe) {
        waitForTag(tag)
        scrollIntoSafeArea(what, tag, safe)
        RealTouch.assertClear(what, node(tag), safe)
        RealTouch.tap(node(tag))
    }

    private fun copyName(id: DocumentId) = app().home.state.value.items.single { it.entry.id == id }.recovered!!.copyName

    private fun d01(landscape: Boolean) {
        val (provider, id) = protectedRecoveredEntry()
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                compose.waitUntil(30_000) { exists(HomeTags.row(id)) }
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)
                RealTouch.assertClear("the recovered entry", node(HomeTags.row(id)), safe)

                fun askForThePassword() {
                    tapForReal(HomeTags.row(id)) // a recovered entry's row opens its actions
                    waitForTag(HomeTags.SHEET_SAVE_COPY)
                    settle()
                    RealTouch.assertClear("Save a copy in the menu", node(HomeTags.SHEET_SAVE_COPY), safe)
                    tapForReal(HomeTags.SHEET_SAVE_COPY)
                    waitForTag(OpeningTags.PASSWORD_DIALOG)
                    settle()
                }

                askForThePassword()
                hideKeyboard(scenario)
                // D-01 is there, and its controls are clear of the bars (it is a window of its own: the real bars only; the card scrolls when the window is low)
                val popupSafe = RealTouch.safeArea(scenario, belowTitleBar = false)
                for ((what, tag) in listOf("the password field" to OpeningTags.PASSWORD_FIELD, "Open" to OpeningTags.PASSWORD_OPEN, "Cancel" to OpeningTags.PASSWORD_CANCEL)) {
                    waitForTag(tag)
                    scrollIntoSafeArea("D-01's $what", tag, popupSafe)
                    RealTouch.assertClear("D-01's $what", node(tag), popupSafe)
                }

                // a wrong password: it says so, the field is cleared, the form stays, nothing was written, no picker came
                compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD, useUnmergedTree = true).performTextInput("not-the-password")
                touchD01("D-01's Open", OpeningTags.PASSWORD_OPEN, popupSafe)
                waitForTag(OpeningTags.PASSWORD_WRONG)
                settle()
                assertTrue("the form is still there for another try", exists(OpeningTags.PASSWORD_DIALOG))
                assertEquals("the field is cleared", "", compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
                assertEquals("no system picker came", context.packageName, RealTouch.foregroundPackage())
                assertNull("no copy is remembered", copyName(id))

                // Cancel: the form goes, no picker, nothing written
                hideKeyboard(scenario)
                touchD01("D-01's Cancel", OpeningTags.PASSWORD_CANCEL, popupSafe)
                gone(OpeningTags.PASSWORD_DIALOG)
                Thread.sleep(1_500)
                assertEquals("Cancel opened no picker", context.packageName, RealTouch.foregroundPackage())
                assertNull(copyName(id))

                // the right password: the system "Save as" picker comes (nothing is written before it); backing out of it writes nothing either
                askForThePassword()
                hideKeyboard(scenario)
                compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD, useUnmergedTree = true).performTextInput(Fixtures.PASSWORD)
                touchD01("D-01's Open", OpeningTags.PASSWORD_OPEN, popupSafe)
                waitUntil("the system picker is in front") { RealTouch.foregroundPackage().let { it != null && it != context.packageName } }
                RealTouch.back()
                waitUntil("the app is in front again") { RealTouch.foregroundPackage() == context.packageName }
                compose.waitForIdle()
                assertNull("no copy was made", copyName(id))
                assertTrue("the user's file is untouched", provider.bytes().isNotEmpty())
            }
        }
    }

    @Test fun d01InTheProtectedRecoveredCopyFlowWorksWithARealTouchWithThreeButtonNavigationInPortrait() = d01(landscape = false)

    @Test fun d01InTheProtectedRecoveredCopyFlowWorksWithARealTouchWithThreeButtonNavigationInLandscape() = d01(landscape = true)
}
