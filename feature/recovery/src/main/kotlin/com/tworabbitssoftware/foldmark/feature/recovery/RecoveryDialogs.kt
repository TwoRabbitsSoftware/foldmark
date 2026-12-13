// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.tworabbitssoftware.foldmark.data.save.CopyReason
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.PendingInfo
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** How a dialog button looks. The safe choice is [Filled] (the default); a choice that destroys something is [Danger]. */
enum class ButtonStyle { Filled, Tonal, Outlined, Text, Danger }

/**
 * A button of a dialog. [enabled] false shows it unavailable (04 D-17: "It is unavailable, with a reason"), with [reason] under it: the choice is still there to be seen, and
 * the user is told why it cannot be used.
 */
class DialogButton(
    val id: String,
    val label: String,
    val style: ButtonStyle,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val reason: String? = null,
)

/**
 * A dialog with a title, a few lines of text and buttons stacked below, the safe choice first (the design's rule for D-07 and D-17). [onDismiss] is Back or
 * a tap outside; each dialog says what that means.
 */
@Composable
fun RecoveryDialog(
    title: String,
    paragraphs: List<String>,
    buttons: List<DialogButton>,
    onDismiss: () -> Unit,
    tag: String,
) {
    val colors = FoldmarkTheme.colors
    // Never taller than the window: on a phone turned sideways (about 410 dp high) a fixed 640 dp let the window cut the buttons off, with nothing to scroll.
    // Read here, in the app's window, not inside the dialog's own window (whose size follows its content).
    val windowHeightDp = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
    val maxContent = (windowHeightDp - 120.dp).coerceIn(160.dp, 640.dp)
    // The way out (INV-1: the way back is never hidden) is the last button when it is a plain one ("OK", "Cancel", "Not now"): it is FIXED under the rest and never scrolls away. On a phone
    // held sideways (360 dp high) D-17's four buttons did not fit and its OK scrolled out of the dialog, under the navigation bar (tk-35fd466e3ad3, found on pdf-phone-360).
    val wayOut = buttons.lastOrNull()?.takeIf { buttons.size > 1 && it.style == ButtonStyle.Text }
    val choices = if (wayOut == null) buttons else buttons.dropLast(1)
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = colors.bar, modifier = Modifier.testTag(tag)) {
            val textScroll = rememberScrollState()
            val buttonScroll = rememberScrollState()
            // The way out gets its height first, then the other buttons, and the title and the text scroll above them. Only when the other buttons are taller than what is left
            // do they scroll too, and the first, safe one stays in view at the top of them. A fade at the bottom of a part that scrolls says that there is more.
            Layout(
                content = {
                    Column(
                        Modifier.fadeWhenThereIsMore(textScroll, colors.bar).verticalScroll(textScroll).padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(title, color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                        paragraphs.forEach { Text(it, color = colors.text, modifier = Modifier.testTag(RecoveryTags.DIALOG_BODY)) }
                    }
                    Column(Modifier.fadeWhenThereIsMore(buttonScroll, colors.bar).verticalScroll(buttonScroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        choices.forEach { DialogButtonOf(it) }
                    }
                    Column(Modifier.padding(top = if (wayOut != null && choices.isNotEmpty()) 12.dp else 0.dp)) { wayOut?.let { DialogButtonOf(it) } }
                },
                modifier = Modifier.padding(20.dp),
            ) { measurables, constraints ->
                val loose = constraints.copy(minWidth = 0, minHeight = 0)
                val room = constraints.maxHeight.coerceAtMost(maxContent.roundToPx())
                val wayOutPlaced = measurables[2].measure(loose.copy(maxHeight = room))
                val buttonsPlaced = measurables[1].measure(loose.copy(maxHeight = (room - wayOutPlaced.height - MIN_TEXT_HEIGHT.roundToPx()).coerceAtLeast(0)))
                val textPlaced = measurables[0].measure(loose.copy(maxHeight = (room - wayOutPlaced.height - buttonsPlaced.height).coerceAtLeast(0)))
                layout(maxOf(textPlaced.width, buttonsPlaced.width, wayOutPlaced.width), textPlaced.height + buttonsPlaced.height + wayOutPlaced.height) {
                    textPlaced.placeRelative(0, 0)
                    buttonsPlaced.placeRelative(0, textPlaced.height)
                    wayOutPlaced.placeRelative(0, textPlaced.height + buttonsPlaced.height)
                }
            }
        }
    }
}

