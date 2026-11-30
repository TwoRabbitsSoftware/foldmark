// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-16 (m3b-search-select), real touch (plan section 5: a real touch for every tappable control): the touches here go through the system's input (`input tap`, `input swipe`), not through Compose, so a
 * bar or a gesture area that covers a control shows. **Next, previous, a result, Copy and Highlight**: the controls of S-04's bar and list, and the long press and the menu of SH-07.
 */
@RunWith(AndroidJUnit4::class)
class SearchSelectRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun tap(tag: String) = RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())

    /** The status line's words, or nothing for a moment while the list of results closes and the bar comes back. */
    private fun statusText(): String =
        compose.onAllNodesWithTag(SearchTags.STATUS).fetchSemanticsNodes().firstOrNull()?.config?.get(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()

    private fun clipboardText(): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    /**
     * A real long press on the middle of [word] on page 0: `input swipe` that stays on the spot for 1.5 s. **Not waited for:** the Compose test clock must tick while the finger is down, or the long press never
     * times out (a blocking shell call stops the clock), so this waits with the clock running until the finger is up again (a tap while it is down would be a second finger).
     */
    private fun longPressOn(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, word: String) {
        val at = compose.wordRect(session, word).centre
        val p = compose.screenPointOf(session, 0, at.x, at.y)
        val fingerUp = System.currentTimeMillis() + 1_800
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= fingerUp }
    }

    @Test fun nextPreviousAndAResultWorkWithRealTouches() {
        compose.withOpenDocument(context, TestPdf.build(pages = 41)) { session ->
            val search = searchOf(session)
            tap(SearchTags.BUTTON)
            compose.waitFor("S-04's box") { compose.present(SearchTags.FIELD) }
            compose.onNodeWithTag(SearchTags.FIELD).performTextInput("cacak")
            compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
            tap(SearchTags.NEXT)
            compose.waitFor("two of 41") { statusText().contains("2 of 41") }
            compose.waitFor("the second match's page") { session.place.value.page == 1 }
            tap(SearchTags.PREVIOUS)
            compose.waitFor("one of 41 again") { statusText().contains("1 of 41") }
            tap(SearchTags.PREVIOUS)
            compose.waitFor("41 of 41 after going back from the first") { statusText().contains("41 of 41") }
            // a result: the list over the page on a phone, beside it in a wide window
            if (compose.present(SearchTags.ALL_RESULTS)) tap(SearchTags.ALL_RESULTS)
            compose.waitFor("the list") { compose.present(SearchTags.LIST) && compose.present(SearchTags.result(search.model.state.current - 2)) }
            tap(SearchTags.result(search.model.state.current - 2))
            compose.waitFor("39 of 41") { statusText().contains("39 of 41") }
            compose.waitFor("the 39th match's page") { session.place.value.page == 38 }
        }
    }

    @Test fun copyAndHighlightWorkWithRealTouches() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { "alpha beta gamma" }) { session ->
            val selection = selectionOf(session)
            val ledger = app().editLedgers.forDocument(session.id)
            val before = ledger.unsavedCount.value
            // Copy
            longPressOn(session, "beta")
            compose.waitFor("the selection") { selection.selection != null }
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            tap(SelectionTags.action(SelectionActionId.Copy))
            compose.waitFor("the word on the clipboard") { clipboardText() == "beta" }
            compose.waitFor("the selection to go") { selection.selection == null }
            // Highlight
            longPressOn(session, "gamma")
            compose.waitFor("the second selection") { selection.selection != null }
            compose.waitFor("the menu again") { compose.present(SelectionTags.action(SelectionActionId.Highlight)) }
            tap(SelectionTags.action(SelectionActionId.Highlight))
            compose.waitFor("the highlight in the journal") { ledger.unsavedCount.value == before + 1 }
            assertEquals("the page is still shown", true, compose.present(ViewerTags.page(0)))
        }
    }
}
