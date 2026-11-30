// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.core.model.SaveState

/**
 * What the save status line and the dialogs around it show (04-screens, "The save status line"). It is richer than the frozen [SaveState] (which has
 * no progress, no reason and no "checking") and is worked out from the journal, the edit ledger's count and what the last action did.
 * [toSaveState] maps back to the frozen enum.
 */
sealed interface SaveStatus {
    /** "No changes". */
    data object NoChanges : SaveStatus

    /**
     * "N changes, not saved yet". [lastSaveDidNotFinish] adds the lasting hint "The last save did not finish" with Resolve: a save is pending but the copy
     * over the original never started, so the file is still the old complete version.
     */
    data class Unsaved(val changes: Int, val lastSaveDidNotFinish: Boolean = false) : SaveStatus

    /** "Saving… NN%". */
    data class Saving(val percent: Int) : SaveStatus

    /** "Checking the saved file…" */
    data object Checking : SaveStatus

    /** "Saved just now" (turns back into "No changes" after about a minute: the screen decides). */
    data class SavedJustNow(val atMillis: Long) : SaveStatus

    /** "Not saved: *reason*". */
    data class NotSaved(val reason: FailReason) : SaveStatus

    /** "Not saved: the file may be incomplete", with the hint "The last save did not finish" (the copy had started, or the app cannot tell). */
    data class MayBeIncomplete(val state: PendingState, val notAvailable: Boolean = false) : SaveStatus

    /** The Low storage state: how much space a save needs. */
    data class LowStorage(val neededBytes: Long, val freeBytes: Long) : SaveStatus

    /** Save is not possible over this file; Save a copy is the way (D-05). */
    data class SaveACopyOnly(val why: CopyReason) : SaveStatus

    /** Read-only only: the user's file reads back as the new version, but Match is off while read-only. "Your file holds the new version" (cycle 32). Never "may be incomplete". */
    data object HoldsNewVersion : SaveStatus

    /** The note of an unfinished save cannot be read, so the app cannot tell whether one is pending. Nothing is deleted or started; Save a copy is the way. */
    data object CantTell : SaveStatus
}

/** The frozen enum for a status, for code that only knows [SaveState]. */
fun SaveStatus.toSaveState(): SaveState = when (this) {
    is SaveStatus.NoChanges, is SaveStatus.SavedJustNow -> SaveState.Clean
    is SaveStatus.Unsaved, is SaveStatus.Saving, is SaveStatus.Checking, is SaveStatus.NotSaved,
    is SaveStatus.LowStorage, is SaveStatus.SaveACopyOnly -> SaveState.Unsaved
    is SaveStatus.CantTell -> SaveState.Interrupted
    is SaveStatus.HoldsNewVersion -> SaveState.Interrupted
    is SaveStatus.MayBeIncomplete -> when {
        notAvailable -> SaveState.NotAvailable
        state == PendingState.AfterS1 -> SaveState.AfterS1
        state == PendingState.AfterLater -> SaveState.AfterLater
        state == PendingState.AfterRestoreFailed -> SaveState.AfterRestoreFailed
        else -> SaveState.Interrupted
    }
}

/** What the last action ended in; the status line keeps showing it until the next action. */
internal sealed interface LastResult {
    data object None : LastResult
    data class Saved(val atMillis: Long) : LastResult
    data class Failed(val reason: FailReason) : LastResult
    data class LowStorage(val needed: Long, val free: Long) : LastResult
    data class CopyOnly(val why: CopyReason) : LastResult
}

/** A short summary of the pending save, kept for the status line (the full look is [PendingInfo]). */
internal class PendingSummary(
    val state: PendingState,
    val incomplete: Boolean,
    val notAvailable: Boolean,
    val unreadable: Boolean = false,
    /** Read-only and the user's file holds the new version: not "may be incomplete". */
    val holdsNewVersion: Boolean = false,
)