/** One button of a [RecoveryDialog], full width, in its style, with the reason it is unavailable right under it. */
@Composable
private fun DialogButtonOf(b: DialogButton) {
    val colors = FoldmarkTheme.colors
    val m = Modifier.fillMaxWidth().testTag(RecoveryTags.button(b.id))
    when (b.style) {
        ButtonStyle.Filled -> Button(b.onClick, m, enabled = b.enabled) { Text(b.label) }
        ButtonStyle.Tonal -> FilledTonalButton(b.onClick, m, enabled = b.enabled) { Text(b.label) }
        ButtonStyle.Outlined -> OutlinedButton(b.onClick, m, enabled = b.enabled) { Text(b.label) }
        ButtonStyle.Text -> TextButton(b.onClick, m, enabled = b.enabled) { Text(b.label) }
        ButtonStyle.Danger -> Button(b.onClick, m, enabled = b.enabled, colors = ButtonDefaults.buttonColors(containerColor = colors.danger)) { Text(b.label) }
    }
    b.reason?.let { Text(it, color = colors.muted, modifier = Modifier.testTag(RecoveryTags.reason(b.id))) }
}

/** The least height the title and the text keep while the buttons are taller than the rest of the window. */
private val MIN_TEXT_HEIGHT = 64.dp

/** A short fade over the bottom edge while the content can scroll further: the cue that there is more below. */
private fun Modifier.fadeWhenThereIsMore(state: ScrollState, color: Color): Modifier = drawWithContent {
    drawContent()
    if (state.canScrollForward) {
        val height = 28.dp.toPx()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, color), startY = size.height - height, endY = size.height), Offset(0f, size.height - height), Size(size.width, height))
    }
}

