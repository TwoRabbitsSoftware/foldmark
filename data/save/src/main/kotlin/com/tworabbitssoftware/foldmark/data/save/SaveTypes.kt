// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.engine.api.WriteFailure
import java.io.File

/**
 * What a deletion of a complete version rests on (INV-1). Nothing in `data/save` deletes a pending file, a backup or a journal without one:
 * a read-back of the user's file that confirmed it intact as the old or the new version, or, when the file is gone, a read-back of a confirmed copy.
 */
sealed interface Proof {
    /** The user's file was read back and equals the [which] version ("old" or "new") whose checksum is [sha256]. */
    class OriginalIntact(val which: String, val sha256: String) : Proof

    /** The user's file is gone; a copy of the new version was read back and equals [sha256]; the user confirmed the removal. */
    class CopyConfirmed(val sha256: String) : Proof

    /** A file of a save that failed **before any journal named it**, with the user's file never touched: nothing refers to it and it is not the working copy. */
    class NeverNamed(val why: String) : Proof

    /** A working copy that a newer one replaced (the engine switched to the newer one), when no save is pending. Never a complete version of the user's data. */
    class WorkingCopySuperseded(val by: String) : Proof
}

/**
 * A look into a save for tests and diagnostics. The product uses [None]. A test throws a [Throwable] that is not an `Exception` from [step] to
 * simulate the app being killed at that exact step, and looks at the real files from [beforeDelete].
 */
interface SaveObserver {
    /** Called at a named step of a save, Restore or start-up check. */
    fun step(name: String) {}

    /** Called while bytes are copied to or from the user's file. [stage] is "save-copy", "restore-copy" or "copy-out". */
    fun progress(stage: String, done: Long, total: Long) {}

    /** Called just before [file] is deleted, with what the deletion rests on. */
    fun beforeDelete(file: File, proof: Proof) {}

    /** Something went wrong that the save does not fail for (for example a registry write after a good swap). The app writes it to its log. */
    fun note(message: String, error: Throwable? = null) {}

    companion object {
        val None: SaveObserver = object : SaveObserver {}
    }
}

/** Why Save became Save a copy (D-05). */
enum class CopyReason {
    /** The provider says the file cannot be written where it is. */
    ReadOnly,

    /** MuPDF had to repair the file to read it; saving over it would damage it for other apps. */
    Repaired,
}

/** Why a save failed, for "Not saved: *reason*" (04). Words are the screens'. */
enum class FailReason {
    NoSpace,
    ReadOnlyPlace,
    InputOutput,

    /** The engine process stopped during the save (or a reload ran across it); nothing was written to the user's file. */
    EngineRestarted,

    /** The file cannot be reached now. */
    NotAvailable,

    /** No document is open, or it is not in a state that can be saved. */
    NotOpen,

    /** An unfinished save is pending and the backup of the old version is gone or damaged: finishing could leave no old version if the copy failed. */
    BackupMissing,

    /** The note of an unfinished save cannot be read: a save may be pending, so nothing is started or deleted. */
    UnfinishedSaveUnreadable,

    /** Another app changed the file since it was opened, and an AUTOMATIC save stopped there (a manual Save asks with D-07 instead; WO-11, F-70). */
    ChangedElsewhere,
    Unknown,
}

internal fun WriteFailure.toFailReason(): FailReason = when (this) {
    WriteFailure.NoSpace -> FailReason.NoSpace
    WriteFailure.ReadOnly -> FailReason.ReadOnlyPlace
    WriteFailure.Io -> FailReason.InputOutput
    WriteFailure.Unknown -> FailReason.Unknown
}

/** The answer of Save, Finish saving and Save a copy. */
sealed interface SaveOutcome {
    /** The user's file holds the new version, confirmed by a read-back, and the session works on the saved file. */
    data object Saved : SaveOutcome

    /** As [Saved], but the engine could not switch to the saved file. The old document stays open; the next save is a full rewrite. */
    data object SavedKeptOldBase : SaveOutcome

    /** Save is not possible over this file: offer Save a copy (D-05). */
    data class NeedsSaveACopy(val why: CopyReason) : SaveOutcome

