// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.scenarios

import com.tworabbitssoftware.foldmark.data.save.*

import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

internal fun ByteArray.startsWith(prefix: ByteArray): Boolean = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

/**
 * The INV-1 rows and the fake-provider modes of WO-2, against an in-memory provider, a stand-in engine and a ledger that keeps its marks in a file.
 * Each test also checks INV-1 at every deletion (see [RecordingObserver]). The same rows run again on the emulator against a provider in its own process.
 */
abstract class SaveRowsScenarios {
    /** Builds the rig for one test: the same scenarios run against an in-memory provider and against a provider in its own process. */
    abstract fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean): Harness

    @get:Rule val tmp = TemporaryFolder()

    private fun <T> run(
        preset: String = "normal",
        original: ByteArray = TestPdf.build(pages = 3, padBytes = 4_000),
        repaired: Boolean = false,
        body: suspend Harness.() -> T,
    ): T = runBlocking {
        val h = newHarness(tmp.newFolder(), preset, original, repaired)
        try {
            h.body()
        } finally {
            h.close()
            assertTrue("INV-1 violated at a deletion: ${h.observer.violations}", h.observer.violations.isEmpty())
        }
    }

    /** At any moment some complete version must exist: the user's file as the old or the new version, or the backup together with the kept new version. */
    private fun Harness.assertACompleteVersionExists(newDigest: Digest?) {
        val target = targetDigest()
        val old = originalDigest()
        val journal = SaveStore(dirs).readJournal()
        val ok = target == old || (newDigest != null && target == newDigest) ||
            (journal != null && File(journal.backupFile).isFile && Hashing.of(File(journal.backupFile)) == old && File(journal.pendingFile).isFile)
        assertTrue("no complete version is left: target=${target.sizeBytes} journal=${journal != null}", ok)
    }

    // ================================================================ row 1: Save

    /** row 1 Save - normal - the file holds the new version, the marks are written in order, the working copy is the saved file */
    @Test fun row1SaveNormalTheFileHoldsTheNewVersion() = run {
        val first = openDocument()
        edit(2)
        val out = saver.save()
        assertEquals(SaveOutcome.Saved, out)
        assertTrue("an incremental save starts with the old file's bytes", provider.bytes().startsWith(original))
        assertTrue(TestPdf.looksComplete(provider.bytes()))
        keep("row1-save-normal", provider.bytes(), original)
        assertFalse(journalExists())
        assertFalse(backupExists())
        // the working copy first, then the mark and the record at Match, then the swap's one ledger call
        assertEquals(listOf("commitSwap(0, promote=false)", "append(1)", "append(2)", "markSavedNotSwapped(2)", "commitSwap(2, promote=true)"), fake.calls)
        assertEquals(2L, ledger.savedUpToSeq.value)
        assertEquals(2L, ledger.baseUpToSeq.value)
        assertEquals(0, ledger.unsavedCount.value)
        val record = ledger.openRecord()
        assertEquals(OpenRecord(provider.bytes().size.toLong(), provider.modified()!!, targetDigest().sha256), record)
        // the saved file became the working copy; the old working copy is gone
        val wc = session.workingCopy.value!!
        assertTrue(wc.name.startsWith("work-s2-"))
        assertEquals(listOf(wc.name), workFiles())
        assertFalse(first.exists())
        assertEquals(wc, workingCopies.current()!!.first)
        // order: the mark before any deletion, deletions before the swap
        val steps = observer.steps
        assertTrue(steps.indexOf("after-mark") < steps.indexOf("before-delete"))
    }

    /** row 1 Save - a second save right after a save shows no D-07 and starts with the first saved version's bytes */
    @Test fun row1SaveASecondSaveRightAfterASave() = run {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        val firstSaved = provider.bytes().copyOf()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(firstSaved))
        assertTrue(provider.bytes().size > firstSaved.size)
        keep("row1-second-save", provider.bytes(), firstSaved)
        assertEquals(1, observer.steps.count { it == "after-changed-check" } - 1) // the first save also passed the check
    }

    /** row 1 Save - an engine restart after a swap reloads the new working copy */
    @Test fun row1SaveAnEngineRestartAfterASwapReloads() = run {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        val wc = session.workingCopy.value!!
        engine.kill()
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end && session.reloads.value == 0) Thread.sleep(20)
        assertEquals(1, session.reloads.value)
        assertEquals(wc, engine.baseOf(engine.lastHandle!!))
    }

    /** row 1 Save - a failed swap keeps the old document open and the next save is a full rewrite */
    @Test fun row1SaveAFailedSwapKeepsTheOldDocument() = run {
        val first = openDocument()
        edit(1)
        engine.refuseOpeningName = "work-s1-2.pdf"
        assertEquals(SaveOutcome.SavedKeptOldBase, saver.save())
        assertEquals(first, session.workingCopy.value)
        assertTrue(session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open)
        assertFalse(journalExists())
        assertEquals("the saved mark stays 'saved but not swapped'", 1L, ledger.savedNotSwappedUpTo())
        assertEquals(0, ledger.unsavedCount.value) // the entries are in the user's file from Match on: not counted, never offered back as unsaved (the real ledger)
        // the next save counts as a full rewrite
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        assertEquals(false, SaveStore(dirs).readMeta()!!.incremental)
    }

    /** row 1 Save - a failed swap replay moves nothing and the old document keeps showing */
    @Test fun row1SaveAFailedSwapReplayMovesNothingAnd() = run {
        val first = openDocument()
        edit(1)
        session.reloadHook = com.tworabbitssoftware.foldmark.core.session.ReloadHook { _, _ -> throw java.io.IOException("the replay failed") }
        assertEquals(SaveOutcome.SavedKeptOldBase, saver.save())
        assertEquals(first, session.workingCopy.value)
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertTrue(session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open)
        assertEquals("the swap's commitSwap was never called (only the recording of the first copy)", listOf("commitSwap(0, promote=false)"), fake.calls.filter { it.startsWith("commitSwap") })
    }

    /** row 1 Save - each WriteFailure shows its reason and the changes are kept */
    @Test fun row1SaveEachWriteFailureShowsItsReasonAndThe() {
        for ((failure, reason) in listOf(
            WriteFailure.NoSpace to FailReason.NoSpace,
            WriteFailure.ReadOnly to FailReason.ReadOnlyPlace,
            WriteFailure.Io to FailReason.InputOutput,
            WriteFailure.Unknown to FailReason.Unknown,
        )) {
            run {
                openDocument()
                edit(2)
                engine.failNextWrite = failure
                assertEquals(SaveOutcome.Failed(reason), saver.save())
                assertEquals(2, ledger.unsavedCount.value)
                assertEquals(0, provider.writeSessions())
                assertFalse(journalExists())
                assertEquals("no pending file is left", 1, workFiles().size)
            }
        }
    }

    /** row 1 Save - a write that ends with a broken file is caught before anything is touched */
    @Test fun row1SaveAWriteThatEndsWithABroken() = run {
        openDocument()
        edit(1)
        engine.nextWriteIsBroken = true
        assertEquals(SaveOutcome.Failed(FailReason.InputOutput), saver.save())
        assertEquals(0, provider.writeSessions())
        assertEquals(1, workFiles().size)
    }

    // ================================================================ step 1 and step 3.1

    /** step 1 - too little free space shows Low storage and starts nothing */
    @Test fun step1TooLittleFreeSpaceShowsLowStorageAnd() = run {
        openDocument()
        edit(1)
        freeSpace = 100
        val out = saver.save()
        assertTrue(out is SaveOutcome.LowStorage)
        assertEquals(0, engine.writeCalls)
        assertEquals(0, provider.writeSessions())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals(1, workFiles().size)
    }

    /** step 3_1 - a repaired file is never written, Save becomes Save a copy */
    @Test fun step31ARepairedFileIsNeverWrittenSave() = run(repaired = true) {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.NeedsSaveACopy(CopyReason.Repaired), saver.save())
        assertEquals(0, provider.writeSessions())
        assertEquals(0, engine.writeCalls)
        assertFalse(journalExists())
    }

    /** mode readonly - nothing is attempted, Save becomes Save a copy */
    @Test fun modeReadonlyNothingIsAttemptedSaveBecomesSaveACopy() = run("readonly") {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly), saver.save())
        assertEquals(0, provider.writeSessions())
        assertEquals(0, engine.writeCalls)
        assertFalse(journalExists())
        // Save a copy works
        val copyAddress = provider.newDocument("Copy")
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copyAddress))
        assertTrue(TestPdf.looksComplete(provider.bytesOf(copyAddress)))
        assertTrue(provider.bytes().contentEquals(original))
    }

    /** cycle keep-a-copy: Save a copy of a document with nothing to add (no change, no pending save) is the file itself: the same bytes, read back, and nothing else is touched */
    @Test fun saveACopyOfADocumentWithNothingToAddIsTheFileItself() = run {
        openDocument()
        arrival = true
        val copyAddress = provider.newDocument("Copy")
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copyAddress))
        assertTrue("the copy is the received file, byte for byte", provider.bytesOf(copyAddress).contentEquals(original))
        assertEquals("the engine wrote nothing", 0, engine.writeCalls)
        assertFalse(journalExists())
        assertTrue(provider.bytes().contentEquals(original))
    }

    /** cycle keep-a-copy: Save a copy with changes carries them (a new version, complete) and nothing of the file or the journal changes */
    @Test fun saveACopyWithChangesCarriesThemAndWritesTheCopyOnly() = run {
        openDocument()
        arrival = true
        edit(3)
        val copyAddress = provider.newDocument("Copy")
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copyAddress))
        assertTrue(TestPdf.looksComplete(provider.bytesOf(copyAddress)))
        assertFalse("the copy is a new version, not the received bytes", provider.bytesOf(copyAddress).contentEquals(original))
        assertTrue(provider.bytes().contentEquals(original))
        assertEquals("the changes are still unsaved in the document", 3, ledger.unsavedCount.value)
        assertFalse(journalExists())
    }

    /** cycle keep-a-copy: with not enough room (a test hook) a copy says so and writes nothing; the document is as it was */
    @Test fun saveACopyWithNotEnoughSpaceSaysSoAndWritesNothing() = run {
        openDocument()
        arrival = true
        edit(1)
        freeSpace = 0L
        val copyAddress = provider.newDocument("Copy")
        assertTrue(saver.saveACopy(copyAddress) is SaveOutcome.LowStorage)
        assertEquals("nothing was written to the copy", 0, provider.bytesOf(copyAddress).size)
        assertEquals(1, ledger.unsavedCount.value)
        assertFalse(journalExists())
    }

    // ================================================================ the fake-provider modes (B1's names)

    /** mode normal - saved, the read-back matches */
    @Test fun modeNormalSavedTheReadBackMatches() = run("normal") {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        assertEquals(1, provider.writeSessions())
        keep("mode-normal", provider.bytes(), original)
    }

    /** mode w-no-trunc - saved with wt, a shorter file leaves no old bytes at the end */
    @Test fun modeWNoTruncSavedWithWtAShorterFile() = run("w-no-trunc") {
        openDocument()
        edit(1)
        engine.nextWriteIsFullRewrite = true // the rewrite is shorter than the padded original
        val shorter = TestPdf.appendUpdate(TestPdf.build(pages = 3), 1, "full")!!
        assertTrue(shorter.size < original.size)
        assertEquals(SaveOutcome.Saved, saver.save())
        assertEquals(shorter.size, provider.bytes().size)
        keep("mode-w-no-trunc", provider.bytes())
        assertTrue(TestPdf.looksComplete(provider.bytes()))
    }

    /** mode refuse-wt - saved through w plus an explicit truncate */
    @Test fun modeRefuseWtSavedThroughWPlusAnExplicitTruncate() = run("refuse-wt") {
        openDocument()
        edit(1)
        engine.nextWriteIsFullRewrite = true
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue("a shorter file was cut", provider.bytes().size < original.size)
        keep("mode-refuse-wt", provider.bytes())
        assertTrue(TestPdf.looksComplete(provider.bytes()))
    }

    /** mode stubborn - the read-back fails, the backup is put back and confirmed */
    @Test fun modeStubbornTheReadBackFailsTheBackupIsPut() = run("stubborn") {
        openDocument()
        edit(1)
        engine.nextWriteIsFullRewrite = true // shorter than the original, and this provider never truncates
        assertEquals(SaveOutcome.PutBack, saver.save())
        assertTrue(provider.bytes().contentEquals(original))
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals("the edits are kept", 1, ledger.unsavedCount.value)
    }

    /** mode stubborn-bigger - saved, a bigger file needs no truncate */
    @Test fun modeStubbornBiggerSavedABiggerFileNeedsNoTruncate() = run("stubborn-bigger") {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save()) // an incremental update is bigger than the original
        assertTrue(provider.bytes().size > original.size)
        assertTrue(provider.bytes().startsWith(original))
        keep("mode-stubborn-bigger", provider.bytes(), original)
    }

    /** mode slow - the patient read-back waits, saved, with Checking shown */
    @Test fun modeSlowThePatientReadBackWaitsSavedWithChecking() = run("slow", original = TestPdf.build(pages = 3, padBytes = 300_000)) {
        openDocument()
        edit(1)
        val seen = java.util.Collections.synchronizedList(ArrayList<SavePhase>())
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val watcher = Thread {
            val end = System.currentTimeMillis() + 15_000
            while (!stop.get() && System.currentTimeMillis() < end) {
                seen += saver.phase.value
                try {
                    Thread.sleep(5)
                } catch (_: InterruptedException) {
                    return@Thread // an uncaught exception in a thread ends the whole app on Android
                }
            }
        }.also { it.isDaemon = true; it.start() }
        assertEquals(SaveOutcome.Saved, saver.save())
        // the watcher is stopped and has ended BEFORE the list is read: a synchronized list is only safe to iterate while holding its lock, and the watcher was still adding to it
        // (a ConcurrentModificationException was seen once in the reviewer's Android 10 run, rq-1e117e367721 NIT-1); the copy below is taken under the lock as well
        stop.set(true)
        watcher.join(5_000)
        val phases = synchronized(seen) { seen.toList() }
        assertTrue("Checking the saved file was shown: $phases".take(200), phases.any { it == SavePhase.Checking })
        keep("mode-slow", provider.bytes(), original)
        assertTrue(provider.bytes().startsWith(original))
    }

    /** a file from Open with or share is worked on as a private copy and never saved over: Save becomes Save a copy */
    @Test fun anArrivalFileIsNeverSavedOverSaveBecomesSaveACopy() = run {
        openDocument()
        arrival = true
        edit(1)
        assertEquals(SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly), saver.save())
        assertEquals(0, provider.writeSessions())
        assertEquals(0, engine.writeCalls)
        assertFalse(journalExists())
    }

    /** during a save the edit tools are unavailable ("Wait for the save to finish") until Saved or Failed */
    @Test fun duringASaveTheEditToolsWaitUntilItEnds() = run {
        openDocument()
        edit(1)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        var edit: kotlinx.coroutines.Job? = null
        var doneDuringCopy = true
        observer.onStep = { step ->
            if (step == "before-copy") {
                edit = scope.launch { session.applyEdit(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, emptyList(), 0)) { } }
                Thread.sleep(400)
                doneDuringCopy = edit.isCompleted
            }
        }
        assertEquals(SaveOutcome.Saved, saver.save())
        edit!!.join()
        assertFalse("the edit waited while the save ran", doneDuringCopy)
        assertEquals("the edit was applied after the save, and journaled", 2L, ledger.lastSeq.value)
        assertEquals("only the edit made after the save is unsaved", 1, ledger.unsavedCount.value)
        scope.cancel()
    }

    // ================================================================ P3b

    /** P3b - no size and no time, nothing changed - the checksum fallback lets the save through */
    @Test fun p3bNoSizeAndNoTimeNothingChangedTheChecksum() = run("no-size-no-mtime") {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
    }

    /** P3b - no size and no time, replaced by another app - D-07 before anything is written */
    @Test fun p3bNoSizeAndNoTimeReplacedByAnotherApp() = run("no-size-no-mtime") {
        openDocument()
        edit(1)
        provider.replaceExternally(TestPdf.build(label = "Zabalj", pages = 3, padBytes = 4_000), keepTime = false)
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = true), saver.save())
        assertEquals(0, provider.writeSessions())
        assertFalse(backupExists())
        assertFalse(journalExists())
        assertEquals(1, workFiles().size)
    }

    /** P3b - no size, no time and no checksum at open - D-07 in its can't-tell form, then Overwrite saves */
    @Test fun p3bNoSizeNoTimeAndNoChecksumAtOpen() = run("no-size-no-mtime") {
        openDocument(withChecksum = false)
        edit(1)
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = false), saver.save())
        assertEquals(0, provider.writeSessions())
        assertEquals(SaveOutcome.Saved, saver.save(overwrite = true))
    }

    /** P3b - replaced with another size - D-07 before anything is written */
    @Test fun p3bReplacedWithAnotherSizeD07BeforeAnythingIs() = run("replaced") {
        openDocument()
        edit(1)
        provider.replaceExternally(original + ByteArray(100) { 7 }, keepTime = false)
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = true), saver.save())
        assertEquals(0, provider.writeSessions())
    }

    /** P3b - replaced with the same size and the same time is caught by the checksum hardening before anything is written */
    @Test fun p3bReplacedWithTheSameSizeAndTheSameTime() = run("replaced") {
        openDocument()
        edit(1)
        val other = original.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        provider.replaceExternally(other, keepTime = true)
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = true), saver.save())
        assertEquals(0, provider.writeSessions())
        assertTrue("the other app's bytes are untouched", provider.bytes().contentEquals(other))
        assertFalse(backupExists())
        assertFalse(journalExists())
        assertEquals(1, workFiles().size)
    }

    /** P3b - Overwrite after D-07 continues the save over the other app's version, which becomes the backup */
    @Test fun p3bOverwriteAfterD07ContinuesTheSaveOverThe() = run("replaced") {
        openDocument()
        edit(1)
        val other = original + ByteArray(100) { 7 }
        provider.replaceExternally(other, keepTime = false)
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = true), saver.save())
        observer.crashAt = "after-journal"
        try {
            saver.save(overwrite = true)
        } catch (_: Crash) {
        }
        assertEquals("the backup holds the other app's version", Hashing.of(other.inputStream()).sha256, SaveStore(dirs).readJournal()!!.oldSha256)
    }

    // ================================================================ row 10: a kill, and the next start

    /** row 10 - a kill at every step of a save leaves a complete version, and the next start finds the right thing */
    @Test fun row10AKillAtEveryStepOfASave() {
        val killSteps = listOf("after-pending-file", "after-changed-check", "after-backup", "after-journal", "before-copy", "after-copy-attempt", "after-mark", "before-delete", "after-delete")
        for (step in killSteps) {
            run {
                openDocument()
                edit(2)
                observer.crashAt = step
                try {
                    saver.save()
                    error("the save was expected to be killed at $step")
                } catch (_: Crash) {
                }
                // after the last deletion the user's file itself holds the confirmed new version
                assertACompleteVersionExists(newDigest = pendingDigestOrNull() ?: if (step == "after-delete") targetDigest() else null)
                restart(open = false)
                val finding = saver.recoverAtStart()
                when (step) {
                    "after-pending-file", "after-changed-check", "after-backup" -> assertEquals("no journal yet at $step", StartupFinding.None, finding)
                    "after-journal", "before-copy" -> assertEquals(StartupFinding.Unfinished(PendingState.Interrupted, copyStarted = false), finding)
                    "after-copy-attempt", "after-mark", "before-delete" -> assertEquals("the copy finished: $step", StartupFinding.FinishedNow, finding)
                    "after-delete" -> assertEquals(StartupFinding.None, finding)
                }
                // nothing the user had is lost, whatever the step
                assertACompleteVersionExists(newDigest = pendingDigestOrNull() ?: targetDigest())
            }
        }
    }

    /** row 10 - a kill in the middle of the copy leaves a half-written file, and the journal keeps the work */
    @Test fun row10AKillInTheMiddleOfTheCopy() = run(original = TestPdf.build(pages = 3, padBytes = 300_000)) {
        openDocument()
        edit(1)
        observer.crashAtBytes = 100_000
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue("the file is half written", targetDigest() != originalDigest() && provider.bytes().size != 0)
        assertACompleteVersionExists(pendingDigestOrNull())
        restart(open = false)
        val finding = saver.recoverAtStart()
        assertEquals(StartupFinding.Unfinished(PendingState.Interrupted, copyStarted = true), finding)
    }

    // ================================================================ the working copy is in the edit ledger (WO-2 follow-up, WO-3 review MIN-3 a)

    /** The working copy is written into the ledger before the first edit and before any Save: it is the very first ledger call. */
    @Test fun workingCopyIsRecordedInTheLedgerBeforeAnyEditOrWrite() = run {
        val copy = openDocument()
        assertEquals("the first ledger call, before any edit", listOf("commitSwap(0, promote=false)"), fake.calls)
        assertEquals(copy.path, ledger.workingCopy()?.path)
        assertEquals("no mark moved", 0L, ledger.savedUpToSeq.value)
        assertNull("a recording is not a Match", ledger.savedNotSwappedUpTo())
        edit(1)
        saver.save()
        assertEquals("commitSwap(0, promote=false)", fake.calls.first())
        // a new run of the app finds the address
        restart(open = false)
        val saved = ledger.workingCopy()?.path
        assertNotNull(saved)
        assertTrue("the address names a file that exists: $saved", File(saved!!).isFile)
    }

    /**
     * A kill after Match and before the first swap, at every step from the Match on: a new ledger over the same folder names the working copy that was
     * opened. That copy is still the OLD version (it holds none of the saved edits) while the user's file holds them, and the base mark is 0, so replaying
     * the entries after the base onto the ledger's copy gives each saved edit once; reopening the user's file instead would give it twice.
     */
    @Test fun killAfterMatchBeforeTheFirstSwapTheLedgerStillNamesTheWorkingCopy() {
        for (step in listOf("after-mark", "before-delete", "after-delete")) {
            run {
                val copy = openDocument()
                edit(2)
                observer.crashAt = step
                try {
                    saver.save()
                    error("the save was expected to be killed at $step")
                } catch (_: Crash) {
                }
                restart(open = false)
                assertEquals("the ledger names the working copy: $step", copy.path, ledger.workingCopy()?.path)
                assertEquals(0L, ledger.baseUpToSeq.value)
                assertEquals("the Match mark is there: $step", 2L, ledger.savedNotSwappedUpTo())
                assertEquals("the ledger's copy holds none of the saved edits: $step", originalDigest(), Hashing.of(copy))
                assertTrue("the user's file holds them: $step", targetDigest() != originalDigest())
                assertEquals("both saved edits are replayed onto the ledger's copy, once: $step", 2, ledger.entriesAfterBase().size)
                // the whole next start: the leftover is finished, and the address always names a file that exists
                saver.recoverAtStart()
                openFrom(saver.prepareOpen()!!)
                assertTrue("the address names a file that exists: $step", File(ledger.workingCopy()?.path!!).isFile)
            }
        }
    }

    /** A ledger that cannot write the address stops the open: nothing may use a working copy the ledger does not know. */
    @Test fun aLedgerThatCannotRecordTheWorkingCopyStopsTheOpen() = runBlocking {
        val h = newHarness(tmp.newFolder(), "normal", TestPdf.build(pages = 3, padBytes = 4_000), false)
        try {
            h.fake.failNextCommit = true
            try {
                h.openDocument()
                error("the open was expected to fail")
            } catch (e: java.io.IOException) {
                // expected: the working copy could not be recorded
            }
            assertEquals("the engine never opened it", 0, h.engine.openCalls)
        } finally {
            h.close()
        }
    }

    // ================================================================ round 3: the deep-review fixes (MAJ-1 to MAJ-6, MIN-1 to MIN-8)

    /** MAJ-1 - a provider that refuses wt and EMPTIES the file when w opens it: the cut is made on the descriptor just written, the file is never opened again */
    @Test fun maj1RefuseWtWCutsOnOpenTheTrimNeverReopensTheFile() = run("refuse-wt-w-cuts") {
        openDocument()
        edit(2)
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(original))
        assertTrue(TestPdf.looksComplete(provider.bytes()))
        assertEquals("one write session: a second open of the file would empty it again", 1, provider.writeSessions())
        keep("maj1-refuse-wt-w-cuts", provider.bytes(), original)
    }

    /** MAJ-1 - the same provider with a shorter new version: the file is cut to the new size and is never left zero-filled */
    @Test fun maj1RefuseWtWCutsAShorterVersionIsCutOnTheSameDescriptor() = run("refuse-wt-w-cuts") {
        openDocument()
        edit(1)
        engine.nextWriteIsFullRewrite = true
        assertEquals(SaveOutcome.Saved, saver.save())
        assertTrue("a shorter file", provider.bytes().size < original.size)
        assertTrue(TestPdf.looksComplete(provider.bytes()))
        assertEquals(1, provider.writeSessions())
    }

    /** MAJ-2 - Finish saving never starts over a missing backup: the user's file is not touched at all */
    @Test fun maj2FinishSavingIsRefusedWhenTheBackupIsGone() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(backupExists())
        dirs.backupFile.delete()
        startUp()
        assertEquals(SaveOutcome.Failed(FailReason.BackupMissing), saver.save())
        assertEquals("the user's file was not opened for writing", 0, provider.writeSessions())
        assertTrue(provider.bytes().contentEquals(original))
        assertTrue("the kept new version and the journal stay", journalExists() && File(SaveStore(dirs).readJournal()!!.pendingFile).isFile)
        val info = saver.inspectPending()!!
        assertFalse("D-17 does not offer Finish saving", info.canFinish)
        assertTrue("Save a copy of the new version still works", saver.saveNewVersionAsCopy(provider.newDocument("Copy")) == SaveOutcome.CopySaved)
    }

    /** MAJ-2 - a put-back killed after the backup went but before the journal: the next start finishes the deletions, D-17 does not ask again */
    @Test fun maj2APutBackKilledBeforeTheJournalGoesIsFinishedWithoutAsking() = run("stubborn") {
        openDocument()
        edit(1)
        engine.nextWriteIsFullRewrite = true // shorter than the original, and this provider never truncates: the read-back fails, the put-back works
        observer.crashBeforeDeleting = "journal.kv"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertFalse("the backup is gone already", backupExists())
        assertTrue(journalExists())
        assertTrue("the put-back was read back: the original is back", provider.bytes().contentEquals(original))
        val finding = startUp()
        assertEquals(StartupFinding.PutBackFinished, finding)
        assertFalse(journalExists())
        assertEquals("only the working copy is left", 1, workFiles().size)
        assertTrue(provider.bytes().contentEquals(original))
        assertTrue("nothing was lost: a new save works", saver.save() != SaveOutcome.Failed(FailReason.BackupMissing))
    }

    /** MAJ-3 - a journal that cannot be read means a save may be pending: nothing is deleted at start-up and a new save is refused */
    @Test fun maj3AnUnreadableJournalDeletesNothingAndRefusesANewSave() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        val pendingFile = File(SaveStore(dirs).readJournal()!!.pendingFile)
        val backup = dirs.backupFile
        dirs.journalFile.writeText("foldmark-kv 1\ndocumentId=doc-Cacak\nstate=Inte") // a power cut in the middle of the write
        val finding = startUp()
        assertEquals(StartupFinding.CantTell, finding)
        assertTrue("the pending file is still there", pendingFile.isFile)
        assertTrue("the backup is still there", backup.isFile)
        assertTrue("meta.kv is still there", dirs.metaFile.isFile)
        assertEquals(SaveOutcome.Failed(FailReason.UnfinishedSaveUnreadable), saver.save())
        assertEquals(0, provider.writeSessions())
        assertTrue(provider.bytes().contentEquals(original))
        assertTrue("the backup is not replaced by a new one", backup.isFile && Hashing.of(backup) == originalDigest())
        assertEquals("nothing was deleted", emptyList<String>(), observer.deletions)
        assertTrue(saver.journalUnreadable())
    }

    /** MAJ-4 - Later, edit, Save, killed before the deletions: the next start keeps the working copy it is about to open */
    @Test fun maj4StartUpMatchKeepsTheRegisteredWorkingCopy() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        assertTrue(saver.later())
        edit(1)
        observer.crashAt = "before-delete"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        val finding = startUp()
        assertEquals(StartupFinding.FinishedNow, finding)
        assertTrue("the document opened", session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open)
        assertFalse(journalExists())
        assertEquals("only the new working copy is left", listOf(session.workingCopy.value!!.name), workFiles())
        assertEquals(workingCopies.current()!!.first, session.workingCopy.value)
        assertEquals(Hashing.of(session.workingCopy.value!!), targetDigest())
    }

    /** MAJ-5 - the stand-in edit layer of production: Save answers Failed(Unknown), and the files it made are removed */
    @Test fun maj5TheStubEditLayerAnswersFailedUnknown() = run {
        stubLedger = true
        openDocument()
        engine.addEdits(engine.lastHandle!!)
        assertEquals(SaveOutcome.Failed(FailReason.Unknown), saver.save())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals(0, provider.writeSessions())
        assertEquals(1, workFiles().size)
        assertFalse("Discard says it could not be done", saver.discardChanges())
    }

    /** MAJ-5 - a full disk when the journal is written: Failed(NoSpace), and the pending file and the backup that no journal names are removed */
    @Test fun maj5AFullDiskAtTheJournalRemovesWhatNothingNames() = run {
        openDocument()
        edit(1)
        observer.failAt = "before-journal"
        assertEquals(SaveOutcome.Failed(FailReason.NoSpace), saver.save())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertFalse(dirs.metaFile.exists())
        assertEquals("only the working copy is left", 1, workFiles().size)
        assertTrue(provider.bytes().contentEquals(original))
        assertEquals(0, provider.writeSessions())
    }

    /** MAJ-5 - the same while a save is pending: the new pending file goes, the pending save's own files stay */
    @Test fun maj5AFullDiskAtTheJournalOfAContinuationKeepsThePendingSave() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        val before = SaveStore(dirs).readJournal()!!
        edit(1)
        observer.failAt = "before-journal"
        assertEquals(SaveOutcome.Failed(FailReason.NoSpace), saver.save())
        val after = SaveStore(dirs).readJournal()!!
        assertEquals(before.pendingFile, after.pendingFile)
        assertTrue(File(after.pendingFile).isFile && dirs.backupFile.isFile)
        assertEquals("the working copy and the pending save's file", 2, workFiles().size)
    }

    /** MIN-1 - the journal is written before meta.kv: a kill between them never lets start-up mark the new edits saved with the old file's record */
    @Test fun min1AKillBetweenTheJournalAndMetaNeverMarksNewEditsSaved() = run {
        openDocument()
        edit(1)
        fake.failNextMark = true // the copy is confirmed, the mark cannot be written: the journal stays, the user's file holds the first version
        assertEquals(SaveOutcome.Failed(FailReason.InputOutput), saver.save())
        assertTrue(journalExists())
        edit(1) // a second edit, then Save again: a continuation
        observer.crashAt = "between-journal-and-meta"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        val finding = startUp()
        assertTrue("not a Match: $finding", finding is StartupFinding.Unfinished)
        assertNull("no edit was marked saved", ledger.savedNotSwappedUpTo())
        assertEquals(0L, ledger.savedUpToSeq.value)
    }

    /** MIN-2 - a decided Restore is finished at the next start with only the read-back of the original: the backup may be gone already */
    @Test fun min2AFinishedRestoreNeedsOnlyTheReadBackOfTheOriginal() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        observer.crashAt = "after-restored-copy"
        try {
            saver.restoreOldVersion()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertNotNull("the Restore was decided", SaveStore(dirs).readMeta()?.restoreSeq)
        dirs.backupFile.delete()
        assertEquals(StartupFinding.RestoreFinished, startUp())
        assertFalse(journalExists())
    }

    /** MIN-4 - a provider that refuses every way of writing: not one byte was written, so Save a copy is offered and no D-17 is left behind */
    @Test fun min4AWriteRefusedBeforeAnyByteIsSaveACopyNotD17() = run("refuse-all") {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly), saver.save())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals("only the working copy is left", 1, workFiles().size)
        assertEquals(0, provider.writeSessions())
        assertTrue(provider.bytes().contentEquals(original))
    }

    /** MIN-7 - Find file tells the pending save: the journal gets the new place, the computed state follows, and a place that cannot be read changes nothing */
    @Test fun min7FindFileWritesTheNewAddressIntoThePendingSave() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        provider.setGone(true)
        startUp()
        assertTrue("the original cannot be reached", saver.inspectPending()!!.notAvailable)
        assertFalse("a place that cannot be read changes nothing", saver.relocate("mem://nowhere/Missing.pdf") || saver.relocate("content://nowhere/missing"))
        assertEquals(address, saver.journal()!!.targetUri)
        val moved = provider.newDocument("Moved")
        assertTrue(saver.relocate(moved))
        assertEquals("the pending save now points at the new place", moved, saver.journal()!!.targetUri)
        assertFalse("and the state is computed again: the file can be reached", saver.inspectPending()!!.notAvailable)
    }

    // ================================================================ the integration round (plan WO-2 step 8): the real ledger, coveredSeq, read-only, INT-C

    /** Item 2 - the mark and the swap use the seq the session's write returned (coveredSeq), not a seq read before: an edit that arrives before the snapshot is covered */
    @Test fun int2TheMarkAndTheSwapUseWhatTheWriteReturned() = run {
        openDocument()
        edit(1)
        observer.onStep = { step ->
            if (step == "before-pending-file") {
                observer.onStep = null
                runBlocking { edit(1) } // an automatic save lets this edit in before the snapshot: the file covers seq 2
            }
        }
        assertEquals(SaveOutcome.Saved, saver.save())
        assertEquals("the write covered both edits", 2L, ledger.savedUpToSeq.value)
        assertEquals(2L, ledger.baseUpToSeq.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue("the kept file is named for what it covers", session.workingCopy.value!!.name.startsWith("work-s2-"))
    }

    /** Item 3 - Save is off while the document is read-only: nothing starts (no write session, no backup, no journal, no mark, no swap), and no message */
    @Test fun int3SaveIsOffWhileTheDocumentIsReadOnly() = run {
        openDocument()
        edit(1)
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        val before = workFiles()
        assertEquals(SaveOutcome.SaveIsOff, saver.save())
        assertEquals(SaveOutcome.SaveIsOff, saver.saveACopy(provider.newDocument("Copy")))
        assertEquals(0, provider.writeSessions())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertNull(ledger.savedNotSwappedUpTo())
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals("the entries stay held", 1, ledger.unsavedCount.value)
        assertEquals(before, workFiles())
        assertEquals(emptyList<String>(), observer.deletions)
    }

    /** Item 3 - Later and Restore are refused the same way while read-only: the pending save, the journal and the held entries are not touched */
    @Test fun int3LaterAndRestoreAreRefusedWhileTheDocumentIsReadOnly() = run {
        openDocument()
        edit(2)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        val before = workFiles()
        val journalBefore = SaveStore(dirs).readJournal()!!
        assertTrue("Later is refused without a message", saver.later())
        assertEquals("the journal is unchanged", journalBefore, SaveStore(dirs).readJournal())
        assertEquals(RestoreOutcome.SaveIsOff, saver.restoreOldVersion())
        assertEquals(journalBefore, SaveStore(dirs).readJournal())
        assertTrue(backupExists())
        assertEquals(before, workFiles())
        assertEquals("the entries stay held", 2, ledger.unsavedCount.value)
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals("no swap, no ledger reset", emptyList<String>(), observer.deletions)
        assertNull("the Restore decision was not written", SaveStore(dirs).readMeta()!!.restoreSeq)
    }

    /** Item 4 - the ledger has a mark but no working copy was ever recorded: no copy is made or recorded, the plan opens the picked file read-only (twice the same) */
    @Test fun int4MarksWithoutAnAddressOpenReadOnlyAndMakeNoCopy() = run {
        val copy = makeWorkingCopy()
        ledger.markSavedNotSwapped(1, OpenRecord(original.size.toLong(), provider.modified(), originalDigest().sha256))
        restart(open = false)
        val filesBefore = workFiles()
        repeat(2) {
            val plan = saver.prepareOpen()!!
            assertTrue("read-only on the picked file", plan.readOnlyPicked)
            assertNull("nothing was adopted", plan.adopt)
            assertNull("and nothing was recorded", ledger.workingCopy())
            assertEquals("and no copy was made", filesBefore, workFiles())
        }
        assertTrue(copy.isFile)
    }

    /** Item 4 - the recorded working copy is gone and base > saved (after Later): no new copy, the plan is read-only, a second open is the same; the journal is unchanged */
    @Test fun int4AMissingCopyAfterLaterOpensReadOnlyTwiceWithoutAnyNewCopy() = run {
        openDocument()
        edit(2)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        assertTrue(saver.later()) // base 2, saved 0: the kept file is the ledger's working copy
        val gone = ledger.workingCopy()!!
        assertTrue(gone.delete())
        val entriesBefore = ledger.entriesAfterBase().map { it.seq }
        restart(open = false)
        val filesBefore = workFiles()
        val ledgerAddress = ledger.workingCopy()
        repeat(2) {
            val plan = saver.prepareOpen()!!
            assertTrue("read-only on the picked file, again", plan.readOnlyPicked)
            openFrom(plan)
            assertTrue(session.readOnly.value)
            assertEquals("no new working copy", filesBefore, workFiles())
            assertEquals("and none recorded", ledgerAddress, ledger.workingCopy())
            assertEquals("the journal is unchanged", entriesBefore, ledger.entriesAfterBase().map { it.seq })
            restart(open = false)
        }
    }

    /** Item 4 - nothing is swept while the document is read-only (rule 4 needs a document that is not read-only) */
    @Test fun int4NothingIsSweptWhileTheDocumentIsReadOnly() = run {
        openDocument()
        val stray = File(dirs.work, "work-s9-9.pdf").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        assertTrue("a read-only document sweeps nothing", stray.exists())
        startUp()
        assertFalse("a normal open sweeps it", stray.exists())
    }

    /** Item 5 (INT-C) - a Discard on a read-only document ends the read-only state when nothing is left held */
    @Test fun int5ADiscardOnAReadOnlyDocumentEndsTheReadOnlyState() = run {
        openDocument()
        edit(1)
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        assertTrue(saver.discardChanges())
        assertFalse("read-only ended", session.readOnly.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertEquals("a Discard swaps nothing", 0L, ledger.baseUpToSeq.value)
    }

    /** Item 5 (INT-C) - a Discard during a running save waits for the whole save (write, Match, swap) and then drops only what is not saved */
    @Test fun int5ADiscardDuringARunningSaveWaitsForTheWholeSave() = run {
        openDocument()
        edit(1)
        val reached = java.util.concurrent.CountDownLatch(1)
        val go = java.util.concurrent.CountDownLatch(1)
        observer.onStep = { step ->
            if (step == "before-copy") {
                observer.onStep = null
                reached.countDown()
                go.await(20, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        val save = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).async { saver.save() }
        assertTrue("the save reached its copy", reached.await(20, java.util.concurrent.TimeUnit.SECONDS))
        val discard = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).async { saver.discardChanges() }
        Thread.sleep(400)
        assertFalse("the Discard waits while the save runs", discard.isCompleted)
        go.countDown()
        assertEquals(SaveOutcome.Saved, save.await())
        assertTrue(discard.await())
        assertEquals("the saved edit is in the user's file: the Discard left it", 1L, ledger.savedUpToSeq.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue(provider.bytes().startsWith(original))
    }

    /** Item 6 - Restore resets to the highest seq: every change newer than the old version goes, also the edits made after the pending save */
    @Test fun int6RestoreDropsEveryNewerChangeNotOnlyThePendingSaves() = run {
        openDocument()
        edit(2)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        assertTrue(saver.later())
        edit(2) // seq 3 and 4, after the pending save
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertEquals("every change is gone", 0, ledger.unsavedCount.value)
        assertTrue(ledger.entriesAfterBase().isEmpty())
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertTrue("the old version is back", provider.bytes().contentEquals(original))
    }

    /** Item 7 - the ledger's working copy is the one that counts: a registry that is behind is corrected from it, nothing is found by file name */
    @Test fun int7TheRegistryFollowsTheLedgersWorkingCopy() = run {
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        val kept = ledger.workingCopy()!!
        assertTrue(kept.name.startsWith("work-s1-"))
        // a kill between the ledger's commit and the registry's update leaves the registry on the old copy
        workingCopies.set(File(dirs.work, "work-s0-1.pdf"), 0)
        restart(open = false)
        val plan = saver.prepareOpen()!!
        assertEquals(kept, plan.file)
        assertEquals("the registry was corrected", kept, workingCopies.current()!!.first)
    }

    /** LOW-1 (waits for m1c-ledger-fixes in core/session): a document that is read-only because its copy is gone keeps entries between saved and base held, so a Discard leaves it read-only */
    @Test fun low1AfterLaterAMissingCopyKeepsTheDocumentReadOnlyAfterADiscard() = run {
        org.junit.Assume.assumeTrue("waits for builder-1's m1c-ledger-fixes (LOW-1: the held count after max(saved, pending))", M1C_LEDGER_FIXES_MERGED)
        openDocument()
        edit(2)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        startUp()
        assertTrue(saver.later())
        ledger.workingCopy()!!.delete()
        restart(open = false)
        val plan = saver.prepareOpen()!!
        openFrom(plan)
        assertTrue(session.readOnly.value)
        assertTrue(saver.discardChanges())
        assertTrue("entries between the saved mark and the base mark were only in the lost copy: still read-only", session.readOnly.value)
    }

    // ================================================================ integration part 2: the round-3 delta review (MAJ-A, MAJ-B, MIN-A to MIN-D, the seq-0 copy)

    /** MAJ-A - a failure AFTER a successful swap (the registry write) must never delete the working copy the document now runs on; the next start opens it */
    @Test fun majAAFailedRegistryWriteAfterASwapKeepsTheNewWorkingCopy() = run {
        openDocument()
        edit(1)
        failWorkingCopySet = true
        val outcome = saver.save()
        // The session switched and the ledger holds the saved version: the save HAS succeeded (a registry that cannot follow is only logged)
        assertEquals(SaveOutcome.Saved, outcome)
        assertEquals("the registry failure is in the log", 1, observer.notes.size)
        assertEquals("no 'Not saved' status", false, saver.inspectPending() != null)
        val live = session.workingCopy.value!!
        assertTrue("the working copy the document runs on is still there", live.isFile)
        assertTrue(live.name.startsWith("work-s1-"))
        assertEquals("and it is the ledger's address", live, ledger.workingCopy())
        assertEquals("the saved file is the new working copy", Hashing.of(live), targetDigest())
        // the next start opens it (the registry is corrected from the ledger) and shows no unsaved change
        startUp()
        assertEquals(live, session.workingCopy.value)
        assertEquals(live, workingCopies.current()!!.first)
        assertEquals(0, ledger.unsavedCount.value)
    }

    /** MAJ-B - a full disk INSIDE the first journal write: the half-written temporary file goes, nothing stays "can't tell", and the next Save works */
    @Test fun majBAFullDiskInsideTheFirstJournalWriteLeavesNoDeadEnd() = run {
        openDocument()
        edit(1)
        observer.failAt = "inside-journal-write"
        assertEquals(SaveOutcome.Failed(FailReason.NoSpace), saver.save())
        assertFalse("the half-written temporary file was deleted", File(dirs.journalFile.path + ".tmp").exists())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertEquals("only the working copy is left", 1, workFiles().size)
        assertFalse("not 'can't tell'", saver.journalUnreadable())
        assertEquals("a new Save works", SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(original))
    }

    /** MAJ-B - a temporary journal that parses fully IS the journal (the cut-off end of a replace): D-17 applies, Finish saving works */
    @Test fun majBACompleteTemporaryJournalIsTheJournal() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(dirs.journalFile.renameTo(File(dirs.journalFile.path + ".tmp")))
        val finding = startUp()
        assertTrue("an unfinished save, not 'can't tell': $finding", finding is StartupFinding.Unfinished)
        assertNotNull(saver.journal())
        assertEquals("Finish saving works", SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(original))
        assertFalse(File(dirs.journalFile.path + ".tmp").exists())
    }

    /** MAJ-B - a temporary journal that does not parse is a first write that died before any copy: no journal, the user's file untouched, a new Save works */
    @Test fun majBAPartialTemporaryJournalIsNoJournal() = run {
        openDocument()
        edit(1)
        dirs.save.mkdirs()
        File(dirs.journalFile.path + ".tmp").writeText("foldmark-kv 1\ndocumentId=doc-Cacak\nstate=Inte") // cut in the middle of a line
        val finding = startUp()
        assertEquals(StartupFinding.None, finding)
        assertFalse(saver.journalUnreadable())
        assertTrue(provider.bytes().contentEquals(original))
        assertEquals(SaveOutcome.Saved, saver.save())
    }

    // ---------------------------------------------------------------- part 4 (cycles 31 and 32): a read-only open keeps its save handling

    /** Starts a Save with a big file, kills it part-way through the copy to the user's file, and deletes the working copy the ledger names. */
    private suspend fun Harness.copyStartedThenTheWorkingCopyIsGone() {
        openDocument()
        edit(1)
        observer.crashAtBytes = 50_000
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(File(dirs.work, "work-s0-1.pdf").delete())
    }

    /** Item 2 (cycle 31): a missing working copy plus a journal whose copy started. The document keeps its saver: "may be incomplete" shows, nothing is deleted. */
    @Test fun c31AMissingCopyKeepsItsSaverAndShowsMayBeIncomplete() = run(original = TestPdf.build(pages = 3, padBytes = 200_000)) {
        copyStartedThenTheWorkingCopyIsGone()
        val finding = startUpMissingCopy()
        assertTrue("step 4 ran and found an unfinished save: $finding", finding is StartupFinding.Unfinished && finding.copyStarted)
        assertTrue(session.readOnly.value)
        val status = kotlinx.coroutines.withTimeout(10_000) { saver.status.first { it is SaveStatus.MayBeIncomplete } }
        assertTrue(status is SaveStatus.MayBeIncomplete)
        val info = saver.inspectPending()!!
        assertTrue("D-17 knows the document is read-only", info.readOnly)
        assertTrue(info.copyStarted)
        assertTrue("the backup of the old version is intact: Save the old version as a copy is offered", info.backupIntact)
        assertFalse(info.holdsNewVersion)
        // nothing was marked, swapped, adopted or deleted
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(journalExists())
        assertTrue(backupExists())
        assertNull(ledger.savedNotSwappedUpTo())
        assertEquals(0L, ledger.baseUpToSeq.value)
        // Save, Later and Restore are off; the copy-out actions work
        assertEquals(SaveOutcome.SaveIsOff, saver.save())
        assertEquals(RestoreOutcome.SaveIsOff, saver.restoreOldVersion())
        assertTrue(journalExists() && backupExists())
        val newCopy = provider.newDocument("NewCopy")
        assertEquals(SaveOutcome.CopySaved, saver.saveNewVersionAsCopy(newCopy))
        assertTrue("a complete copy of the kept new version", TestPdf.looksComplete(provider.bytesOf(newCopy)))
        val oldCopy = provider.newDocument("OldCopy")
        assertEquals(SaveOutcome.CopySaved, saver.saveOldVersionAsCopy(oldCopy))
        assertTrue(provider.bytesOf(oldCopy).contentEquals(original))
        assertTrue("still nothing deleted", observer.deletions.isEmpty() && journalExists() && backupExists())
    }

    /** Cycle 32: the user's file already holds the new version; Match stays off while read-only. It is a finding, not "may be incomplete", and nothing changes. */
    @Test fun c32ReadOnlyStartUpReportsHoldsTheNewVersionAndDoesNotFinishMatch() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-copy-attempt"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(File(dirs.work, "work-s0-1.pdf").delete())
        assertEquals(StartupFinding.HoldsNewVersion, startUpMissingCopy())
        assertTrue(session.readOnly.value)
        assertNull("no mark", ledger.savedNotSwappedUpTo())
        assertEquals("no deletion", emptyList<String>(), observer.deletions)
        assertTrue(journalExists() && backupExists() && dirs.metaFile.exists())
        val status = kotlinx.coroutines.withTimeout(10_000) { saver.status.first { it is SaveStatus.HoldsNewVersion || it is SaveStatus.MayBeIncomplete } }
        assertEquals("never 'may be incomplete' for this file", SaveStatus.HoldsNewVersion, status)
        val info = saver.inspectPending()!!
        assertTrue(info.readOnly && info.holdsNewVersion)
        // the same files, not read-only: Match is finished as usual
        assertEquals(StartupFinding.FinishedNow, saver.recoverAtStart(readOnly = false))
        assertFalse(journalExists())
    }

    /** MIN-B while read-only: nothing is tidied (no resolved mark, no deletion); D-17 asks */
    @Test fun c32ReadOnlyStartUpTidiesNothingEvenWhenTheCopyNeverStarted() = run {
        openDocument()
        edit(1)
        observer.crashAt = "between-journal-and-meta"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(File(dirs.work, "work-s0-1.pdf").delete())
        val finding = startUpMissingCopy()
        assertTrue("D-17 asks: $finding", finding is StartupFinding.Unfinished)
        assertEquals(emptyList<String>(), observer.deletions)
        assertTrue(journalExists() && backupExists())
        assertNull("no meta was written", SaveStore(dirs).readMeta())
    }

    /** Nit: the leftover temp of a journal write goes before journal.kv, through the guard (a complete temp left after journal.kv is gone would read as the journal) */
    @Test fun c31DeleteAllRemovesTheTempBeforeTheJournalThroughTheGuard() = run {
        val text = journalLeftByAKill()
        assertTrue(startUp() is StartupFinding.Unfinished)
        // a complete temp next to the readable journal.kv appears just before the deletions (the save itself rewrites the journal, which would consume it earlier)
        observer.onStep = { if (it == "before-delete") File(dirs.journalFile.path + ".tmp").writeText(text) }
        assertEquals(SaveOutcome.Saved, saver.save())
        val temp = observer.deletions.indexOf("journal.kv.tmp")
        val journal = observer.deletions.indexOf("journal.kv")
        assertTrue("the temp was deleted through the guard: ${observer.deletions}", temp >= 0)
        assertTrue("and before journal.kv: ${observer.deletions}", temp < journal)
        assertFalse(File(dirs.journalFile.path + ".tmp").exists())
    }

    /**
     * Final round add-on, MIN-2 (reviewer, cycle 33): an untrusted ledger state does not correct the registry. Its address is unknown, not "none", so the
     * registry's working-copy pointer stays exactly as it was and no copy is chosen; the document opens read-only on the picked file.
     */
    @Test fun c33AnUntrustedLedgerStateLeavesTheRegistrysWorkingCopyPointerUnchanged() = run {
        org.junit.Assume.assumeTrue("needs the real ledger and its state file", realLedger)
        openDocument()
        edit(1)
        assertEquals(SaveOutcome.Saved, saver.save())
        val ledgerCopy = session.workingCopy.value!!
        // the registry points at another file that exists (an older pointer than the ledger's address)
        val other = File(dirs.work, "work-s0-99.pdf").also { it.writeBytes(ledgerCopy.readBytes()) }
        workingCopies.set(other, 0)
        val pointerBefore = workingCopies.current()
        // a line of the state file that does not parse (a damaged base mark), while the working copy is readable
        val state = realLedgerStateFile()
        state.writeText(state.readLines().joinToString("\n", postfix = "\n") { if (it.startsWith("base ")) "base x" else it })
        val damaged = state.readText()
        assertTrue(ledgerCopy.isFile && ledgerCopy.canRead())
        observer.deletions.clear() // those of the Save above
        startUp()
        assertTrue("read-only on the picked file: the damaged state says nothing about the marks", session.readOnly.value)
        assertEquals("the registry's pointer is unchanged", pointerBefore, workingCopies.current())
        assertEquals("the damaged state file is not overwritten", damaged, state.readText())
        assertTrue("nothing was deleted", observer.deletions.isEmpty())
    }

    /**
     * Cycle 34 (the reviewer's MIN-1 in rq-1fd1d88472ee, WO-2 step 8): saved 2, base 2, entries 1 and 2, the working copy lost. After the Discard that ends the
     * read-only state there is NO `commitSwap` and no address-only ledger call (no copy of the user's file is made and recorded, which would set the base to 0), and
     * a reopen is still read-only with nothing replayed.
     */
    @Test fun c34AfterTheDiscardThatEndsAMissingCopyReadOnlyNoCopyIsRecordedAndAReopenIsStillReadOnly() = run {
        openDocument()
        edit(2)
        assertEquals(SaveOutcome.Saved, saver.save()) // saved 2, base 2
        assertEquals(2L, ledger.baseUpToSeq.value)
        val addressBefore = ledger.workingCopy()
        val lost = session.workingCopy.value!!
        restart(open = false)
        assertTrue("the working copy is lost", lost.delete())
        observer.deletions.clear() // those of the Save above
        assertEquals(StartupFinding.None, startUpMissingCopy())
        assertTrue("read-only on the user's file", session.readOnly.value)
        val filesBefore = workFiles()
        if (!realLedger) fake.calls.clear()

        session.discardUnsaved() // nothing is left after min(2, 2): this ends the read-only state
        assertFalse("the Discard ended read-only", session.readOnly.value)

        assertEquals("no copy was recorded: the base mark is still 2", 2L, ledger.baseUpToSeq.value)
        assertEquals("and the ledger's address is untouched (no address-only call)", addressBefore, ledger.workingCopy())
        assertEquals("no working copy was made", filesBefore, workFiles())
        if (!realLedger) assertTrue("no commitSwap and no other write to the ledger's address: ${fake.calls}", fake.calls.none { it.startsWith("commitSwap") })

        // a reopen is still read-only: the ledger still has marks and no readable copy
        assertEquals(StartupFinding.None, startUpMissingCopy())
        assertTrue(session.readOnly.value)
        assertEquals(2L, ledger.baseUpToSeq.value)
        assertEquals(filesBefore, workFiles())
        assertTrue("nothing was deleted", observer.deletions.isEmpty())
    }

    /**
     * Last add-on, item 1 (reviewer MIN-1, architect LOW-1): the start-up deletions keep the LEDGER's working copy as well as the registry's. Here Later swapped
     * to the kept new version and the registry write failed (the registry is stale: it names the old copy); then Finish saving was refused and killed during
     * the deletions of the put-back. At the next start the put-back is finished: the ledger's copy (the kept version) must survive, and the document opens editable.
     */
    @Test fun lastAStartUpPutBackKeepsTheLedgersCopyWhenTheRegistryIsStale() = run("refuse-all") {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(startUp() is StartupFinding.Unfinished)
        failWorkingCopySet = true // the registry cannot follow the swap that Later makes
        assertTrue(saver.later())
        val kept = ledger.workingCopy()!!
        assertEquals("Later made the kept new version the ledger's copy", File(SaveStore(dirs).readJournal()!!.pendingFile), kept)
        assertTrue("the registry is stale: it names another file", workingCopies.current()!!.first.canonicalFile != kept.canonicalFile)
        // Finish saving is refused by the provider: the put-back path writes its mark and starts the deletions, and the app is killed there
        observer.crashBeforeDeleting = "journal.kv"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue(journalExists())
        assertTrue("the kept version is still there before the start-up", kept.isFile)
        assertEquals(StartupFinding.PutBackFinished, startUp())
        assertTrue("the ledger's copy survived the start-up deletions", kept.isFile)
        assertFalse(session.readOnly.value)
        assertEquals("and the document opens from it, editable", kept.canonicalFile, session.workingCopy.value!!.canonicalFile)
        assertFalse(journalExists())
        assertTrue(provider.bytes().contentEquals(original))
    }

    // ---------------------------------------------------------------- part 3 (cycle 30): the journal's `format=2` first line and `end=1` last line

    /** Starts a Save, kills it right after the journal, and returns the journal's text. */
    private suspend fun Harness.journalLeftByAKill(): String {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        return dirs.journalFile.readText()
    }

    private suspend fun Harness.assertCantTellAndNothingDeleted(why: String) {
        val workBefore = workFiles()
        val backupBefore = backupExists()
        assertEquals(why, StartupFinding.CantTell, startUp())
        assertTrue("$why: still can't tell", saver.journalUnreadable())
        assertTrue("$why: the backup is still there", backupBefore == backupExists())
        assertEquals("$why: the working files are the same", workBefore, workFiles())
        assertEquals("$why: nothing was deleted", emptyList<String>(), observer.deletions)
        assertEquals("$why: no new save starts", SaveOutcome.Failed(FailReason.UnfinishedSaveUnreadable), saver.save())
        assertEquals("$why: the user's file was not touched", 0, provider.writeSessions())
    }

    /** What the journal looks like on disk: `format=2` right after the header, `end=1` as the last line */
    @Test fun c30TheJournalOnDiskStartsWithFormat2AndEndsWithEnd1() = run {
        val text = journalLeftByAKill()
        val lines = text.split('\n')
        assertEquals("foldmark-kv 1", lines[0])
        assertEquals("format=2", lines[1])
        assertEquals("", lines.last())
        assertEquals("end=1", lines[lines.size - 2])
        assertTrue("a finished journal is read as the journal", startUp() is StartupFinding.Unfinished)
    }

    /** A temporary journal cut at a line boundary, before `end=1`, and no journal.kv: a first write that died. Nothing is pending and a new Save works. */
    @Test fun c30ATemporaryJournalCutBeforeEnd1WithNoJournalMeansNothingIsPending() = run {
        val text = journalLeftByAKill()
        assertTrue(text.endsWith("end=1\n"))
        // the journal.kv of that save is gone; the copy never started, so the user's file is as it was. What is left is a temp file cut after its last full line.
        dirs.journalFile.delete()
        File(dirs.journalFile.path + ".tmp").writeText(text.removeSuffix("end=1\n"))
        assertEquals(StartupFinding.None, startUp())
        assertFalse(saver.journalUnreadable())
        assertTrue(provider.bytes().contentEquals(original))
        assertEquals("a new Save works", SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(original))
    }

    /** A complete temporary journal (format=2 and end=1) with no journal.kv IS the journal */
    @Test fun c30ACompleteTemporaryJournalIsTheJournal() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.delete()
        File(dirs.journalFile.path + ".tmp").writeText(text)
        val finding = startUp()
        assertTrue("an unfinished save: $finding", finding is StartupFinding.Unfinished)
        assertEquals("Finish saving works", SaveOutcome.Saved, saver.save())
        assertTrue(provider.bytes().startsWith(original))
    }

    /** journal.kv with no format line at all: can't tell, nothing is deleted */
    @Test fun c30AJournalWithNoFormatIsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.writeText(text.replace("format=2\n", ""))
        assertCantTellAndNothingDeleted("no format")
    }

    /** journal.kv with format=1 (or any other number): can't tell, nothing is deleted */
    @Test fun c30AJournalWithFormat1IsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.writeText(text.replace("format=2\n", "format=1\n"))
        assertCantTellAndNothingDeleted("format 1")
    }

    @Test fun c30AJournalWithFormat3IsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.writeText(text.replace("format=2\n", "format=3\n"))
        assertCantTellAndNothingDeleted("format 3")
    }

    /** journal.kv with format=2 but no end=1: can't tell (a cut at a line boundary is not a journal) */
    @Test fun c30AJournalWithFormat2ButNoEndIsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.writeText(text.removeSuffix("end=1\n"))
        assertCantTellAndNothingDeleted("no end marker")
    }

    /** journal.kv with `end=1` in the middle but not last: can't tell */
    @Test fun c30AnEndMarkerThatIsNotTheLastLineDoesNotCount() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.writeText(text.removeSuffix("end=1\n").replaceFirst("format=2\n", "format=2\nend=1\n"))
        assertCantTellAndNothingDeleted("end not last")
    }

    /** No journal.kv; a temp that ends with end=1 but has a missing format: can't tell (it may be a real journal) */
    @Test fun c30ATemporaryJournalWithEnd1ButNoFormatIsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.delete()
        File(dirs.journalFile.path + ".tmp").writeText(text.replace("format=2\n", ""))
        assertCantTellAndNothingDeleted("temp without format")
    }

    @Test fun c30ATemporaryJournalWithEnd1AndAnUnknownFormatIsCantTell() = run {
        val text = journalLeftByAKill()
        dirs.journalFile.delete()
        File(dirs.journalFile.path + ".tmp").writeText(text.replace("format=2\n", "format=1\n"))
        assertCantTellAndNothingDeleted("temp with format 1")
    }

    /** MAJ-B - the way out of "can't tell": Remove, only after a Save a copy that was read back AND the user's confirmation, and only for that copy */
    @Test fun majBRemoveEndsCantTellOnlyAfterAConfirmedCopy() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-journal"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        dirs.journalFile.writeText("foldmark-kv 1\ndocumentId=doc-Cacak\nstate=Inte\n") // damaged: complete lines, missing fields
        assertEquals(StartupFinding.CantTell, startUp())
        val live = session.workingCopy.value!!
        val copy = provider.newDocument("Copy")
        assertFalse("no copy yet: nothing is removed", saver.removeUnreadableSave(copy, userConfirmed = true))
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copy))
        assertTrue(saver.hasConfirmedCopy)
        assertFalse("not confirmed by the user: nothing is removed", saver.removeUnreadableSave(copy, userConfirmed = false))
        assertFalse("another place than the copy that was read back", saver.removeUnreadableSave(provider.newDocument("Other"), userConfirmed = true))
        assertTrue("still can't tell, everything is still there", saver.journalUnreadable() && backupExists() && dirs.journalFile.exists())
        assertTrue(saver.removeUnreadableSave(copy, userConfirmed = true))
        assertFalse(saver.journalUnreadable())
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertFalse(dirs.metaFile.exists())
        assertEquals("only the working copy is left", listOf(live.name), workFiles())
        assertTrue("the copy is the complete current version", TestPdf.looksComplete(provider.bytesOf(copy)))
        assertEquals("and Save works again", SaveOutcome.Saved, saver.save())
    }

    /** MIN-B - a kill between the journal and meta.kv: Restore is offered AND works (it used to answer "unavailable" and loop) */
    /** MIN-B (cycle 29): a kill between the journal and meta.kv, the user's file still the old version: finished at the next start, no D-17, no Restore */
    @Test fun minBAKillBetweenTheJournalAndMetaIsFinishedAtStartWithoutAsking() = run {
        openDocument()
        edit(1)
        observer.crashAt = "between-journal-and-meta"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertNull("no meta", SaveStore(dirs).readMeta())
        val live = session.workingCopy.value!!
        val finding = startUp()
        assertEquals("finished as a refused write, nothing asked", StartupFinding.PutBackFinished, finding)
        assertFalse(journalExists())
        assertFalse(backupExists())
        assertFalse(dirs.metaFile.exists())
        assertNull("no unfinished save to show", saver.inspectPending())
        assertTrue("the user's file was never touched", provider.bytes().contentEquals(original))
        assertEquals("only the working copy is left", listOf(live.name), workFiles())
        assertEquals("the edit is still unsaved", 1, ledger.unsavedCount.value)
        assertEquals("and Save works", SaveOutcome.Saved, saver.save())
    }

    /** MIN-B (cycle 29): no meta.kv but the copy HAD started: D-17 asks, and Restore still works (it drops every change newer than the old version) */
    @Test fun minBNoMetaAndTheCopyStartedStillAsksAndRestoreWorks() = run {
        openDocument()
        edit(1)
        observer.crashAt = "after-copy-attempt"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertTrue("the user's file holds the new version", !provider.bytes().contentEquals(original))
        assertTrue(dirs.metaFile.delete())
        val finding = startUp()
        assertTrue("D-17 asks: $finding", finding is StartupFinding.Unfinished)
        assertTrue("Restore is offered", saver.inspectPending()!!.restoreAvailable)
        assertEquals(RestoreOutcome.Restored, saver.restoreOldVersion())
        assertFalse(journalExists())
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue(provider.bytes().contentEquals(original))
    }

    /** MIN-C - the clean-up after a write that was refused before any byte writes the same resolved mark first: a kill part-way is finished at the next start */
    @Test fun minCARefusedWriteCleanupIsFinishedAtTheNextStart() = run("refuse-all") {
        openDocument()
        edit(1)
        observer.crashBeforeDeleting = "journal.kv"
        try {
            saver.save()
            error("expected a kill")
        } catch (_: Crash) {
        }
        assertFalse("the backup is gone already", backupExists())
        assertTrue(journalExists())
        assertEquals(StartupFinding.PutBackFinished, startUp())
        assertFalse(journalExists())
        assertTrue(provider.bytes().contentEquals(original))
    }

    /**
     * MIN-D - a write that started (the file was opened and emptied) and then lost its source: the backup IS put back, never a half-written file left.
     * It needs to delete a file that is open for reading, which Windows refuses: it runs on the phones (the unit level covers the flags in `TargetOpsTest`).
     */
    @Test fun minDASourceGoneAfterTheWriteStartedStillPutsTheBackupBack() = run {
        org.junit.Assume.assumeFalse("a file that is open cannot be deleted on Windows", System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true))
        openDocument()
        edit(1)
        observer.onProgress = { _ ->
            observer.onProgress = null
            File(SaveStore(dirs).readJournal()!!.pendingFile).delete() // the kept new version vanishes while it is being copied
            throw java.io.IOException("write failed")
        }
        assertEquals(SaveOutcome.PutBack, saver.save())
        assertTrue("the original is back, not a half-written file", provider.bytes().contentEquals(original))
    }

    /** Item 7 (review check 4) - the registry's copy is gone and the ledger has entries but no recorded address: read-only, no new seq-0 copy, nothing recorded */
    @Test fun int7bAGoneRegistryCopyWithEntriesOpensReadOnlyAndRecordsNoCopy() = run {
        val copy = makeWorkingCopy()
        ledger.append(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, emptyList(), 0))
        assertTrue(copy.delete())
        restart(open = false)
        val filesBefore = workFiles()
        repeat(2) {
            val plan = saver.prepareOpen()!!
            assertTrue("read-only on the picked file", plan.readOnlyPicked)
            assertNull("nothing recorded", ledger.workingCopy())
            assertEquals("no new copy", filesBefore, workFiles())
        }
    }

    /** Item 7 - the registry's copy is gone and the ledger is empty: nothing to open and nothing recorded (the opener makes a new copy; a missing file is never put into the ledger) */
    @Test fun int7bAGoneRegistryCopyWithAnEmptyLedgerRecordsNothing() = run {
        val copy = makeWorkingCopy()
        assertTrue(copy.delete())
        restart(open = false)
        assertNull(saver.prepareOpen())
        assertNull(ledger.workingCopy())
    }

    /** Nit - a copy-*.pdf left by a Save a copy that was cut short is swept at the next open */
    @Test fun nitATemporaryCopyFileLeftByAKillIsSwept() = run {
        openDocument()
        dirs.save.mkdirs()
        val leftover = File(dirs.save, "copy-12345.pdf").also { it.writeBytes(byteArrayOf(1, 2, 3)) }
        startUp()
        assertFalse(leftover.exists())
    }

    private fun Harness.pendingDigestOrNull(): Digest? =
        SaveStore(dirs).readJournal()?.let { Digest(it.newSha256, it.newSize) }

    // ================================================================ row 2: Finish saving

    /** row 2 Finish saving - continues the pending save with no new backup */
    @Test fun row2FinishSavingContinuesThePendingSaveWithNo() = run {
        openDocument()
        edit(1)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        val backupBefore = Hashing.of(dirs.backupFile)
        restart()
        assertEquals(SaveOutcome.Saved, saver.save())
        assertEquals("one backup in all", 1, observer.steps.count { it == "after-backup" })
        assertTrue(TestPdf.looksComplete(provider.bytes()))
        assertEquals(backupBefore.sizeBytes, originalDigest().sizeBytes)
        assertFalse(journalExists())
    }

    /** row 2 Finish saving - a partly written copy of our own pending file counts as unchanged, then the save finishes */
    @Test fun row2FinishSavingAPartlyWrittenCopyOfOur() = run(original = TestPdf.build(pages = 3, padBytes = 300_000)) {
        openDocument()
        edit(1)
        observer.crashAtBytes = 100_000
        try {
            saver.save()
        } catch (_: Crash) {
        }
        restart()
        assertEquals(SaveOutcome.Saved, saver.save())
    }

    /** row 2 Finish saving - another app replaced the file after the interrupted save - D-07 before anything is written */
    @Test fun row2FinishSavingAnotherAppReplacedTheFileAfter() = run {
        openDocument()
        edit(1)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        restart()
        val other = TestPdf.build(label = "Zabalj", pages = 5, padBytes = 100)
        provider.replaceExternally(other, keepTime = false)
        val sessionsBefore = provider.writeSessions()
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = true), saver.save())
        assertEquals(sessionsBefore, provider.writeSessions())
        assertTrue(provider.bytes().contentEquals(other))
        assertTrue(journalExists())
        assertTrue(backupExists())
    }

    /** never a new backup while a save is pending - edits after Later write a new pending file and keep the earlier one */
    @Test fun neverANewBackupWhileASaveIsPendingEdits() = run {
        openDocument()
        edit(1)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        restart()
        val journalBefore = SaveStore(dirs).readJournal()!!
        val backupBytes = dirs.backupFile.readBytes()
        val backupTime = dirs.backupFile.lastModified()
        Thread.sleep(30)
        saver.later()
        edit(1)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        val j = SaveStore(dirs).readJournal()!!
        assertEquals("the backup is the same one", journalBefore.backupFile, j.backupFile)
        assertEquals(journalBefore.oldSha256, j.oldSha256)
        assertEquals("the pre-copy record is not replaced", journalBefore.preCopySha256, j.preCopySha256)
        assertTrue("the backup file itself was not written again", dirs.backupFile.readBytes().contentEquals(backupBytes))
        assertEquals("the backup file was not touched", backupTime, dirs.backupFile.lastModified())
        assertEquals(listOf(journalBefore.pendingFile), j.earlierPendingFiles)
        assertTrue(j.pendingFile != journalBefore.pendingFile)
        assertEquals(1, observer.steps.count { it == "after-backup" })
        assertACompleteVersionExists(Digest(j.newSha256, j.newSize))
    }

    // ================================================================ row 3: Save a copy

    /** row 3 Save a copy - unsaved - writes the new file only and the original is untouched */
    @Test fun row3SaveACopyUnsavedWritesTheNewFile() = run {
        openDocument()
        edit(1)
        val copyAddress = provider.newDocument("Copy")
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copyAddress))
        assertTrue(provider.bytesOf(copyAddress).startsWith(original))
        assertTrue(TestPdf.looksComplete(provider.bytesOf(copyAddress)))
        assertTrue(provider.bytes().contentEquals(original))
        keep("row3-save-a-copy", provider.bytesOf(copyAddress), original)
        assertEquals(0, provider.writeSessions())
        assertFalse(journalExists())
        assertEquals(1, ledger.unsavedCount.value) // a copy does not make the edits saved
    }

    /** row 3 Save a copy - during a pending save - deletes nothing */
    @Test fun row3SaveACopyDuringAPendingSaveDeletes() = run {
        openDocument()
        edit(1)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
        restart()
        val before = (workFiles() + dirs.save.listFiles().orEmpty().map { it.name }).sorted()
        val copyAddress = provider.newDocument("Copy")
        observer.deletions.clear()
        assertEquals(SaveOutcome.CopySaved, saver.saveACopy(copyAddress))
        assertTrue(TestPdf.looksComplete(provider.bytesOf(copyAddress)))
        assertEquals("nothing was deleted", emptyList<String>(), observer.deletions)
        assertEquals(before, (workFiles() + dirs.save.listFiles().orEmpty().map { it.name }).sorted())
        assertTrue(journalExists())
        assertTrue(backupExists())
    }
}