/** D-17 "The last save did not finish", in the forms of the design: copy never started, copy started, and the "Not available" form. Back or a tap outside means Later. */
@Composable
fun PendingSaveDialog(
    info: PendingInfo,
    fileName: String,
    savedAt: String,
    heldSize: String,
    onFinish: () -> Unit,
    onSaveACopy: () -> Unit,
    onRestore: () -> Unit,
    onLater: () -> Unit,
    onFindFile: () -> Unit,
    onSaveNewVersionAsCopy: () -> Unit,
    onSaveOldVersionAsCopy: () -> Unit,
    onRemove: () -> Unit,
    onClose: () -> Unit = onLater,
) {
    val title = stringResource(R.string.d17_title, fileName)
    if (info.notAvailable && !info.cantConfirm && !info.readOnly) {
        val buttons = buildList {
            add(DialogButton("find", stringResource(R.string.d17_find_file), ButtonStyle.Filled, onFindFile))
            add(DialogButton("save-new-copy", stringResource(R.string.d17_save_new_copy), ButtonStyle.Tonal, onSaveNewVersionAsCopy))
            if (info.backupIntact) add(DialogButton("save-old-copy", stringResource(R.string.d17_save_old_copy), ButtonStyle.Tonal, onSaveOldVersionAsCopy))
            if (info.newVersionCopyConfirmed) add(DialogButton("remove", stringResource(R.string.d17_remove), ButtonStyle.Danger, onRemove))
            add(DialogButton("later", stringResource(R.string.d17_later), ButtonStyle.Text, onLater))
        }
        RecoveryDialog(
            title = title,
            paragraphs = listOf(stringResource(R.string.d17_lead), stringResource(R.string.d17_na_body, heldSize)),
            buttons = buttons,
            onDismiss = onLater,
            tag = "d17-not-available",
        )
        return
    }
    if (info.readOnly) {
        // D-17's read-only form (cycle 28, 32): Save, Later and Restore are off while the document is read-only, so only the copy-out actions are offered.
        val body = if (info.notAvailable) stringResource(R.string.d17_na_body, heldSize) else if (info.holdsNewVersion) stringResource(R.string.d17_holds_new) else if (info.copyStarted) stringResource(R.string.d17_copy_started) else stringResource(R.string.d17_never_started, savedAt)
        val buttons = buildList {
            add(DialogButton("save-a-copy", stringResource(R.string.d17_save_a_copy), ButtonStyle.Filled, onSaveNewVersionAsCopy))
            if (info.backupIntact) add(DialogButton("save-old-copy", stringResource(R.string.d17_save_old_copy), ButtonStyle.Tonal, onSaveOldVersionAsCopy))
            // the copy-finished situation offers only the copy-out actions (04, cycle 32): the file is reachable and holds the new version, so Find file has nothing to do
            if (!info.holdsNewVersion) add(DialogButton("find", stringResource(R.string.d17_find_file), ButtonStyle.Tonal, onFindFile))
            // Remove under its own rules: only when the file is gone and a copy of the new version was confirmed
            if (info.notAvailable && info.newVersionCopyConfirmed) add(DialogButton("remove", stringResource(R.string.d17_remove), ButtonStyle.Danger, onRemove))
            add(DialogButton("close", stringResource(R.string.ok), ButtonStyle.Text, onClose))
        }
        RecoveryDialog(title, listOf(stringResource(R.string.d17_lead), body, stringResource(R.string.d17_read_only_note)), buttons, onDismiss = onClose, tag = "d17-read-only")
        return
    }
    val infoBox = if (info.copyStarted) stringResource(R.string.d17_copy_started) else stringResource(R.string.d17_never_started, savedAt)
    val paragraphs = listOf(stringResource(R.string.d17_lead), infoBox)
    // Restore the old version stays in the list when it cannot work, unavailable, with the reason under it (04 D-17): the file was partly overwritten and the
    // backup cannot be used, or the app cannot confirm the file is still the old version (it cannot be read) and the backup cannot be used either.
    val restoreReason = if (info.restoreAvailable) null else stringResource(if (info.cantConfirm) R.string.d17_restore_unavailable_unknown else R.string.d17_restore_unavailable_partly)
    val buttons = buildList {
        // Finish saving writes over the user's file; without an intact backup a failed copy could not be undone, so it is not offered then.
        if (info.canFinish) add(DialogButton("finish", stringResource(R.string.d17_finish), ButtonStyle.Filled, onFinish))
        add(DialogButton("save-a-copy", stringResource(R.string.d17_save_a_copy), if (info.canFinish) ButtonStyle.Tonal else ButtonStyle.Filled, onSaveACopy))
        add(DialogButton("restore", stringResource(R.string.d17_restore), ButtonStyle.Outlined, onRestore, enabled = info.restoreAvailable, reason = restoreReason))
        add(DialogButton("later", stringResource(R.string.d17_later), ButtonStyle.Text, onLater))
    }
    RecoveryDialog(title, paragraphs, buttons, onDismiss = onLater, tag = "d17")
}

/** The note of an unfinished save is damaged: the app cannot tell whether a save is waiting. Nothing was deleted; Save a copy keeps the work. */
@Composable
fun CantTellDialog(copyConfirmed: Boolean, onSaveACopy: () -> Unit, onRemove: () -> Unit, onClose: () -> Unit, readOnly: Boolean = false) {
    RecoveryDialog(
        title = stringResource(R.string.cant_tell_title),
        paragraphs = listOfNotNull(stringResource(if (readOnly) R.string.cant_tell_body_read_only else R.string.cant_tell_body), if (copyConfirmed) stringResource(R.string.cant_tell_copy_made) else null),
        buttons = buildList {
            // a read-only document cannot be copied (Save a copy is refused, §4), so "can't tell" stays until WO-11: nothing to offer but OK
            if (!readOnly) add(DialogButton("save-a-copy", stringResource(R.string.d05_save_a_copy), if (copyConfirmed) ButtonStyle.Tonal else ButtonStyle.Filled, onSaveACopy))
            // the way out: only after a copy was made and read back in this run; Remove then asks again
            if (copyConfirmed) add(DialogButton("remove", stringResource(R.string.d17_remove), ButtonStyle.Danger, onRemove))
            add(DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Text, onClose))
        },
        onDismiss = onClose,
        tag = "cant-tell",
    )
}

