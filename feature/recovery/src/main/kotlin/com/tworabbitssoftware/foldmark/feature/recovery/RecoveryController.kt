// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.data.save.CopyReason
import com.tworabbitssoftware.foldmark.data.save.DocumentSaver
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.PendingInfo
import com.tworabbitssoftware.foldmark.data.save.RestoreOutcome
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Which dialog, if any, the recovery screens show now. */
sealed interface RecoveryDialogState {
    data object None : RecoveryDialogState

    /** D-17. */
    data class Pending(val info: PendingInfo) : RecoveryDialogState
    data class ConfirmRestore(val info: PendingInfo) : RecoveryDialogState
    data class ConfirmRemove(val info: PendingInfo, val copyName: String, val copyAddress: String) : RecoveryDialogState

    /** D-07. [fromRestore] is its Restore form; [fromFinish] says Overwrite continues Finish saving. */
    data class ChangedElsewhere(val form: ChangedElsewhereForm) : RecoveryDialogState

    /** D-05. */
    data class ReadOnly(val why: CopyReason) : RecoveryDialogState
    data object ConfirmDiscard : RecoveryDialogState
    data object PutBack : RecoveryDialogState
    data class S1(val changes: Int) : RecoveryDialogState

    /** Find file onto a file that already has a document with unfinished work (cycle 38, F-03 "One document per file"): refused, nothing moved. */
    data object FindFileRefused : RecoveryDialogState
    data object RestoreFailed : RecoveryDialogState

    /** The note of an unfinished save cannot be read: the app cannot tell whether one is pending. Nothing was deleted or started. */
    data class CantTell(val copyConfirmed: Boolean, val readOnly: Boolean = false) : RecoveryDialogState

    /** Remove, after a copy was made and read back: asks first. */
    data class ConfirmRemoveUnreadable(val copyName: String, val copyAddress: String, val heldBytes: Long) : RecoveryDialogState
    data class LowStorage(val neededBytes: Long) : RecoveryDialogState
    /** [restoreOffered]: Restore the old version is offered too (the backup-missing sentence then says so). */
    data class Failed(val reason: FailReason, val restoreOffered: Boolean = false) : RecoveryDialogState

    /** D-02 on leaving a document. */
    data class UnsavedLeaving(val canSaveOver: Boolean) : RecoveryDialogState

    /**
     * D-03 "Recover changes" (WO-11): a fresh open found [changes] unsaved changes in its journal, made at [madeMillis]. [form] is its Restore form, or its changed form
     * (Restore as a copy only) when the file changed elsewhere since or the app cannot tell. Never for a pending save: D-17 is.
     */
    data class Recover(val changes: Int, val madeMillis: Long, val form: RecoverForm) : RecoveryDialogState
}

/** The two forms of D-03: Restore over the document, or (the file changed elsewhere, or the app cannot tell) only Restore as a copy. */
enum class RecoverForm { Restore, AsCopy }

/** What Find file did (D-17): the place changed, nothing changed (cancelled, or the new place cannot be read), or it was refused for cycle 38's reason. */
enum class FindFileOutcome { Moved, NotMoved, Refused }

/**
 * The logic behind the save screens: what a tap does and which dialog follows (technical-approach section 5, the F-70 flows). It holds no Android view
 * state, so the same logic is tested without a screen. Every action runs in [scope] and ends in a [RecoveryDialogState].
 *
 * @param pickCopyTarget the system "Save as" picker; returns the address of the new file, or null if the user cancelled.
 * @param findFile the system picker for "Find file"; returns once the file is found and the app knows its new address ([FindFileOutcome.Moved]), or why not.
 * @param copyDisplayName the name the provider gives the copy the user made (at the address), or null when it cannot say. The Remove confirmations name the copy by it
 *   (04 D-17: "Your newer version is safe in *copy name*"); only without a name do they say "the copy". It may read the provider, so it runs off the main thread.
 */
