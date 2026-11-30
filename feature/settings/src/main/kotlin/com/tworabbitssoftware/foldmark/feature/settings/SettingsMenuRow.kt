// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.settings

import android.content.Context
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId

/**
 * The Settings row of SH-04, the Document menu, contributed by this module (technical plan WO-4 and WO-13): `feature/viewer` only draws it, in the place 04 gives it, and never knows what Settings is.
 * It is always enabled. [open] shows S-06 over the document (the document stays open under it, and Back returns to it).
 */
fun settingsMenuRow(context: Context, open: () -> Unit) = DocumentMenuRow(
    id = DocumentMenuRowId.Settings,
    label = context.getString(R.string.menu_settings),
    spokenName = context.getString(R.string.menu_settings_spoken),
    enabled = true,
    disabledReason = null,
    action = open,
)