/** "Restore the old version of *name*? Your newer changes will be deleted." Back or a tap outside means Later (the safe default). */
@Composable
fun RestoreConfirmDialog(fileName: String, onRestore: () -> Unit, onCancel: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.d17_restore_confirm_title, fileName),
        paragraphs = listOf(stringResource(R.string.d17_restore_confirm_body)),
        buttons = listOf(
            DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
            DialogButton("restore-yes", stringResource(R.string.d17_restore_confirm_yes), ButtonStyle.Danger, onRestore),
        ),
        onDismiss = onCancel,
        tag = "restore-confirm",
    )
}

/** "Remove the unfinished save of *name*? ..." Cancel is the default. */
@Composable
fun RemoveConfirmDialog(fileName: String, heldSize: String, copyName: String, onRemove: () -> Unit, onCancel: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.d17_remove_confirm_title, fileName),
        paragraphs = listOf(stringResource(R.string.d17_remove_confirm_body, heldSize, copyName)),
        buttons = listOf(
            DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
            DialogButton("remove-yes", stringResource(R.string.d17_remove_confirm_yes), ButtonStyle.Danger, onRemove),
        ),
        onDismiss = onCancel,
        tag = "remove-confirm",
    )
}

/** Remove from "can't tell": its own words (cycle 30). The damaged note, the newer version and the backup go; the file itself may be incomplete. Cancel is the default. */
@Composable
fun CantTellRemoveConfirmDialog(fileName: String, heldSize: String, copyName: String, onRemove: () -> Unit, onCancel: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.d17_remove_confirm_title, fileName),
        paragraphs = listOf(stringResource(R.string.cant_tell_remove_confirm_body, heldSize, fileName, copyName)),
        buttons = listOf(
            DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
            DialogButton("remove-yes", stringResource(R.string.d17_remove_confirm_yes), ButtonStyle.Danger, onRemove),
        ),
        onDismiss = onCancel,
        tag = "cant-tell-remove-confirm",
    )
}

/** Which form of D-07 to show. */
enum class ChangedElsewhereForm { Normal, CantTell, Restore }

/**
 * D-07 "File changed elsewhere". The buttons are stacked with the safe choice first. In the Restore form the first is Cancel (back to D-17), then Save a
 * copy…, then Restore anyway (danger).
 */
@Composable
fun ChangedElsewhereDialog(
    form: ChangedElsewhereForm,
    fileName: String,
    onSaveACopy: () -> Unit,
    onOverwrite: () -> Unit,
    onRestoreAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    when (form) {
        ChangedElsewhereForm.Restore -> RecoveryDialog(
            title = stringResource(R.string.d07_title),
            paragraphs = listOf(stringResource(R.string.d07_restore_body, fileName), stringResource(R.string.d07_restore_copy_body)),
            buttons = listOf(
                DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
                DialogButton("save-a-copy", stringResource(R.string.d07_save_a_copy), ButtonStyle.Tonal, onSaveACopy),
                DialogButton("restore-anyway", stringResource(R.string.d07_restore_anyway), ButtonStyle.Danger, onRestoreAnyway),
            ),
            onDismiss = onCancel,
            tag = "d07-restore",
        )
        else -> RecoveryDialog(
            title = stringResource(if (form == ChangedElsewhereForm.CantTell) R.string.d07_cant_tell_title else R.string.d07_title),
            paragraphs = listOf(stringResource(R.string.d07_body)),
            buttons = listOf(
                DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
                DialogButton("save-a-copy", stringResource(R.string.d07_save_a_copy), ButtonStyle.Tonal, onSaveACopy),
                DialogButton("overwrite", stringResource(R.string.d07_overwrite), ButtonStyle.Danger, onOverwrite),
            ),
            onDismiss = onCancel,
            tag = if (form == ChangedElsewhereForm.CantTell) "d07-cant-tell" else "d07",
        )
    }
}

