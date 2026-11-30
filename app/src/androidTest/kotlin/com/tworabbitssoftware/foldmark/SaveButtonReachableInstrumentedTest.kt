// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The save status line and its Save button are not under the bars. The window is edge to edge and the title bar lies over its top; the status line used to be
 * drawn from the top of the window, so it sat under the status bar and the title bar and a touch on Save reached the bar (found by the end-to-end test with a
 * real kill, which taps Save). This checks where the button is, and that a real touch on it saves.
 */
@RunWith(AndroidJUnit4::class)
class SaveButtonReachableInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitFor(timeoutMillis: Long = 40_000, condition: () -> Boolean) = compose.waitUntil(timeoutMillis, condition)

    /** Where the title bar ends on the screen (status bar included), from the bar's own container: the ground truth. */
    private fun barBottomOnScreen(scenario: ActivityScenario<MainActivity>): Int {
        var bottom = 0
        scenario.onActivity { activity ->
            val content = activity.findViewById<android.view.View>(android.R.id.content)
            val siblings = content.parent as android.view.ViewGroup
            val container = (0 until siblings.childCount).map { siblings.getChildAt(it) }.first { it !== content && it.javaClass.name.endsWith("ActionBarContainer") }
            val location = IntArray(2)
            container.getLocationOnScreen(location)
            bottom = location[1] + container.height
        }
        return bottom
    }

    @Test fun theSaveButtonIsBelowTheBarsAndARealTouchOnItSaves() {
        val original = TestPdf.build(pages = 3)
        val provider = DeviceProvider(context, "normal", original)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitFor { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            waitFor { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            // one highlight through the app's own tool, so there is something to save
            com.artifex.mupdf.fitz.Context.init()
            val copy = File(app().cacheDir, "save-button.pdf").also { it.writeBytes(original) }
            val x: Float
            val y: Float
            try {
                val document = Document.openDocument(copy.path)
                try {
                    val hit = document.loadPage(0).search("page").first().first()
                    x = (hit.ul_x + hit.lr_x) / 2f
                    y = (hit.ul_y + hit.lr_y) / 2f
                } finally {
                    document.destroy()
                }
            } finally {
                copy.delete()
            }
            val range = compose.blockingWithClock { session.wordAt(0, x, y) }
            assertNotNull(range)
            compose.blockingWithClock { HighlightTool(app().engine).highlight(session, range!!) }
            waitFor { compose.onAllNodesWithTag(RecoveryTags.SAVE_BUTTON).fetchSemanticsNodes().isNotEmpty() }

            val barBottom = barBottomOnScreen(scenario)
            val button = compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).fetchSemanticsNode()
            val top = button.positionOnScreen.y
            assertTrue("the Save button starts at $top, below the bars that end at $barBottom", top >= barBottom - 1f)
            val status = compose.onNodeWithTag(RecoveryTags.STATUS).fetchSemanticsNode().positionOnScreen.y
            assertTrue("the status line starts at $status, below the bars that end at $barBottom", status >= barBottom - 1f)

            // a real touch, through the system, on the middle of the button: it must reach the button and start a save
            val cx = (button.positionOnScreen.x + button.size.width / 2f).toInt()
            val cy = (top + button.size.height / 2f).toInt()
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input tap $cx $cy").close()
            waitFor(60_000) { provider.bytes().size > original.size }
            assertEquals("the saved file starts with the old file's bytes", original.toList(), provider.bytes().copyOf(original.size).toList())
        }
    }
}
