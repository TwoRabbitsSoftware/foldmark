// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import kotlinx.coroutines.delay

/**
 * The save status line and the dialog that follows from what the user did, for one document. The viewer shows this in its top bar through a slot
 * (technical-approach section 4); until that slot exists the app shell puts it above the pages.
 *
 * @param fileName the name shown in the dialogs.
 * @param copyName the name of the copy a user made, for the Remove confirmation.
 */
@Composable
fun RecoveryHost(
    controller: RecoveryController,
    fileName: String,
    modifier: Modifier = Modifier,
    /** Hide the line while there is nothing to say (the viewer's top bar will always show it, WO-4). */
    hideWhenClean: Boolean = false,
    lastCopyAddress: () -> String? = { null },
    /** SH-05 Share, drawn over the page when its controller says so (null where Share does not exist). */
    share: ShareController? = null,
    /**
     * True while a stroke is drawn (spec 04 "Reading place" and "The save status line", cycle 60 and 61): **the line does not change the page area's layout then.** A line that is not there does not come in and
     * one that is there does not go; what it says may change in place, on one line (cut) and at the height it had, and everything waits for the end of the stroke. Dialogs and sheets are not held (they float over the pages).
     */
    holdLayout: () -> Boolean = { false },
    /** Set in annotate mode (the line is then the second line of its top bar, and shown even with no changes): see [AnnotateBarLine]. */
    annotateBar: AnnotateBarLine? = null,
    /** True under 480 dp tall in annotate mode (the strips: no top bar, so **no status line** in S-03, cycle 71; it is back on Done or when the phone is upright; the dialogs are still shown). */
    hideLine: Boolean = false,
) {
    val context = LocalContext.current
    val copyName = androidx.compose.ui.res.stringResource(R.string.copy_default_name)
    val status by controller.status.collectAsState(initial = SaveStatus.NoChanges)
    val dialog by controller.dialog.collectAsState()
    val copySheet by controller.copySheet.collectAsState()
    val saveIsOff by controller.saveIsOff.collectAsState()
    val shareState by (share?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow<ShareState>(ShareState.Hidden) }).collectAsState()

    // "Saved just now" turns back into "No changes" after about a minute (04-screens)
    var due by remember { mutableStateOf(status) }
    LaunchedEffect(status) {
        due = status
        if (status is SaveStatus.SavedJustNow) {
            delay(60_000)
            due = SaveStatus.NoChanges
        }
    }
    if (!hideLine) HeldSaveStatusLine(due, holding = holdLayout(), hideWhenClean = hideWhenClean && annotateBar == null, canSave = !saveIsOff, onSave = { controller.onSave() }, onResolve = { controller.onResolve() }, modifier = modifier, bar = annotateBar)
    if (share != null) ShareSheet(shareState, onShareWithChanges = share::shareWithChanges, onShareOriginal = share::shareOriginal, onDismiss = share::dismiss)
    // the Save a copy sheet (F-71, cycle keep-a-copy)
    SaveCopySheet(copySheet, onNameChange = controller::onCopyNameChanged, onChange = controller::onCopyChange, onSave = controller::onCopySave, onCancel = controller::onCopyCancel)

    when (val d = dialog) {
        RecoveryDialogState.None -> Unit
        is RecoveryDialogState.Pending -> PendingSaveDialog(
            info = d.info,
            fileName = fileName,
            savedAt = DateFormat.getTimeFormat(context).format(d.info.backupCreatedMillis),
            heldSize = Formatter.formatShortFileSize(context, d.info.heldBytes),
            onFinish = controller::onFinishSaving,
            onSaveACopy = controller::onSaveACopy,
            onRestore = controller::onRestoreTapped,
            onLater = controller::onLater,
            onFindFile = controller::onFindFile,
            onSaveNewVersionAsCopy = controller::onSaveNewVersionAsCopy,
            onSaveOldVersionAsCopy = controller::onSaveOldVersionAsCopy,
            onClose = controller::dismiss,
            onRemove = { controller.onRemoveTapped(copyName = copyName, copyAddress = lastCopyAddress() ?: controller.lastCopyAddress ?: "") },
        )
        is RecoveryDialogState.CantTell -> CantTellDialog(
            copyConfirmed = d.copyConfirmed,
            readOnly = d.readOnly,
            onSaveACopy = controller::onSaveACopy,
            onRemove = { controller.onRemoveUnreadableTapped(copyName) },
            onClose = controller::dismiss,
        )
        is RecoveryDialogState.ConfirmRemoveUnreadable -> CantTellRemoveConfirmDialog(
            fileName = fileName,
            heldSize = Formatter.formatShortFileSize(context, d.heldBytes),
            copyName = d.copyName,
            onRemove = { controller.onRemoveUnreadableConfirmed(d.copyAddress) },
            onCancel = controller::onResolve,
        )
        is RecoveryDialogState.ConfirmRestore -> RestoreConfirmDialog(fileName, onRestore = { controller.onRestoreConfirmed() }, onCancel = controller::onLater)
        is RecoveryDialogState.ConfirmRemove -> RemoveConfirmDialog(
            fileName = fileName,
            heldSize = Formatter.formatShortFileSize(context, d.info.heldBytes),
            copyName = d.copyName,
            onRemove = { controller.onRemoveConfirmed(d.copyAddress) },
            onCancel = controller::onResolve,
        )
        is RecoveryDialogState.ChangedElsewhere -> ChangedElsewhereDialog(
            form = d.form,
            fileName = fileName,
            onSaveACopy = controller::onSaveACopy,
            onOverwrite = controller::onOverwrite,
            onRestoreAnyway = { controller.onRestoreConfirmed(overwrite = true) },
            onCancel = if (d.form == ChangedElsewhereForm.Restore) controller::backToPending else controller::dismiss,
        )
        is RecoveryDialogState.ReadOnly -> ReadOnlyDialog(d.why, onSaveACopy = controller::onSaveACopy, onKeepEditing = controller::dismiss)
        is RecoveryDialogState.ConfirmDiscard -> DiscardDialog(onDiscard = controller::onDiscardConfirmed, onCancel = controller::dismiss, savePending = d.savePending)
        RecoveryDialogState.PutBack -> PutBackDialog(onSaveACopy = controller::onSaveACopy, onClose = controller::dismiss)
        is RecoveryDialogState.S1 -> S1Dialog(d.changes, onSaveACopy = controller::onSaveACopy, onNotNow = controller::dismiss)
        RecoveryDialogState.FindFileRefused -> FindFileRefusedDialog(onOk = controller::onFindFileRefusedOk)
        is RecoveryDialogState.PlaceRefused -> PlaceRefusedDialog(d.problem, onOk = controller::onPlaceRefusedOk)
        RecoveryDialogState.RestoreFailed -> RestoreFailedDialog(
            onSaveACopy = controller::onSaveACopy,
            onTryAgain = { controller.onRestoreConfirmed() },
            onCancel = controller::onResolve,
        )
        is RecoveryDialogState.LowStorage -> LowStorageDialog(
            neededText = Formatter.formatShortFileSize(context, d.neededBytes),
            onSaveACopy = controller::onSaveACopy,
            onClose = controller::dismiss,
        )
        is RecoveryDialogState.Failed -> SaveFailedDialog(d.reason, onSaveACopy = controller::onSaveACopy, onTryAgain = { controller.onSave() }, onClose = controller::dismiss, restoreOffered = d.restoreOffered)
        is RecoveryDialogState.Recover -> RecoverDialog(
            form = d.form,
            fileName = fileName,
            changes = d.changes,
            madeAt = android.text.format.DateUtils.formatDateTime(context, d.madeMillis, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_ABBREV_MONTH),
            onRestore = controller::onRestoreChanges,
            onRestoreAsCopy = controller::onRestoreAsCopy,
            onDiscard = controller::onDiscardChanges,
            onCancel = controller::onCancelRecover,
        )
        is RecoveryDialogState.UnsavedLeaving -> UnsavedChangesDialog(
            canSaveOver = d.canSaveOver,
            onSave = { controller.onSave() },
            onSaveACopy = controller::onSaveACopy,
            onDiscard = controller::onDiscardTapped,
            onKeepEditing = controller::dismiss,
        )
    }
}