/** D-05: changes can't be saved into this file. For a repaired file the reason is the repaired warning. */
@Composable
fun ReadOnlyDialog(why: CopyReason, onSaveACopy: () -> Unit, onKeepEditing: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.d05_title),
        paragraphs = listOf(stringResource(if (why == CopyReason.Repaired) R.string.d05_repaired else R.string.d05_read_only)),
        buttons = listOf(
            DialogButton("save-a-copy", stringResource(R.string.d05_save_a_copy), ButtonStyle.Filled, onSaveACopy),
            DialogButton("keep-editing", stringResource(R.string.d05_keep_editing), ButtonStyle.Text, onKeepEditing),
        ),
        onDismiss = onKeepEditing,
        tag = "d05",
    )
}

/** D-11 "Discard changes" (behind SH-04) and the discard step of D-02. Cancel is the default. */
@Composable
fun DiscardDialog(onDiscard: () -> Unit, onCancel: () -> Unit, savePending: Boolean = false) {
    RecoveryDialog(
        // with a save pending a Discard drops only what was changed since it (K31): the changes inside the kept new version stay
        title = stringResource(if (savePending) R.string.d11_title_save_pending else R.string.d11_title),
        paragraphs = listOf(stringResource(R.string.d11_body)),
        buttons = listOf(
            DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Filled, onCancel),
            DialogButton("discard", stringResource(R.string.d11_discard), ButtonStyle.Danger, onDiscard),
        ),
        onDismiss = onCancel,
        tag = "d11",
    )
}

/**
 * D-03 "Recover changes" (WO-11): a fresh open found unsaved changes. **Restore** / Discard / Cancel; when the file changed elsewhere since (or the app can't tell) only **Restore as a copy** /
 * Discard / Cancel, and never a Restore over the changed file. Cancel (also Back and a tap outside) keeps the draft and opens nothing.
 */
@Composable
fun RecoverDialog(
    form: RecoverForm,
    fileName: String,
    changes: Int,
    madeAt: String,
    onRestore: () -> Unit,
    onRestoreAsCopy: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit,
) {
    val body = if (form == RecoverForm.AsCopy) stringResource(R.string.d03_body_changed, fileName) else pluralStringResource(R.plurals.d03_body, changes, changes, fileName, madeAt)
    val buttons = buildList {
        if (form == RecoverForm.Restore) add(DialogButton("restore", stringResource(R.string.d03_restore), ButtonStyle.Filled, onRestore))
        if (form == RecoverForm.AsCopy) add(DialogButton("restore-as-copy", stringResource(R.string.d03_restore_as_copy), ButtonStyle.Filled, onRestoreAsCopy))
        add(DialogButton("discard", stringResource(R.string.d03_discard), ButtonStyle.Danger, onDiscard))
        add(DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Text, onCancel))
    }
    RecoveryDialog(stringResource(R.string.d03_title), listOf(body), buttons, onDismiss = onCancel, tag = "d03")
}

/** A "save as a copy" button's picker gave the document's own file, or one another document is working in: nothing was written. */
@Composable
fun PlaceRefusedDialog(problem: CopyProblem, onOk: () -> Unit) {
    RecoveryDialog(
        stringResource(R.string.save_copy_title),
        listOf(stringResource(if (problem == CopyProblem.OwnFile) R.string.save_copy_own_file else R.string.save_copy_in_use)),
        listOf(DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Filled, onOk)),
        onDismiss = onOk,
        tag = "place-refused",
    )
}

/** D-02 "Unsaved changes" when leaving a document. Save a copy only, for a file that cannot be saved over. While a save is pending, Discard drops only the edits made after Later. */
@Composable
fun UnsavedChangesDialog(
    canSaveOver: Boolean,
    onSave: () -> Unit,
    onSaveACopy: () -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    val buttons = buildList {
        if (canSaveOver) add(DialogButton("save", stringResource(R.string.d02_save), ButtonStyle.Filled, onSave))
        add(DialogButton("save-a-copy", stringResource(R.string.d02_save_a_copy), if (canSaveOver) ButtonStyle.Tonal else ButtonStyle.Filled, onSaveACopy))
        add(DialogButton("discard", stringResource(R.string.d02_discard), ButtonStyle.Danger, onDiscard))
        add(DialogButton("keep-editing", stringResource(R.string.d02_keep_editing), ButtonStyle.Text, onKeepEditing))
    }
    RecoveryDialog(stringResource(R.string.d02_title), emptyList(), buttons, onDismiss = onKeepEditing, tag = "d02")
}

