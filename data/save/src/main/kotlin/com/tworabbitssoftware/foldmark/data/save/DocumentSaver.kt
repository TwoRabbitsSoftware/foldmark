// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.model.SaveJournalEntry
import com.tworabbitssoftware.foldmark.core.session.DocumentReadOnlyException
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.Digest
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.WorkName
import com.tworabbitssoftware.foldmark.data.files.FileSource
import com.tworabbitssoftware.foldmark.data.files.Hashing
import com.tworabbitssoftware.foldmark.data.files.WorkingCopyStore
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.WriteFailedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/** What the screen shows while a save runs. */
sealed interface SavePhase {
    data object Idle : SavePhase
    data class Copying(val percent: Int) : SavePhase

    /** "Checking the saved file..." */
    data object Checking : SavePhase
}

/** What D-03 learns about the user's file: it is as it was when the draft was made, it changed since, or the app cannot tell (D-03 then offers only Restore as a copy). */
enum class DraftFile { Unchanged, Changed, CantTell }

/**
 * Everything the screens can ask of one document's save, with the rules of INV-1 (technical-approach section 5). One per open document; the saves of
 * one document run one at a time (**one writer**). It is the only caller of `session.writeNewVersion`.
 *
 * It calls the session's frozen interface only: `runSave` (editing waits), `writeNewVersion`, `swapBase`, `edits.*`, `reloads`, `wasRepaired`.
 *
 * @param address the user's file; read again on every call, because "Find file" can change it.
 * @param registryRecord the open-time record taken when the working copy was made; used when the ledger holds none yet.
 */
