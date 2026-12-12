// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import android.content.Context
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId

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
