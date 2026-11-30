// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId

/**
 * One line of Home's recent list (F-03). Only what Home shows and what the list needs to keep its promises; the document itself, its working copy, its edit
 * journal and its save journal live elsewhere and are looked at through [WorkProbe].
 */
data class RecentEntry(
    val id: DocumentId,
    /** The address the file was last reached through (`content://`). The persistable grant that opens it is kept for as long as the entry stays. */
    val address: String,
    val name: String,
    /** The storage provider's name ("Downloads", "Drive"), or null when it is unknown: Home then says "Opened from another app" (see [SourceLabels]). */
    val source: String?,
    val lastOpenedMillis: Long,
    /** The page the reader was on (0-based), or -1 when it was never told. */
    val page: Int = -1,
    /** How many pages the file has, or 0 when it was never told (a protected file, or one that did not open). */
    val pageCount: Int = 0,
    /** The last open did not work: Home says "Couldn't open last time". */
    val openFailed: Boolean = false,
    /** The file asks for a password: Home shows a lock and no picture. */
    val passwordProtected: Boolean = false,
    /** It came through "Open with" or share, which gives only a temporary grant. */
    val arrival: Boolean = false,
    /** What the file is, from the last time it opened (F-98: Home's badge on every entry that is not a PDF). A file that never opened, and one kept before this was stored, is a PDF: no badge. */
    val format: DocumentFormat = DocumentFormat.Pdf,
)

/**
 * What the list must protect for a file (INV-1, technical-approach section 5). **Pending** (a save journal exists: after an interrupted copy, S1, Later or
 * a failed Restore) beats **Unsaved** (edits that are kept safe on this phone and not saved yet), which beats **Clean**.
 */
enum class WorkState {
    Clean,
    Unsaved,
    Pending,
    ;

    /** True when the entry must stay on the list and keep its access: Finish saving, Restore and the way back to the changes need it. */
    val isUnfinished: Boolean get() = this != Clean
}

/** Looks at a document's edit journal and save journal. The list never decides this itself. */
fun interface WorkProbe {
    fun stateOf(id: DocumentId): WorkState
}

/** Lets go of the app's persistable access to a file (`releasePersistableUriPermission`); never throws. */
fun interface GrantKeeper {
    fun release(address: String)
}

/** Throws away the draft (the kept unsaved edits) of a document. False when that could not be done: nothing is removed then. */
fun interface DraftKeeper {
    fun discardDraft(id: DocumentId): Boolean
}

/** What "Remove from list" (SH-11) did. */
sealed interface RemoveResult {
    /** The entry and its access are gone (and the draft too, when there was one). */
    data object Removed : RemoveResult

    /** The entry has unsaved changes: ask first ("the draft goes too"), then call again with `confirmed = true`. */
    data object NeedsConfirmation : RemoveResult

    /** The entry has a pending save: the action is not offered. Home says "Finish saving or restore the old version first". Nothing was changed. */
    data object NotOffered : RemoveResult

    /** The draft could not be discarded: the entry stays, nothing was changed. */
    data object Failed : RemoveResult

    /** There is no such entry. */
    data object Unknown : RemoveResult
}
