// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.home.DraftWarning
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.home.HomeMarker
import com.tworabbitssoftware.foldmark.feature.home.HomeScreen
import com.tworabbitssoftware.foldmark.feature.home.HomeState
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.home.Recovered
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** WO-11 on Home as the user sees it: the 30-day warning in the design's words, its markers, and a recovered entry's actions and question. */
class HomeScreenM6bTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val now = 1_800_000_000_000L
    private fun entry(n: Int, name: String) = RecentEntry(DocumentId("doc-$n"), "content://example/document/$n", name, "Downloads", now - 1_000, page = 3, pageCount = 12)

    private val old = HomeItem(entry(1, "Čačak lease agreement.pdf"), WorkState.Unsaved, draftDays = 31)
    private val recoveredPlain = HomeItem(entry(2, "Recovered document"), WorkState.Clean, recovered = Recovered(unsavedChanges = 0))
    private val recoveredChanges = HomeItem(entry(3, "Recovered document"), WorkState.Unsaved, recovered = Recovered(unsavedChanges = 2))
    private val recoveredUntrusted = HomeItem(entry(4, "Recovered document"), WorkState.Unsaved, recovered = Recovered(unsavedChanges = 1, canRemove = false, unreadableNotes = true))
    private val recoveredCopied = HomeItem(entry(5, "Recovered document"), WorkState.Unsaved, recovered = Recovered(unsavedChanges = 1, canRemove = true, unreadableNotes = true, sizeBytes = 3 * 1024 * 1024, copyName = "Sabac copy.pdf"))

    private val opened = ArrayList<String>()
    private val shown = ArrayList<String>()
    private val oks = ArrayList<String>()
    private val removed = ArrayList<String>()
    private val savedCopies = ArrayList<String>()

    private fun show(state: HomeState, withCopy: Boolean = true) {
        compose.setContent {
            FoldmarkTheme {
                HomeScreen(
                    state = state,
                    nowMillis = now,
                    thumbnail = { null },
                    onOpenFile = {},
                    onOpen = { opened += it.entry.id.value },
                    onFindFile = {},
                    onRemove = { item, confirmed -> removed += "${item.entry.id.value}:$confirmed" },
                    onSaveRecoveredCopy = if (withCopy) ({ savedCopies += it.entry.id.value }) else null,
                    onWarningShown = { shown += it.entry.id.value },
                    onDismissWarning = { oks += it.entry.id.value },
                )
            }
        }
    }

    @Test fun theWarningSaysWhatTheDesignSaysWithOpenItAndOkAndStartsItsClockWhenItIsShown() {
        show(HomeState(listOf(old), remember = true, loading = false, warnings = listOf(DraftWarning(old, 31))))
        compose.onNodeWithTag(HomeTags.warning(old.entry.id)).assertIsDisplayed()
        compose.onNodeWithText("Unsaved changes will be removed soon").assertIsDisplayed()
        compose.onNodeWithText(
            "“Čačak lease agreement.pdf” has changes from 31 days ago that were never saved. They'll be removed in 3 days unless you open the file and save them.",
        ).assertIsDisplayed()
        compose.waitForIdle()
        assertEquals("its showing is told to the app", listOf("doc-1"), shown)
        compose.onNodeWithTag(HomeTags.warningOpen(old.entry.id)).performClick()
        assertEquals(listOf("doc-1"), opened)
        compose.onNodeWithTag(HomeTags.warningOk(old.entry.id)).performClick()
        assertEquals(listOf("doc-1"), oks)
    }

    @Test fun theOldDraftsEntryShowsUnsavedChangesWithItsAge() {
        show(HomeState(listOf(old), remember = true, loading = false))
        assertEquals(HomeMarker.UnsavedChangesOld, old.marker)
        compose.onNodeWithTag(HomeTags.marker(old.entry.id), useUnmergedTree = true).assertTextEquals("Unsaved changes, 31 days old")
    }

    @Test fun noWarningCardWithoutAWarning() {
        show(HomeState(listOf(old), remember = true, loading = false))
        compose.onNodeWithTag(HomeTags.warning(old.entry.id)).assertDoesNotExist()
        assertTrue(shown.isEmpty())
    }

    @Test fun aRecoveredEntryOpensItsActionsNotAFileAndOffersSaveACopyAndRemove() {
        show(HomeState(listOf(recoveredChanges), remember = true, loading = false))
        compose.onNodeWithTag(HomeTags.marker(recoveredChanges.entry.id), useUnmergedTree = true).assertTextEquals("Recovered, with unsaved changes")
        compose.onNodeWithTag(HomeTags.row(recoveredChanges.entry.id)).performClick()
        compose.waitForIdle()
        assertTrue("a tap on its row opens no file", opened.isEmpty())
        compose.onNodeWithTag(HomeTags.SHEET).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_OPEN).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_SHARE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY).performClick()
        assertEquals(listOf("doc-3"), savedCopies)
    }

    @Test fun aRecoveredEntryWithoutChangesIsMarkedRecoveredCopy() {
        show(HomeState(listOf(recoveredPlain), remember = true, loading = false))
        assertEquals(HomeMarker.Recovered, recoveredPlain.marker)
        compose.onNodeWithTag(HomeTags.marker(recoveredPlain.entry.id), useUnmergedTree = true).assertTextEquals("Recovered copy")
    }

    @Test fun removingARecoveredEntryAsksFirstAndNamesTheUnsavedChanges() {
        show(HomeState(listOf(recoveredChanges), remember = true, loading = false))
        compose.onNodeWithTag(HomeTags.more(recoveredChanges.entry.id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).performClick()
        compose.waitForIdle()
        assertTrue("nothing is removed before the answer", removed.isEmpty())
        compose.onNodeWithText("Remove this recovered document and its 2 unsaved changes?").assertIsDisplayed()
        compose.onNodeWithText("This deletes Foldmark's copy of it (", substring = true).assertIsDisplayed()
        assertTrue("nothing about unreadable notes when every note could be read", compose.onAllNodes(androidx.compose.ui.test.hasText("couldn't read all of its notes", substring = true)).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag(HomeTags.CONFIRM_REMOVE).performClick()
        assertEquals(listOf("doc-3:true"), removed)
    }

    @Test fun aRecoveredEntryWhoseLedgerCannotBeTrustedOffersOnlySaveACopyWithTheReason() {
        show(HomeState(listOf(recoveredUntrusted), remember = true, loading = false))
        compose.onNodeWithTag(HomeTags.more(recoveredUntrusted.entry.id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE_REASON).assertIsDisplayed()
    }

    /** MIN-1 (the architect): after a copy was saved and read back, Remove is offered for an entry whose notes could not be read, and its question says so. */
    @Test fun afterACopyWasSavedRemoveIsOfferedForAnEntryWhoseNotesCouldNotBeReadAndTheQuestionSaysSo() {
        show(HomeState(listOf(recoveredCopied), remember = true, loading = false))
        compose.onNodeWithTag(HomeTags.more(recoveredCopied.entry.id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE_REASON).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Remove this recovered document?").assertIsDisplayed()
        compose.onNodeWithText("Foldmark couldn't read all of its notes. This deletes Foldmark's copy of it (3", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Your copy is safe in “Sabac copy.pdf”. The file itself, if it still exists elsewhere, isn't touched.", substring = true).assertIsDisplayed()
    }

    @Test fun withoutASaveACopyHandlerTheActionIsNotShownNeverADeadItem() {
        show(HomeState(listOf(recoveredPlain), remember = true, loading = false), withCopy = false)
        compose.onNodeWithTag(HomeTags.more(recoveredPlain.entry.id)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY).assertDoesNotExist()
        compose.onNodeWithTag(HomeTags.SHEET_REMOVE).assertIsDisplayed()
    }
}