/** The message after S1: the put-back failed too. Save a copy… is the default. */
@Composable
fun S1Dialog(changes: Int, onSaveACopy: () -> Unit, onNotNow: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.s1_title),
        paragraphs = listOf(stringResource(R.string.d17_copy_started), pluralStringResource(R.plurals.s1_info, changes, changes)),
        buttons = listOf(
            DialogButton("save-a-copy", stringResource(R.string.s1_save_a_copy), ButtonStyle.Filled, onSaveACopy),
            DialogButton("not-now", stringResource(R.string.s1_not_now), ButtonStyle.Text, onNotNow),
        ),
        onDismiss = onNotNow,
        tag = "s1",
    )
}

/** "Couldn't save over this file. Your original is back exactly as it was, and your edits are kept. Use Save a copy." */
@Composable
fun PutBackDialog(onSaveACopy: () -> Unit, onClose: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.put_back_title),
        paragraphs = listOf(stringResource(R.string.put_back_body)),
        buttons = listOf(
            DialogButton("save-a-copy", stringResource(R.string.d05_save_a_copy), ButtonStyle.Filled, onSaveACopy),
            DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Text, onClose),
        ),
        onDismiss = onClose,
        tag = "put-back",
    )
}

/** Save failed: what went wrong and that the changes are safe. */
@Composable
fun SaveFailedDialog(reason: FailReason, onSaveACopy: () -> Unit, onTryAgain: () -> Unit, onClose: () -> Unit, restoreOffered: Boolean = false) {
    RecoveryDialog(
        title = stringResource(R.string.save_failed_title),
        paragraphs = listOf(stringResource(R.string.save_failed_info, longReason(reason, restoreOffered).trimEnd('.'))),
        buttons = listOf(
            DialogButton("try-again", stringResource(R.string.save_failed_try_again), ButtonStyle.Filled, onTryAgain),
            DialogButton("save-a-copy", stringResource(R.string.d05_save_a_copy), ButtonStyle.Tonal, onSaveACopy),
            DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Text, onClose),
        ),
        onDismiss = onClose,
        tag = "save-failed",
    )
}

/** The Low storage state: how much space a save needs. Reading continues; Save a copy is offered. */
@Composable
fun LowStorageDialog(neededText: String, onSaveACopy: () -> Unit, onClose: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.low_storage_title),
        paragraphs = listOf(stringResource(R.string.low_storage_body, neededText)),
        buttons = listOf(
            DialogButton("save-a-copy", stringResource(R.string.d05_save_a_copy), ButtonStyle.Filled, onSaveACopy),
            DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Text, onClose),
        ),
        onDismiss = onClose,
        tag = "low-storage",
    )
}

/** "Restore failed": both copies and the journal are kept. Save a copy… is the default, then Try again and Cancel (R3-1). */
@Composable
fun RestoreFailedDialog(onSaveACopy: () -> Unit, onTryAgain: () -> Unit, onCancel: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.restore_failed_title),
        paragraphs = listOf(stringResource(R.string.restore_failed_body), stringResource(R.string.restore_failed_info)),
        buttons = listOf(
            DialogButton("save-a-copy", stringResource(R.string.s1_save_a_copy), ButtonStyle.Filled, onSaveACopy),
            DialogButton("try-again", stringResource(R.string.restore_failed_try_again), ButtonStyle.Tonal, onTryAgain),
            DialogButton("cancel", stringResource(R.string.cancel), ButtonStyle.Text, onCancel),
        ),
        onDismiss = onCancel,
        tag = "restore-failed",
    )
}

/** Find file onto a file that already has a document with unfinished work: refused, in 04's words. OK goes back to D-17. */
@Composable
fun FindFileRefusedDialog(onOk: () -> Unit) {
    RecoveryDialog(
        title = stringResource(R.string.find_refused_title),
        paragraphs = listOf(stringResource(R.string.find_refused_body)),
        buttons = listOf(DialogButton("ok", stringResource(R.string.ok), ButtonStyle.Filled, onOk)),
        onDismiss = onOk,
        tag = "find-refused",
    )
}
