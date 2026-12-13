// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.session.EditLedger
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.FileSource
import com.tworabbitssoftware.foldmark.data.files.WorkName
import com.tworabbitssoftware.foldmark.data.files.WorkingCopyStore
import com.tworabbitssoftware.foldmark.data.save.DocumentSaver
import com.tworabbitssoftware.foldmark.data.save.SaveEnv
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.feature.annotate.JournalReplay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * A working copy found in a folder that nothing names (a "recovered entry", SH-11, WO-11), and the edits of its ledger that it does not hold.
 *
 * **Which copy** (the reviewer's MIN-2): the one the ledger names when its state can be trusted and the file is in this folder, otherwise the newest by the counter in its name
 * (`work-s<seq>-<n>.pdf`). **Which edits**: exactly the entries after the copy's OWN seq, which is the one in its file name, never the ledger's marks (a state that cannot be
 * trusted says nothing, and the copy at seq 1 already holds entry 1: applying it again would draw it twice).
 */
internal class RecoveredCopy(val id: DocumentId, val dirs: DocumentDirs, val file: File, val seq: Long, val ledger: FileEditLedger?) {
    /** The entries after the copy's own seq: what Save a copy applies. Empty when the ledger cannot say. */
    fun missingEntries(): List<EditJournalEntry> = ledger?.let { runBlocking { it.entriesAfter(seq) } }.orEmpty()

    /**
     * How many changes are not in the user's file yet, for the question before Remove: the ledger's unsaved count when its state can be trusted, otherwise the entries the copy
     * lacks (the least that is certain). The user's file may already hold some of the entries after the copy's seq (a save made them, the swap never came): those are not "unsaved".
     */
    fun unsavedChanges(): Int = when {
        ledger == null -> 0
        ledger.isTrusted -> ledger.unsavedCount.value
        else -> missingEntries().size
    }

    companion object {
        /** The recovered copy of [id]'s folder, or null when the folder holds no working copy. Reads the ledger of [id] (never changes it). */
        fun of(app: FoldmarkApp, id: DocumentId): RecoveredCopy? {
            val dirs = DocumentDirs.of(app.appRoot, id)
            val files = dirs.work.listFiles().orEmpty().filter { it.isFile && WorkName.parse(it.name) != null }
            if (files.isEmpty()) return null
            val ledger = (app.editLedgers as? FileEditLedgers)?.fileLedger(id)
            val named = ledger?.takeIf { it.isTrusted }?.workingCopy()?.takeIf { named -> files.any { it.canonicalFile == named.canonicalFile } }
            val pick = named?.let { n -> files.first { it.canonicalFile == n.canonicalFile } } ?: files.maxBy { WorkName.parse(it.name)!!.n }
            return RecoveredCopy(id, dirs, pick, WorkName.parse(pick.name)!!.seq, ledger)
        }
    }
}

/**
 * The ledger a recovered copy's temporary session reads: the entries after the copy's own seq, and nothing else. **It never writes**: no entry is appended, no mark moves, nothing is
 * discarded (a recovered entry's ledger is only read; Remove moves it away as a whole, through `FileEditLedgers.forget`).
 */
internal class ReadOnlyLedger(private val real: EditLedger, private val after: Long) : EditLedger {
    override val unsavedCount: StateFlow<Int> get() = real.unsavedCount
    override val discardableCount: StateFlow<Int> get() = real.discardableCount
    override val lastSeq: StateFlow<Long> get() = real.lastSeq
    override val baseUpToSeq: StateFlow<Long> get() = real.baseUpToSeq
    override val savedUpToSeq: StateFlow<Long> get() = real.savedUpToSeq

    private fun never(what: String): Nothing = throw IllegalStateException("A recovered copy's ledger is read only: $what")

    override suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord): Unit = never("markSavedNotSwapped")
    override suspend fun savedNotSwappedUpTo(): Long? = null
    override suspend fun openRecord(): OpenRecord? = null
    override suspend fun entriesAfterBase(): List<EditJournalEntry> = real.entriesAfter(after)
    override suspend fun entriesAfter(seq: Long): List<EditJournalEntry> = real.entriesAfter(maxOf(seq, after))
    override suspend fun append(op: EditOp): EditJournalEntry = never("append")
    override suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean): Unit = never("commitSwap")
    override suspend fun discardUnsaved(): Unit = never("discardUnsaved")
    override suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord): Unit = never("discardUpTo")
}

/** What Save a copy of a recovered entry did. */
internal sealed interface RecoveredCopyResult {
    data object Saved : RecoveredCopyResult

    /** The working copy is protected and no password was given: nothing was written. The caller asks for it (D-01) and tries again. */
    data object NeedsPassword : RecoveredCopyResult

