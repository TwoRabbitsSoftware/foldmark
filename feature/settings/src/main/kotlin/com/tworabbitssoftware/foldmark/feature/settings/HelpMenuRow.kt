// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings

import android.content.Context
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId

/**
 * The Help row of SH-04, the Document menu, contributed by this module (technical plan WO-4 and WO-14): `feature/viewer` only draws it, in the place 04 gives it (after Settings), and never knows what Help is.
 * It is always enabled. [open] shows S-09 in place of the document, which stays open under it, and Back returns to it.
 */
fun helpMenuRow(context: Context, open: () -> Unit) = DocumentMenuRow(
    id = DocumentMenuRowId.Help,
    label = context.getString(R.string.menu_help),
    spokenName = context.getString(R.string.menu_help_spoken),
    enabled = true,
    disabledReason = null,
    action = open,
)
