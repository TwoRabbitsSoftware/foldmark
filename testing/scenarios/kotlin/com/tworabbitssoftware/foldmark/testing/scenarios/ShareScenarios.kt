// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.scenarios

import com.tworabbitssoftware.foldmark.data.save.*

import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The INV-1 rows of Share (technical-approach section 5, F-73, SH-05), each named after its row:
 * - Share "with changes": the attachment has the changes, the original does not, and the temporary copy is the only file it touches;
 * - Share "original" (SH-05): unsaved = the last saved file; pending with an intact backup = the old version, byte for byte, never the file at its place;
 *   pending with a damaged backup (or an unreadable note) = unavailable.
 */
abstract class ShareScenarios {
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

    /** A pending save whose copy never started (killed before it): the user's file is still the old version. */
    private suspend fun Harness.pendingUntouched(edits: Int = 1) {
        openDocument()
        edit(edits)
        observer.crashAt = "before-copy"
        try {
            saver.save()
        } catch (_: Crash) {
        }
    }

    /** A pending save whose copy was cut off in the middle: the user's file is a half-written copy of the new version. */
    private suspend fun Harness.pendingHalfWritten(edits: Int = 1) {
        openDocument()
        edit(edits)
        observer.crashAtBytes = 100_000
        try {
            saver.save()
        } catch (_: Crash) {
        }
    }

    private fun target(): File = File(tmp.newFolder(), "Cacak.pdf")