class RecoveryController(
    private val saver: DocumentSaver,
    private val session: DocumentSession,
    private val scope: CoroutineScope,
    private val pickCopyTarget: suspend () -> String?,
    private val findFile: suspend () -> FindFileOutcome,
    private val copyDisplayName: suspend (String) -> String? = { null },
    /** D-03's Cancel: the document is closed and Home is shown; the draft is kept exactly as it was. */
    private val closeDocument: () -> Unit = {},
    /**
     * D-03's Discard in the changed form (F-72, 04 D-03): once the draft is discarded, the document is opened again from the user's file AS IT IS NOW, with a fresh working copy, so the other
     * app's version shows (the old working copy is the version the draft was made on). Not called in the Restore form: there the file is the same one.
     */
    private val reopenFromFile: () -> Unit = {},
) {
    private val dialogFlow = MutableStateFlow<RecoveryDialogState>(RecoveryDialogState.None)
    val dialog: StateFlow<RecoveryDialogState> = dialogFlow.asStateFlow()

    /** The save status line. */
    val status: Flow<SaveStatus> get() = saver.status

    /** True while the document is read-only: Save is off (the button is gone and nothing is said). */
    val saveIsOff: StateFlow<Boolean> get() = session.readOnly

    private fun show(state: RecoveryDialogState) {
        dialogFlow.value = state
    }

    fun dismiss() = show(RecoveryDialogState.None)

    // ---------------------------------------------------------------- Save

    /** The tap on Save. */
    fun onSave(overwrite: Boolean = false) {
        scope.launch { handle(saver.save(overwrite), overwrite) }
    }

    private suspend fun handle(outcome: SaveOutcome, overwrite: Boolean = false) {
        show(
            when (outcome) {
                SaveOutcome.Saved, SaveOutcome.SavedKeptOldBase, SaveOutcome.CopySaved -> RecoveryDialogState.None
                is SaveOutcome.NeedsSaveACopy -> RecoveryDialogState.ReadOnly(outcome.why)
                is SaveOutcome.LowStorage -> RecoveryDialogState.LowStorage(outcome.neededBytes)
                is SaveOutcome.ChangedElsewhere ->
                    RecoveryDialogState.ChangedElsewhere(if (outcome.canTell) ChangedElsewhereForm.Normal else ChangedElsewhereForm.CantTell)
                SaveOutcome.PutBack -> RecoveryDialogState.PutBack
                SaveOutcome.S1 -> RecoveryDialogState.S1(unsavedCount())
                is SaveOutcome.Failed -> RecoveryDialogState.Failed(
                    outcome.reason,
                    restoreOffered = outcome.reason == FailReason.BackupMissing && saver.inspectPending()?.let { it.restoreAvailable && !it.readOnly } == true,
                )
                SaveOutcome.CopyFailed -> RecoveryDialogState.Failed(FailReason.InputOutput)
                SaveOutcome.SaveIsOff -> RecoveryDialogState.None // Save is off: no message, the Save action is gone
            },
        )
    }

    private fun unsavedCount(): Int = try {
        session.edits.unsavedCount.value
    } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) {
        0
    }

    /** D-07 Overwrite: continue the save over the other app's version. */
    fun onOverwrite() = onSave(overwrite = true)

    /** The address of the last copy the user made and the app confirmed (what "Remove" checks), or null. */
    @Volatile var lastCopyAddress: String? = null
        private set

    /** Save a copy…, from any dialog: asks where, writes the new file only, deletes nothing. */
    fun onSaveACopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch
            val outcome = saver.saveACopy(target)
            if (outcome == SaveOutcome.CopySaved) lastCopyAddress = target
            handle(outcome)
            // in "can't tell" the dialog comes back, now with Remove
            if (outcome == SaveOutcome.CopySaved && saver.journalUnreadable()) onResolve()
        }
    }

    // ---------------------------------------------------------------- D-17

    /** Resolve (the lasting hint) and the open of a file with an unfinished save. */
    fun onResolve() {
        scope.launch {
            val info = saver.inspectPending()
            show(
                when {
                    info != null -> RecoveryDialogState.Pending(info)
                    // read-only: no copy can be made of a document that is read-only (§4), so no confirmed copy and no Remove: "can't tell" stays until WO-11
                    saver.journalUnreadable() -> RecoveryDialogState.CantTell(saver.hasConfirmedCopy && !session.readOnly.value, readOnly = session.readOnlyReason.value == ReadOnlyReason.HeldBack)
                    else -> RecoveryDialogState.None
                },
            )
        }
    }

    /** Finish saving: the same checks as Save, so D-07 appears first when needed. */
    fun onFinishSaving() = onSave()

    fun onLater() {
        scope.launch {
            show(if (saver.later()) RecoveryDialogState.None else RecoveryDialogState.Failed(FailReason.Unknown))
        }
    }

    fun onRestoreTapped() {
        val d = dialogFlow.value
        if (d is RecoveryDialogState.Pending) show(RecoveryDialogState.ConfirmRestore(d.info))
    }

    /** Back or a tap outside the confirmation means Later (the safe default). */
    fun onRestoreConfirmed(overwrite: Boolean = false) {
        scope.launch {
            when (val r = saver.restoreOldVersion(overwrite)) {
                RestoreOutcome.Restored -> show(RecoveryDialogState.None)
                RestoreOutcome.Failed -> show(RecoveryDialogState.RestoreFailed)
                RestoreOutcome.Unavailable -> onResolve()
                is RestoreOutcome.ChangedElsewhere -> show(RecoveryDialogState.ChangedElsewhere(ChangedElsewhereForm.Restore))
                RestoreOutcome.NotAvailable -> onResolve()
                RestoreOutcome.SaveIsOff -> show(RecoveryDialogState.None)
            }
        }
    }

    /** D-07's Restore form, Cancel: back to D-17. */
    fun backToPending() = onResolve()

    // ---------------------------------------------------------------- "Not available"

    /** [findFile] picks the file and tells the pending save its new place. D-17 shows again when the place changed; a refusal says why and changes nothing. */
    fun onFindFile() {
        scope.launch {
            when (findFile()) {
                FindFileOutcome.Moved -> onResolve()
                FindFileOutcome.Refused -> show(RecoveryDialogState.FindFileRefused)
                FindFileOutcome.NotMoved -> Unit
            }
        }
    }

    /** OK on the refusal: back to D-17, where Find file and the other choices are still offered. */
    fun onFindFileRefusedOk() = onResolve()

    fun onSaveNewVersionAsCopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch
            val outcome = saver.saveNewVersionAsCopy(target)
            if (outcome == SaveOutcome.CopySaved) lastCopyAddress = target
            handle(outcome)
            if (outcome == SaveOutcome.CopySaved) onResolve()
        }
    }

    fun onSaveOldVersionAsCopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch
            val outcome = saver.saveOldVersionAsCopy(target)
            handle(outcome)
            if (outcome == SaveOutcome.CopySaved) onResolve()
        }
    }

    /** Remove asks first; only after the user confirms are the kept new version, the backup and the journal deleted. */
    fun onRemoveTapped(copyName: String, copyAddress: String) {
        val d = dialogFlow.value
        if (d !is RecoveryDialogState.Pending) return
        scope.launch {
            // the name the user can recognise: the copy's own, as its provider says it; only without one, [copyName] ("the copy")
            val shown = nameOfCopy(copyAddress) ?: copyName
            if (dialogFlow.value === d) show(RecoveryDialogState.ConfirmRemove(d.info, shown, copyAddress))
        }
    }

    /** The copy's own name in quotes, or null when its provider gives none. */
    private suspend fun nameOfCopy(address: String): String? =
        if (address.isEmpty()) null else try { copyDisplayName(address)?.takeIf { it.isNotBlank() }?.let { "“$it”" } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    /** "Can't tell" has a way out once a copy was made and read back: Remove asks first (the same care as for "Not available"). */
    fun onRemoveUnreadableTapped(copyName: String) {
        val address = lastCopyAddress ?: return
        scope.launch { show(RecoveryDialogState.ConfirmRemoveUnreadable(nameOfCopy(address) ?: copyName, address, saver.unreadableHeldBytes())) }
    }

    fun onRemoveUnreadableConfirmed(copyAddress: String) {
        scope.launch {
            if (saver.removeUnreadableSave(copyAddress, userConfirmed = true)) show(RecoveryDialogState.None) else onResolve()
        }
    }

    fun onRemoveConfirmed(copyAddress: String) {
        scope.launch {
            // nothing is removed unless the copy reads back as the kept new version now; if it does not, D-17 is shown again
            if (saver.removeUnfinished(copyAddress, userConfirmed = true)) show(RecoveryDialogState.None) else onResolve()
        }
    }

    // ---------------------------------------------------------------- D-03 Recover changes (WO-11)

    /** A fresh open is holding [changes] unsaved changes for the answer (technical-approach section 4, "Replay at open is opt-in"). Shows D-03. */
    fun onRecoverAsked(changes: Int, madeMillis: Long, fileChanged: Boolean) {
        show(RecoveryDialogState.Recover(changes, madeMillis, if (fileChanged) RecoverForm.AsCopy else RecoverForm.Restore))
    }

    /** D-03's Restore: the held changes are put into the document, then editing starts. */
    fun onRestoreChanges() {
        scope.launch {
            show(RecoveryDialogState.None)
            session.restoreHeld()
            saver.refreshPending()
        }
    }

    /**
     * D-03's Restore as a copy (the file changed elsewhere, or the app cannot tell): asks where, restores the held changes into the document, and writes the document as a NEW file only
     * (the changed file is never written). The changes stay in the draft until the user decides about them; nothing is deleted.
     */
    fun onRestoreAsCopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch // cancelled: D-03 stays
            show(RecoveryDialogState.None)
            session.restoreHeld()
            val outcome = saver.saveACopy(target)
            if (outcome == SaveOutcome.CopySaved) lastCopyAddress = target
            handle(outcome)
            saver.refreshPending()
        }
    }

    /**
     * D-03's Discard: drops the held draft (the entries after the later of the marks), then editing starts. **Only the draft, and never while a save is pending** (D-03 is not shown for one;
     * this checks again): then it is D-17 that is shown, and nothing is deleted.
     */
    fun onDiscardChanges() {
        // the form D-03 was shown in, read now: the changed form (the file changed elsewhere, or the app cannot tell) reopens the document from the file after the discard
        val changedForm = (dialog.value as? RecoveryDialogState.Recover)?.form == RecoverForm.AsCopy
        scope.launch {
            if (saver.hasLeftoverJournal()) {
                onResolve()
                return@launch
            }
            if (saver.discardChanges()) {
                show(RecoveryDialogState.None)
                if (changedForm) reopenFromFile()
            } else {
                show(RecoveryDialogState.Failed(FailReason.Unknown))
            }
        }
    }

    /** D-03's Cancel (also Back and a tap outside): the draft is kept and nothing is opened. */
    fun onCancelRecover() {
        show(RecoveryDialogState.None)
        closeDocument()
    }

    // ---------------------------------------------------------------- Discard and leaving

    /** SH-04's Discard changes: asks first. Cancel is the default and deletes nothing. */
    fun onDiscardTapped() = show(RecoveryDialogState.ConfirmDiscard)

    fun onDiscardConfirmed() {
        scope.launch {
            show(if (saver.discardChanges()) RecoveryDialogState.None else RecoveryDialogState.Failed(FailReason.Unknown))
        }
    }

    /** Leaving a document with unsaved changes (D-02). */
    fun onLeaving(canSaveOver: Boolean) = show(RecoveryDialogState.UnsavedLeaving(canSaveOver))
}
