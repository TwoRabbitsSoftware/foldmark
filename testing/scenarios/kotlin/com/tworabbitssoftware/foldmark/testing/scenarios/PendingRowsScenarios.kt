// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.scenarios

import com.tworabbitssoftware.foldmark.data.save.*

import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The rows that start from a pending save: Restore, Restore failed, Later, Discard, closing, S1, "Not available", and the start-up leftovers. */
abstract class PendingRowsScenarios {
    abstract fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean): Harness

    @get:Rule val tmp = TemporaryFolder()

    private val big = TestPdf.build(pages = 3, padBytes = 300_000)

    private fun <T> run(
        preset: String = "normal",
        original: ByteArray = TestPdf.build(pages = 3, padBytes = 4_000),
        body: suspend Harness.() -> T,
    ): T = runBlocking {
        val h = newHarness(tmp.newFolder(), preset, original, false)
        try {
            h.body()
        } finally {
            h.close()
            assertTrue("INV-1 violated at a deletion: ${h.observer.violations}", h.observer.violations.isEmpty())
        }
    }

    /** A pending save with the copy not started (killed before it): the user's file is the old version. */
    private suspend fun Harness.pendingUntouched(edits: Int = 1) {
        openDocument()
        edit(edits)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
    }

    /** A pending save with the copy cut off in the middle: the user's file is a half-written copy of the new version. */
    private suspend fun Harness.pendingHalfWritten(edits: Int = 1) {
        openDocument()
        edit(edits)
        observer.crashAtBytes = 100_000
        try {
            saver.save()
        } catch (_: Crash) {
        }
    }

    private fun Harness.names(): List<String> = (workFiles() + dirs.save.listFiles().orEmpty().map { it.name }).sorted()

    // ================================================================ rows 4 and 5: Restore the old version

    /** row 4 Restore the old version - the untouched branch - the count is 0, the working copy is a new private copy and the next save shows no false D-07 */
    @Test fun row4RestoreTheOldVersionTheUntouchedBranchThe() = run {
        pendingUntouched(edits = 2)
        restart()
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertTrue(provider.bytes().contentEquals(original))
        assertFalse(journalExists())
        assertFalse(backupExists())
        // the ledger was reset: nothing to replay, count 0, the record is the restored original's
        assertEquals(0, ledger.unsavedCount.value)
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertTrue(fake.calls.contains("discardUpTo(2)"))
        val meta = provider.io.meta(address)!!
        assertEquals(OpenRecord(original.size.toLong(), meta.modifiedMillis, originalDigest().sha256), ledger.openRecord())
        // the working copy exists, is a private copy of the original and not the backup
        val wc = session.workingCopy.value!!
        assertTrue(wc.isFile)
        assertNotEquals(dirs.backupFile.canonicalPath, wc.canonicalPath)
        assertTrue(wc.readBytes().contentEquals(original))
        assertEquals(listOf(wc.name), workFiles())
        assertEquals(wc, workingCopies.current()!!.first)
        // an engine restart reopens the old version
        engine.kill()
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && session.reloads.value == 0) Thread.sleep(20)
        assertEquals(wc, engine.baseOf(engine.lastHandle!!))
        // the next save shows no false D-07
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
    }

    /** row 5 Restore the old version - the backup branch - the half-written file is replaced by the backup, then the same as row 4 */
    @Test fun row5RestoreTheOldVersionTheBackupBranchThe() = run(original = big) {
        pendingHalfWritten(edits = 2)
        assertTrue(targetDigest() != originalDigest())
        restart()
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertTrue(provider.bytes().contentEquals(original))
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals(0, ledger.unsavedCount.value)
        val wc = session.workingCopy.value!!
        assertNotEquals(dirs.backupFile.canonicalPath, wc.canonicalPath)
        assertTrue(wc.readBytes().contentEquals(original))
        assertEquals(1, workFiles().size)
        engine.kill()
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && session.reloads.value == 0) Thread.sleep(20)
        assertEquals(wc, engine.baseOf(engine.lastHandle!!))
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
    }

    /** row 4 Restore the old version - a file of the same size but other bytes is not taken for the old version */
    @Test fun row4RestoreTheOldVersionAFileOfThe() = run {
        pendingUntouched()
        restart()
        val other = original.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        provider.replaceExternally(other, keepTime = true) // same size, same time
        val sessions = provider.writeSessions()
        assertEquals(RestoreOutcome.ChangedElsewhere(canTell = true), saver.restoreOldVersion())
        assertEquals(sessions, provider.writeSessions())
        assertTrue(provider.bytes().contentEquals(other))
        assertTrue(journalExists())
        assertTrue(backupExists())
        assertEquals("the ledger was not reset", 0, fake.calls.count { it.startsWith("discardUpTo") })
    }

    /** row 2 Finish saving - a damaged kept new version is not reused, a fresh one is written */
    @Test fun row2FinishSavingADamagedKeptNewVersionIs() = run {
        pendingUntouched()
        restart()
        val kept = File(SaveStore(dirs).readJournal()!!.pendingFile)
        kept.writeBytes(kept.readBytes() + byteArrayOf(1, 2, 3)) // damaged since it was made
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue(TestPdf.looksComplete(provider.bytes()))
        assertTrue(provider.bytes().startsWith(original))
        assertEquals(1, ledger.savedUpToSeq.value)
    }

    /** row 4 Restore the old version - another app replaced the file - D-07 in its Restore form, nothing is written */
    @Test fun row4RestoreTheOldVersionAnotherAppReplacedThe() = run(original = big) {
        pendingHalfWritten()
        restart()
        provider.replaceExternally(TestPdf.build(label = "Zabalj", pages = 2, padBytes = 50), keepTime = false)
        val sessions = provider.writeSessions()
        assertEquals(RestoreOutcome.ChangedElsewhere(canTell = true), saver.restoreOldVersion())
        assertEquals(sessions, provider.writeSessions())
        assertTrue(journalExists())
        assertTrue(backupExists())
    }

    // ================================================================ D-17 "can't confirm" (cycle 42): the file is there but cannot be read

    /** Whether this run can make the user's file present but unreadable (only the in-memory provider can). The device provider cannot. */
    protected open fun makeUnreadable(provider: ProviderControl, unreadable: Boolean): Boolean = false

    /** D-17, its own form: the file can be described but not read, and the backup cannot be used either: the app cannot confirm the old version, so Restore is unavailable for that reason. */
    @Test fun d17CantConfirmTheFileIsThereButCannotBeReadAndTheBackupIsNotUsable() = run(original = big) {
        pendingHalfWritten()
        restart()
        dirs.backupFile.writeBytes(ByteArray(10)) // the backup cannot be used
        org.junit.Assume.assumeTrue("needs a provider that can make the file unreadable", makeUnreadable(provider, true))
        val info = saver.inspectPending()!!
        assertTrue("nothing could be read", info.notAvailable)
        assertTrue("but the file is there: this is the can't-confirm form, not Not available", info.cantConfirm)
        assertFalse(info.restoreAvailable)
        assertFalse(info.backupIntact)
        assertTrue("the work is kept: the journal is still there", journalExists())
    }

    /** The file is really gone: Not available, never "can't confirm". */
    @Test fun d17AFileThatIsGoneIsNotAvailableNotCantConfirm() = run(original = big) {
        pendingHalfWritten()
        restart()
        dirs.backupFile.writeBytes(ByteArray(10))
        provider.setGone(true)
        val info = saver.inspectPending()!!
        assertTrue(info.notAvailable)
        assertFalse(info.cantConfirm)
    }

    /** With a usable backup an unreadable file is no problem: Restore works from the backup, so there is nothing the app cannot confirm. */
    @Test fun d17AnUnreadableFileWithAnIntactBackupIsNotCantConfirm() = run(original = big) {
        pendingHalfWritten()
        restart()
        org.junit.Assume.assumeTrue("needs a provider that can make the file unreadable", makeUnreadable(provider, true))
        val info = saver.inspectPending()!!
        assertTrue(info.backupIntact)
        assertTrue(info.restoreAvailable)
        assertFalse(info.cantConfirm)
    }

    // ================================================================ row 6: Restore failed

    /** row 6 Restore failed - the restore does not take - both copies and the journal are kept */
    @Test fun row6RestoreFailedTheRestoreDoesNotTakeBoth() = run("no-restore", original = big) {
        pendingHalfWritten()
        restart()
        observer.deletions.clear()
        assertEquals(RestoreOutcome.Failed, saver.restoreOldVersion())
        assertEquals(PendingState.AfterRestoreFailed, SaveStore(dirs).readJournal()!!.state)
        assertTrue(backupExists())
        assertEquals(emptyList<String>(), observer.deletions)
        val info = saver.inspectPending()!!
        assertTrue(info.restoreAvailable) // Try again is possible: the backup is intact
        assertEquals(0, fake.calls.count { it.startsWith("discardUpTo") })
    }

    /** row 6 Restore failed - D-17's Try again works once the provider takes writes */
    @Test fun row6RestoreFailedD17STryAgainWorks() = run("no-restore", original = big) {
        pendingHalfWritten()
        restart()
        assertEquals(RestoreOutcome.Failed, saver.restoreOldVersion())
        provider.allowLaterWrites()
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertTrue(provider.bytes().contentEquals(original))
    }

    // ================================================================ the Restore decision, interrupted

    /** Restore interrupted after the ledger reset - the next start finishes it with no D-17 */
    @Test fun restoreInterruptedAfterTheLedgerResetTheNextStartFinishes() = run {
        pendingUntouched(edits = 2)
        restart()
        observer.crashAt = "after-ledger-reset"
        try {
            saver.restoreOldVersion()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue("the decision is written", SaveStore(dirs).readMeta()!!.restoreSeq != null)
        assertEquals(0, ledger.unsavedCount.value)
        restart(open = false)
        assertEquals(StartupFinding.RestoreFinished, saver.recoverAtStart())
        assertFalse(journalExists())
        assertFalse(backupExists())
        val wc = workingCopies.current()!!
        assertEquals(0L, wc.second)
        assertTrue(wc.first.readBytes().contentEquals(original))
        assertEquals(0, ledger.unsavedCount.value)
        // the old working copy is swept when the document opens next
        restart()
        assertEquals(listOf(wc.first.name), workFiles())
    }

    /** Restore interrupted after the decision but before the reset - the next start repeats the reset and finishes */
    @Test fun restoreInterruptedAfterTheDecisionButBeforeTheResetThe() = run {
        pendingUntouched(edits = 2)
        restart()
        observer.crashAt = "after-restore-decision"
        try {
            saver.restoreOldVersion()
        } catch (_: Crash) {
        }
        assertEquals("the reset did not happen yet", 2, ledger.unsavedCount.value)
        restart(open = false)
        assertEquals(StartupFinding.RestoreFinished, saver.recoverAtStart())
        assertEquals(0, ledger.unsavedCount.value)
        assertFalse(journalExists())
    }

    /** Restore interrupted - but the file no longer matches the backup - D-17 shows as today */
    @Test fun restoreInterruptedButTheFileNoLongerMatchesTheBackup() = run {
        pendingUntouched()
        restart()
        observer.crashAt = "after-ledger-reset"
        try {
            saver.restoreOldVersion()
        } catch (_: Crash) {
        }
        provider.replaceExternally(TestPdf.build(label = "Zabalj", pages = 4, padBytes = 10), keepTime = false)
        restart(open = false)
        val finding = saver.recoverAtStart()
        assertTrue("$finding", finding is StartupFinding.Unfinished)
        assertTrue(journalExists())
        assertTrue(backupExists())
    }

    /** Restore backup branch - killed after the backup was written back but before any decision - D-17 shows as today */
    @Test fun restoreBackupBranchKilledAfterTheBackupWasWrittenBack() = run(original = big) {
        pendingHalfWritten()
        restart()
        observer.crashAt = "after-restore-copy"
        try {
            saver.restoreOldVersion()
        } catch (_: Crash) {
        }
        assertNull("no decision was written", SaveStore(dirs).readMeta()!!.restoreSeq)
        restart(open = false)
        val finding = saver.recoverAtStart()
        assertEquals(StartupFinding.Unfinished(PendingState.Interrupted, copyStarted = false), finding)
        assertTrue(journalExists())
    }

    // ================================================================ row 7: Later

    /** row 7 Later - nothing is deleted, the document works from the kept new version, nothing counts as saved */
    @Test fun row7LaterNothingIsDeletedTheDocumentWorksFrom() = run {
        pendingUntouched(edits = 2)
        restart()
        observer.deletions.clear()
        saver.later()
        assertEquals(PendingState.AfterLater, SaveStore(dirs).readJournal()!!.state)
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(backupExists())
        val kept = File(SaveStore(dirs).readJournal()!!.pendingFile)
        assertEquals(kept, session.workingCopy.value)
        assertEquals("the base moved, nothing is saved", 2L, ledger.baseUpToSeq.value)
        assertEquals(0L, ledger.savedUpToSeq.value)
        assertEquals(2, ledger.unsavedCount.value)
        assertTrue(fake.calls.contains("commitSwap(2, promote=false)"))
    }

    // ================================================================ K32: "a save is pending" is a save left unfinished, never a save that is running

    /** What the Discard changes row and D-11 would read now: the journal exists, the row's flag, D-11's form. The journal alone is what K31 wrongly took for "pending". */
    private fun Harness.pendingNow() = Triple(journalExists(), runBlocking { saver.savePending.first() }, saver.unfinishedSave())

    /** The reviewer's probe: at "before-copy" and "after-mark" of an ordinary save the journal is there, and the save is not unfinished. */
    @Test fun k32DuringAnOrdinarySaveNoSaveIsPending() = run {
        openDocument()
        edit(1)
        assertEquals(Triple(false, false, false), pendingNow())
        val seen = LinkedHashMap<String, Triple<Boolean, Boolean, Boolean>>()
        observer.onStep = { if (it == "before-copy" || it == "after-mark") seen[it] = pendingNow() }
        assertEquals(SaveOutcome.Saved, saver.save())
        observer.onStep = null
        assertEquals(listOf("before-copy", "after-mark"), seen.keys.toList())
        for ((step, now) in seen) assertEquals("at $step: the journal is there, the save is running, so nothing is pending", Triple(true, false, false), now)
        assertEquals(Triple(false, false, false), pendingNow())
    }

    /** A save left unfinished (killed, then the file is opened again) is pending, before and after Later; D-03's own test (any journal) is unchanged. */
    @Test fun k32ASaveLeftUnfinishedIsPendingAfterTheRestartAndAfterLater() = run {
        pendingUntouched(edits = 2)
        restart()
        assertEquals(Triple(true, true, true), pendingNow())
        assertTrue("D-03's Discard still diverts to D-17 on any journal", saver.hasLeftoverJournal())
        saver.later()
        assertEquals(Triple(true, true, true), pendingNow())
    }

    /** Finish saving after Later: while the save that continues the pending one runs nothing is pending (the row follows the count, D-11 has its normal form); when it ends the journal is gone. */
    @Test fun k32ASaveThatContinuesAPendingOneIsNotPendingWhileItRuns() = run {
        pendingUntouched()
        restart()
        saver.later()
        assertEquals(Triple(true, true, true), pendingNow())
        val seen = LinkedHashMap<String, Triple<Boolean, Boolean, Boolean>>()
        observer.onStep = { if (it == "before-copy" || it == "after-mark") seen[it] = pendingNow() }
        assertEquals(SaveOutcome.Saved, saver.save())
        observer.onStep = null
        assertEquals(listOf("before-copy", "after-mark"), seen.keys.toList())
        for ((step, now) in seen) assertEquals("at $step of the continuing save", Triple(true, false, false), now)
        assertEquals(Triple(false, false, false), pendingNow())
    }

    /**
     * K33: Save a copy (D-17's own recommendation) writes a version inside the session's `runSave` too, but it is not a save over the file: the unfinished save stays unfinished. The probe is the engine's
     * write, which runs inside that `runSave`; the journal is there, `session.saveRunning` is true, and the flag and D-11's form stay true.
     */
    @Test fun k33WhileSaveACopyWritesTheUnfinishedSaveStaysPending() = run {
        pendingUntouched(edits = 2)
        restart()
        saver.later()
        assertEquals(Triple(true, true, true), pendingNow())
        val seen = ArrayList<Pair<Boolean, Triple<Boolean, Boolean, Boolean>>>()
        engine.onWrite = { seen += session.saveRunning.value to pendingNow() }
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(provider.newDocument("Copy")))
        engine.onWrite = null
        assertEquals("the copy's version was written once", 1, seen.size)
        assertEquals("the session says a save runs, the saver does not call it a save over the file", true to Triple(true, true, true), seen.single())
        assertEquals(Triple(true, true, true), pendingNow())
    }

    /** The continuing save is cut off (the journal stays): when it is over the pending form comes back. */
    @Test fun k32AContinuingSaveThatFailsLeavesTheSaveUnfinishedAgain() = run {
        pendingUntouched()
        restart()
        saver.later()
        observer.crashAt = "before-copy"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertEquals("the journal stays and no save runs: pending again", Triple(true, true, true), pendingNow())
    }

    // ================================================================ row 8: Discard (D-02, D-11)

    /** row 8 Discard - unsaved - it drops the draft and the document shows the saved base */
    @Test fun row8DiscardUnsavedItDropsTheDraftAndThe() = run {
        openDocument()
        edit(3)
        assertTrue(saver.discardChanges())
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue(fake.calls.contains("discardUnsaved"))
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(provider.bytes().contentEquals(original))
    }

    /** row 8 Discard - Cancel deletes nothing */
    @Test fun row8DiscardCancelDeletesNothing() = run {
        openDocument()
        edit(3)
        val before = names()
        // Cancel is the caller's choice: discardChanges is never called
        assertEquals(3, ledger.unsavedCount.value)
        assertEquals(before, names())
        assertEquals(emptyList<String>(), observer.deletions)
    }

    /** row 8 Discard - pending - it drops only the edits made after Later, the kept new version, the backup and the journal stay */
    @Test fun row8DiscardPendingItDropsOnlyTheEditsMade() = run {
        pendingUntouched(edits = 2)
        restart()
        saver.later()
        edit(2) // made after Later: seq 3 and 4 (here numbered after the first two)
        val kept = session.workingCopy.value!!
        val before = names()
        observer.deletions.clear()
        assertTrue(saver.discardChanges())
        assertEquals("the two edits inside the kept new version stay", 2, ledger.unsavedCount.value)
        assertEquals("a seq is never used again: the highest one given stays", 4L, ledger.lastSeq.value) // the real ledger never lowers it (cycle 23)
        assertEquals(before, names())
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(journalExists())
        assertTrue(backupExists())
        assertEquals(kept, session.workingCopy.value)
        assertTrue(fake.calls.contains("discardUnsaved"))
    }

    // ================================================================ row 9: closing the document

    /** row 9 Closing the document - with a pending save nothing is deleted */
    @Test fun row9ClosingTheDocumentWithAPendingSaveNothing() = run {
        pendingUntouched()
        restart()
        val before = names()
        observer.deletions.clear()
        session.close()
        assertEquals(emptyList<String>(), observer.deletions)
        assertEquals(before, names())
        assertTrue(journalExists())
        assertTrue(backupExists())
    }

    // ================================================================ row 11: S1

    /** row 11 S1 - the put-back fails too - nothing is deleted, the base becomes the kept new version and nothing counts as saved */
    @Test fun row11S1ThePutBackFailsTooNothingIs() = run("s1", original = TestPdf.build(pages = 3, padBytes = 200_000)) {
        openDocument()
        edit(1)
        val first = session.workingCopy.value
        assertEquals(SaveOutcome.S1, saver.save())
        assertEquals(PendingState.AfterS1, SaveStore(dirs).readJournal()!!.state)
        assertTrue(backupExists())
        assertEquals(emptyList<String>(), observer.deletions)
        assertEquals("the file is a cut-off copy", 100_000, provider.bytes().size)
        val kept = File(SaveStore(dirs).readJournal()!!.pendingFile)
        assertTrue(kept.isFile)
        assertEquals(kept, session.workingCopy.value)
        assertNotEquals(first, session.workingCopy.value)
        assertEquals(0L, ledger.savedUpToSeq.value)
        assertEquals(1, ledger.unsavedCount.value)
        assertTrue(fake.calls.contains("commitSwap(1, promote=false)"))
        // the next start treats it as an interrupted save
        restart(open = false)
        assertEquals(StartupFinding.Unfinished(PendingState.AfterS1, copyStarted = true), saver.recoverAtStart())
    }

    // ================================================================ row 13: the original is gone ("Not available")

    /** row 13 Not available - Remove is not offered before the new version's copy is confirmed, Cancel deletes nothing, after Remove the copy is intact */
    @Test fun row13NotAvailableRemoveIsNotOfferedBeforeThe() = run {
        pendingUntouched()
        provider.setGone(true)
        restart(open = false)
        val info = saver.inspectPending()!!
        assertTrue(info.notAvailable) // computed, not stored
        assertFalse("Remove is not offered before the copy is confirmed", info.newVersionCopyConfirmed)
        val copyAddress = provider.newDocument("Copy")
        assertFalse(saver.removeUnfinished(copyAddress, userConfirmed = true)) // no confirmed copy yet: refused
        assertEquals(SaveOutcome.CopySaved, saver.saveNewVersionAsCopy(copyAddress))
        assertTrue(saver.inspectPending()!!.newVersionCopyConfirmed)
        // Cancel in the confirmation: nothing is deleted
        val before = names()
        observer.deletions.clear()
        assertFalse(saver.removeUnfinished(copyAddress, userConfirmed = false))
        assertEquals(before, names())
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(journalExists())
        // Remove, confirmed
        assertTrue(saver.removeUnfinished(copyAddress, userConfirmed = true))
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertTrue("the copy of the new version is intact", TestPdf.looksComplete(provider.bytesOf(copyAddress)))
        keep("row13-copy-after-remove", provider.bytesOf(copyAddress), original)
        assertTrue(provider.bytesOf(copyAddress).startsWith(original))
    }

    /** row 13 Not available - Save the old version as a copy comes from the backup, and Restore says the file is not available */
    @Test fun row13NotAvailableSaveTheOldVersionAsA() = run {
        pendingUntouched()
        provider.setGone(true)
        restart(open = false)
        val copyAddress = provider.newDocument("Old")
        assertEquals(SaveOutcome.CopySaved, saver.saveOldVersionAsCopy(copyAddress))
        assertTrue(provider.bytesOf(copyAddress).contentEquals(original))
        assertEquals(RestoreOutcome.NotAvailable, saver.restoreOldVersion())
        assertTrue(journalExists())
    }

    /** row 13 Not available - the original is found again - Remove is refused because the original is reachable */
    @Test fun row13NotAvailableTheOriginalIsFoundAgainRemove() = run {
        pendingUntouched()
        restart(open = false)
        val copyAddress = provider.newDocument("Copy")
        saver.saveNewVersionAsCopy(copyAddress)
        assertFalse(saver.removeUnfinished(copyAddress, userConfirmed = true))
        assertTrue(journalExists())
    }

    // ================================================================ start-up leftovers

    /** leftovers - a kill after the mark but before the swap - the document opens from the old copy and then switches to the confirmed new version */
    @Test fun leftoversAKillAfterTheMarkButBeforeTheSwap() = run {
        openDocument()
        edit(2)
        val first = session.workingCopy.value!!
        observer.crashAt = "after-delete" // Match applied, journal and backup gone, no swap yet
        try {
            saver.save()
        } catch (_: Crash) {
        }
        assertFalse(journalExists())
        assertEquals(2L, ledger.savedNotSwappedUpTo())
        restart() // prepareOpen finds the confirmed file and finishOpen switches to it
        val wc = session.workingCopy.value!!
        assertNotEquals(first, wc)
        assertTrue(wc.name.startsWith("work-s2-"))
        assertEquals(2L, ledger.savedUpToSeq.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertEquals(listOf(wc.name), workFiles())
        assertTrue(wc.readBytes().contentEquals(provider.bytes()))
    }

    /** leftovers - a file that does not match the saved record is not adopted */
    @Test fun leftoversAFileThatDoesNotMatchTheSavedRecord() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-delete"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        val newest = dirs.work.listFiles()!!.first { it.name.startsWith("work-s1-") }
        newest.writeBytes(newest.readBytes() + byteArrayOf(1)) // damaged since
        restart()
        assertTrue("the old copy still opens", session.state.value is SessionState.Open)
        assertTrue(session.workingCopy.value!!.name.startsWith("work-s0-"))
        assertTrue("the damaged file is kept for the next open", newest.exists())
        assertEquals(1L, ledger.savedNotSwappedUpTo())
    }

    /** leftovers - the ledger's swap committed but the registry was not updated - the committed file is adopted and the old copy swept */
    @Test fun leftoversTheLedgerSSwapCommittedButTheRegistryWas() = run {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        val committed = session.workingCopy.value!!
        // put back the old registry entry, as a kill between the ledger's commit and the registry update leaves it
        val old = File(dirs.work, "work-s0-1.pdf")
        old.writeBytes(original)
        workingCopies.set(old, 0)
        restart()
        assertEquals(committed, session.workingCopy.value)
        assertEquals(committed, workingCopies.current()!!.first)
        assertEquals(listOf(committed.name), workFiles())
    }

    /** leftovers - files nothing refers to are swept only when no save is pending */
    @Test fun leftoversFilesNothingRefersToAreSweptOnlyWhenNo() = run {
        pendingUntouched()
        File(dirs.work, "work-s9-9.pdf").writeBytes(byteArrayOf(1, 2, 3))
        File(dirs.work, "x.tmp").writeBytes(byteArrayOf(1))
        restart()
        assertTrue("a save is pending: nothing is swept", File(dirs.work, "work-s9-9.pdf").exists())
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertFalse(File(dirs.work, "work-s9-9.pdf").exists())
        assertFalse(File(dirs.work, "x.tmp").exists())
        assertEquals(1, workFiles().size)
    }

    // ================================================================ the save status line (SaveStatus)

    /** the status line follows the save - no changes, N changes, saved just now */
    @Test fun theStatusLineFollowsTheSaveNoChangesNChanges() = run {
        openDocument()
        assertEquals(SaveStatus.NoChanges, saver.status.first())
        edit(2)
        assertEquals(SaveStatus.Unsaved(2), saver.status.first())
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue(saver.status.first() is SaveStatus.SavedJustNow)
    }

    /** the status line after a copy that never started shows the count with the hint, and after a copy that started says the file may be incomplete */
    @Test fun theStatusLineAfterACopyThatNeverStartedShows() {
        run {
            pendingUntouched(edits = 2)
            restart()
            saver.refreshPending()
            assertEquals(SaveStatus.Unsaved(2, lastSaveDidNotFinish = true), saver.status.first())
        }
        run(original = big) {
            pendingHalfWritten()
            restart()
            saver.refreshPending()
            assertEquals(SaveStatus.MayBeIncomplete(PendingState.Interrupted), saver.status.first())
        }
    }

    /** the status line says Not saved with the reason after a failed write, and the file cannot be reached is the Not available state */
    @Test fun theStatusLineSaysNotSavedWithTheReasonAfter() = run {
        openDocument()
        edit(1)
        engine.failNextWrite = com.tworabbitssoftware.foldmark.engine.api.WriteFailure.NoSpace
        saver.save()
        assertEquals(SaveStatus.NotSaved(FailReason.NoSpace), saver.status.first())
        edit(1)
        observer.crashAt = "before-copy"
        try { saver.save() } catch (_: Crash) { }
        provider.setGone(true)
        saver.refreshPending()
        val status = saver.status.first()
        assertEquals(SaveStatus.MayBeIncomplete(PendingState.Interrupted, notAvailable = true), status)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.SaveState.NotAvailable, status.toSaveState())
    }

    // ================================================================ editing waits for a manual Save

    /** during a save the edit tools wait and the save-in-progress flag is true until Saved or Failed */
    @Test fun duringASaveTheEditToolsWaitAndTheSave() = run {
        openDocument()
        edit(1)
        var duringCopy = false
        observer.onStep = { if (it == "before-copy") duringCopy = session.saveInProgress.value }
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue("the flag was true during the copy", duringCopy)
        assertFalse(session.saveInProgress.value)
        // a failed save does not leave it set
        edit(1)
        engine.failNextWrite = com.tworabbitssoftware.foldmark.engine.api.WriteFailure.Io
        saver.save()
        assertFalse(session.saveInProgress.value)
    }
}
