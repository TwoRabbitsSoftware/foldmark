// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.model.SaveJournalEntry
import com.tworabbitssoftware.foldmark.core.session.EditLedger
import com.tworabbitssoftware.foldmark.core.session.OpenBase
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.WorkName
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.WorkingCopyStore
import java.io.File
import java.io.IOException

/**
 * The part of `data/save` that needs no session: the checks and the steps that act on the journal, the backup and the user's file, so the same code runs
 * at the next start, before any document is open (technical-approach section 5, step 4), and while a document is open.
 *
 * INV-1: **a complete version is deleted only through [GuardedDelete] with a [Proof]**, and every deletion happens after the read-back that is the proof.
 */
internal class SaveCore(
    val dirs: DocumentDirs,
    val env: SaveEnv,
    val workingCopies: WorkingCopyStore,
    val ledger: () -> EditLedger,
) {
    val store = SaveStore(dirs) { what -> step("inside-$what-write") } // a test can end a write half-way (a full disk)
    val ops = TargetOps(env.io, env.observer, env.patience, env.pause, env.clock)
    val deleter = GuardedDelete(env.observer)

    fun step(name: String) = env.observer.step(name)

    /** The record of the user's file as the app knew it: the ledger's (written with the last mark), else the one made when the working copy was copied. */
    suspend fun openRecord(registry: OpenRecord?): OpenRecord = ledger().openRecord() ?: registry ?: OpenRecord(null, null, null)

    // ---------------------------------------------------------------- the changed-elsewhere check while a save is pending

    /**
     * Step 4's rule: the file may be changed only by an interrupted save of ours. It is unchanged if it still matches the pre-copy record, or if it
     * is a partly written copy (a prefix) of the kept new version, an earlier one, or the backup. Anything else, or a file that cannot be read,
     * is changed elsewhere. Returns [Elsewhere.CantTell] when the file cannot be read or described.
     */
    fun pendingChangedElsewhere(j: SaveJournalEntry): Elsewhere {
        val address = j.targetUri
        val current = try {
            ops.digestOf(address)
        } catch (_: Exception) {
            return Elsewhere.CantTell
        }
        if (j.preCopySha256 != null && current.sha256 == j.preCopySha256 && (j.preCopySize == null || current.sizeBytes == j.preCopySize)) {
            return Elsewhere.Unchanged
        }
        if (current.sha256 == j.newSha256 && current.sizeBytes == j.newSize) return Elsewhere.Unchanged
        val candidates = listOf(j.pendingFile) + j.earlierPendingFiles + j.backupFile
        return if (candidates.any { ops.isPartCopyOf(address, File(it), current.sizeBytes) }) Elsewhere.Unchanged else Elsewhere.Changed
    }

    // ---------------------------------------------------------------- deleting

    /**
     * Deletes the complete versions of a save, newest pending file last, then the journal, then its companion, after [proof]. [keep] lists files
     * that stay (the working copy; the newest pending file at Match, because it becomes the working copy). The journal goes last but one so that a
     * kill part-way leaves it, and the next start finishes the job.
     */
    fun deleteAll(j: SaveJournalEntry, proof: Proof, keep: Set<File>) {
        step("before-delete")
        val kept = keep.map { it.canonicalFile }.toSet()
        for (path in (j.earlierPendingFiles + j.pendingFile).distinct()) {
            val file = File(path)
            if (file.canonicalFile !in kept) deleter.del(file, proof)
        }
        deleter.del(File(j.backupFile), proof)
        // The leftover of a journal write goes before the journal: with journal.kv gone and a complete temp left, a kill here would make that temp the journal.
        deleter.del(File(dirs.journalFile.path + ".tmp"), proof)
        deleter.del(dirs.journalFile, proof)
        deleter.del(dirs.metaFile, proof)
        step("after-delete")
    }

    /** The registry's current working copy, which no deletion of a start-up or an in-session step may take away. */
    fun registeredWorkingCopy(): File? = workingCopies.current()?.first

    /**
     * The working copies no start-up deletion may take away: the registry's AND the ledger's. The registry can be stale (a good swap whose registry write
     * failed: the ledger holds the new address, the registry the old one), and the ledger's address is the one that counts.
     */
    fun liveWorkingCopies(): Set<File> = setOfNotNull(registeredWorkingCopy(), ledger().workingCopy())

    // ---------------------------------------------------------------- Restore: the part that does not need a document

    /** The old version, if the backup is intact. */
    fun backupIntact(j: SaveJournalEntry): Boolean {
        val file = File(j.backupFile)
        if (!file.isFile) return false
        return try {
            Hashing.of(file) == Digest(j.oldSha256, j.oldSize)
        } catch (_: IOException) {
            false
        }
    }

    /**
     * The user's file is confirmed intact as the old version ([restored] is its read-back). Writes the Restore decision, then resets the ledger with
     * the restored original's record. Both steps can be repeated safely, so a kill between them, or after them, is finished at the next start.
     *
     * The decision is written first and is made only after the read-back, so it never claims more than was seen. (The frozen ledger has no call that
     * puts the decision into the same rename as the reset, so the reset is the repeatable step.)
     */
    suspend fun decideAndResetLedger(j: SaveJournalEntry, meta: SaveMeta, restored: Digest) {
        // every change newer than the old version goes, also the edits made after the pending save (cycle 23); a repeat after a kill uses the decision
        val upTo = meta.restoreSeq ?: ledger().lastSeq.value
        store.writeMeta(meta.copy(restoreSeq = upTo))
        step("after-restore-decision")
        val modified = env.io.meta(j.targetUri)?.modifiedMillis
        ledger().discardUpTo(upTo, OpenRecord(restored.sizeBytes, modified, restored.sha256))
        step("after-ledger-reset")
    }

    /** Makes a fresh private working copy of the user's file (confirmed intact as the old version), and checks the copy against [expected]. */
    fun makeRestoredWorkingCopy(j: SaveJournalEntry, expected: Digest): File? {
        val file = dirs.newWorkFile(0)
        return try {
            val digest = ops.copyToFile(j.targetUri, file)
            if (digest == expected) file else null.also { file.delete() }
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    // ---------------------------------------------------------------- which working copy a document opens from (start-up leftovers)


    private fun workFiles(seq: Long): List<File> =
        dirs.work.listFiles().orEmpty().filter { WorkName.parse(it.name)?.seq == seq }.sortedByDescending { WorkName.parse(it.name)!!.n }

    /**
     * Decides, before the engine opens anything, which file a document opens from. **The ledger's working copy is the one that counts** (technical-approach
     * section 4); the file registry follows it. The rule for leftovers (section 5, step 4), in this order, each case provable under INV-1:
     *
     * 0. **A save journal that exists but cannot be read, or a leftover `journal.kv.tmp`, means "a save may be pending":** nothing is adopted or deleted
     *    (see [DocumentSaver.finishOpen], [DocumentSaver.save] and [recoverAtStart]).
     * 1. **A save journal exists:** nothing is adopted and nothing is deleted; step 4 ([recoverAtStart]) decides first.
     * 2. **No journal, and the ledger holds a "saved but not swapped" mark for seq X** (Match applied, the swap did not happen): a kept file for seq X whose
     *    checksum equals the ledger's open-time record (written with the mark) **is** the confirmed new version. It is returned as [OpenPlan.adopt]: the
     *    document opens from the ledger's working copy, where the saved edits are replayed, and [DocumentSaver.finishOpen] then swaps to it. If no file
     *    matches, nothing is adopted and the mark stays.
     * 3. **The ledger's working copy is the file to open** ([EditLedger.workingCopy]); if the registry names another one it is corrected from the ledger.
     *    **If the ledger has entries or marks but its working copy is missing, unreadable or was never recorded, nothing is guessed:** the plan has no file
     *    ([OpenPlan.readOnlyPicked]), the picked file opens read-only and unreplayed, no working copy is made or recorded (section 4, cycles 25 and 27).
     *    With nothing in the ledger the registry's copy is the file, and it is **recorded in the ledger before this returns**, so no edit and no Save ever uses a
     *    copy the ledger does not know (a kill after Match and before the first swap then still finds it). If the ledger cannot write, this throws
     *    [IOException] and the document does not open.
     * 4. **Everything else in `work/`** is swept by [DocumentSaver.finishOpen], only when no journal exists (rule 0 included), the document opened and is not
     *    read-only, and the file is neither the ledger's working copy nor a candidate under rule 2.
     */
    suspend fun prepareOpen(): OpenPlan? {
        val l = ledger()
        val registered = workingCopies.current()
        val missing = try {
            l.workingCopyIsMissing(registryCopyGone = registered != null && !registered.first.isFile)
        } catch (_: NotImplementedYet) {
            // no ledger at all (the stub): the registry's copy is all there is, and there are no marks to go by
            val (file, seq) = registered ?: return null
            return OpenPlan(file, seq, null, 0L)
        }
        // An untrusted ledger state (a state file that cannot be read, or a line that does not parse) answers "read-only" through openBase(): its working-copy address
        // is UNKNOWN, not "none", so it is never used to correct the registry (§5 step 4 rule 3, cycle 33).
        if (missing) return OpenPlan(null, 0L, null, 0L)
        val base = l.baseUpToSeq.value
        val address = l.workingCopy()
        val file: File
        val seq: Long
        if (address != null && address.isFile && address.canRead()) {
            file = address
            seq = WorkName.parse(address.name)?.seq ?: base
            if (registered?.first?.canonicalFile != address.canonicalFile) workingCopies.set(address, seq) // the registry follows the ledger
        } else {
            val (f, s) = registered ?: return null
            if (!f.isFile) return null // nothing to open and nothing to record: a copy that is not there is never put into the ledger
            file = f
            seq = s
            // INV-1: the working copy is in the ledger BEFORE the engine opens it, so before any edit or any Save can use it. Without this a Save that
            // reached Match and was killed before its first swap leaves the ledger without an address; the next start would open the user's file (which
            // already holds the saved edits) and replay them on top, so each saved edit would be added twice. `commitSwap(file, base, promoteSaved = false)`:
            // one step, and it moves no saved mark and leaves a "saved but not swapped" mark alone.
            l.commitSwap(file, base, promoteSaved = false)
        }
        var adopt: File? = null
        var adoptSeq = 0L
        // an unreadable journal is "a save may be pending", not "no save": nothing is adopted then (and finishOpen sweeps nothing)
        if (store.state() is JournalRead.None) {
            val mark = l.savedNotSwappedUpTo()
            val sha = l.openRecord()?.sha256
            if (mark != null && sha != null && mark > base) {
                adopt = workFiles(mark).firstOrNull { f -> try { Hashing.of(f).sha256 == sha } catch (_: IOException) { false } }
                adoptSeq = mark
            }
        }
        return OpenPlan(file, seq, adopt, adoptSeq)
    }

    // ---------------------------------------------------------------- start-up

    /**
     * Step 4: what a leftover journal means, and what can be finished without asking. Called before any document is open.
     *
     * - The file reads back as the new version: Match applies (the mark, then the deletions).
     * - The file reads back as the old version and there is no meta.kv (a kill between the journal and meta.kv): the copy never started, so it is finished as
     *   a refused write: the `resolved` mark, then the deletions. D-17 is not shown and Restore is not offered (cycle 29, MIN-B).
     * - Restore had been decided and the file reads back as the old version: the Restore is finished.
     * - Otherwise nothing is touched and D-17 asks.
     *
     * [readOnly]: the document opens read-only (its working copy is missing, or earlier changes could not be put into it). Then nothing is marked, swapped,
     * adopted or deleted (cycle 32): a user's file that already holds the new version is a finding ([StartupFinding.HoldsNewVersion]), and every step that
     * would finish something answers D-17 instead. The next open that is not read-only does them.
     */
    suspend fun recoverAtStart(readOnly: Boolean = false): StartupFinding {
        val j = when (val s = store.state()) {
            // a journal that cannot be read means a save may be pending: nothing is touched, nothing is deleted (not even meta.kv), the screens say so
            JournalRead.Unreadable -> return StartupFinding.CantTell
            is JournalRead.Present -> s.entry
            JournalRead.None -> {
                // a companion file without a journal is what a kill leaves after the last deletion; it names nothing. A temporary file that did not parse is a
                // journal write that died before the copy could start (see SaveStore.state).
                if (readOnly) return StartupFinding.None // read-only: nothing is deleted, not even a leftover
                if (dirs.metaFile.exists()) dirs.metaFile.delete()
                File(dirs.journalFile.path + ".tmp").delete()
                return StartupFinding.None
            }
        }
        val meta = store.readMeta()
        val current = try {
            ops.digestOf(j.targetUri)
        } catch (_: Exception) {
            return StartupFinding.NotAvailable
        }
        val newest = Digest(j.newSha256, j.newSize)
        val old = Digest(j.oldSha256, j.oldSize)
        val started = !(j.preCopySha256 != null && current.sha256 == j.preCopySha256 && (j.preCopySize == null || current.sizeBytes == j.preCopySize))
        if (meta == null) {
            // A kill between the journal and meta.kv. If the user's file still reads back as the old version, the copy never started: finish it as a refused
            // write (the `resolved` mark, then the deletions) without asking (cycle 29, MIN-B). Otherwise the seq is unknown and D-17 asks; Restore still works.
            if (current == old && !readOnly) {
                store.writeMeta(SaveMeta(upToSeq = 0, incremental = false, resolved = RESOLVED_OLD))
                step("after-resolved-mark")
                deleteAll(j, Proof.OriginalIntact("old", old.sha256), keep = liveWorkingCopies())
                return StartupFinding.PutBackFinished
            }
            return StartupFinding.Unfinished(j.state, copyStarted = started)
        }
        if (current == newest) {
            if (readOnly) return StartupFinding.HoldsNewVersion // Match stays off while read-only: no mark, no swap, no adoption, no deletion
            val time = env.io.meta(j.targetUri)?.modifiedMillis
            ledger().markSavedNotSwapped(meta.upToSeq, OpenRecord(current.sizeBytes, time, current.sha256))
            step("after-mark")
            // The registry's working copy stays: after Later or S1 it is an EARLIER pending file that this journal still lists, and the open that follows
            // reads it (finishOpen then switches to the new one and sweeps it as superseded).
            deleteAll(j, Proof.OriginalIntact("new", newest.sha256), keep = setOf(File(j.pendingFile)) + liveWorkingCopies())
            return StartupFinding.FinishedNow
        }
        // A finished Restore needs only the read-back of the user's file as the old version; the backup may already be gone (its deletion comes first).
        if (meta.restoreSeq != null && current == old && !readOnly) {
            return if (finishRestoreWithoutDocument(j, meta, current)) StartupFinding.RestoreFinished else StartupFinding.Unfinished(j.state, copyStarted = started)
        }
        // The put-back was read back and only the deletions were left (the backup may be gone already).
        if (meta.resolved == RESOLVED_OLD && current == old && !readOnly) {
            deleteAll(j, Proof.OriginalIntact("old", old.sha256), keep = liveWorkingCopies())
            return StartupFinding.PutBackFinished
        }
        return StartupFinding.Unfinished(j.state, copyStarted = started)
    }

    /** Finishes a decided Restore with no document open: reset again (repeatable), copy the restored original, remember it, then delete. */
    private suspend fun finishRestoreWithoutDocument(j: SaveJournalEntry, meta: SaveMeta, restored: Digest): Boolean {
        decideAndResetLedger(j, meta, restored)
        val copy = makeRestoredWorkingCopy(j, restored) ?: return false
        ledger().commitSwap(copy, 0, promoteSaved = false) // the ledger's address is the one that counts: the restored copy, not the old working copy
        workingCopies.set(copy, 0)
        step("after-restored-copy")
        deleteAll(j, Proof.OriginalIntact("old", restored.sha256), keep = setOf(copy))
        return true
    }
}

/**
 * True when the document must open **read-only and unreplayed** on the picked file, and `data/files` must make no new working copy and record none
 * (technical-approach section 4, cycles 25, 27, 31 and 33).
 *
 * **The decision is the ledger's** ([EditLedger.openBase], `core/session`): the ledger knows its marks, its entries, its working-copy address and whether its
 * state file could be trusted, so this repeats none of it. The one thing added here is about the REGISTRY, which the ledger cannot see: the registry names a
 * working copy that is now gone while the ledger has entries and no address, which means a copy existed once and the entries refer to it, so a new seq-0 copy
 * must not be made and recorded under them.
 */
suspend fun EditLedger.workingCopyIsMissing(registryCopyGone: Boolean = false): Boolean {
    if (openBase() is OpenBase.PickedFileReadOnly) return true
    return registryCopyGone && workingCopy() == null && (unsavedCount.value > 0 || entriesAfterBase().isNotEmpty())
}