    /** Not enough free space for the pending version and the backup. Nothing was started. */
    data class LowStorage(val neededBytes: Long, val freeBytes: Long) : SaveOutcome

    /** D-07. [canTell] false is its "can't tell" form. Nothing was written to the user's file. Choose Overwrite to continue with `overwrite = true`. */
    data class ChangedElsewhere(val canTell: Boolean) : SaveOutcome

    /** The read-back differed; the old version was put back and confirmed. "Couldn't save over this file. Your original is back..." */
    data object PutBack : SaveOutcome

    /** The read-back differed and the put-back failed too (S1). Nothing was deleted; the next start treats it as an interrupted save. */
    data object S1 : SaveOutcome

    data class Failed(val reason: FailReason) : SaveOutcome

    /**
     * The document is read-only (earlier unsaved changes could not be put into it, or its working copy is missing): **Save isn't available**. Nothing was
     * started: no mark, no swap, no backup, no journal, no retry, and no failure message; the Save action is off.
     */
    data object SaveIsOff : SaveOutcome

    /** Save a copy: the copy is confirmed intact by its read-back. */
    data object CopySaved : SaveOutcome

    /** Save a copy: the copy could not be written or did not match. */
    data object CopyFailed : SaveOutcome
}

/** The answer of Restore the old version (D-17). */
sealed interface RestoreOutcome {
    data object Restored : RestoreOutcome

    /** The old version could not be written back or did not match. Both copies and the journal are kept ("Restore failed"). */
    data object Failed : RestoreOutcome

    /** Neither the untouched original nor the backup can be used. */
    data object Unavailable : RestoreOutcome

    /** D-07 in its Restore form. */
    data class ChangedElsewhere(val canTell: Boolean) : RestoreOutcome

    /** The file cannot be reached ("Not available" form). */
    data object NotAvailable : RestoreOutcome

    /** The document is read-only: Restore is not available (nothing was started or changed; no message). */
    data object SaveIsOff : RestoreOutcome
}

/** What the next start found for a document with a leftover save journal (step 4). */
sealed interface StartupFinding {
    /** No journal. */
    data object None : StartupFinding

    /** The file already holds the new version, confirmed by a read-back: Match was applied and the save is finished. */
    data object FinishedNow : StartupFinding

    /** A Restore had been decided and the file matches the backup: it was finished without asking. */
    data object RestoreFinished : StartupFinding

    /** The save did not finish. D-17 shows; [copyStarted] false means the file still matches the pre-copy record. */
    data class Unfinished(val state: PendingState, val copyStarted: Boolean) : StartupFinding

    /** The file cannot be read or described: D-17's "Not available" form (computed, never stored). */
    data object NotAvailable : StartupFinding

    /** A put-back had been read back as the old version and only the deletions were left: they were finished without asking. */
    data object PutBackFinished : StartupFinding

    /**
     * Read-only start-up: the file already holds the new version, but Match stays off while the document is read-only (no mark, no swap, no adoption, no
     * deletion). D-17 asks in its read-only form, "Your file holds the new version" (cycle 32); the next open that is not read-only redoes Match.
     */
    data object HoldsNewVersion : StartupFinding

    /** The note of an unfinished save cannot be read. A save may be pending; nothing was touched or deleted. The screens say "can't tell". */
    data object CantTell : StartupFinding
}

/** How long the read-back waits for a provider that is still writing (technical-approach section 5, step 3.6). Tests shorten it. */
data class Patience(val quietMillis: Long = 2_500, val timeoutMillis: Long = 120_000, val pollMillis: Long = 300)

/**
 * Which file a document opens from, and a confirmed new version to switch to straight after (see `SaveCore.prepareOpen`).
 *
 * [file] is null when the document must open **read-only on the picked file, unreplayed** (the ledger has entries or marks but its working copy is missing or
 * has no address): nothing is adopted, no working copy is made or recorded, and no save is possible.
 */
class OpenPlan(val file: File?, val seq: Long, val adopt: File?, val adoptSeq: Long) {
    val readOnlyPicked: Boolean get() = file == null
}
