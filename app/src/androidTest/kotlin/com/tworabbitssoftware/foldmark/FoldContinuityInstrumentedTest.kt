// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.util.Log
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * WO-3, fold continuity: the place survives fold, unfold, rotation and window resize, **read back from what is drawn** (technical-approach section 3),
 * with the document opened once. Runs on a device that can fold (`pdf-fold`); on any other it is skipped.
 *
 * The device is folded with `cmd device_state state N` through the shell identity of UiAutomation. Closing the virtual fold puts the emulator to sleep
 * and shows the lock screen, so after each change the test wakes it, like a person would (B1 found this).
 */
@RunWith(AndroidJUnit4::class)
class FoldContinuityInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        // leave the device open, awake and upright for whoever uses it next
        if (DeviceKind.mayChange) {
            runCatching { shell("cmd device_state state reset") }
            runCatching { shell("wm user-rotation free") }
        }
        wake()
        resetApp(compose)
    }

    private fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return java.io.FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }.also { descriptor.close() }
    }

    private fun wake() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        Thread.sleep(800)
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    /** What the user does after waking the folded phone: the app is brought back to the front (its task is still there, with the same document). */
    private fun bringAppBack() {
        val top = shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
        if ("${app().packageName}/.MainActivity" in top) return
        Log.i("FOLDMARK-WO3", "the app was not in front after the fold ($top); bringing the same Activity back")
        // REORDER_TO_FRONT (0x20000): the Activity that is already there, not a second one on top of it
        shell("am start -f 0x20000 -n ${app().packageName}/.MainActivity")
        Thread.sleep(1_000)
    }

    /** The device states, as (identifier, name), from `cmd device_state print-states`. */
    private fun deviceStates(): List<Pair<Int, String>> {
        val text = shell("cmd device_state print-states")
        Log.i("FOLDMARK-WO3", "device states: $text")
        return Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(text).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
    }

    private fun awaitRoot() {
        compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().isNotEmpty() }
    }

    /**
     * The place read from what is drawn: the page that covers the middle of the window, and how far down it the middle is. Null while no page is laid out.
     */
    private fun placeFromScreen(): Place? = try {
        readPlace()
    } catch (_: IllegalArgumentException) {
        null // asked for in the middle of a layout pass (the window is changing size): ask again
    } catch (_: IllegalStateException) {
        null
    }

    @Volatile private var lastError: String? = null

    /** Some page is laid out (the list only composes the pages near the reader, so page 1 alone may be there). */
    private fun pagesPresent(): Boolean = try {
        (0 until 3).any { compose.onAllNodesWithTag(ViewerTags.page(it)).fetchSemanticsNodes().isNotEmpty() }
    } catch (e: IllegalArgumentException) {
        lastError = e.toString()
        false
    } catch (e: IllegalStateException) {
        lastError = e.toString()
        false
    }

    private fun waitForPages() {
        try {
            compose.waitUntil(20_000) { pagesPresent() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            Log.e("FOLDMARK-WO3", "no page after the fold; last error: $lastError; activities: " + shell("dumpsys activity activities").lines().filter { "topResumedActivity" in it || "Hist" in it }.joinToString(" | "))
            throw e
        }
    }

    private fun readPlace(): Place? {
        // The middle of the PAGE LIST, not of the whole window: the app stores the middle of the list's viewport (it starts below the top bar and the save status line), and restores the
        // place with the same definition. The list's node is found by its tag, which also holds when a popup makes a second root (WO-8 round 2, rq-09aed747e066 check 8).
        val list = compose.onAllNodesWithTag(ViewerTags.LIST).fetchSemanticsNodes().firstOrNull() ?: return null
        val centre = list.positionInRoot.y + list.size.height / 2f
        for (index in 0 until 3) {
            val node = compose.onAllNodesWithTag(ViewerTags.page(index)).fetchSemanticsNodes().firstOrNull() ?: continue
            val top = node.positionInRoot.y
            val height = node.size.height.toFloat()
            if (centre >= top && centre < top + height) return Place(index, 0.5f, ((centre - top) / height).coerceIn(0f, 1f), 1f)
        }
        return null
    }

    private fun settled(timeoutMillis: Long = 20_000): Place {
        var last: Place? = null
        val end = System.currentTimeMillis() + timeoutMillis
        var stableSince = 0L
        while (System.currentTimeMillis() < end) {
            val now = placeFromScreen()
            if (now != null && last != null && now.page == last.page && abs(now.centerY - last.centerY) < 0.002f) {
                if (stableSince == 0L) stableSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - stableSince > 700) return now
            } else {
                stableSince = 0L
            }
            last = now
            Thread.sleep(100)
        }
        throw AssertionError("The screen did not settle on a place")
    }

    private fun assertSamePlace(expected: Place, actual: Place, what: String) {
        assertEquals("$what: page", expected.page, actual.page)
        assertTrue("$what: position ${expected.centerY} against ${actual.centerY}", abs(expected.centerY - actual.centerY) < TOLERANCE)
    }

    @Test fun twentyFoldCyclesAndSomeRotationsKeepThePlaceAndTheDocumentOpenOnce() {
        val states = deviceStates()
        val closed = states.firstOrNull { it.second.contains("CLOSED") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        DeviceKind.assumeEmulator("folds the device with cmd device_state")
        assumeTrue("this device cannot fold: $states", closed != null && opened != null)
        shell("cmd device_state state $opened")
        wake()
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            awaitRoot()
            waitForPages()
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(1)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { swipeUp(startY = bottom * 0.7f, endY = bottom * 0.55f, durationMillis = 300) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            val revision = session.revision.value
            val baseline = settled()
            Log.i("FOLDMARK-WO3", "baseline place from the screen: $baseline; stored: ${session.place.value}")
            assertEquals("the stored place is the drawn place", baseline.page, session.place.value.page)
            assertTrue(abs(baseline.centerY - session.place.value.centerY) < TOLERANCE)
            var checks = 0
            repeat(20) { cycle ->
                shell("cmd device_state state $closed")
                Thread.sleep(1_200)
                wake()
                shell("cmd device_state state $opened")
                Thread.sleep(1_200)
                wake()
                bringAppBack()
                waitForPages()
                val drawn = settled()
                assertSamePlace(baseline, drawn, "fold cycle ${cycle + 1} (drawn)")
                assertSamePlace(baseline, session.place.value, "fold cycle ${cycle + 1} (stored)")
                assertSame("the same session object", session, app().sessions.peek(MAIN_WINDOW))
                assertEquals("the document was not opened again", revision, session.revision.value)
                assertEquals("no engine restart", 0, session.reloads.value)
                checks += 3
            }
            // rotations: landscape and back, three times
            repeat(3) { round ->
                shell("wm user-rotation lock 1")
                Thread.sleep(1_500)
                wake()
                assertSamePlace(baseline, settled(), "rotation ${round + 1} to landscape (drawn)")
                shell("wm user-rotation lock 0")
                Thread.sleep(1_500)
                wake()
                assertSamePlace(baseline, settled(), "rotation ${round + 1} back to portrait (drawn)")
                assertEquals(revision, session.revision.value)
                checks += 2
            }
            Log.i("FOLDMARK-WO3", "fold continuity: $checks checks matched; 20 fold cycles and 6 rotations; opened once (revision $revision)")
        }
    }

    private companion object {
        const val TOLERANCE = 0.03f
    }
}