class DocumentSaver(
    val id: DocumentId,
    private val dirs: DocumentDirs,
    private val session: DocumentSession,
    private val env: SaveEnv,
    private val workingCopies: WorkingCopyStore,
    private val address: () -> String,
    private val registryRecord: () -> OpenRecord?,
    /** True for a file that came through "Open with" or share: the grant is temporary, so Save is never attempted over it. */
    private val readOnlyOrigin: () -> Boolean = { false },
) {
    private val phaseFlow = MutableStateFlow<SavePhase>(SavePhase.Idle)
    val phase: StateFlow<SavePhase> = phaseFlow.asStateFlow()

    /** Counts changes of the journal, so a screen that follows it can look again. */
    private val journalVersion = MutableStateFlow(0)
    val journalChanges: StateFlow<Int> = journalVersion.asStateFlow()

    private val lock = Mutex()
    private var lastSwapFailed = false

    /** The last copy a Save a copy made and read back (its address and checksum): what Remove checks, now, before it deletes anything. Session-only. */
    @Volatile private var lastConfirmedCopy: Pair<String, Digest>? = null

    /** True when a copy was made and read back in this run (the "can't tell" dialog then offers Remove). */
    val hasConfirmedCopy: Boolean get() = lastConfirmedCopy != null

    /** Set when a copy of the new version was confirmed intact; Remove (the "Not available" form) needs it. Session-only. */
    @Volatile var newVersionCopyConfirmed: Boolean = false
        private set

    private val observer = object : SaveObserver {
        override fun step(name: String) = env.observer.step(name)
        override fun beforeDelete(file: File, proof: Proof) = env.observer.beforeDelete(file, proof)
        override fun progress(stage: String, done: Long, total: Long) {
            phaseFlow.value = if (total > 0) SavePhase.Copying(((done * 100) / total).toInt().coerceIn(0, 100)) else SavePhase.Copying(0)
            env.observer.progress(stage, done, total)
        }
    }

    private val core = SaveCore(dirs, SaveEnv(env.io, env.freeSpace, observer, env.clock, env.patience, env.pause), workingCopies) { session.edits }
    private val store get() = core.store
    private val ops get() = core.ops

    fun journal(): SaveJournalEntry? = store.readJournal()

    /** True only while [save] runs (the save over the user's file, a continuing one included): the one thing that makes a pending save "not unfinished" for the Discard changes row and D-11 (K33). */
    private val savingOver = MutableStateFlow(false)

    /** True when a save may be pending: a readable journal, an unreadable one, or the leftover of one being written (step 4 must look at it first). */
    fun hasLeftoverJournal(): Boolean = store.mayBePending()
    fun meta(): SaveMeta? = store.readMeta()

    private fun changed() {
        journalVersion.value = journalVersion.value + 1
    }

    // ================================================================ Save, and Finish saving

    /**
     * Save (the user's tap), and Finish saving (D-17): both **continue a pending save when one exists, with no new backup** (MAJ-1).
     * [overwrite] is the user's answer "Overwrite" in D-07: the changed-elsewhere checks are skipped, nothing else.
     *
     * **[automatic]: an automatic save (F-70, WO-11)**: the same save, under the same lock and with the same "save running" signal ([DocumentSession.runSave]), so a Discard and every other
     * save wait for it; the mark covers the seq the write returns, taken with its snapshot, like a manual Save. It **never runs while a save is pending** (or its note cannot be read):
     * continuing a pending save is the user's choice (Finish saving), never a timer's. And it checks read-only first, like the manual one: "Save isn't available", no retry.
     */
    suspend fun save(overwrite: Boolean = false, automatic: Boolean = false): SaveOutcome = lock.withLock {
        // A read-only document (earlier unsaved changes could not be put into it, or its working copy is missing): Save is off. Nothing starts.
        if (session.readOnly.value) return@withLock SaveOutcome.SaveIsOff
        if (automatic && store.state() !is JournalRead.None) return@withLock SaveOutcome.SaveIsOff
        savingOver.value = true
        val outcome = try {
            session.runSave(locksEditing = !automatic) { withContext(Dispatchers.IO) { saveInside(overwrite) } } // an automatic save does not make editing wait; it still counts as a save running
        } catch (e: CancellationException) {
            throw e
        } catch (e: DocumentReadOnlyException) {
            // the session refused while the save was starting: the same answer, no mark, no swap, no backup, no journal, no retry
            withContext(Dispatchers.IO) { cleanUpUnnamed() }
            SaveOutcome.SaveIsOff
        } catch (e: Exception) {
            // No silent failure: whatever went wrong, the screen gets an answer, and only files that no journal names yet are removed.
            withContext(Dispatchers.IO) { cleanUpUnnamed() }
            SaveOutcome.Failed(e.toFailReason())
        } finally {
            savingOver.value = false
            phaseFlow.value = SavePhase.Idle
            changed()
        }
        remember(outcome, automatic)
        refreshPending()
        outcome
    }

    // ---------------------------------------------------------------- failures that must not end in silence

    /** The pending file and backup of the save that is running; if it fails before a journal names them, they are removed (nothing else is). */
    private var inFlightPending: File? = null
    private var inFlightBackup: File? = null

    /**
     * After a save failed with an exception: removes the files this save made **that no journal names yet**. A readable journal names its pending
     * files and its backup, and those stay. An unreadable journal means a save may be pending, so nothing at all is removed.
     */
    private fun cleanUpUnnamed() {
        val state = store.state()
        if (state is JournalRead.Unreadable) return
        val named = (state as? JournalRead.Present)?.entry?.let { listOf(it.pendingFile) + it.earlierPendingFiles + it.backupFile }.orEmpty()
            .map { File(it).canonicalFile }
        // never the working copy the session, the registry or the ledger names (a swap may have succeeded before the failure), and every deletion is guarded
        val live = setOfNotNull(session.workingCopy.value, core.registeredWorkingCopy(), session.edits.workingCopy()).map { it.canonicalFile }.toSet()
        val proof = Proof.NeverNamed("a file of a save that failed before any journal named it")
        inFlightPending?.let { if (it.canonicalFile !in named && it.canonicalFile !in live) core.deleter.del(it, proof) }
        if (state is JournalRead.None) {
            // nothing names the backup yet and the user's file has not been touched: the file itself is the complete version
            inFlightBackup?.let { core.deleter.del(it, proof) }
            core.deleter.del(dirs.metaFile, proof)
        }
        inFlightPending = null
        inFlightBackup = null
    }

    /** Runs [body] and turns any failure into [onFailure], so no entry point ends with an error nobody sees. */
    private suspend fun <T> guarded(onFailure: (Throwable) -> T, body: suspend () -> T): T = try {
        body()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
    }

    // ---------------------------------------------------------------- the save status line

    private val lastResult = MutableStateFlow<LastResult>(LastResult.None)

    /**
     * [automatic]: nobody is looking at an automatic save, so one that stopped because the file was changed elsewhere says so in the status line ("Not saved: the file changed elsewhere");
     * a manual Save shows D-07 instead and leaves the line alone. There is no dialog and no retry by a timer for an automatic save: D-07 or the failure dialog comes at the next manual Save.
     */
    private fun remember(outcome: SaveOutcome, automatic: Boolean = false) {
        lastResult.value = when (outcome) {
            SaveOutcome.Saved, SaveOutcome.SavedKeptOldBase -> LastResult.Saved(env.clock())
            is SaveOutcome.Failed -> LastResult.Failed(outcome.reason)
            is SaveOutcome.LowStorage -> LastResult.LowStorage(outcome.neededBytes, outcome.freeBytes)
            is SaveOutcome.NeedsSaveACopy -> LastResult.CopyOnly(outcome.why)
            SaveOutcome.PutBack, SaveOutcome.S1 -> LastResult.Failed(FailReason.InputOutput)
            is SaveOutcome.ChangedElsewhere -> if (automatic) LastResult.Failed(FailReason.ChangedElsewhere) else LastResult.None
            SaveOutcome.CopySaved, SaveOutcome.CopyFailed, SaveOutcome.SaveIsOff -> LastResult.None
        }
    }

    /**
     * D-03 (WO-11): has the user's file changed since the draft was made? Compares the file with the record taken when it was opened (the registry's, or the ledger's after a save), and writes nothing.
     * [DraftFile.CantTell] when the app cannot tell: D-03 then uses the same form as for a changed file (Restore as a copy).
     */
    suspend fun draftFileState(): DraftFile = withContext(Dispatchers.IO) {
        try {
            when (ops.changedElsewhere(address(), core.openRecord(registryRecord()))) {
                Elsewhere.Unchanged -> DraftFile.Unchanged
                Elsewhere.Changed -> DraftFile.Changed
                Elsewhere.CantTell -> DraftFile.CantTell
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            DraftFile.CantTell
        }
    }

    /**
     * True while a save was **left unfinished** (D-17's state, after Later or S1): the journal exists (a readable one, an unreadable one) **and no save over the file is running** ([savingOver]). A save that is
     * running keeps its journal from before the copy until it ends, so the journal alone would say "unfinished" through every ordinary save (K32). A save that continues a pending one is running too: false while
     * it runs, and true again if it fails (the journal stays). **Only [save] counts** (K33): Save a copy's version write, Share with changes and Restore also run inside the session's `runSave`, but they leave
     * the journal's save as unfinished as it was. Looked at again whenever the journal may have changed or a save over the file starts or ends.
     */
    val savePending: Flow<Boolean> by lazy {
        combine(journalVersion, savingOver) { _, running -> running }
            .map { running -> !running && withContext(Dispatchers.IO) { store.mayBePending() } }
            .distinctUntilChanged()
    }

    /** The same answer, taken now: a save was left unfinished (see [savePending]). D-11 asks it when it opens, to say which changes a Discard drops. D-03's Discard keeps [hasLeftoverJournal]: there any journal diverts to D-17. */
    fun unfinishedSave(): Boolean = !savingOver.value && store.mayBePending()

    /** Makes [status] look at the journal again. Every operation does this when it ends; call it after something else changed the files (start-up). */
    fun refreshPending() = changed()

    /** A short look at the pending save for the status line, taken again whenever the journal may have changed (not at every progress tick). */
    private val pendingSummary: Flow<PendingSummary?> by lazy {
        journalVersion.map {
            withContext(Dispatchers.IO) {
                if (store.state() is JournalRead.Unreadable) {
                    PendingSummary(PendingState.Interrupted, incomplete = true, notAvailable = false, unreadable = true)
                } else {
                    inspectPending()?.let {
                        // read-only and the user's file holds the new version: never "may be incomplete" (cycle 32)
                        PendingSummary(it.state, (it.notAvailable || it.copyStarted) && !it.holdsNewVersion, it.notAvailable, holdsNewVersion = it.holdsNewVersion)
                    }
                }
            }
        }
    }

    /**
     * The save status line, always up to date: "No changes", "N changes, not saved yet", "Saving… NN%", "Checking the saved file…", "Saved just now",
     * "Not saved: *reason*" and "Not saved: the file may be incomplete" (04-screens). A pending save whose copy never started shows the change count
     * with the hint; one whose copy started, or whose file cannot be reached, shows "may be incomplete".
     */
    val status: Flow<SaveStatus> by lazy {
        val count = try {
            session.edits.unsavedCount
        } catch (_: NotImplementedYet) {
            MutableStateFlow(0) // the real ledger is WO-3's
        }
        combine(phaseFlow, pendingSummary, count, lastResult) { phase, pending, changes, last ->
            when {
                phase is SavePhase.Copying -> SaveStatus.Saving(phase.percent)
                phase is SavePhase.Checking -> SaveStatus.Checking
                pending != null && pending.unreadable -> SaveStatus.CantTell
                pending != null && pending.holdsNewVersion -> SaveStatus.HoldsNewVersion
                pending != null && pending.incomplete -> SaveStatus.MayBeIncomplete(pending.state, pending.notAvailable)
                last is LastResult.Failed -> SaveStatus.NotSaved(last.reason)
                last is LastResult.LowStorage -> SaveStatus.LowStorage(last.needed, last.free)
                last is LastResult.CopyOnly -> SaveStatus.SaveACopyOnly(last.why)
                pending != null -> SaveStatus.Unsaved(changes, lastSaveDidNotFinish = true)
                changes > 0 -> SaveStatus.Unsaved(changes)
                last is LastResult.Saved -> SaveStatus.SavedJustNow(last.atMillis)
                else -> SaveStatus.NoChanges
            }
        }
    }

    private suspend fun saveInside(overwrite: Boolean): SaveOutcome {
        if (!awaitOpen()) return SaveOutcome.Failed(FailReason.NotOpen)
        if (session.wasRepaired.value) return SaveOutcome.NeedsSaveACopy(CopyReason.Repaired)
        if (readOnlyOrigin()) return SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly)
        val target = address()
        val targetMeta = env.io.meta(target) ?: return SaveOutcome.Failed(FailReason.NotAvailable)
        if (!targetMeta.supportsWrite) return SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly)

        // An unreadable journal is "a save may be pending", never "none": no new save starts over it (a new backup could replace the only old version).
        val journal = when (val s = store.state()) {
            JournalRead.None -> null
            JournalRead.Unreadable -> return SaveOutcome.Failed(FailReason.UnfinishedSaveUnreadable)
            is JournalRead.Present -> s.entry
        }
        // Continuing a pending save writes over the user's file; if that fails, the backup is the way back. Without a backup that is intact, do not start.
        if (journal != null && !core.backupIntact(journal)) return SaveOutcome.Failed(FailReason.BackupMissing)
        val oldMeta = store.readMeta()
        // The seq a save covers is the one the session's write returns (WrittenVersion.coveredSeq, taken with the snapshot under the reload lock); this value only
        // tells whether the kept version still covers everything (to reuse it) and gives the new file a first name. It is never used for a mark or a swap.
        val lastSeqNow = session.edits.lastSeq.value
        val reloadsBefore = session.reloads.value
        inFlightPending = null
        inFlightBackup = null

        // Step 1: room for the pending version and the backup.
        val workSize = session.workingCopy.value?.length() ?: targetMeta.sizeBytes ?: 0L
        val needed = if (journal == null) 2 * workSize else workSize
        val free = env.freeSpace.usableBytes(dirs.root)
        if (free < needed) return SaveOutcome.LowStorage(needed, free)

        // Step 2: the complete new version, in a pending file (the kept one when nothing was edited since).
        dirs.ensure()
        var pending: File
        var digest: Digest
        var incremental: Boolean
        val seq: Long
        val reuse = journal != null && oldMeta != null && oldMeta.upToSeq == lastSeqNow && keptVersionIntact(journal)
        if (reuse) {
            pending = File(journal!!.pendingFile)
            digest = Digest(journal.newSha256, journal.newSize)
            incremental = oldMeta!!.incremental
            seq = oldMeta.upToSeq
        } else {
            pending = dirs.newWorkFile(lastSeqNow)
            inFlightPending = pending
            core.step("before-pending-file")
            val written = writePending(pending) ?: return lastFailure
            digest = written.digest
            incremental = written.incremental && !lastSwapFailed
            seq = written.coveredSeq
            if (seq != lastSeqNow) {
                // an automatic save lets edits in while it writes: the name says what the file covers (a kept file is found by it at the next start)
                val named = dirs.newWorkFile(seq)
                if (!pending.renameTo(named)) {
                    pending.delete()
                    return SaveOutcome.Failed(FailReason.InputOutput)
                }
                pending = named
                inFlightPending = named
            }
        }
        core.step("after-pending-file")
        if (session.reloads.value != reloadsBefore || session.state.value !is SessionState.Open) {
            if (!reuse) pending.delete()
            return SaveOutcome.Failed(FailReason.EngineRestarted)
        }

        // Step 3 (changed elsewhere?) and step 4 (backup and journal).
        val now = env.clock()
        val entry: SaveJournalEntry
        if (journal == null) {
            val record = core.openRecord(registryRecord())
            if (!overwrite) {
                when (ops.changedElsewhere(target, record)) {
                    Elsewhere.Changed -> return dropAndAsk(pending, canTell = true)
                    Elsewhere.CantTell -> return dropAndAsk(pending, canTell = false)
                    Elsewhere.Unchanged -> Unit
                }
            }
            core.step("after-changed-check")
            val backup = dirs.backupFile
            inFlightBackup = backup
            val backupDigest = try {
                ops.copyToFile(target, backup)
            } catch (e: IOException) {
                backup.delete()
                pending.delete()
                return SaveOutcome.Failed(e.toFailReason())
            }
            // The checksum hardening: the checksum taken at open against the backup's. They differ only if another app replaced the file since,
            // even with the same size and the same modified time. The user's file has not been touched.
            if (!overwrite && record.sha256 != null && record.sha256 != backupDigest.sha256) {
                backup.delete()
                pending.delete()
                return SaveOutcome.ChangedElsewhere(canTell = true)
            }
            core.step("after-backup")
            entry = SaveJournalEntry(
                documentId = id,
                targetUri = target,
                state = PendingState.Interrupted,
                pendingFile = pending.path,
                earlierPendingFiles = emptyList(),
                backupFile = backup.path,
                backupCreatedMillis = now,
                oldSha256 = backupDigest.sha256,
                oldSize = backupDigest.sizeBytes,
                newSha256 = digest.sha256,
                newSize = digest.sizeBytes,
                preCopySize = targetMeta.sizeBytes,
                preCopyModifiedMillis = targetMeta.modifiedMillis,
                preCopySha256 = backupDigest.sha256,
            )
        } else {
            // A save is pending: never a new backup, never a new pre-copy record. The pre-copy record and the prefix rule decide.
            if (!overwrite) {
                when (core.pendingChangedElsewhere(journal)) {
                    Elsewhere.Changed -> return dropAndAsk(if (reuse) null else pending, canTell = true)
                    Elsewhere.CantTell -> return dropAndAsk(if (reuse) null else pending, canTell = false)
                    Elsewhere.Unchanged -> Unit
                }
            }
            val earlier = if (reuse) journal.earlierPendingFiles else (journal.earlierPendingFiles + journal.pendingFile).distinct()
            entry = journal.copy(
                state = PendingState.Interrupted,
                pendingFile = pending.path,
                earlierPendingFiles = earlier,
                newSha256 = digest.sha256,
                newSize = digest.sizeBytes,
            )
        }
        // The journal first, then meta.kv: a kill between the two leaves a journal whose meta is missing or older, and start-up never reads an older meta
        // as the seq of this journal's file (Match needs the file to equal the NEWEST version, which does not exist on the user's file before the copy).
        core.step("before-journal")
        store.writeJournal(entry)
        // The journal names the pending file and the backup from here on: a failure after this point must never treat them as "unnamed" (MAJ-A: a failed
        // registry write after a successful swap once deleted the working copy the document runs on).
        inFlightPending = null
        inFlightBackup = null
        core.step("between-journal-and-meta")
        store.writeMeta(SaveMeta(upToSeq = seq, incremental = incremental))
        changed()
        core.step("after-journal")
        return copyAndConfirm(entry, SaveMeta(seq, incremental))
    }

    private var lastFailure: SaveOutcome = SaveOutcome.Failed(FailReason.Unknown)

    /** Writes the pending file through the session and checks it. Returns its digest and whether it was incremental, or null with [lastFailure] set. */
    private class Written(val digest: Digest, val incremental: Boolean, val coveredSeq: Long)

    private suspend fun writePending(pending: File): Written? {
        val version = try {
            session.writeNewVersion(pending)
        } catch (e: DocumentReadOnlyException) {
            pending.delete()
            throw e // the session refused: Save is off, and save() answers so
        } catch (e: WriteFailedException) {
            return fail(pending, e.reason.toFailReason())
        } catch (e: EngineDiedException) {
            return fail(pending, FailReason.EngineRestarted)
        } catch (e: IllegalStateException) {
            return fail(pending, FailReason.NotOpen)
        } catch (e: NotImplementedYet) {
            return fail(pending, FailReason.Unknown)
        } catch (e: IOException) {
            return fail(pending, FailReason.InputOutput)
        }
        val result = version.write
        val actual = try {
            Hashing.of(pending)
        } catch (_: IOException) {
            return fail(pending, FailReason.InputOutput)
        }
        if (actual.sha256 != result.sha256 || actual.sizeBytes != result.sizeBytes || !result.reopenedOk) return fail(pending, FailReason.InputOutput)
        return Written(actual, result.incremental, version.coveredSeq)
    }

    private fun fail(pending: File, reason: FailReason): Nothing? {
        pending.delete()
        lastFailure = SaveOutcome.Failed(reason)
        return null
    }

    private fun keptVersionIntact(j: SaveJournalEntry): Boolean = try {
        val file = File(j.pendingFile)
        file.isFile && Hashing.of(file) == Digest(j.newSha256, j.newSize)
    } catch (_: IOException) {
        false
    }

    /** D-07: nothing was written to the user's file; the pending file and backup just made are dropped (they never held a complete version of the user's data). */
    private fun dropAndAsk(pending: File?, canTell: Boolean): SaveOutcome {
        pending?.delete()
        return SaveOutcome.ChangedElsewhere(canTell)
    }

    private suspend fun awaitOpen(): Boolean {
        val state = session.state.value
        if (state is SessionState.Open) return true
        if (state !is SessionState.Reloading && state !is SessionState.Opening) return false
        val settled = withTimeoutOrNull(30_000) { session.state.first { it !is SessionState.Reloading && it !is SessionState.Opening } }
        return settled is SessionState.Open
    }

    // ---------------------------------------------------------------- steps 5 to 7

    private suspend fun copyAndConfirm(j: SaveJournalEntry, meta: SaveMeta): SaveOutcome {
        val target = j.targetUri
        val expected = Digest(j.newSha256, j.newSize)
        core.step("before-copy")
        val written = ops.writeVerified(target, File(j.pendingFile), expected, "save-copy") { phaseFlow.value = SavePhase.Checking }
        core.step("after-copy-attempt")
        if (written.mode != null) return onMatch(j, meta, expected)
        // the kept new version cannot be read. If the file was never opened for writing nothing needs undoing; if a write had started (a "wt" open emptied it,
        // then the source went), the backup is put back below: never leave a half-written file without the put-back (MIN-D)
        if (written.sourceGone && !written.touched) return SaveOutcome.Failed(FailReason.InputOutput)

        // The provider refused every way of writing, so not one byte reached the user's file: it is still the old version. No S1, no D-17 for a
        // file that was never touched; read it back, clean up, and offer Save a copy (MIN-4).
        if (!written.touched) {
            val untouched = try {
                ops.digestOf(target) == Digest(j.oldSha256, j.oldSize)
            } catch (_: Exception) {
                false
            }
            if (untouched) {
                // the same mark as after a put-back: a kill part-way is finished at the next start, never shown as D-17 for a file that was never touched (MIN-C)
                store.writeMeta(meta.copy(resolved = RESOLVED_OLD))
                core.step("after-resolved-mark")
                core.deleteAll(j, Proof.OriginalIntact("old", j.oldSha256), keep = keepWorkingCopy())
                lastSwapFailed = false
                sweepWork()
                return SaveOutcome.NeedsSaveACopy(CopyReason.ReadOnly)
            }
        }

        // No match: put the backup back and read it back.
        val back = ops.writeVerified(target, File(j.backupFile), Digest(j.oldSha256, j.oldSize), "restore-copy") { phaseFlow.value = SavePhase.Checking }
        if (back.mode != null) {
            // Only the deletions are left. Say so first: a kill part-way (the backup goes before the journal) is then finished at the next start,
            // and never shows D-17 for a Finish saving that would copy over the file with no backup left (MAJ-2).
            store.writeMeta(meta.copy(resolved = RESOLVED_OLD))
            core.step("after-resolved-mark")
            core.deleteAll(j, Proof.OriginalIntact("old", j.oldSha256), keep = keepWorkingCopy())
            lastSwapFailed = false
            sweepWork()
            return SaveOutcome.PutBack
        }

        // S1: the put-back failed too. Delete nothing; the base becomes the kept new version.
        store.writeJournal(j.copy(state = PendingState.AfterS1))
        core.step("s1")
        swapToKeptVersion(j, meta)
        return SaveOutcome.S1
    }

    /** Step 3.7: the file reads back as the new version. The mark and the record first, then the deletions, then the swap. */
    private suspend fun onMatch(j: SaveJournalEntry, meta: SaveMeta, expected: Digest): SaveOutcome {
        val pending = File(j.pendingFile)
        val time = env.io.meta(j.targetUri)?.modifiedMillis
        try {
            session.edits.markSavedNotSwapped(meta.upToSeq, OpenRecord(expected.sizeBytes, time, expected.sha256))
        } catch (e: IOException) {
            return SaveOutcome.Failed(FailReason.InputOutput) // the journal is still there: Finish saving redoes Match
        } catch (e: NotImplementedYet) {
            return SaveOutcome.Failed(FailReason.Unknown)
        }
        core.step("after-mark")
        core.deleteAll(j, Proof.OriginalIntact("new", expected.sha256), keep = setOf(pending) + keepWorkingCopy())
        changed()
        core.step("before-swap") // a test seam: the file is saved, marked and the journal gone; the document is not read from the new version yet

        val swapped = swap(pending, meta.upToSeq)
        return if (swapped) {
            lastSwapFailed = false
            sweepWork()
            SaveOutcome.Saved
        } else {
            lastSwapFailed = true
            // The old document stays open and drawing; the pending file is not needed any more (the user's file holds it).
            core.deleter.del(pending, Proof.OriginalIntact("new", expected.sha256))
            SaveOutcome.SavedKeptOldBase
        }
    }

    private fun keepWorkingCopy(): Set<File> = setOfNotNull(session.workingCopy.value)

    private suspend fun swap(file: File, seq: Long): Boolean {
        val result = try {
            session.swapBase(FileSource(file), file, seq)
        } catch (_: IllegalStateException) {
            return false
        } catch (_: IOException) {
            return false
        } catch (_: NotImplementedYet) {
            return false
        }
        if (result !is OpenResult.Opened) return false
        // The session switched and the ledger holds the new address and the saved marks: the save HAS succeeded. A registry that cannot be written now (a full
        // disk) is not a failed save: it is told to the log, and the next start corrects the registry from the ledger (prepareOpen).
        try {
            workingCopies.set(file, seq)
        } catch (e: IOException) {
            env.observer.note("The registry could not follow the swap to the new working copy; the next start corrects it from the ledger", e)
        }
        return true
    }

    /** After Later or S1: the base becomes the kept new version; nothing counts as saved. */
    private suspend fun swapToKeptVersion(j: SaveJournalEntry, meta: SaveMeta) {
        val file = File(j.pendingFile)
        if (session.workingCopy.value?.canonicalFile == file.canonicalFile) return
        swap(file, meta.upToSeq)
    }

    /** Deletes working copies and temporary files that nothing refers to, but only when no save is pending. The current working copy always stays. */
    private suspend fun sweepWork() {
        sweepTemporaryCopies()
        // A journal that is there but cannot be read counts as a pending save: nothing is swept (its pending file and backup may be the only versions).
        if (store.mayBePending()) return
        if (session.readOnly.value) return // read-only: nothing is swept (technical-approach section 5, step 4, rule 4)
        val current = session.workingCopy.value ?: return
        // A confirmed new version that a swap has not taken over yet is kept for the next open (the ledger's pending mark names its seq).
        val pendingMark = try {
            session.edits.savedNotSwappedUpTo()
        } catch (_: NotImplementedYet) {
            null
        }
        for (file in dirs.work.listFiles().orEmpty()) {
            if (file.canonicalFile == current.canonicalFile) continue
            val parsed = WorkName.parse(file.name)
            if (parsed == null && !file.name.endsWith(".tmp")) continue
            if (parsed != null && pendingMark != null && parsed.seq == pendingMark) continue
            core.deleter.del(file, Proof.WorkingCopySuperseded(current.name))
        }
    }

    /**
     * The `copy-*.pdf` files a Save a copy that was cut short leaves in `save/`: a copy of the working document, written out before the user's copy, and
     * named by nothing. They hold no version that is not in the working copy and the ledger, so they go (also while a save is pending).
     */
    private fun sweepTemporaryCopies() {
        for (file in dirs.save.listFiles().orEmpty()) {
            if (file.name.startsWith("copy-") && file.name.endsWith(".pdf")) file.delete()
        }
    }

    // ================================================================ Later

    /** D-17's Later: nothing is deleted; the journal says so, and the document works from the kept new version. False when it could not be done. */
    suspend fun later(): Boolean = lock.withLock {
        // Read-only: Save is off, so Later is refused the same way (no swap, no change to the journal, no message). The entries stay held.
        if (session.readOnly.value) return@withLock true
        guarded(onFailure = { false }) {
            withContext(Dispatchers.IO) {
                val j = store.readJournal() ?: return@withContext true
                val m = store.readMeta()
                if (j.state != PendingState.AfterLater) store.writeJournal(j.copy(state = PendingState.AfterLater))
                if (m != null && awaitOpen()) swapToKeptVersion(j, m)
                changed()
                true
            }
        }
    }

    // ================================================================ Save a copy

    /**
     * Save a copy (D-05, D-17): writes the new version to [copyAddress] only. **It deletes nothing**: in a pending state the backup, the kept new
     * version and the journal all stay (NEW-1). The copy is read back before it counts.
     */
    suspend fun saveACopy(copyAddress: String, mayBecomeTheFile: Boolean = false): SaveOutcome = lock.withLock {
        copyMade?.version?.delete() // an earlier copy that was never taken
        copyMade = null
        try {
            guarded(onFailure = { SaveOutcome.Failed(it.toFailReason()) }) { withContext(Dispatchers.IO) {
                val j = store.readJournal()
                val open = session.state.value is SessionState.Open
                // only with no save pending (INV-1) can the copy take the file's place
                val keep = mayBecomeTheFile && open && !store.mayBePending()
                // A file that is not a PDF (F-98), and a PDF whose working copy already is the whole document (nothing was edited after it), is the file itself: its bytes, unchanged (cycle keep-a-copy).
                // A damaged PDF that was repaired for viewing is not: its copy is the repaired version, written by the engine (F-05, F-71).
                if (open && (session.format.value != DocumentFormat.Pdf || (j == null && !session.readOnly.value && !session.wasRepaired.value && workingCopyIsTheDocument()))) {
                    val working = session.workingCopy.value
                    if (working != null && working.isFile) return@withContext copyBytes(working, copyAddress, keep)
                    if (session.format.value != DocumentFormat.Pdf) return@withContext SaveOutcome.CopyFailed
                }
                if (open && session.readOnly.value) return@withContext SaveOutcome.SaveIsOff // the session would refuse to write a version of a read-only document
                var temp: File? = null
                var coveredSeq = 0L
                val source: File
                if (open) {
                    // room for the new version in its own file and for the copy beside it (cycle keep-a-copy)
                    val workSize = session.workingCopy.value?.length() ?: 0L
                    val free = env.freeSpace.usableBytes(dirs.root)
                    if (free < 2 * workSize) return@withContext SaveOutcome.LowStorage(2 * workSize, free)
                    val file = File(dirs.save, "copy-${env.clock()}.pdf")
                    val version = session.runSave { writeCopySource(file) } ?: return@withContext lastFailure
                    coveredSeq = version.coveredSeq
                    temp = file
                    source = file
                } else if (j != null) {
                    source = File(j.pendingFile)
                } else {
                    return@withContext SaveOutcome.Failed(FailReason.NotOpen)
                }
                try {
                    val digest = Hashing.of(source)
                    val written = ops.writeVerified(copyAddress, source, digest, "copy-out") { phaseFlow.value = SavePhase.Checking }
                    if (written.mode != null) {
                        newVersionCopyConfirmed = true
                        lastConfirmedCopy = copyAddress to digest
                        if (keep) {
                            copyMade = CopyMade(copyAddress, digest, temp, coveredSeq)
                            temp = null // adoptCopy takes it
                        }
                        SaveOutcome.CopySaved
                    } else if (written.noSpace) {
                        SaveOutcome.Failed(FailReason.NoSpace)
                    } else {
                        SaveOutcome.CopyFailed
                    }
                } finally {
                    temp?.delete()
                }
            } }
        } finally {
            phaseFlow.value = SavePhase.Idle
            changed()
        }
    }

    /** The copy that may become the file: [version] is the file written for it, null when the copy is the working copy's own bytes. */
    private class CopyMade(val address: String, val digest: Digest, val version: File?, val coveredSeq: Long)

    private var copyMade: CopyMade? = null

    /**
     * **The copy is the document's file now** (F-71, cycle keep-a-copy): call it once the document's address is the copy's, for the copy that [saveACopy] just made with `mayBecomeTheFile`.
     * The ledger's open-time record becomes the copy's, so a later Save writes into the copy and sees no change elsewhere, and what the copy holds counts as saved: as at the end of a Save,
     * the mark and the record first, then the document is read from that version. Returns the copy's record (the registry keeps it too), or null when there was nothing to take.
     */
    suspend fun adoptCopy(copyAddress: String): OpenRecord? = lock.withLock {
        guarded(onFailure = { null }) {
            withContext(Dispatchers.IO) {
                val made = copyMade?.takeIf { it.address == copyAddress } ?: return@withContext null
                copyMade = null
                core.step("copy-address-moved") // a test seam: the document's address is the copy's already, and nothing of the take-over is written yet
                val record = OpenRecord(made.digest.sizeBytes, env.io.meta(copyAddress)?.modifiedMillis, made.digest.sha256)
                try {
                    if (made.version == null) {
                        // the same bytes as the working copy: only the record (and the marks, which already cover everything) change
                        val base = session.edits.baseUpToSeq.value
                        session.edits.markSavedNotSwapped(base, record)
                        session.workingCopy.value?.let { session.edits.commitSwap(it, base, promoteSaved = true) }
                        lastResult.value = LastResult.None
                    } else {
                        dirs.ensure()
                        val named = dirs.newWorkFile(made.coveredSeq)
                        if (!made.version.renameTo(named)) return@withContext null
                        session.edits.markSavedNotSwapped(made.coveredSeq, record)
                        core.step("copy-marked") // a test seam: what the copy holds is marked saved, and the document is not read from it yet
                        // a swap that fails leaves the old document drawing, with its edits replayed; the copy holds them, and they are not counted as unsaved
                        if (swap(named, made.coveredSeq)) sweepWork() else core.deleter.del(named, Proof.OriginalIntact("new", record.sha256.orEmpty()))
                        lastResult.value = LastResult.Saved(env.clock())
                    }
                } catch (_: NotImplementedYet) {
                    return@withContext null
                }
                changed()
                record
            }
        }
    }

    /** True when no edit was made after the working copy: its bytes are the document (also where the ledger cannot say, as there are no edits then). */
    private suspend fun workingCopyIsTheDocument(): Boolean = try {
        session.edits.entriesAfterBase().isEmpty()
    } catch (_: NotImplementedYet) {
        true
    }

    /**
     * The file itself as a copy (F-98, F-71; cycle keep-a-copy): the working copy's bytes, unchanged, written to [copyAddress] and read back. The working copy is what Foldmark received (or what the last Save left), a file nothing
     * writes into, so the copy can be made while the document is open. Room is checked first ([SaveOutcome.LowStorage]).
     */
    private fun copyBytes(source: File, copyAddress: String, keep: Boolean): SaveOutcome {
        val needed = source.length()
        val free = env.freeSpace.usableBytes(dirs.root)
        if (free < needed) return SaveOutcome.LowStorage(needed, free)
        val digest = Hashing.of(source)
        val written = ops.writeVerified(copyAddress, source, digest, "copy-out") { phaseFlow.value = SavePhase.Checking }
        return when {
            written.mode != null -> {
                lastConfirmedCopy = copyAddress to digest
                if (keep) copyMade = CopyMade(copyAddress, digest, null, 0L)
                SaveOutcome.CopySaved
            }
            written.noSpace -> SaveOutcome.Failed(FailReason.NoSpace)
            else -> SaveOutcome.CopyFailed
        }
    }

    private suspend fun writeCopySource(file: File): Written? {
        dirs.ensure()
        return writePending(file)
    }

    /** "Save the new version as a copy" (the "Not available" form, no document needed): the kept new version, copied out and read back. */
    suspend fun saveNewVersionAsCopy(copyAddress: String): SaveOutcome = lock.withLock {
        guarded(onFailure = { SaveOutcome.Failed(it.toFailReason()) }) {
            withContext(Dispatchers.IO) {
                val j = store.readJournal() ?: return@withContext SaveOutcome.Failed(FailReason.NotOpen)
                val ok = copyOut(File(j.pendingFile), Digest(j.newSha256, j.newSize), copyAddress)
                if (ok) newVersionCopyConfirmed = true
                if (ok) SaveOutcome.CopySaved else SaveOutcome.CopyFailed
            }
        }
    }

    /** "Save the old version as a copy": from the backup, only if its checksum still matches. */
    suspend fun saveOldVersionAsCopy(copyAddress: String): SaveOutcome = lock.withLock {
        guarded(onFailure = { SaveOutcome.Failed(it.toFailReason()) }) {
            withContext(Dispatchers.IO) {
                val j = store.readJournal() ?: return@withContext SaveOutcome.Failed(FailReason.NotOpen)
                if (!core.backupIntact(j)) return@withContext SaveOutcome.CopyFailed
                if (copyOut(File(j.backupFile), Digest(j.oldSha256, j.oldSize), copyAddress)) SaveOutcome.CopySaved else SaveOutcome.CopyFailed
            }
        }
    }

    private fun copyOut(source: File, expected: Digest, copyAddress: String): Boolean {
        if (!source.isFile) return false
        return ops.writeVerified(copyAddress, source, expected, "copy-out") { phaseFlow.value = SavePhase.Checking }.mode != null
    }

    /**
     * Remove this unfinished save ("Not available" form only). All of: the original is still unreachable, the new version's copy at [copyAddress]
     * reads back as the kept new version **now**, and the user confirmed. Only then are the kept new version, the backup and the journal deleted.
     */
    suspend fun removeUnfinished(copyAddress: String, userConfirmed: Boolean): Boolean = lock.withLock {
        guarded(onFailure = { false }) {
            withContext(Dispatchers.IO) {
                val j = store.readJournal() ?: return@withContext false
                if (!userConfirmed) return@withContext false
                if (ops.readable(j.targetUri)) return@withContext false // the original is reachable: this is not the path
                val copy = try {
                    ops.digestOf(copyAddress)
                } catch (_: Exception) {
                    return@withContext false
                }
                if (copy != Digest(j.newSha256, j.newSize)) return@withContext false
                core.deleteAll(j, Proof.CopyConfirmed(copy.sha256), keep = keepWorkingCopy())
                changed()
                true
            }
        }
    }

    // ---------------------------------------------------------------- the way out of "can't tell"

    /** The working copies no deletion may take away: what the session, the registry and the ledger name. */
    private fun liveWorkingCopies(): Set<File> =
        setOfNotNull(session.workingCopy.value, core.registeredWorkingCopy(), session.edits.workingCopy()).map { it.canonicalFile }.toSet()

    /** What a save that "can't be told" holds on this phone (its note, backup and pending files), for the confirmation; 0 when nothing is there. */
    suspend fun unreadableHeldBytes(): Long = withContext(Dispatchers.IO) {
        val live = liveWorkingCopies()
        val leftovers = listOf(dirs.journalFile, File(dirs.journalFile.path + ".tmp"), dirs.metaFile, dirs.backupFile) +
            dirs.work.listFiles().orEmpty().filter { WorkName.parse(it.name) != null && it.canonicalFile !in live }
        leftovers.filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * The way out of "can't tell" (its journal cannot be read), after the user made a **Save a copy that was read back** in this run and **confirms**:
     * the note, its temporary file, `meta.kv`, the backup and every other file of the work folder that no session, registry or ledger names are deleted,
     * as for "Not available". The copy is read back **now** and must equal what Save a copy confirmed; nothing is deleted otherwise. The document keeps
     * running on its working copy. False when anything is missing (no copy yet, no confirmation, the copy changed, the journal is readable after all).
     */
    suspend fun removeUnreadableSave(copyAddress: String, userConfirmed: Boolean): Boolean = lock.withLock {
        guarded(onFailure = { false }) {
            withContext(Dispatchers.IO) {
                if (!userConfirmed) return@withContext false
                if (store.state() !is JournalRead.Unreadable) return@withContext false
                val confirmed = lastConfirmedCopy ?: return@withContext false
                if (confirmed.first != copyAddress) return@withContext false
                val now = try {
                    ops.digestOf(copyAddress)
                } catch (_: Exception) {
                    return@withContext false
                }
                if (now != confirmed.second) return@withContext false
                val proof = Proof.CopyConfirmed(now.sha256)
                val live = liveWorkingCopies()
                core.deleter.del(dirs.journalFile, proof)
                core.deleter.del(File(dirs.journalFile.path + ".tmp"), proof)
                core.deleter.del(dirs.metaFile, proof)
                core.deleter.del(dirs.backupFile, proof)
                for (file in dirs.work.listFiles().orEmpty()) {
                    if (WorkName.parse(file.name) != null && file.canonicalFile !in live) core.deleter.del(file, proof)
                }
                changed()
                true
            }
        }
    }

    // ================================================================ Restore the old version

    /** D-17's Restore the old version, both branches, with the ledger reset and the swap to a new private working copy. */
    suspend fun restoreOldVersion(overwrite: Boolean = false): RestoreOutcome = lock.withLock {
        if (session.readOnly.value) return@withLock RestoreOutcome.SaveIsOff // Save is off: a Restore would swap and reset the ledger (it runs only from its own confirmed flow)
        try {
            // A failure leaves the journal, the backup and the kept new version as they are ("Restore failed" says so).
            guarded(onFailure = { RestoreOutcome.Failed }) { session.runSave { withContext(Dispatchers.IO) { restoreInside(overwrite) } } }
        } finally {
            phaseFlow.value = SavePhase.Idle
            changed()
        }
    }

    private suspend fun restoreInside(overwrite: Boolean): RestoreOutcome {
        val j = store.readJournal() ?: return RestoreOutcome.Unavailable
        // A kill between the journal and meta.kv leaves no meta: Restore still works (it drops every change newer than the old version, whatever the meta
        // says), so it is never offered and then refused (MIN-B). The decision is written into a new meta.
        val meta = store.readMeta() ?: SaveMeta(upToSeq = 0, incremental = false)
        val target = j.targetUri
        val old = Digest(j.oldSha256, j.oldSize)
        val current = try {
            ops.digestOf(target)
        } catch (_: Exception) {
            null
        }
        val restored: Digest
        if (current != null && current == old) {
            // The untouched branch: only a read-back of the original counts, not its size or time.
            restored = current
        } else {
            if (!core.backupIntact(j)) return RestoreOutcome.Unavailable
            if (current == null) return RestoreOutcome.NotAvailable
            if (!overwrite) {
                when (core.pendingChangedElsewhere(j)) {
                    Elsewhere.Changed -> return RestoreOutcome.ChangedElsewhere(canTell = true)
                    Elsewhere.CantTell -> return RestoreOutcome.ChangedElsewhere(canTell = false)
                    Elsewhere.Unchanged -> Unit
                }
            }
            val back = ops.writeVerified(target, File(j.backupFile), old, "restore-copy") { phaseFlow.value = SavePhase.Checking }
            core.step("after-restore-copy")
            if (back.mode == null) {
                store.writeJournal(j.copy(state = PendingState.AfterRestoreFailed))
                return RestoreOutcome.Failed
            }
            restored = old
        }
        return finishRestore(j, meta, restored)
    }

    /** The original is confirmed intact as the old version: decide, reset the ledger, switch to a new private copy of it, and only then delete. */
    private suspend fun finishRestore(j: SaveJournalEntry, meta: SaveMeta, restored: Digest): RestoreOutcome {
        core.decideAndResetLedger(j, meta, restored)
        val copy = core.makeRestoredWorkingCopy(j, restored) ?: return RestoreOutcome.Failed // the decision stands: the next start finishes it
        core.step("after-restored-copy")
        if (session.state.value is SessionState.Open) {
            if (!swap(copy, 0)) {
                copy.delete()
                return RestoreOutcome.Failed
            }
            session.pagesChanged()
        } else {
            workingCopies.set(copy, 0)
        }
        core.deleteAll(j, Proof.OriginalIntact("old", restored.sha256), keep = setOf(copy))
        lastSwapFailed = false
        sweepWork()
        return RestoreOutcome.Restored
    }

    // ================================================================ Discard (D-02, D-11)

    /**
     * Discard changes. The ledger drops the entries after the later of its two marks, so with a pending save only the edits made after Later or S1
     * go, and **the kept new version, the backup and the journal stay**. Then the document is reopened from its base so the dropped edits disappear.
     * Cancel is the caller's: it never gets here.
     */
    suspend fun discardChanges(): Boolean = lock.withLock {
        // False when it could not be done (the stand-in edit layer says "not implemented yet" until WO-3): the screen says so.
        guarded(onFailure = { false }) {
            withContext(Dispatchers.IO) {
                // Through the session (INT-C): it waits for a running save (the whole save), takes the ledger's entries away, reopens the base under its lock and
                // keeps the read-only state right. Never the ledger's call plus a swap of our own: a swap while read-only would move the base mark past entries
                // that were never replayed.
                session.discardUnsaved()
                core.step("after-discard")
                changed()
                true
            }
        }
    }

    // ================================================================ Share (SH-05, F-73)

    private val shareCopies = ShareCopies(dirs, env.io)

    /** What "Share original" would send now: the last saved file, the old version (a pending save with an intact backup), or nothing. */
    suspend fun originalShare(): OriginalShare = withContext(Dispatchers.IO) { shareCopies.originalKind() }

    /**
     * "Share with changes": fills [target] (a temporary file made for it) with the complete new version, as a Save would write it: the document with every
     * unsaved change, and with a pending save also the kept new version's changes. **Nothing but [target] is written or removed**: not the user's file, not
     * the journal, not the backup, not the ledger.
     */
    suspend fun shareWithChanges(target: File): ShareCopyOutcome = lock.withLock {
        try {
            guarded(onFailure = { ShareCopyOutcome.Failed(it.toFailReason()) }) {
                withContext(Dispatchers.IO) {
                    if (session.state.value !is SessionState.Open) return@withContext ShareCopyOutcome.Failed(FailReason.NotOpen)
                    if (session.readOnly.value) return@withContext ShareCopyOutcome.ChangesUnavailable // a read-only document has no version of its own to write
                    target.parentFile?.mkdirs()
                    val written = session.runSave { writeCopySource(target) }
                    if (written != null) {
                        ShareCopyOutcome.Ready
                    } else {
                        target.delete()
                        ShareCopyOutcome.Failed((lastFailure as? SaveOutcome.Failed)?.reason ?: FailReason.Unknown)
                    }
                }
            }
        } finally {
            phaseFlow.value = SavePhase.Idle
        }
    }

    /**
     * "Share original" / "Share the old version": fills [target] with the last saved file, or - while a save is pending - with the backup, only when its
     * checksum matches the record. **Never the file at its place while a save may be pending** (see [ShareCopies]).
     */
    suspend fun shareOriginal(target: File): ShareCopyOutcome = lock.withLock { withContext(Dispatchers.IO) { shareCopies.original(address(), target) } }

    // ================================================================ What the screens need to know about a pending save

    /** What D-17 shows: computed now, from the files. "Not available" is never stored. */
    suspend fun inspectPending(): PendingInfo? = guarded(onFailure = { null }) { inspectPendingInside() }

    /** True when the note of an unfinished save is there but cannot be read ("can't tell": D-17 cannot be shown, nothing is deleted). */
    suspend fun journalUnreadable(): Boolean = withContext(Dispatchers.IO) { store.state() is JournalRead.Unreadable }

    private suspend fun inspectPendingInside(): PendingInfo? = withContext(Dispatchers.IO) {
        val j = store.readJournal() ?: return@withContext null
        val current = try {
            ops.digestOf(j.targetUri)
        } catch (_: Exception) {
            null
        }
        val old = Digest(j.oldSha256, j.oldSize)
        val untouched = current != null && current == old
        val backupOk = core.backupIntact(j)
        val holdsNew = session.readOnly.value && current != null && current == Digest(j.newSha256, j.newSize)
        val started = current == null || !(j.preCopySha256 != null && current.sha256 == j.preCopySha256 && (j.preCopySize == null || current.sizeBytes == j.preCopySize))
        PendingInfo(
            state = j.state,
            notAvailable = current == null,
            copyStarted = started,
            restoreAvailable = untouched || backupOk,
            backupIntact = backupOk,
            canFinish = backupOk,
            keptVersionBytes = j.newSize,
            heldBytes = j.newSize + j.oldSize,
            backupCreatedMillis = j.backupCreatedMillis,
            newVersionCopyConfirmed = newVersionCopyConfirmed,
            readOnly = session.readOnly.value,
            holdsNewVersion = holdsNew,
            cantConfirm = current == null && !backupOk && env.io.meta(j.targetUri) != null,
        )
    }

    /**
     * Which file the document opens from; call before opening the session. Null if no working copy was made yet. The file is recorded in the edit ledger
     * first (see `SaveCore.prepareOpen`), so no edit and no Save ever uses a working copy the ledger does not know. Throws [java.io.IOException] when the
     * ledger cannot write: the document must not open then.
     */
    suspend fun prepareOpen(): OpenPlan? = lock.withLock { withContext(Dispatchers.IO) { core.prepareOpen() } }

    /**
     * **A fresh open finishes the swap that was cut off** (F-72; technical-approach section 4: what the "saved but not swapped" mark covers is never offered back). The confirmed new version that is still waiting
     * ([OpenPlan.adopt]: found by the mark's seq and the record's checksum) becomes the working copy and the mark becomes "saved", **before** the document is opened from it. So what the save put into the user's file is
     * simply there, and D-03 asks only about what came after. With nothing waiting (or a file that does not match), or a ledger that cannot be written, the plan stays as it was: the document opens from the old copy,
     * and those changes are put back into it without a question.
     */
    suspend fun adoptBeforeOpen(plan: OpenPlan): OpenPlan = lock.withLock {
        withContext(Dispatchers.IO) {
            val adopt = plan.adopt ?: return@withContext plan
            try {
                session.edits.commitSwap(adopt, plan.adoptSeq, promoteSaved = true) // one step: all or nothing
            } catch (_: IOException) {
                return@withContext plan
            } catch (_: NotImplementedYet) {
                return@withContext plan
            }
            try {
                workingCopies.set(adopt, plan.adoptSeq)
            } catch (e: IOException) {
                env.observer.note("The registry could not follow the swap to the new working copy; the next start corrects it from the ledger", e)
            }
            OpenPlan(adopt, plan.adoptSeq, null, 0L)
        }
    }

    /**
     * Call once the session opened [plan]'s file. Switches to a confirmed new version left by an interrupted swap, then sweeps leftovers (only when no
     * save is pending). If the switch fails, the confirmed file is kept for the next open.
     */
    suspend fun finishOpen(plan: OpenPlan) = lock.withLock {
        // A failure here only leaves the leftovers for the next open; the confirmed file stays.
        guarded(onFailure = { Unit }) {
            withContext(Dispatchers.IO) {
                val adopt = plan.adopt
                if (adopt != null && !session.readOnly.value) {
                    val ok = session.runSave { swap(adopt, plan.adoptSeq) }
                    if (!ok) return@withContext
                }
                sweepWork()
            }
        }
    }

    /**
     * Step 4 for this document, with the ledger of the open session. A failure (the ledger cannot write, say) deletes nothing: a readable journal
     * stays and D-17 asks; if nothing can be said at all the answer is [StartupFinding.CantTell].
     *
     * [readOnly] is true for a document that opens read-only (its working copy is missing, or earlier changes could not be put into it): nothing is marked,
     * swapped, adopted or deleted then, and Match is a finding ([StartupFinding.HoldsNewVersion]), see [SaveCore.recoverAtStart].
     */
    suspend fun recoverAtStart(readOnly: Boolean = false): StartupFinding = lock.withLock {
        withContext(Dispatchers.IO) {
            val finding = try {
                core.recoverAtStart(readOnly)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                (store.state() as? JournalRead.Present)?.let { StartupFinding.Unfinished(it.entry.state, copyStarted = true) } ?: StartupFinding.CantTell
            }
            changed()
            finding
        }
    }

    // ================================================================ Find file

    /**
     * "Find file": the user found the file again at [newAddress]. The pending save is told too: the journal's address changes, so Finish saving, Restore,
     * the checks and Remove all use the new place, and the computed state is looked at again (a file that is not what the save expects shows D-07 at the
     * next Finish saving, never a silent overwrite). The new place must be readable. False when it was not changed.
     */
    suspend fun relocate(newAddress: String, mustBeReadable: Boolean = true): Boolean = lock.withLock {
        guarded(onFailure = { false }) {
            withContext(Dispatchers.IO) {
                if (mustBeReadable && !ops.readable(newAddress)) return@withContext false
                val j = store.readJournal()
                if (j != null && j.targetUri != newAddress) store.writeJournal(j.copy(targetUri = newAddress))
                changed()
                true
            }
        }
    }
}

