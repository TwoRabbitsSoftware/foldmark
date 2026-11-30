// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.feature.recovery.ShareSheet
import com.tworabbitssoftware.foldmark.feature.recovery.ShareState
import com.tworabbitssoftware.foldmark.feature.recovery.ShareTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * SH-05 as the user sees it, in the design's three states: unsaved changes (SH-05_*_unsaved-changes), a pending save with the old version
 * (SH-05_*_pending-save-old-version) and a pending save whose old version is unavailable (SH-05_*_pending-save-old-unavailable). The words are the design's.
 * Screenshots in light and dark at 200% text go to the evidence folder.
 */
class ShareSheetScreenTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val taps = ArrayList<String>()

    private fun show(state: ShareState, dark: Boolean = false, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                FoldmarkTheme(darkTheme = dark) {
                    ShareSheet(state, onShareWithChanges = { taps += "changes" }, onShareOriginal = { taps += "original" }, onDismiss = { taps += "close" })
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(ShareTags.SHEET).assertIsDisplayed()
    }

    private val unsaved = ShareState.Choosing("Lease agreement.pdf", changes = 4, original = OriginalShare.LastSaved, canShareChanges = true)
    private val oldVersion = ShareState.Choosing("Insurance claim.pdf", changes = 3, original = OriginalShare.OldVersion, canShareChanges = true)
    private val oldUnavailable = ShareState.Choosing("Insurance claim.pdf", changes = 3, original = OriginalShare.Unavailable, canShareChanges = true)

    private fun detail(tag: String) = compose.onNodeWithTag(ShareTags.DETAIL + "-" + tag, useUnmergedTree = true)

    @Test fun unsavedChangesOffersWithChangesAndOriginalInTheWordsOfTheDesign() {
        show(unsaved)
        compose.onNodeWithText("Share “Lease agreement.pdf”").assertIsDisplayed()
        compose.onNodeWithText("Then Android’s share sheet opens").assertIsDisplayed()
        compose.onNodeWithText("Share with changes").assertIsDisplayed()
        detail(ShareTags.WITH_CHANGES).assertTextEquals("Includes your 4 unsaved changes. The file itself isn’t changed.")
        compose.onNodeWithText("Share original").assertIsDisplayed()
        detail(ShareTags.ORIGINAL).assertTextEquals("The file as it was last saved, without your changes.")
        compose.onNodeWithTag(ShareTags.ORIGINAL).performClick()
        compose.onNodeWithTag(ShareTags.WITH_CHANGES).performClick()
        compose.onNodeWithTag(ShareTags.CLOSE).performClick()
        assertEquals(listOf("original", "changes", "close"), taps)
    }

    @Test fun oneUnsavedChangeSaysChangeNotChanges() {
        show(unsaved.copy(changes = 1))
        detail(ShareTags.WITH_CHANGES).assertTextEquals("Includes your 1 unsaved change. The file itself isn’t changed.")
    }

    @Test fun aPendingSaveWithAnIntactBackupOffersTheOldVersionAndSaysTheLastSaveDidNotFinish() {
        show(oldVersion)
        compose.onNodeWithText("The last save didn’t finish. Then Android’s share sheet opens").assertIsDisplayed()
        detail(ShareTags.WITH_CHANGES).assertTextEquals("Your complete new version, with all 3 changes. The file itself isn’t changed.")
        compose.onNodeWithText("Share the old version").assertIsDisplayed()
        detail(ShareTags.ORIGINAL).assertTextEquals("The version from before the save, taken from its backup. Your changes aren’t included.")
        compose.onNodeWithText("Share original").assertDoesNotExist()
        compose.onNodeWithTag(ShareTags.ORIGINAL).performClick()
        assertEquals(listOf("original"), taps)
    }

    @Test fun aPendingSaveWithADamagedBackupShowsTheOldVersionUnavailableWithTheReasonAndItDoesNothing() {
        show(oldUnavailable)
        compose.onNodeWithText("Share the old version").assertIsDisplayed()
        detail(ShareTags.ORIGINAL_UNAVAILABLE).assertTextEquals("The file may be incomplete. Share with changes, or finish saving first.")
        compose.onNodeWithTag(ShareTags.ORIGINAL_UNAVAILABLE).assertIsNotEnabled()
        compose.onNodeWithTag(ShareTags.ORIGINAL_UNAVAILABLE).performClick()
        assertEquals("an unavailable choice does nothing", emptyList<String>(), taps)
        compose.onNodeWithTag(ShareTags.WITH_CHANGES).assertIsDisplayed() // with changes is still there
    }

    @Test fun aPendingSaveWithNoLaterChangesSaysTheCompleteNewVersionWithoutACount() {
        show(oldVersion.copy(changes = 0))
        detail(ShareTags.WITH_CHANGES).assertTextEquals("Your complete new version. The file itself isn’t changed.")
    }

    @Test fun aReadOnlyDocumentShowsWithChangesUnavailableWithTheReasonAndShareOriginalStillWorks() {
        // 04, SH-05 (cycle 37): "Share with changes" is shown unavailable, with 04's words; "Share original" (or the old version) stays
        show(unsaved.copy(canShareChanges = false))
        compose.onNodeWithText("Share with changes").assertIsDisplayed()
        compose.onNodeWithTag(ShareTags.WITH_CHANGES).assertDoesNotExist()
        detail(ShareTags.WITH_CHANGES_UNAVAILABLE).assertTextEquals("Earlier unsaved changes can't be shown on this file, so they can't be shared yet.")
        compose.onNodeWithTag(ShareTags.WITH_CHANGES_UNAVAILABLE).assertIsNotEnabled()
        compose.onNodeWithTag(ShareTags.WITH_CHANGES_UNAVAILABLE).performClick()
        assertEquals("an unavailable choice does nothing", emptyList<String>(), taps)
        compose.onNodeWithTag(ShareTags.ORIGINAL).assertIsDisplayed()
        compose.onNodeWithTag(ShareTags.ORIGINAL).performClick()
        assertEquals(listOf("original"), taps)
    }

    @Test fun aReadOnlyDocumentWithAPendingSaveStillOffersTheOldVersion() {
        show(oldVersion.copy(canShareChanges = false))
        compose.onNodeWithText("Share the old version").assertIsDisplayed()
        compose.onNodeWithTag(ShareTags.ORIGINAL).assertIsDisplayed()
        detail(ShareTags.WITH_CHANGES_UNAVAILABLE).assertTextEquals("Earlier unsaved changes can't be shown on this file, so they can't be shared yet.")
    }

    @Test fun theErrorFormForAnUnavailableWithChangesGivesTheSameReasonNotTheOldWords() {
        show(ShareState.Failed(null))
        compose.onNodeWithTag(ShareTags.DETAIL).assertTextEquals("Earlier unsaved changes can't be shown on this file, so they can't be shared yet.")
        compose.onNodeWithText("This document has no changes of its own to share.").assertDoesNotExist()
    }

    @Test fun preparingFileAndTheErrorFormsSayTheirWords() {
        show(ShareState.Preparing)
        compose.onNodeWithText("Preparing file").assertIsDisplayed()
    }

    @Test fun couldNotPrepareTheFileGivesTheReason() {
        show(ShareState.Failed(FailReason.NoSpace))
        compose.onNodeWithText("Could not prepare the file").assertIsDisplayed()
        compose.onNodeWithTag(ShareTags.DETAIL).assertTextEquals("Nothing was shared, and your file and your changes are as they were: storage full.")
    }

    // ---------------------------------------------------------------- the screenshots (light and dark, 200% text)

    private fun shot(name: String) {
        compose.waitForIdle()
        // the sheet is a window of its own, over the page: the whole screen is taken, not the test activity's root
        Thread.sleep(600) // the sheet has finished sliding in
        val bitmap: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("evidence"), "share").also { it.mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun screenshotUnsavedChangesLight() {
        show(unsaved, dark = false)
        shot("SH-05_compact_light_unsaved-changes")
    }

    @Test fun screenshotUnsavedChangesDark() {
        show(unsaved, dark = true)
        shot("SH-05_compact_dark_unsaved-changes")
    }

    @Test fun screenshotPendingOldVersionLight() {
        show(oldVersion, dark = false)
        shot("SH-05_compact_light_pending-save-old-version")
    }

    @Test fun screenshotPendingOldVersionDark() {
        show(oldVersion, dark = true)
        shot("SH-05_compact_dark_pending-save-old-version")
    }

    @Test fun screenshotPendingOldUnavailableLight() {
        show(oldUnavailable, dark = false)
        shot("SH-05_compact_light_pending-save-old-unavailable")
    }

    @Test fun screenshotPendingOldUnavailableDark() {
        show(oldUnavailable, dark = true)
        shot("SH-05_compact_dark_pending-save-old-unavailable")
    }

    @Test fun screenshotPendingOldVersionAt200PercentText() {
        show(oldVersion, dark = false, fontScale = 2f)
        shot("SH-05_compact_light_pending-save-old-version_text-200")
    }

    @Test fun screenshotUnavailableDarkAt200PercentText() {
        show(oldUnavailable, dark = true, fontScale = 2f)
        shot("SH-05_compact_dark_pending-save-old-unavailable_text-200")
    }
}
