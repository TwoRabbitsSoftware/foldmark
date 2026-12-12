// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-16 (m3b-search-select), SH-07 Text selection actions on the real screen: each of F-31's acceptance lines (a long press selects a word and SH-07 opens; Copy puts exactly the selected text on the clipboard;
 * when the author restricted copying, Copy is unavailable with the reason and search still works), the handles across pages, Highlight (the existing operation), Search for this, Share text, Select all on
 * page, the rows of 04 (Underline, Strike-out and Squiggly are WO-18's and present since it merged), a tap elsewhere and Back, and the accessibility checks.
 */
@RunWith(AndroidJUnit4::class)
class SelectionInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val line = "alpha beta gamma"

    private fun fixture(name: String): ByteArray {
        val copy = Fixtures.copyTo(context, name, File(context.cacheDir, "selection-ui-test"))
        return try {
            copy.readBytes()
        } finally {
            copy.delete()
        }
    }

    private fun clipboardText(): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    /** A long press on the middle of [word] on [page] (a touch injected on the page). */
    private fun longPressOn(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, word: String, page: Int = 0) {
        val at = compose.wordRect(session, word, page).centre
        compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(page)).performTouchInput { longClick(compose.pointInPageBox(session, page, at.x, at.y)) }
    }

    // ---------------------------------------------------------------- F-31's acceptance lines

    @Test fun aLongPressOnAWordSelectsItAndTheMenuOpensWithItsRows() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the selection") { selection.selection != null }
            assertEquals("beta", selection.selection!!.text)
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            Thread.sleep(500)
            saveScreenshot("sh07-text-selected")
            for (id in listOf(SelectionActionId.Copy, SelectionActionId.Highlight, SelectionActionId.SearchForThis, SelectionActionId.ShareText, SelectionActionId.SelectAllOnPage)) {
                assertTrue("the row $id", compose.present(SelectionTags.action(id)))
            }
            // Underline, Strike-out and Squiggly are WO-18's rows (it turned them on): all eight rows of 04 are there
            for (id in listOf(SelectionActionId.Underline, SelectionActionId.StrikeOut, SelectionActionId.Squiggly)) assertTrue("the row $id", compose.present(SelectionTags.action(id)))
        }
    }

    @Test fun copyPutsExactlyTheSelectedTextOnTheClipboardAsPlainText() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).performClick()
            compose.waitFor("the clipboard to hold the word") { clipboardText() == "beta" }
            compose.waitFor("the selection to go with the action") { selection.selection == null && !compose.present(SelectionTags.MENU) }
            val clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!
            assertEquals("plain text", "text/plain", clip.description.getMimeType(0))
        }
    }

    @Test fun whenTheAuthorRestrictedCopyingCopyIsUnavailableWithTheReasonAndSearchStillWorks() {
        compose.withOpenDocument(context, fixture(Fixtures.OWNER_RESTRICTED)) { session ->
            val selection = selectionOf(session)
            // the clipboard holds something else, and must still hold it afterwards
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(null, "kept"))
            }
            longPressOn(session, "restrictedpage1")
            compose.waitFor("the selection") { selection.selection != null }
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            assertEquals("copying is restricted", false, selection.copyAllowed)
            val copy = compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).fetchSemanticsNode().config
            assertTrue("Copy is marked unavailable", copy.contains(SemanticsProperties.Disabled))
            // Share text sends the same text to another app: unavailable too, with its own reason (F-04: the app blocks every restricted action); Search for this stays allowed
            val share = compose.onNodeWithTag(SelectionTags.action(SelectionActionId.ShareText)).fetchSemanticsNode().config
            assertTrue("Share text is marked unavailable", share.contains(SemanticsProperties.Disabled))
            assertFalse("Search for this stays available", compose.onNodeWithTag(SelectionTags.action(SelectionActionId.SearchForThis)).fetchSemanticsNode().config.contains(SemanticsProperties.Disabled))
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).performClick()
            compose.waitFor("D-12") { compose.present(SelectionTags.DIALOG) }
            saveScreenshot("d12-copy-restricted")
            compose.onNodeWithText("Copy is unavailable", substring = true).assertExists()
            compose.onNodeWithText("author", substring = true).assertExists()
            compose.onNodeWithText("does not allow copying. You can still read and search it.", substring = true).assertExists()
            assertEquals("nothing was copied", "kept", clipboardText())
            compose.onNodeWithTag(SelectionTags.DIALOG_OK).performClick()
            compose.waitFor("the dialog to close") { !compose.present(SelectionTags.DIALOG) }
            // and a tap on Share text gives the sharing reason, and nothing is shared
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.ShareText)).performClick()
            compose.waitFor("D-12 for sharing") { compose.present(SelectionTags.DIALOG) }
            compose.onNodeWithText("so its text can't be shared. You can still read and search it.", substring = true).assertExists()
            compose.onNodeWithTag(SelectionTags.DIALOG_OK).performClick()
            compose.waitFor("the dialog to close again") { !compose.present(SelectionTags.DIALOG) }
            // and searching stays allowed (F-31)
            compose.onNodeWithTag(SearchTags.BUTTON).performClick()
            compose.waitFor("S-04's box") { compose.present(SearchTags.FIELD) }
            compose.onNodeWithTag(SearchTags.FIELD).performTextInput("restrictedpage1")
            compose.waitFor("a match") { compose.present(SearchTags.STATUS) && compose.onNodeWithTag(SearchTags.STATUS).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }.contains("1 of 1") }
        }
    }

    // ---------------------------------------------------------------- the actions

    @Test fun selectAllOnPageSelectsTheWholePageAndCopyHoldsItsText() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "$line ${it + 1}" }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.SelectAllOnPage)).performClick()
            compose.waitFor("the whole line") { selection.selection?.text == "$line 1" }
            compose.waitFor("the menu again") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).performClick()
            compose.waitFor("the page's text on the clipboard") { clipboardText() == "$line 1" }
        }
    }

    @Test fun highlightMarksTheSelectionWithTheExistingOperationAndTheSelectionGoes() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            val ledger = app().editLedgers.forDocument(session.id)
            val before = ledger.unsavedCount.value
            longPressOn(session, "gamma")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Highlight)).performClick()
            compose.waitFor("the highlight in the journal") { ledger.unsavedCount.value == before + 1 }
            compose.waitFor("the selection to go") { selection.selection == null }
        }
    }

    @Test fun searchForThisOpensS04WithTheSelectedWordAndSearchesIt() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "$line ${it + 1}" }) { session ->
            val search = searchOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.SearchForThis)).performClick()
            compose.waitFor("S-04") { compose.present(SearchTags.FIELD) }
            compose.waitFor("the matches of the word") { search.model.state.query == "beta" && search.model.state.hits.size == 2 }
            assertTrue(search.open)
        }
    }

    @Test fun shareTextRunsAndTheSelectionGoes() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "alpha")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.ShareText)).performClick()
            compose.waitFor("the selection to go with the action") { selection.selection == null }
            Thread.sleep(1_000)
            RealTouch.back() // the system's share sheet (if an app takes text) is closed again
            Thread.sleep(500)
        }
    }

    // ---------------------------------------------------------------- the handles, a tap elsewhere, Back

    @Test fun theEndHandleDraggedOverTheNextPageSelectsAcrossPages() {
        compose.withOpenDocument(context, SearchSelectSupport.small(3) { "$line ${it + 1}" }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "gamma")
            compose.waitFor("the selection") { selection.selection != null }
            // the end handle: its knob is under the last line's lower right corner
            val last = selection.selection!!.parts.last().quads.last()
            val density = context.resources.displayMetrics.density
            val corner = compose.rootPointOf(session, 0, last.lrX, last.lrY)
            val knob = Offset(corner.x, corner.y + 8f * density)
            val target = compose.wordRect(session, "gamma", page = 1).centre
            val to = compose.rootPointOf(session, 1, target.x, target.y)
            compose.onRoot().performTouchInput {
                down(knob)
                moveTo(Offset((knob.x + to.x) / 2f, (knob.y + to.y) / 2f))
                moveTo(to)
                up()
            }
            compose.waitFor("the selection to run over two pages") { selection.selection?.parts?.size == 2 }
            val text = selection.selection!!.text
            assertTrue("it starts with the word and goes on over the next page: $text", text.startsWith("gamma 1") && text.contains("alpha beta"))
            assertEquals(listOf(0, 1), selection.selection!!.parts.map { it.page })
        }
    }

    @Test fun aTapAwayFromTheSelectionClearsIt() {
        compose.withOpenDocument(context, SearchSelectSupport.small(3) { "$line ${it + 1}" }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the selection") { selection.selection != null }
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            Thread.sleep(500)
            // a tap on blank page, off the menu, the page pill and the scrubber and far from the handles: the first of these places that is on the screen and clear. The pill and the scrubber lie over the pages: on the
            // unfolded Pixel Fold (1840 x 2208, a top bar 28 px shorter than the emulator's) the point of page 2 fell on the pill, which opens "Go to page" and keeps the selection (days 5 and 7)
            val controls = listOf(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.PILL, com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.SCRUBBER)
                .flatMap { compose.onAllNodesWithTag(it).fetchSemanticsNodes() }.map { it.touchBoundsInRoot }
            val menu = compose.onNodeWithTag(SelectionTags.MENU).fetchSemanticsNode().boundsInRoot
            val handles = compose.rootPointOf(session, 0, 100f, 40f)
            val screenHeight = compose.onRoot().fetchSemanticsNode().boundsInRoot.height
            // only pages that are on the screen (a wide window shows fewer of them)
            val blank = listOf(2 to 150f, 1 to 150f, 0 to 150f, 2 to 40f, 1 to 40f, 0 to 250f).filter { (page, _) -> compose.present(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(page)) }
                .map { (page, x) -> compose.rootPointOf(session, page, x, 140f) }
                .first { p -> !menu.contains(p) && controls.none { it.contains(p) } && kotlin.math.abs(p.y - handles.y) > 100f && p.y > 0f && p.y < screenHeight }
            compose.onRoot().performTouchInput { click(blank) }
            compose.waitFor("the selection to be cleared") { selection.selection == null && !compose.present(SelectionTags.MENU) }
        }
    }

    @Test fun aLongPressOnBlankPageSelectsNothing() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            val blank = compose.pointInPageBox(session, 0, 150f, 140f)
            compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(0)).performTouchInput { longClick(blank) }
            Thread.sleep(1_000)
            assertNull(selection.selection)
            assertFalse(compose.present(SelectionTags.MENU))
        }
    }

    @Test fun backClearsTheSelectionBeforeAnythingElse() {
        compose.withOpenDocument(context, SearchSelectSupport.small(1) { line }) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "beta")
            compose.waitFor("the selection") { selection.selection != null }
            RealTouch.back()
            compose.waitFor("the selection to go") { selection.selection == null }
            assertTrue("the document is still open", compose.present(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(0)))
        }
    }

    // ---------------------------------------------------------------- accessibility

    @Test fun theAccessibilityChecksPassOnTheSelectionMenuAndOnD12() {
        compose.withOpenDocument(context, fixture(Fixtures.OWNER_RESTRICTED)) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "restrictedpage1")
            compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
            compose.checkAccessibility()
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).performClick()
            compose.waitFor("D-12") { compose.present(SelectionTags.DIALOG) }
            compose.checkAccessibility()
            assertTrue(selection.restrictedAction != null)
        }
    }
}
