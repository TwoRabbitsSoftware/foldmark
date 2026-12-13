// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import android.content.Context
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason

/**
 * The Save a copy row of SH-04 for **every document** (F-71, cycle keep-a-copy): it opens the Save a copy sheet. A file that is not a PDF keeps its bytes (F-98). Unavailable, with its reason under it, while earlier unsaved
 * changes can't be shown on the file ([heldBack], 04 "Earlier changes held back").
 */
fun saveCopyMenuRow(context: Context, controller: RecoveryController) = DocumentMenuRow(
    id = DocumentMenuRowId.SaveACopy,
    label = context.getString(R.string.menu_save_a_copy),
    spokenName = context.getString(R.string.menu_save_a_copy_spoken),
    enabled = true,
    disabledReason = null,
    action = controller::onSaveACopy,
)

/**
 * The Share row of SH-04, contributed by this module (technical plan WO-4 and WO-12): `feature/viewer` only draws it, in the place 04 gives it, and never
 * knows what Share does. It is always enabled: SH-05 itself says what can be shared (and why something cannot).
 */
fun shareMenuRow(context: Context, share: ShareController) = DocumentMenuRow(
    id = DocumentMenuRowId.Share,
    label = context.getString(R.string.menu_share),
    spokenName = context.getString(R.string.menu_share_spoken),
    enabled = true,
    disabledReason = null,
    action = share::open,
)

/** What SH-04's Discard changes row shows (04 SH-04, D-11). */
enum class DiscardRowState {
    /** No row: the file can never hold changes (another file type). */
    Hidden,

    /** The row is there, unavailable, with its reason under it ("Unavailable items show why", 04): nothing is unsaved. */
    NothingToDiscard,

    /** Unavailable, with its reason: a save is pending and nothing was changed since it, so a Discard has nothing to drop (the changes inside the kept new version stay until the save is finished, INV-1). */
    HeldBySave,

    /** The row opens D-11. */
    Available,
}

/**
 * The state of the Discard changes row (K30, K31). [discardable] is the edit ledger's `discardableCount`: what a Discard would drop now, the one number the row follows. [savePending] says why there may be
 * nothing to drop: a save is pending and the changes are inside its kept new version. [readOnlyReason]: only a file of another type ([ReadOnlyReason.Format]) has no row; while earlier changes are held back
 * ([ReadOnlyReason.HeldBack]) the row follows the count like any document (04: "Resolved by D-03 or D-11"; after a failed replay D-03 is never shown, so D-11 is the way out).
 */
fun discardRowState(readOnlyReason: ReadOnlyReason, discardable: Int, savePending: Boolean): DiscardRowState = when {
    readOnlyReason == ReadOnlyReason.Format -> DiscardRowState.Hidden
    discardable > 0 -> DiscardRowState.Available
    savePending -> DiscardRowState.HeldBySave
    else -> DiscardRowState.NothingToDiscard
}

/** The Discard changes row of SH-04 (the MVP, 04): it asks first, in D-11 ("Discard all unsaved changes? This can't be undone."), through [RecoveryController.onDiscardTapped]. Null when it is [DiscardRowState.Hidden]. */
fun discardChangesMenuRow(context: Context, controller: RecoveryController, state: DiscardRowState): DocumentMenuRow? {
    if (state == DiscardRowState.Hidden) return null
    val label = context.getString(R.string.menu_discard_changes)
    if (state != DiscardRowState.Available) {
        val reason = context.getString(if (state == DiscardRowState.HeldBySave) R.string.menu_discard_changes_held_by_save else R.string.menu_discard_changes_none)
        return DocumentMenuRow(
            id = DocumentMenuRowId.DiscardChanges,
            label = label,
            spokenName = "$label, ${context.getString(R.string.menu_unavailable_spoken)}. $reason",
            enabled = false,
            disabledReason = reason,
            action = {},
        )
    }
    return DocumentMenuRow(
        id = DocumentMenuRowId.DiscardChanges,
        label = label,
        spokenName = context.getString(R.string.menu_discard_changes_spoken),
        enabled = true,
        disabledReason = null,
        action = controller::onDiscardTapped,
    )
}