/** What went wrong, in the screens' words: a full disk, a stopped engine, a file problem, or something unknown. */
internal fun Throwable.toFailReason(): FailReason {
    if (generateSequence(this) { it.cause }.take(8).any { it.message.orEmpty().let { m -> m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true) } }) {
        return FailReason.NoSpace
    }
    return when (this) {
        is WriteFailedException -> reason.toFailReason()
        is EngineDiedException -> FailReason.EngineRestarted
        is IOException -> FailReason.InputOutput
        else -> FailReason.Unknown
    }
}

/** What D-17 needs to choose its form and its buttons. */
data class PendingInfo(
    val state: PendingState,
    /** The original cannot be reached now (computed). */
    val notAvailable: Boolean,
    /** The copy over the original had started (the file no longer matches the pre-copy record), or the app cannot tell. */
    val copyStarted: Boolean,
    /** Restore the old version is offered: the original reads back as the old version, or the backup is intact. */
    val restoreAvailable: Boolean,
    val backupIntact: Boolean,
    /** Finish saving is offered: it writes over the user's file, so the backup of the old version must be intact first. */
    val canFinish: Boolean,
    val keptVersionBytes: Long,
    /** What the kept new version and the backup hold together, for the Remove confirmation. */
    val heldBytes: Long,
    val backupCreatedMillis: Long,
    /** A copy of the new version was confirmed in this run: Remove may be offered. */
    val newVersionCopyConfirmed: Boolean,
    /**
     * The document is read-only (Save, Later and Restore are off): D-17 shows its read-only form, which offers only the copy-out actions (Save a copy of the
     * kept new version, Save the old version as a copy when the backup is intact, Find file, and Remove under its own rules). Cycle 28.
     */
    val readOnly: Boolean = false,
    /** Read-only only: the user's file reads back as the new version, but Match is off while read-only (cycle 32). Never "may be incomplete". */
    val holdsNewVersion: Boolean = false,
    /**
     * The file is there and can be described, but it cannot be read, and the backup cannot be used either: the app **cannot confirm** that the old version is still
     * intact, so Restore is unavailable for that reason (04 D-17, its own form, cycle 42), and this is NOT the "Not available" form (the file is not gone). [notAvailable]
     * stays true here (the file cannot be read now); the screens look at this first.
     */
    val cantConfirm: Boolean = false,
)