    /** The password given was refused: nothing was written. */
    data object WrongPassword : RecoveredCopyResult
    data class Failed(val outcome: SaveOutcome?) : RecoveredCopyResult
}

/**
 * Save a copy of a recovered entry (SH-11, WO-11; F-70's Save a copy): the working copy with exactly the entries it lacks applied, written to the new file only and read back. A temporary
 * session opens the copy over a [ReadOnlyLedger] and a temporary [DocumentSaver] writes it, so the copy goes through the same write, check and read-back as every other Save a copy.
 * Nothing of the recovered folder changes (its own copy and ledger are only read).
 */
internal object RecoveredCopies {
    /** The folder (in `noBackupFilesDir`) where a recovered copy's temporary version is written. */
    const val TEMP = "recovered-copy-tmp"

    /** The temporary folders of the copies that are being written now (by name): the sweep never deletes one of these, however old it looks. */
    private val running: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** True while a Save a copy of a recovered entry is writing into [folder] (a folder of [TEMP]). */
    fun isRunning(folder: File): Boolean = folder.name in running

    /** A test seam: marks [folder] as being written now (or not any more). */
    internal fun markRunning(folder: File, on: Boolean) {
        if (on) running += folder.name else running -= folder.name
    }


    /** What asking the copy for its password found out (see [checkPassword]). */
    enum class PasswordCheck { NotProtected, NeedsPassword, Wrong, Right, Failed }

    /**
     * Whether the working copy of a recovered entry is protected and whether [password] opens it: a temporary session opens it (without replaying anything) and is closed again. Nothing is written
     * anywhere. The password is held in memory for this call only (F-04, as WO-7 does for opening).
     */
    suspend fun checkPassword(app: FoldmarkApp, copy: RecoveredCopy, password: String?): PasswordCheck {
        val session = DocumentSession(copy.id, app.engine, app.appScope, null, edits = ReadOnlyLedger(copy.ledger ?: return PasswordCheck.Failed, copy.seq))
        try {
            return when (try { session.open(FileSource(copy.file), password = password, replayJournal = false) } catch (_: NotImplementedYet) { return PasswordCheck.Failed }) {
                is OpenResult.Opened -> if (password == null) PasswordCheck.NotProtected else PasswordCheck.Right
                OpenResult.NeedsPassword -> PasswordCheck.NeedsPassword
                OpenResult.WrongPassword -> PasswordCheck.Wrong
                else -> PasswordCheck.Failed
            }
        } finally {
            session.close()
        }
    }

    suspend fun saveACopy(app: FoldmarkApp, copy: RecoveredCopy, targetAddress: String, password: String? = null): RecoveredCopyResult {
        val ledger = copy.ledger ?: return RecoveredCopyResult.Failed(null)
        val session = DocumentSession(copy.id, app.engine, app.appScope, null, edits = ReadOnlyLedger(ledger, copy.seq))
        session.reloadHook = JournalReplay(app.engine)
        try {
            val opened = try {
                session.open(FileSource(copy.file), password = password)
            } catch (_: NotImplementedYet) {
                return RecoveredCopyResult.Failed(null)
            }
            // a protected copy: asked for (D-01) by the caller, which tries again with the password; a refused one writes nothing either
            if (opened == OpenResult.NeedsPassword) return RecoveredCopyResult.NeedsPassword
            if (opened == OpenResult.WrongPassword) return RecoveredCopyResult.WrongPassword
            if (opened !is OpenResult.Opened || session.readOnly.value) return RecoveredCopyResult.Failed(null) // a replay that failed holds back
            // the temporary copy of the version is written OUTSIDE the recovered folder (the reviewer's F-7): a kill leaves it here, not in the folder that must stay as it is; the sweep deletes old leftovers
            val scratch = DocumentDirs(File(File(app.noBackupFilesDir, TEMP), "${copy.id.value}-${System.currentTimeMillis()}"))
            running += scratch.root.name // from now until the end of this copy the sweep leaves the folder alone
            val saver = DocumentSaver(
                copy.id, scratch, session, SaveEnv(app.targetIo, app.freeSpace, app.saveObserver, patience = app.patience),
                object : WorkingCopyStore {
                    override fun current(): Pair<File, Long>? = null
                    override fun set(file: File, seq: Long) = Unit
                },
                address = { targetAddress }, registryRecord = { null },
            )
            try {
                val outcome = saver.saveACopy(targetAddress)
                return if (outcome == SaveOutcome.CopySaved) RecoveredCopyResult.Saved else RecoveredCopyResult.Failed(outcome)
            } finally {
                scratch.root.deleteRecursively()
                running -= scratch.root.name
            }
        } finally {
            session.close()
        }
    }
}
