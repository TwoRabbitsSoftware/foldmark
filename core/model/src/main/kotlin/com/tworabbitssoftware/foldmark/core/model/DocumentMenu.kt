// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/** The fixed order of SH-04's MVP rows (04, the Document menu). */
enum class DocumentMenuRowId { SaveACopy, Share, Zoom, Settings, Help, DiscardChanges }

/**
 * One SH-04 row, contributed by the module that owns it. `feature/viewer` only draws the rows it is given, in the fixed order of [DocumentMenuRowId],
 * and hides a row nobody contributed. [DocumentMenuRowId.Zoom] only marks the place of the Zoom row, which the viewer draws itself (it has three buttons
 * and keeps the menu open); no one contributes it.
 *
 * @property label the visible words of the row.
 * @property spokenName what a screen reader says for the row (it may be longer than [label]).
 * @property enabled false when the row cannot be used now; it is then drawn with [disabledReason] under it.
 * @property disabledReason why the row is unavailable ("Unavailable items show why", 04); null when [enabled].
 * @property action what the row does; the menu closes after it.
 */
data class DocumentMenuRow(
    val id: DocumentMenuRowId,
    val label: String,
    val spokenName: String,
    val enabled: Boolean,
    val disabledReason: String?,
    val action: () -> Unit,
)
