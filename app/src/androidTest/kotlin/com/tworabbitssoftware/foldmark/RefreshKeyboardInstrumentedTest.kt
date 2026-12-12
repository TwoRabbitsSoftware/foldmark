// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * NFR-14 for jumps that start outside the app's window (the review's MINOR-1, rq-cf67d3bdcfa5, and NIT-1, rq-74a7abfd3e82). A soft keyboard and a sheet are windows of their own: the keyboard's Search or Go, and a
 * tap in the Go to page sheet or the Contents sheet, never reach the app's window, so nothing but the hook of the action itself can make the request. Everything here is done through Compose (no touch, no key
 * reaches the window), and the window is read for what it asks.
 */
@RunWith(AndroidJUnit4::class)
class RefreshKeyboardInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() {
        resetApp(compose)
        ratesForTests = { it + 30f } // our emulators have one rate, on which the window is not written
    }

    @After fun tearDown() {
        ratesForTests = null
        resetApp(compose)
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ActivityScenario<MainActivity>.asked(): Float {
        var rate = -1f
        onActivity { rate = it.window.attributes.preferredRefreshRate }
        return rate
    }

    private fun ActivityScenario<MainActivity>.highest(): Float {
        var rate = 0f
        onActivity {
            @Suppress("DEPRECATION")
            val display = it.windowManager.defaultDisplay
            rate = display.supportedModes.filter { m -> m.physicalWidth == display.mode.physicalWidth && m.physicalHeight == display.mode.physicalHeight }.maxOf { m -> m.refreshRate }
        }
        return rate
    }

    /** An eight-page document, open, with the window asking for nothing. */
    private fun withDocument(check: (ActivityScenario<MainActivity>, () -> Int) -> Unit) {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 8, outline = listOf(TestOutline("Sabac", 5))), displayName = "Cacak.pdf")
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            compose.waitUntil(60_000) { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            compose.waitUntil(10_000) { scenario.asked() == 0f }
            check(scenario) { session.place.value.page }
        }
    }

    /** [action] reaches no input of the app's window; it must make the app ask, and the page must jump to [page] (0-based). */
    private fun ActivityScenario<MainActivity>.asksAndJumps(what: String, page: Int, where: () -> Int, action: () -> Unit) {
        compose.waitForIdle()
        compose.waitUntil(10_000) { asked() == 0f } // what an earlier step asked for has ended, and opening a sheet or typing through Compose asks for nothing
        assertNotEquals("$what: not there yet", page, where())
        val highest = highest()
        // recorded as it changes: the request lives about half a second, less than a loaded emulator may take to hand back after the action
        val changes = rateChanges()
        action()
        compose.waitUntil(20_000) { where() == page }
        assertEquals("$what asks", highest, changes.firstOrNull() ?: 0f, 0f)
    }

    private fun click(tag: String) {
        compose.waitUntil(20_000) { present(tag) }
        compose.onNodeWithTag(tag).performClick()
    }

    private fun openGoToPage() {
        click(NavigationTags.PILL)
        compose.waitUntil(10_000) { present(NavigationTags.GO_FIELD) }
    }

    @Test fun theKeyboardsSearchAsksWhileThePageJumps() = withDocument { scenario, where ->
        compose.waitUntil(20_000) { present(SearchTags.BUTTON) }
        compose.onNodeWithTag(SearchTags.BUTTON).performClick()
        compose.waitUntil(10_000) { present(SearchTags.FIELD) }
        // only the sixth page says this
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput("page 6")
        // the search goes to its first match on its own as the words are typed: let it, then go back to the top (a scroll through Compose, no input), so that the keyboard's Search is what moves the page
        compose.waitUntil(20_000) { where() == 5 }
        compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(0)
        compose.waitUntil(10_000) { where() == 0 }
        scenario.asksAndJumps("the keyboard's Search", 5, where) { compose.onNodeWithTag(SearchTags.FIELD).performImeAction() }
    }

    @Test fun theKeyboardsGoOfGoToPageAsksWhileThePageJumps() = withDocument { scenario, where ->
        openGoToPage()
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("6")
        scenario.asksAndJumps("the keyboard's Go", 5, where) { compose.onNodeWithTag(NavigationTags.GO_FIELD).performImeAction() }
    }

    @Test fun theGoButtonOfGoToPageAsksWhileThePageJumps() = withDocument { scenario, where ->
        openGoToPage()
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("6")
        scenario.asksAndJumps("the sheet's Go button", 5, where) { click(NavigationTags.GO_BUTTON) }
    }

    @Test fun theLastFirstAndBackButtonsOfGoToPageAskWhileThePageJumps() = withDocument { scenario, where ->
        openGoToPage()
        scenario.asksAndJumps("Last page", 7, where) { click(NavigationTags.GO_LAST) }
        openGoToPage()
        scenario.asksAndJumps("First page", 0, where) { click(NavigationTags.GO_FIRST) }
        openGoToPage()
        scenario.asksAndJumps("Back to page 8", 7, where) { click(NavigationTags.GO_BACK) }
    }

    @Test fun anEntryOfTheContentsSheetAsksWhileThePageJumps() = withDocument { scenario, where ->
        click(ContentsTags.BUTTON)
        compose.waitUntil(20_000) { present(ContentsTags.entry("0")) }
        scenario.asksAndJumps("a Contents entry", 5, where) { click(ContentsTags.entry("0")) }
    }
}
