// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The session's view of the **edit journal** (technical-approach sections 4 and 5): the numbered list of edits the user made and has not lost,
 * written to disk within two seconds. `core/session` owns it; **WO-3 implements it** (the stub below throws [NotImplementedYet]); `data/save`
 * (WO-2) calls the marks and the screens read the counts, and WO-2 tests against a fake of this interface.
 *
 * Every entry has a sequence number ([EditJournalEntry.seq]), 1, 2, 3... in the order the edits were made. Three marks are kept **apart**, each
 * "up to and including this seq", and the ledger keeps them on disk with the journal:
 *
 * - **The base mark** ([baseUpToSeq]): the document the engine has open (the base: the working copy) already **contains** the entries up to this
 *   seq. They are never replayed. **A reload replays only the entries after the base mark** ([entriesAfterBase]).
 * - **The saved mark** ([savedUpToSeq]): the entries up to this seq are saved in the user's file. They do not count as unsaved
 *   ([unsavedCount] counts the entries after this mark).
 * - **The "saved but not swapped" mark** ([savedNotSwappedUpTo]): written by `data/save` at **Match** (the user's file was read back and is right),
 *   in one step with the open-time record, before the backup and the save journal are deleted. It says "these entries are saved" but the engine
 *   has not switched to the saved file yet. [commitSwap] later promotes it to the saved mark (`promoteSaved = true`), and only then.
 *
 * The marks move only like this:
 * - `data/save`, at Match: [markSavedNotSwapped].
 * - [DocumentSession.swapBase], **once the replay onto the new handle succeeded**: ONE call, [commitSwap], which persists the new working-copy address,
 *   the new base mark and (if `promoteSaved`) the saved mark **in one step** (WO-3: one rename). The session passes `promoteSaved = true` **if and only
 *   if** a "saved but not swapped" mark exists for that exact seq. A swap that is not the end of a save (the switch to the working copy once it is ready;
 *   the base becoming the kept new version after Later or S1) finds no such mark and **marks nothing as saved**.
 * - The edit tools: new entries ([append]; seq goes up), through [DocumentSession.applyEdit].
 * - Discard (D-11, D-02): [discardUnsaved]. Restore the old version (D-17): [discardUpTo], after the restored file is confirmed intact; it writes the restored original's open-time record in the same step.
 */
interface EditLedger {
    /** How many entries are not saved yet (after the saved mark): "N changes, not saved yet". */
    val unsavedCount: StateFlow<Int>

    /**
     * How many entries a Discard ([discardUnsaved]) would drop now: the entries after the latest of the base, saved and "saved but not swapped" marks, the same bound [discardUnsaved] keeps.
     * It is [unsavedCount] with no save pending; while a save is pending (after D-17's Later or S1 the base is the kept new version) the entries inside the kept new version are in
     * [unsavedCount] but are not here: D-11 cannot drop them (INV-1). The Discard changes row (04, SH-04) reads this number.
     */
    val discardableCount: StateFlow<Int>

    /** The highest seq ever given, 0 when no entry was ever made. It only rises: a Discard or a Restore does not lower it, so a seq is never used twice. */
    val lastSeq: StateFlow<Long>

    /** The base mark: the open document already contains the entries up to this seq. 0 when none. */
    val baseUpToSeq: StateFlow<Long>

    /** The saved mark: the user's file holds the entries up to this seq. 0 when none. */
    val savedUpToSeq: StateFlow<Long>

    /**
     * Written by `data/save` at Match, in one step with [record] (the open-time record of the file as this save left it): the entries up to
     * [upToSeq] are saved, but the engine has not switched to the saved file yet. **From this call on the entries up to [upToSeq] are not counted in
     * [unsavedCount]** and are never offered back as unsaved (they are in the user's file), though a reload still replays them onto the old base;
     * [commitSwap] later promotes the mark to the saved mark ([savedUpToSeq]).
     */
    suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord)

    /** The seq of the "saved but not swapped" mark, or null if there is none. */
    suspend fun savedNotSwappedUpTo(): Long?

    /**
     * The open-time record written by the **last** [markSavedNotSwapped] (the file as that save left it), or null when none was written. `data/save`
     * and the start-up recovery read it to compare the user's file with what the save left.
     */
    suspend fun openRecord(): OpenRecord?

    /** The entries after the base mark, in order: what a reload puts back into the new document ([DocumentSession.reloadHook]). Moves no mark. */
    suspend fun entriesAfterBase(): List<EditJournalEntry>

    /**
     * The entries after [seq], in order: what a swap puts onto the new handle before it commits ([DocumentSession.swapBase]). **Moves no mark.**
     */
    suspend fun entriesAfter(seq: Long): List<EditJournalEntry>

    /** Records a new edit: gives it the next seq, writes it to the journal (within two seconds) and returns it. Called only by [DocumentSession.applyEdit]. */
    suspend fun append(op: EditOp): EditJournalEntry

    /**
     * The one ledger call of a swap, made only **after the entries after [baseUpToSeq] were replayed onto the new handle**: persists, in one step (WO-3:
     * one rename), the new working-copy address [newWorkingCopy], the new base mark [baseUpToSeq] and, if [promoteSaved], the saved mark
     * [baseUpToSeq] (the promotion of "saved but not swapped"; the pending mark is cleared). Either all of it is written or none of it, so a kill leaves the
     * old address with the old marks or the new address with the new marks, never a mix. `data/files` reads the address from the ledger, or is told in
     * the same step.
     */
    suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean)

    /**
     * Discard (D-11, D-02), with or without a save pending: throws away the entries **after the latest of the base, saved and "saved but not swapped" marks**. With no save
     * pending that is the entries not saved yet. While a save is pending (the kept new version is the base and holds some of the entries) the base mark is
     * the later one, so the entries inside the kept new version stay. The marks do not move. The caller then reopens the document from its base, because
     * the open document still holds the dropped edits in memory.
     */
    suspend fun discardUnsaved()

    /**
     * Drops every entry of a pending save up to and including [seq], and resets **both** marks (base and saved) and the "saved but not swapped" mark.
     * Called by `data/save` (WO-2) for **"Restore the old version"**, at the moment the restored original has been **confirmed intact as the old
     * version**. From then on the document is the old version and the entries that belonged to the failed save are gone; entries made after [seq]
     * (there should be none: editing waited) keep their numbers.
     *
     * **The kept new version is deleted only once the session no longer reads it**, that is after the [DocumentSession.swapBase] to the restored file,
     * not at the confirmation moment: until then the open document and every restart read it.
     *
     * **A kill before the confirmation leaves the save journal in place**, so D-17 shows again at the next start and the user chooses again; nothing
     * here has been dropped yet. Call this only after the confirmation, never before.
     *
     * Unlike [discardUnsaved] (Discard: the user throws away the edits made since the last save), this reaches back over the entries the save had
     * taken in, and it resets the marks because the base is now the restored old file.
     *
     * **The reset also writes [restoredRecord] in the same step**: the open-time record of the restored original (its size, modified time and
     * SHA-256 as they are now), replacing the record the last [markSavedNotSwapped] left. Either the entries, the marks and the record all change or
     * none of them does, so a kill never leaves the old record next to the reset marks. After this call [openRecord] returns [restoredRecord].
     */
    suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord)

    /**
     * The working-copy file the last [commitSwap] wrote, or null when none was ever written (a ledger that never recorded one, and the stub). **The ledger's
     * address is the one that counts** (technical-approach section 4): `data/files` records the working copy here when it makes it, a reopen uses this file
     * and never the user's file while the ledger has entries or marks, and the file registry follows it. Not suspending: the ledger keeps it in memory.
     */
    fun workingCopy(): File? = null

    /**
     * **The one decision for "open read-only"** (technical-approach section 4, cycle 31): which file the document is opened from, and whether the journal may
     * be replayed into it (see [OpenBase]). `data/save` asks this and never repeats the rule. A ledger that cannot say throws [NotImplementedYet].
     */
    suspend fun openBase(): OpenBase = throw NotImplementedYet("EditLedger.openBase")

    /** The ledger of a session until WO-3 builds the real one: every call throws [NotImplementedYet]. A stub is not an implementation. */
    object NotBuiltYet : EditLedger {
        private fun nope(what: String): Nothing = throw NotImplementedYet("EditLedger.$what: WO-3")

        override val unsavedCount: StateFlow<Int> get() = nope("unsavedCount")
        override val discardableCount: StateFlow<Int> get() = nope("discardableCount")
        override val lastSeq: StateFlow<Long> get() = nope("lastSeq")
        override val baseUpToSeq: StateFlow<Long> get() = nope("baseUpToSeq")
        override val savedUpToSeq: StateFlow<Long> get() = nope("savedUpToSeq")
        override suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord): Unit = nope("markSavedNotSwapped")
        override suspend fun savedNotSwappedUpTo(): Long? = nope("savedNotSwappedUpTo")
        override suspend fun openRecord(): OpenRecord? = nope("openRecord")
        override suspend fun entriesAfterBase(): List<EditJournalEntry> = nope("entriesAfterBase")
        override suspend fun entriesAfter(seq: Long): List<EditJournalEntry> = nope("entriesAfter")
        override suspend fun append(op: EditOp): EditJournalEntry = nope("append")
        override suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean): Unit = nope("commitSwap")
        override suspend fun discardUnsaved(): Unit = nope("discardUnsaved")
        override suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord): Unit = nope("discardUpTo")
    }
}

/**
 * The edit ledger of each document. **The same id always gives the same ledger** (the same object, backed by the same files), so the session and the
 * start-up recovery, which both ask for it, work on one journal and one set of marks and never on two copies. WO-3 implements it; until then
 * [NotBuiltYet] gives the stub ledger for every id.
 */
fun interface EditLedgers {
    fun forDocument(id: DocumentId): EditLedger

    companion object {
        /** Every id gets [EditLedger.NotBuiltYet] (the same object), until WO-3 builds the real ones. */
        val NotBuiltYet: EditLedgers = EditLedgers { EditLedger.NotBuiltYet }
    }
}