    /** Everything the app keeps for the document, with each file's checksum: what Share must leave exactly as it is. */
    private fun Harness.snapshot(): Map<String, String> =
        dirs.root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dirs.root).path to Hashing.of(it).sha256 }

    // ================================================================ Share "with changes"

    /** Share with changes: the attachment has the changes, the original does not, and nothing but the temporary copy is written or removed */
    @Test fun shareWithChangesTheAttachmentHasTheChangesTheOriginalDoesNotAndOnlyItsOwnTemporaryCopyIsTouched() = run {
        openDocument()
        edit(2)
        val before = snapshot()
        val shared = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareWithChanges(shared))
        // the attachment has the changes: it is the original plus the two changes, a whole file
        val expected = TestPdf.appendUpdate(original, 2)!!
        assertArrayEquals(expected, shared.readBytes())
        assertTrue(TestPdf.looksComplete(shared.readBytes()))
        assertNotEquals(original.size, shared.readBytes().size)
        // the original does not: the user's file is as it was, and everything the app keeps is exactly as it was
        assertArrayEquals(original, provider.bytes())
        assertEquals(before, snapshot())
        assertFalse("no save was started", journalExists())
        assertEquals("the changes are still unsaved", 2, ledger.unsavedCount.value)
        keep("share-with-changes", shared.readBytes(), prefixOf = original)
    }

    /** Share with changes while a save is pending: the kept new version with the later edits, never the file at its place */
    @Test fun shareWithChangesWhileASaveIsPendingSharesTheNewVersionWithTheLaterEditsAndLeavesTheSaveAlone() = run(original = big) {
        pendingHalfWritten(edits = 2)
        restart()
        edit(1) // a later edit, after the reopen
        val before = snapshot()
        val shared = target()
        assertEquals(OriginalShare.OldVersion, saver.originalShare())
        assertEquals(ShareCopyOutcome.Ready, saver.shareWithChanges(shared))
        assertTrue("a whole file", TestPdf.looksComplete(shared.readBytes()))
        assertNotEquals("not the half-written file at the place", provider.bytes().size, shared.readBytes().size)
        assertTrue("it has the changes: larger than the original", shared.readBytes().size > original.size)
        assertEquals("the pending save is untouched: journal, backup, kept new version", before, snapshot())
        assertTrue(journalExists())
        assertTrue(backupExists())
    }

    /** Share with changes: when the copy cannot be made the temporary file is gone and nothing else changed */
    @Test fun shareWithChangesThatFailsLeavesNoTemporaryFileAndNothingElseChanged() = run {
        openDocument()
        edit(1)
        val before = snapshot()
        val shared = target()
        engine.failNextWrite = com.tworabbitssoftware.foldmark.engine.api.WriteFailure.Io
        val outcome = saver.shareWithChanges(shared)
        assertTrue("$outcome", outcome is ShareCopyOutcome.Failed)
        assertFalse("the temporary file is gone", shared.exists())
        assertEquals(before, snapshot())
        assertArrayEquals(original, provider.bytes())
    }

    // ================================================================ while the document is read-only (cycle 37)

    /** Read-only: Share with changes is unavailable (the document has no version of its own to write), nothing is written, and Share original still works */
    @Test fun whileTheDocumentIsReadOnlyShareWithChangesIsUnavailableAndShareOriginalStillWorks() = run {
        openDocument()
        edit(1)
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        val before = snapshot()
        val withChanges = target()
        assertEquals(ShareCopyOutcome.ChangesUnavailable, saver.shareWithChanges(withChanges))
        assertFalse("nothing was written for it", withChanges.exists())
        assertEquals(before, snapshot())
        assertEquals(OriginalShare.LastSaved, saver.originalShare())
        val original = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(original))
        assertArrayEquals(this.original, original.readBytes())
    }

    /** Read-only with a pending save: the old version is still shared from the backup, and Share with changes is still unavailable */
    @Test fun whileTheDocumentIsReadOnlyAndASaveIsPendingTheOldVersionStillShares() = run(original = big) {
        pendingHalfWritten(edits = 1)
        startUpReadOnly()
        assertTrue(session.readOnly.value)
        assertEquals(OriginalShare.OldVersion, saver.originalShare())
        val old = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(old))
        assertArrayEquals(this.original, old.readBytes())
        assertEquals(ShareCopyOutcome.ChangesUnavailable, saver.shareWithChanges(target()))
    }

    // ================================================================ Share "original" (SH-05)

    /** Share original, unsaved changes: the last saved file */
    @Test fun shareOriginalUnsavedIsTheLastSavedFile() = run {
        openDocument()
        edit(3)
        assertEquals(OriginalShare.LastSaved, saver.originalShare())
        val shared = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(shared))
        assertArrayEquals("the file as it was last saved, without the changes", original, shared.readBytes())
        assertArrayEquals(original, provider.bytes())
        assertEquals(3, ledger.unsavedCount.value)
    }

    /** Share original, pending save, backup intact: the old version byte for byte, and not the file at its place */
    @Test fun shareOriginalPendingWithAnIntactBackupIsTheOldVersionByteForByteAndNotTheFileAtItsPlace() = run(original = big) {
        pendingHalfWritten(edits = 2)
        assertNotEquals("the file at its place is half-written", original.size, provider.bytes().size)
        restart()
        assertEquals(OriginalShare.OldVersion, saver.originalShare())
        val before = snapshot()
        val shared = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(shared))
        assertArrayEquals("the old version, byte for byte", original, shared.readBytes())
        assertFalse("not the file at its place", shared.readBytes().contentEquals(provider.bytes()))
        assertEquals("the backup, the kept new version and the journal are exactly as they were", before, snapshot())
        keep("share-old-version", shared.readBytes())
    }

    /** Share original, pending save, backup intact, the file at its place gone: the old version still comes from the backup */
    @Test fun shareOriginalPendingWithAnIntactBackupDoesNotNeedTheFileAtItsPlace() = run(original = big) {
        pendingHalfWritten(edits = 1)
        restart()
        provider.setGone(true)
        assertEquals(OriginalShare.OldVersion, saver.originalShare())
        val shared = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(shared))
        assertArrayEquals(original, shared.readBytes())
    }

    /** Share original, pending save, backup damaged: unavailable, nothing is written, the file at its place is not sent instead */
    @Test fun shareOriginalPendingWithADamagedBackupIsUnavailableWithTheReason() = run(original = big) {
        pendingHalfWritten(edits = 1)
        restart()
        val backup = dirs.backupFile
        backup.writeBytes(backup.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }) // one byte changed: the size is the same
        assertEquals(OriginalShare.Unavailable, saver.originalShare())
        val before = snapshot()
        val shared = target()
        assertEquals(ShareCopyOutcome.OldVersionUnavailable, saver.shareOriginal(shared))
        assertFalse("nothing was written for the share", shared.exists())
        assertEquals(before, snapshot())
    }

    /** Share original, pending save, backup gone: unavailable, the same */
    @Test fun shareOriginalPendingWithAMissingBackupIsUnavailable() = run(original = big) {
        pendingHalfWritten(edits = 1)
        restart()
        assertTrue(dirs.backupFile.delete())
        assertEquals(OriginalShare.Unavailable, saver.originalShare())
        val shared = target()
        assertEquals(ShareCopyOutcome.OldVersionUnavailable, saver.shareOriginal(shared))
        assertFalse(shared.exists())
    }

    /** Share original, the note of an unfinished save cannot be read: a save may be pending, so the file at its place is never sent */
    @Test fun shareOriginalWhenTheNoteOfASaveCannotBeReadIsUnavailable() = run(original = big) {
        pendingHalfWritten(edits = 1)
        restart()
        dirs.journalFile.writeText("not our file\n")
        assertEquals(OriginalShare.Unavailable, saver.originalShare())
        val shared = target()
        assertEquals(ShareCopyOutcome.OldVersionUnavailable, saver.shareOriginal(shared))
        assertFalse(shared.exists())
        assertTrue("the unreadable note is left alone", dirs.journalFile.exists())
    }

    /** Share original of a pending save that has not touched the file: still the backup (the copy of the old version the save made), not the file at its place */
    @Test fun shareOriginalPendingThatNeverStartedTheCopyIsStillTheBackup() = run {
        pendingUntouched(edits = 1)
        restart()
        assertEquals(OriginalShare.OldVersion, saver.originalShare())
        val shared = target()
        assertEquals(ShareCopyOutcome.Ready, saver.shareOriginal(shared))
        assertArrayEquals(original, shared.readBytes())
        // proof that it came from the backup: with the backup damaged it is unavailable although the file at its place is perfectly fine
        dirs.backupFile.writeBytes(ByteArray(10))
        assertArrayEquals("the file at its place is whole", original, provider.bytes())
        assertEquals(OriginalShare.Unavailable, saver.originalShare())
    }
}