/**
 * The save status line with the stroke's hold (spec 04 "Reading place" and "The save status line", cycles 60 and 61): what is shown follows what is [due], **except that while [holding] (a stroke is drawn) the line neither
 * comes in nor goes**; what it says may change in place, **on one line (cut with an ellipsis) and at the height it had**, and everything waits for the end of the stroke. The state of the hold is a plain holder, so composing
 * writes no state object. It is a function of its own so the hold is tested alone (a Compose test: the same line, a longer text, the height unchanged).
 */
@Composable
fun HeldSaveStatusLine(
    due: SaveStatus,
    holding: Boolean,
    hideWhenClean: Boolean,
    canSave: Boolean,
    onSave: () -> Unit,
    onResolve: () -> Unit,
    modifier: Modifier = Modifier,
    bar: AnnotateBarLine? = null,
) {
    fun there(s: SaveStatus) = !(hideWhenClean && s is SaveStatus.NoChanges)
    // a plain holder, not state: nothing is written to a state object while composing (the reviewer's NIT-3 of page-still); the line follows what is due again as soon as the stroke ends, which recomposes
    val held = remember { HeldStatus(due) }
    if (!holding || there(held.value) == there(due)) held.value = due
    val shown = held.value
    var lineHeightPx by remember { mutableIntStateOf(0) }
    if (there(shown)) {
        Column(modifier) {
            // pinned to the height it had when the stroke began (what would need more room is clipped until the stroke ends)
            val pin = if (holding && lineHeightPx > 0) Modifier.height(with(LocalDensity.current) { lineHeightPx.toDp() }).clipToBounds() else Modifier
            Box(pin.testTag(RecoveryTags.STATUS_LINE).onSizeChanged { if (!holding) lineHeightPx = it.height }) {
                SaveStatusLine(status = shown, onSave = onSave, onResolve = onResolve, canSave = canSave, oneLine = holding, bar = bar)
            }
        }
    }
}
/** What [RecoveryHost] shows now: kept while a stroke is drawn, followed again after it. Plain, so that composing never writes a state object. */
private class HeldStatus(var value: SaveStatus)
