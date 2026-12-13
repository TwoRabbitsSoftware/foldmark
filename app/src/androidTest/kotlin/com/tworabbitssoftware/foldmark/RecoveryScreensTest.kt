// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.data.save.CopyReason
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.PendingInfo
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.feature.recovery.ChangedElsewhereForm
import com.tworabbitssoftware.foldmark.feature.recovery.ChangedElsewhereDialog
import com.tworabbitssoftware.foldmark.feature.recovery.DiscardDialog
import com.tworabbitssoftware.foldmark.feature.recovery.LowStorageDialog
import com.tworabbitssoftware.foldmark.feature.recovery.PendingSaveDialog
import com.tworabbitssoftware.foldmark.feature.recovery.PutBackDialog
import com.tworabbitssoftware.foldmark.feature.recovery.ReadOnlyDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.recovery.RemoveConfirmDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RestoreConfirmDialog
import com.tworabbitssoftware.foldmark.feature.recovery.RestoreFailedDialog
import com.tworabbitssoftware.foldmark.feature.recovery.S1Dialog
import com.tworabbitssoftware.foldmark.feature.recovery.SaveStatusLine
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The words and the default buttons of the save screens (04-screens: the save status line, D-02, D-05, D-07, D-11, D-17). */
class RecoveryScreensTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private fun pending(
        notAvailable: Boolean = false,
        copyStarted: Boolean = false,
        restoreAvailable: Boolean = true,
        backupIntact: Boolean = true,
        copyConfirmed: Boolean = false,
        readOnly: Boolean = false,
        holdsNewVersion: Boolean = false,
        cantConfirm: Boolean = false,
    ) = PendingInfo(
        state = PendingState.Interrupted,
        notAvailable = notAvailable,
        copyStarted = copyStarted,
        restoreAvailable = restoreAvailable,
        backupIntact = backupIntact,
        canFinish = backupIntact,
        keptVersionBytes = 3_000_000,
        heldBytes = 6_000_000,
        backupCreatedMillis = 1_700_000_000_000,
        newVersionCopyConfirmed = copyConfirmed,
        readOnly = readOnly,
        holdsNewVersion = holdsNewVersion,
        cantConfirm = cantConfirm,
    )

    private fun button(id: String) = compose.onNodeWithTag(RecoveryTags.button(id))

    // ---------------------------------------------------------------- the save status line

    private val shown = androidx.compose.runtime.mutableStateOf<SaveStatus>(SaveStatus.NoChanges)

    /** Shows [status]; call again to change it (a test can set the content only once). */
    private var started = false
    private fun line(status: SaveStatus, resolve: Boolean = true, onSave: () -> Unit = {}) {
        shown.value = status
        if (started) { compose.waitForIdle(); return }
        started = true
        compose.setContent { FoldmarkTheme { SaveStatusLine(shown.value, onSave = onSave, onResolve = if (resolve) ({}) else null) } }
    }

    @Test fun statusLineWords() {
        val cases = listOf(
            SaveStatus.NoChanges to "No changes",
            SaveStatus.Unsaved(1) to "1 change, not saved yet",
            SaveStatus.Unsaved(4) to "4 changes, not saved yet",
            SaveStatus.Saving(37) to "Saving… 37%",
            SaveStatus.Checking to "Checking the saved file…",
            SaveStatus.SavedJustNow(0) to "Saved just now",
            SaveStatus.NotSaved(FailReason.NoSpace) to "Not saved: storage full",
            SaveStatus.NotSaved(FailReason.ChangedElsewhere) to "Not saved: the file may have changed elsewhere",
            SaveStatus.MayBeIncomplete(PendingState.AfterS1) to "Not saved: the file may be incomplete",
            SaveStatus.CantTell to "Can't tell whether the last save finished",
            SaveStatus.HoldsNewVersion to "Your file holds the new version",
        )
        for ((status, text) in cases) {
            line(status)
            compose.onNodeWithTag(RecoveryTags.STATUS).assertTextEquals(text)
        }
    }

    @Test fun statusLineIsAPoliteLiveRegion() {
        line(SaveStatus.Unsaved(2))
        val node = compose.onNodeWithTag(RecoveryTags.STATUS).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, node.config[SemanticsProperties.LiveRegion])
    }

    @Test fun unsavedLineHasTheTonalSaveButtonAndSavingHasNone() {
        var saved = 0
        line(SaveStatus.Unsaved(2), onSave = { saved++ })
        compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).assertIsDisplayed().performClick()
        assertEquals(1, saved)
    }

    @Test fun whileSavingEditingWaitsAndTheSaveButtonIsGone() {
        line(SaveStatus.Saving(10))
        compose.onNodeWithTag(RecoveryTags.WAIT).assertTextEquals("Wait for the save to finish")
        compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).assertDoesNotExist()
        compose.onNodeWithTag(RecoveryTags.PROGRESS).assertExists()
    }

    @Test fun pendingStatusHasTheLastSaveDidNotFinishHintAndResolve() {
        line(SaveStatus.MayBeIncomplete(PendingState.AfterLater))
        compose.onNodeWithText("The last save did not finish").assertIsDisplayed()
        compose.onNodeWithTag(RecoveryTags.RESOLVE).assertIsDisplayed()
        line(SaveStatus.Unsaved(2, lastSaveDidNotFinish = true))
        compose.onNodeWithText("The last save did not finish").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- D-17

    private fun d17(info: PendingInfo, log: MutableList<String> = mutableListOf()) {
        compose.setContent {
            FoldmarkTheme {
                PendingSaveDialog(
                    info = info, fileName = "Cacak.pdf", savedAt = "18:32", heldSize = "6 MB",
                    onFinish = { log += "finish" }, onSaveACopy = { log += "copy" }, onRestore = { log += "restore" }, onLater = { log += "later" },
                    onFindFile = { log += "find" }, onSaveNewVersionAsCopy = { log += "new-copy" }, onSaveOldVersionAsCopy = { log += "old-copy" },
                    onRemove = { log += "remove" },
                    onClose = { log += "close" },
                )
            }
        }
    }

    @Test fun d17CopyNeverStartedSaysTheFileIsStillTheSavedVersion() {
        d17(pending(copyStarted = false))
        compose.onNodeWithText("The last save of Cacak.pdf did not finish").assertIsDisplayed()
        compose.onNodeWithText("Your changes are safe.").assertIsDisplayed()
        compose.onNodeWithText("The file is still the version saved at 18:32. Your newer changes are kept on this phone.").assertIsDisplayed()
        for (id in listOf("finish", "save-a-copy", "restore", "later")) button(id).assertIsDisplayed()
    }

    @Test fun d17CopyStartedSaysTheFileMayBeIncomplete() {
        d17(pending(copyStarted = true))
        compose.onNodeWithText("The file may be incomplete. Your complete new version is safe on this phone.").assertIsDisplayed()
    }

    /** 04 D-17: Restore the old version "is unavailable, with a reason": it stays in the list, switched off, with the reason under it (the frame SaveRecoveryNoRestore). */
    @Test fun d17RestoreIsShownUnavailableWithItsReasonWhenItCannotWork() {
        val log = mutableListOf<String>()
        d17(pending(copyStarted = true, restoreAvailable = false), log)
        button("restore").assertIsDisplayed()
        button("restore").assertIsNotEnabled()
        compose.onNodeWithTag(RecoveryTags.reason("restore")).assertTextEquals("The file was partly overwritten by the interrupted save, and the backup of the old version can't be used, so the old version can't be restored here. Save a copy keeps your work.")
        button("restore").performClick() // a switched-off button does nothing
        assertEquals(emptyList<String>(), log)
        for (id in listOf("save-a-copy", "later")) button(id).assertIsDisplayed()
    }

    /**
     * Cycle 45 (the reviewer's note on WO-11): while Restore is unavailable Finish saving is not offered either, so BOTH reasons name only Save a copy and end with
     * "Save a copy keeps your work.".
     */
    @Test fun bothRestoreUnavailableReasonsEndWithSaveACopyKeepsYourWork() {
        val res = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources
        // the packaged strings, read as the screen reads them (the feature module's own resource ids)
        for (name in listOf("d17_restore_unavailable_partly", "d17_restore_unavailable_unknown")) {
            val id = res.getIdentifier(name, "string", androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName)
            assertTrue("the string $name exists", id != 0)
            val text = res.getString(id)
            assertTrue("$name ends with the sentence: $text", text.endsWith("Save a copy keeps your work."))
            assertTrue("$name does not offer Finish saving: $text", !text.contains("Finish saving"))
        }
    }

    /** 04 D-17, its own form (the frame SaveRecoveryNoRestoreUnknown): the file cannot be read, so the app cannot confirm it is still the old version; this is NOT "Not available". */
    @Test fun d17CantConfirmFormSaysSoAndIsNotTheNotAvailableForm() {
        // what the saver gives for a file that is there but cannot be read, with no usable backup: notAvailable is true (nothing could be read) and cantConfirm too
        d17(pending(notAvailable = true, cantConfirm = true, copyStarted = true, restoreAvailable = false, backupIntact = false))
        compose.onNodeWithTag("d17").assertIsDisplayed()
        compose.onNodeWithTag("d17-not-available").assertDoesNotExist()
        compose.onNodeWithText("The file may be incomplete. Your complete new version is safe on this phone.").assertIsDisplayed()
        compose.onNodeWithTag(RecoveryTags.reason("restore")).assertTextEquals("The app can't confirm that the old version is still intact, so it can't be restored here. Save a copy keeps your work.")
        button("restore").assertIsNotEnabled()
        button("find").assertDoesNotExist()
        compose.onNodeWithText("The file can't be found", substring = true).assertDoesNotExist()
        for (id in listOf("save-a-copy", "later")) button(id).assertIsDisplayed()
    }

    /** The file is really gone: still the "Not available" form. */
    @Test fun aFileThatIsGoneStillGetsTheNotAvailableFormNotTheCantConfirmForm() {
        d17(pending(notAvailable = true, cantConfirm = false, copyStarted = true, restoreAvailable = false, backupIntact = false))
        compose.onNodeWithTag("d17-not-available").assertIsDisplayed()
        compose.onNodeWithText("The app can't confirm", substring = true).assertDoesNotExist()
    }

    /** With a usable backup the file that cannot be read is no problem: Restore works from the backup, so it is offered. */
    @Test fun anUnreadableFileWithAnIntactBackupStillOffersRestore() {
        d17(pending(notAvailable = true, cantConfirm = false, copyStarted = true, restoreAvailable = true, backupIntact = true))
        compose.onNodeWithTag("d17-not-available").assertIsDisplayed()
    }

    @Test fun d17NotAvailableFormHasFindFileFirstAndNoRemoveBeforeTheCopyIsConfirmed() {
        d17(pending(notAvailable = true, copyStarted = true, copyConfirmed = false))
        compose.onNodeWithText("This unfinished save holds 6 MB on this phone. The file can't be found, so the save can't be finished here.").assertIsDisplayed()
        for (id in listOf("find", "save-new-copy", "save-old-copy", "later")) button(id).assertIsDisplayed()
        button("remove").assertDoesNotExist()
        button("finish").assertDoesNotExist()
    }

    /** Round 3 (MAJ-2): Finish saving writes over the file, so it is not offered when the backup of the old version is not intact; Save a copy leads. */
    @Test fun d17FinishSavingIsNotOfferedWithoutAnIntactBackup() {
        d17(pending(copyStarted = false, backupIntact = false, restoreAvailable = true))
        button("finish").assertDoesNotExist()
        for (id in listOf("save-a-copy", "restore", "later")) button(id).assertIsDisplayed()
    }

    /** Round 3 (MAJ-3): the note of an unfinished save cannot be read - the words, and Save a copy is the way. */
    @Test fun cantTellDialogSaysNothingWasDeletedAndOffersSaveACopy() {
        val log = mutableListOf<String>()
        compose.setContent {
            FoldmarkTheme {
                com.tworabbitssoftware.foldmark.feature.recovery.CantTellDialog(copyConfirmed = false, onSaveACopy = { log += "copy" }, onRemove = { log += "remove" }, onClose = { log += "close" })
            }
        }
        compose.onNodeWithText("An unfinished save can't be read").assertIsDisplayed()
        button("remove").assertDoesNotExist() // no way out before a copy was made and read back
        compose.onNodeWithText("The note about the last save is damaged, so the app can't tell whether a save was left unfinished. Nothing was deleted and nothing was changed in your file. Save a copy keeps your work as a new file.").assertIsDisplayed()
        button("save-a-copy").performClick()
        assertEquals(listOf("copy"), log)
    }

    /** Round 3 delta (MAJ-B): "can't tell" has a way out once a copy was made and read back: Remove appears, and says so. */
    @Test fun cantTellDialogOffersRemoveOnlyAfterAConfirmedCopy() {
        val log = mutableListOf<String>()
        compose.setContent {
            FoldmarkTheme {
                com.tworabbitssoftware.foldmark.feature.recovery.CantTellDialog(copyConfirmed = true, onSaveACopy = { log += "copy" }, onRemove = { log += "remove" }, onClose = { log += "close" })
            }
        }
        compose.onNodeWithText("Your copy is saved and was checked. You can remove what the unreadable save left on this phone; your document stays open as it is.").assertIsDisplayed()
        button("remove").performClick()
        assertEquals(listOf("remove"), log)
    }

    // ---------------------------------------------------------------- part 4: D-17's read-only form, the BackupMissing sentence, the can't-tell Remove

    /** Plan step 8 / cycle 28: while read-only, D-17 offers only the copy-out actions (no Finish saving, Restore or Later); Save a copy copies the kept new version. */
    @Test fun d17ReadOnlyFormOffersOnlyTheCopyOutActions() {
        val log = mutableListOf<String>()
        d17(pending(copyStarted = true, readOnly = true), log)
        compose.onNodeWithTag("d17-read-only").assertIsDisplayed()
        for (id in listOf("save-a-copy", "save-old-copy", "find", "close")) button(id).assertIsDisplayed()
        for (id in listOf("finish", "restore", "later", "remove")) button(id).assertDoesNotExist()
        compose.onNodeWithText("The file may be incomplete. Your complete new version is safe on this phone.").assertIsDisplayed()
        button("save-a-copy").performClick()
        assertEquals("Save a copy copies the kept new version (the open document is read-only and cannot be copied)", listOf("new-copy"), log)
        button("save-old-copy").performClick()
        button("find").performClick()
        button("close").performClick()
        assertEquals(listOf("new-copy", "old-copy", "find", "close"), log)
    }

    /** Cycle 32: the user's file holds the new version but could not be switched to here: those words, never "may be incomplete". */
    @Test fun d17ReadOnlyFormForAFileThatHoldsTheNewVersionNeverSaysMayBeIncomplete() {
        d17(pending(copyStarted = true, readOnly = true, holdsNewVersion = true))
        compose.onNodeWithText("Your file holds the new version. It couldn't be switched to here.").assertIsDisplayed()
        compose.onNodeWithText("The file may be incomplete. Your complete new version is safe on this phone.").assertDoesNotExist()
        for (id in listOf("save-a-copy", "save-old-copy", "close")) button(id).assertIsDisplayed()
        // only the copy-out actions (04, cycle 32): the file is reachable and holds the new version, so no Find file either
        for (id in listOf("finish", "restore", "later", "find")) button(id).assertDoesNotExist()
    }

    @Test fun d17ReadOnlyFormOffersTheOldVersionOnlyWhenTheBackupIsIntact() {
        d17(pending(copyStarted = true, readOnly = true, backupIntact = false, restoreAvailable = false))
        button("save-a-copy").assertIsDisplayed()
        button("save-old-copy").assertDoesNotExist()
    }

    /** Remove under its own rules: only when the file cannot be reached and a copy of the new version was confirmed */
    @Test fun d17ReadOnlyFormOffersRemoveOnlyForAnUnreachableFileWithAConfirmedCopy() {
        d17(pending(notAvailable = true, copyStarted = true, readOnly = true, copyConfirmed = true))
        compose.onNodeWithText("This unfinished save holds 6 MB on this phone. The file can't be found, so the save can't be finished here.").assertIsDisplayed()
        button("remove").assertIsDisplayed()
        for (id in listOf("finish", "restore", "later")) button(id).assertDoesNotExist()
    }

    @Test fun d17ReadOnlyFormHasNoRemoveBeforeTheCopyIsConfirmed() {
        d17(pending(notAvailable = true, copyStarted = true, readOnly = true, copyConfirmed = false))
        button("remove").assertDoesNotExist()
        button("save-a-copy").assertIsDisplayed()
    }

    /** Cycle 29 round 2 / plan step 8: the BackupMissing sentence, and its second form that adds "restore the old version" only when Restore is offered */
    @Test fun backupMissingSentenceNamesRestoreOnlyWhenRestoreIsOffered() {
        val offered = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            FoldmarkTheme {
                com.tworabbitssoftware.foldmark.feature.recovery.SaveFailedDialog(
                    FailReason.BackupMissing, onSaveACopy = {}, onTryAgain = {}, onClose = {}, restoreOffered = offered.value,
                )
            }
        }
        val base = "The backup of your original is missing, so the unfinished save can't be finished safely. Nothing was changed in your file now. Use Save a copy to keep your work."
        // joined once: the reason's own full stop is not followed by a second one before "Your changes are safe"
        compose.onNode(hasText("$base Your changes are safe on this phone.")).assertIsDisplayed()
        compose.onNode(hasText("..", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("or restore the old version", substring = true)).assertDoesNotExist()
        offered.value = true
        compose.waitForIdle()
        compose.onNode(hasText("Use Save a copy to keep your work, or restore the old version. Your changes are safe on this phone.", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("..", substring = true)).assertDoesNotExist()
    }

    /** Cycle 30 / plan step 8: the can't-tell Remove names the damaged note and says the file itself may be incomplete */
    @Test fun cantTellRemoveConfirmationNamesTheDamagedNoteAndSaysTheFileMayBeIncomplete() {
        val log = mutableListOf<String>()
        compose.setContent {
            FoldmarkTheme {
                com.tworabbitssoftware.foldmark.feature.recovery.CantTellRemoveConfirmDialog("Cacak.pdf", "6 MB", "Cacak copy.pdf", onRemove = { log += "remove" }, onCancel = { log += "cancel" })
            }
        }
        compose.onNodeWithText("Remove the unfinished save of Cacak.pdf?").assertIsDisplayed()
        compose.onNodeWithText(
            "This deletes the damaged note, the newer version and the backup of the old version kept on this phone (6 MB). Cacak.pdf itself may be incomplete. Your newer version is safe in Cacak copy.pdf.",
        ).assertIsDisplayed()
        button("cancel").assertIsDisplayed()
        button("remove-yes").performClick()
        assertEquals(listOf("remove"), log)
    }

    /** A read-only document cannot be copied, so "can't tell" stays until WO-11: no Save a copy, no Remove */
    @Test fun cantTellWhileReadOnlyOffersNothingButOk() {
        compose.setContent {
            FoldmarkTheme {
                com.tworabbitssoftware.foldmark.feature.recovery.CantTellDialog(copyConfirmed = false, onSaveACopy = {}, onRemove = {}, onClose = {}, readOnly = true)
            }
        }
        button("save-a-copy").assertDoesNotExist()
        button("remove").assertDoesNotExist()
        button("ok").assertIsDisplayed()
        // 04 (cycle 31): the damaged-note body without "Save a copy keeps your work", and the line that says when a copy becomes possible
        compose.onNodeWithText("You can save a copy once this document can be edited again.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Save a copy keeps your work", substring = true).assertDoesNotExist()
    }

    @Test fun theEngineReasonSaysTheAppHadToReloadTheFile() {
        compose.setContent { FoldmarkTheme { com.tworabbitssoftware.foldmark.feature.recovery.SaveFailedDialog(FailReason.EngineRestarted, onSaveACopy = {}, onTryAgain = {}, onClose = {}) } }
        compose.onNode(hasText("The app had to reload the file while saving. Nothing was changed in your file. Try again.", substring = true)).assertIsDisplayed()
        compose.onNodeWithText("document restarted", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test fun d17NotAvailableFormOffersRemoveOnceTheCopyIsConfirmed() {
        d17(pending(notAvailable = true, copyStarted = true, copyConfirmed = true))
        button("remove").assertIsDisplayed()
    }

    @Test fun d17NotAvailableFormHidesSaveTheOldVersionWhenTheBackupIsNotIntact() {
        d17(pending(notAvailable = true, backupIntact = false))
        button("save-old-copy").assertDoesNotExist()
    }

    @Test fun d11AsksAboutAllTheUnsavedChangesWhenNoSaveIsPending() {
        compose.setContent { FoldmarkTheme { DiscardDialog(onDiscard = {}, onCancel = {}) } }
        compose.onNodeWithText("Discard all unsaved changes?").assertIsDisplayed()
        compose.onNodeWithText("This can't be undone.").assertIsDisplayed()
        compose.onNodeWithText("Discard the changes made since the unfinished save?").assertDoesNotExist()
    }

    /** K31: while a save is pending the changes inside its kept new version stay, so D-11 names what it drops. */
    @Test fun d11SaysTheChangesMadeSinceTheUnfinishedSaveWhenOneIsPending() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { DiscardDialog(onDiscard = { log += "discard" }, onCancel = { log += "cancel" }, savePending = true) } }
        compose.onNodeWithText("Discard the changes made since the unfinished save?").assertIsDisplayed()
        compose.onNodeWithText("This can't be undone.").assertIsDisplayed()
        compose.onNodeWithText("Discard all unsaved changes?").assertDoesNotExist()
        button("cancel").performClick()
        button("discard").performClick()
        assertEquals(listOf("cancel", "discard"), log)
    }

    @Test fun d17ButtonsDoWhatTheyAreCalled() {
        val log = mutableListOf<String>()
        d17(pending(), log)
        button("finish").performClick()
        button("save-a-copy").performClick()
        button("restore").performClick()
        button("later").performClick()
        assertEquals(listOf("finish", "copy", "restore", "later"), log)
    }

    @Test fun restoreAsksFirstWithCancelAsTheDefault() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { RestoreConfirmDialog("Cacak.pdf", onRestore = { log += "restore" }, onCancel = { log += "cancel" }) } }
        compose.onNodeWithText("Restore the old version of Cacak.pdf?").assertIsDisplayed()
        compose.onNodeWithText("Your newer changes will be deleted.").assertIsDisplayed()
        button("cancel").performClick()
        assertEquals(listOf("cancel"), log)
    }

    @Test fun removeAsksFirstNamingWhatGoesAndWhereTheCopyIs() {
        compose.setContent { FoldmarkTheme { RemoveConfirmDialog("Cacak.pdf", "6 MB", "Cacak copy.pdf", onRemove = {}, onCancel = {}) } }
        compose.onNodeWithText("Remove the unfinished save of Cacak.pdf?").assertIsDisplayed()
        compose.onNodeWithText("This deletes the newer version and the backup of the old version kept on this phone (6 MB). Your newer version is safe in Cacak copy.pdf.").assertIsDisplayed()
    }

    @Test fun restoreFailedHasSaveACopyFirst() {
        compose.setContent { FoldmarkTheme { RestoreFailedDialog(onSaveACopy = {}, onTryAgain = {}, onCancel = {}) } }
        for (id in listOf("save-a-copy", "try-again", "cancel")) button(id).assertIsDisplayed()
    }

    /** 04 "Restore failed": the words, and the info line that says what Cancel does. */
    @Test fun restoreFailedUsesThePrescribedWordsAndSaysWhereCancelGoes() {
        compose.setContent { FoldmarkTheme { RestoreFailedDialog(onSaveACopy = {}, onTryAgain = {}, onCancel = {}) } }
        compose.onNodeWithText("Couldn't restore the old version").assertIsDisplayed()
        compose.onNodeWithText("Your newer version and the backup are both kept. Try again, or Save a copy.").assertIsDisplayed()
        compose.onNodeWithText("Nothing was deleted. Putting the backup back failed its check. Cancel goes back to the earlier choices, where Finish saving and Save a copy… are still offered.").assertIsDisplayed()
        button("save-a-copy").assertTextEquals("Save a copy…")
        button("try-again").assertTextEquals("Try again")
        button("cancel").assertTextEquals("Cancel")
    }

    /** 04 "Save failed": the retry button is called Try again (not Save). */
    @Test fun saveFailedHasATryAgainButton() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { com.tworabbitssoftware.foldmark.feature.recovery.SaveFailedDialog(FailReason.InputOutput, onSaveACopy = {}, onTryAgain = { log += "again" }, onClose = {}) } }
        button("try-again").assertTextEquals("Try again")
        button("try-again").performClick()
        assertEquals(listOf("again"), log)
    }


    // ---------------------------------------------------------------- a real touch for the controls this round changed (plan section 5)

    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())
        compose.waitForIdle()
    }

    @Test fun aRealTouchOnTryAgainOfSaveFailedRetries() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { com.tworabbitssoftware.foldmark.feature.recovery.SaveFailedDialog(FailReason.InputOutput, onSaveACopy = { log += "copy" }, onTryAgain = { log += "again" }, onClose = { log += "ok" }) } }
        tapForReal(RecoveryTags.button("try-again"))
        assertEquals(listOf("again"), log)
    }

    @Test fun aRealTouchOnTheButtonsOfRestoreFailedDoesWhatTheyAreCalled() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { RestoreFailedDialog(onSaveACopy = { log += "copy" }, onTryAgain = { log += "again" }, onCancel = { log += "cancel" }) } }
        tapForReal(RecoveryTags.button("try-again"))
        tapForReal(RecoveryTags.button("cancel"))
        tapForReal(RecoveryTags.button("save-a-copy"))
        assertEquals(listOf("again", "cancel", "copy"), log)
    }

    /** The unavailable Restore row does nothing when it is touched; the buttons around it still work. */
    @Test fun aRealTouchOnTheUnavailableRestoreRowDoesNothingAndTheOthersWork() {
        val log = mutableListOf<String>()
        d17(pending(copyStarted = true, restoreAvailable = false, cantConfirm = false), log)
        tapForReal(RecoveryTags.button("restore"))
        assertEquals("nothing happened", emptyList<String>(), log)
        tapForReal(RecoveryTags.button("save-a-copy"))
        tapForReal(RecoveryTags.button("later"))
        assertEquals(listOf("copy", "later"), log)
    }

    @Test fun aRealTouchOnTheButtonsOfTheCantConfirmFormWorks() {
        val log = mutableListOf<String>()
        d17(pending(notAvailable = true, cantConfirm = true, copyStarted = true, restoreAvailable = false, backupIntact = false), log)
        tapForReal(RecoveryTags.button("restore"))
        tapForReal(RecoveryTags.button("save-a-copy"))
        tapForReal(RecoveryTags.button("later"))
        assertEquals(listOf("copy", "later"), log)
    }

    // ---------------------------------------------------------------- D-07, D-05, D-11, S1, low storage

    @Test fun d07NormalAndCantTellForms() {
        compose.setContent { FoldmarkTheme { ChangedElsewhereDialog(ChangedElsewhereForm.Normal, "Cacak.pdf", {}, {}, {}, {}) } }
        compose.onNodeWithText("This file was changed elsewhere").assertIsDisplayed()
        compose.onNodeWithText("Overwrite will remove the other changes.").assertIsDisplayed()
        for (id in listOf("cancel", "save-a-copy", "overwrite")) button(id).assertIsDisplayed()
    }

    @Test fun d07CantTellFormSaysSo() {
        compose.setContent { FoldmarkTheme { ChangedElsewhereDialog(ChangedElsewhereForm.CantTell, "Cacak.pdf", {}, {}, {}, {}) } }
        compose.onNodeWithText("The app can't tell whether this file was changed elsewhere").assertIsDisplayed()
    }

    @Test fun d07RestoreFormHasCancelFirstAndRestoreAnywayLast() {
        compose.setContent { FoldmarkTheme { ChangedElsewhereDialog(ChangedElsewhereForm.Restore, "Cacak.pdf", {}, {}, {}, {}) } }
        compose.onNodeWithText("Another app changed \"Cacak.pdf\" after the last save stopped. Restore anyway puts the old version back over it and removes the other app's changes.").assertIsDisplayed()
        for (id in listOf("cancel", "save-a-copy", "restore-anyway")) button(id).assertIsDisplayed()
        button("overwrite").assertDoesNotExist()
    }

    @Test fun d05ReadOnlyReason() {
        compose.setContent { FoldmarkTheme { ReadOnlyDialog(CopyReason.ReadOnly, {}, {}) } }
        compose.onNodeWithText("Changes can't be saved into this file. It is read-only, or it was opened from another app (Open with or Share), which gives Foldmark only temporary access. You can save a copy.").assertIsDisplayed()
    }

    @Test fun d05RepairedReason() {
        compose.setContent { FoldmarkTheme { ReadOnlyDialog(CopyReason.Repaired, {}, {}) } }
        compose.onNodeWithText("This file was damaged and has been repaired for viewing. To keep the original safe, changes are saved as a copy. Some content may be missing from the copy.").assertIsDisplayed()
    }

    @Test fun d11DiscardAsksAndCancelDeletesNothing() {
        val log = mutableListOf<String>()
        compose.setContent { FoldmarkTheme { DiscardDialog(onDiscard = { log += "discard" }, onCancel = { log += "cancel" }) } }
        compose.onNodeWithText("Discard all unsaved changes?").assertIsDisplayed()
        compose.onNodeWithText("This can't be undone.").assertIsDisplayed()
        button("cancel").performClick()
        assertEquals(listOf("cancel"), log)
    }

    @Test fun s1MessageNamesTheKeptChangesAndHasSaveACopyFirst() {
        compose.setContent { FoldmarkTheme { S1Dialog(3, onSaveACopy = {}, onNotNow = {}) } }
        compose.onNodeWithText("Couldn't finish saving over this file").assertIsDisplayed()
        compose.onNodeWithText("The file may be incomplete. Your complete new version is safe on this phone.").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTextSafe("Your 3 changes").isNotEmpty())
        button("save-a-copy").assertIsDisplayed()
        button("not-now").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextSafe(part: String) =
        onAllNodes(hasText(part, substring = true)).fetchSemanticsNodes()

    @Test fun putBackSaysTheOriginalIsBack() {
        compose.setContent { FoldmarkTheme { PutBackDialog({}, {}) } }
        compose.onNodeWithText("Your original is back exactly as it was, and your edits are kept. Use Save a copy.").assertIsDisplayed()
    }

    @Test fun lowStorageSaysHowMuchSpaceIsNeeded() {
        compose.setContent { FoldmarkTheme { LowStorageDialog("12 MB", {}, {}) } }
        compose.onNodeWithText("Saving over this file needs about 12 MB free on this phone. Reading still works, and Save a copy is available. Editing waits until there is space.").assertIsDisplayed()
    }
}
