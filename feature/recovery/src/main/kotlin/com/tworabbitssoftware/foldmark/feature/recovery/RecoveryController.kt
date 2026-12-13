// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.data.files.DownloadsStore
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
    /** D-11. [savePending]: a save is pending, so a Discard drops only the changes made since it (K31). */
    data class ConfirmDiscard(val savePending: Boolean = false) : RecoveryDialogState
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

    /** A "save as a copy" button's picker gave a file that must not be written over: nothing was written, and OK goes [back] to what was asked. */
    data class PlaceRefused(val problem: CopyProblem, val back: RecoveryDialogState) : RecoveryDialogState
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
    /**
     * What the Save a copy sheet shows (F-71, cycle keep-a-copy): the name, the type and whether the copy becomes the open document. Null (a test's controller): Save a copy asks the system picker at once, as it did.
     * Read off the main thread.
     */
    private val copyPlan: (suspend () -> CopyPlan)? = null,
    /** The system "Save as" picker for **Change**, told the name and the type to offer; the address of the new file, or null (cancelled). Null: [pickCopyTarget] is used. */
    private val pickCopyPlace: (suspend (name: String, mimeType: String) -> String?)? = null,
    /** Why a copy must not be written to the picked place (the document's own file, or another document's unfinished work), or null when it may. */
    private val copyPlaceProblem: suspend (address: String) -> CopyProblem? = { null },
    /** Downloads, through the media store: where the sheet's Save writes. Null: the sheet has no Downloads (a test's controller) and Save is the picker's. */
    private val downloads: DownloadsStore? = null,
    /** A copy was written and read back: the app opens it as the document, puts it in the original's place in Recent files, and says "Saved to Downloads as *name*". */
    private val onCopySaved: suspend (SavedCopy) -> Unit = {},
) {
    private val dialogFlow = MutableStateFlow<RecoveryDialogState>(RecoveryDialogState.None)
    val dialog: StateFlow<RecoveryDialogState> = dialogFlow.asStateFlow()

    private val sheetFlow = MutableStateFlow<CopySheet>(CopySheet.Hidden)

    /** The Save a copy sheet (F-71); hidden unless Save a copy was tapped. */
    val copySheet: StateFlow<CopySheet> = sheetFlow.asStateFlow()

    /** The dialog Save a copy was tapped from; it comes back when the sheet is cancelled (D-02's question stays asked, D-17 stays reachable). */
    private var dialogBeforeSheet: RecoveryDialogState = RecoveryDialogState.None
    @Volatile private var copying = false

    /** The save status line. */
    val status: Flow<SaveStatus> get() = saver.status

    /** True while a save was left unfinished (D-17's note exists and no save is running, K32): the Discard changes row and D-11 say so. */
    val savePending: Flow<Boolean> get() = saver.savePending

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

    /**
     * Save a copy…, from any dialog, the Document menu or the keep line: **opens the Save a copy sheet** (the name, "Saves to Downloads" with Change, Save, Cancel). Writes the new file only, deletes nothing.
     * Without a [copyPlan] (a test's controller) it asks the system picker at once, as it did.
     */
    fun onSaveACopy() {
        val plan = copyPlan
        if (plan == null) {
            scope.launch {
                val target = pickCopyTarget() ?: return@launch
                val outcome = saver.saveACopy(target)
                if (outcome == SaveOutcome.CopySaved) lastCopyAddress = target
                handle(outcome)
                // in "can't tell" the dialog comes back, now with Remove
                if (outcome == SaveOutcome.CopySaved && saver.journalUnreadable()) onResolve()
            }
            return
        }
        if (copying || sheetFlow.value is CopySheet.Open) return
        scope.launch {
            val now = plan()
            dialogBeforeSheet = dialogFlow.value
            show(RecoveryDialogState.None) // D-05 and the other dialogs give way to the sheet; Cancel brings the dialog back
            sheetFlow.value = CopySheet.Open(now, now.fileName)
        }
    }

    /** The name field of the sheet changed. */
    fun onCopyNameChanged(name: String) {
        val now = sheetFlow.value as? CopySheet.Open ?: return
        if (now.saving) return
        sheetFlow.value = now.copy(name = name, problem = null)
    }

    /** Cancel (also Back and a tap outside the sheet): nothing is written, and the dialog it came from comes back. Not while a copy is being written. */
    fun onCopyCancel() {
        if (sheetFlow.value !is CopySheet.Open || copying) return
        sheetFlow.value = CopySheet.Hidden
        show(dialogBeforeSheet)
        dialogBeforeSheet = RecoveryDialogState.None
    }

    /** Save: the copy goes to Downloads under the name in the field. */
    fun onCopySave() {
        val now = sheetFlow.value as? CopySheet.Open ?: return
        if (copying) return
        val store = downloads
        if (store == null) {
            onCopyChange() // a controller with no Downloads: the picker is the place
            return
        }
        scope.launch { performCopy(now, place = null, store = store) }
    }

    /**
     * Change: the system save picker (X-02). When it gives a place the copy is written there at once (the person has just chosen the place and the name); when it is cancelled nothing happens and the sheet stays.
     */
    fun onCopyChange() {
        val now = sheetFlow.value as? CopySheet.Open ?: return
        if (copying) return
        scope.launch {
            val asked = DownloadsStore.cleanName(now.name, now.plan.fileName)
            val picked = if (pickCopyPlace != null) pickCopyPlace.invoke(asked, now.plan.mimeType) else pickCopyTarget()
            if (picked == null) return@launch // cancelled: nothing is written and the sheet stays
            // the system picker lets a person confirm overwriting: the document's own file and another document's unfinished work are refused before a byte is written
            val problem = copyPlaceProblem(picked)
            if (problem != null) {
                (sheetFlow.value as? CopySheet.Open)?.let { sheetFlow.value = it.copy(saving = false, problem = problem) }
                return@launch
            }
            performCopy(sheetFlow.value as? CopySheet.Open ?: return@launch, place = picked, store = null)
        }
    }

    /**
     * Writes the copy and reads it back ([DocumentSaver.saveACopy]). [place] null: a new file in Downloads named as the field says, pending until it is read back, deleted again when it fails. On success the sheet goes and
     * [onCopySaved] hands the copy to the app; on a failure the sheet stays with its problem, and **the open document is as it was**.
     */
    private suspend fun performCopy(sheet: CopySheet.Open, place: String?, store: DownloadsStore?) {
        if (copying) return
        copying = true
        sheetFlow.value = sheet.copy(saving = true, problem = null)
        try {
            val askedName = DownloadsStore.cleanName(sheet.name, sheet.plan.fileName)
            val address: String = place ?: try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store!!.create(askedName, sheet.plan.mimeType) }
            } catch (e: java.io.IOException) {
                sheetFlow.value = sheet.copy(saving = false, problem = CopyProblem.CantWrite)
                return
            }
            val outcome = saver.saveACopy(address, mayBecomeTheFile = sheet.plan.becomesOpenDocument)
            if (outcome != SaveOutcome.CopySaved) {
                if (place == null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store!!.discard(address) }
                sheetFlow.value = sheet.copy(saving = false, problem = problemOf(outcome))
                return
            }
            var shown = askedName
            if (place == null) {
                try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        store!!.publish(address)
                        shown = store.nameOf(address) ?: askedName
                    }
                } catch (e: java.io.IOException) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store!!.discard(address) }
                    sheetFlow.value = sheet.copy(saving = false, problem = CopyProblem.CantWrite)
                    return
                }
            } else {
                shown = nameOfCopy(address)?.trim('“', '”') ?: askedName
            }
            lastCopyAddress = address
            sheetFlow.value = CopySheet.Hidden
            dialogBeforeSheet = RecoveryDialogState.None
            val stays = saver.hasLeftoverJournal() // a pending save (or one that can't be read): the copy is written and the original stays open (INV-1)
            if (saver.journalUnreadable()) onResolve()
            onCopySaved(SavedCopy(address, shown, inDownloads = place == null, becomesOpenDocument = sheet.plan.becomesOpenDocument && !stays))
        } finally {
            copying = false
        }
    }

    private fun problemOf(outcome: SaveOutcome): CopyProblem = when (outcome) {
        is SaveOutcome.LowStorage -> CopyProblem.NoSpace
        is SaveOutcome.Failed -> if (outcome.reason == FailReason.NoSpace) CopyProblem.NoSpace else CopyProblem.CantWrite
        else -> CopyProblem.CantWrite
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

    /** True when the place a "save as a copy" button picked must not be written to: the reason is shown, over the dialog it was picked from, and nothing is written. */
    private suspend fun refused(target: String): Boolean {
        val problem = copyPlaceProblem(target) ?: return false
        show(RecoveryDialogState.PlaceRefused(problem, back = dialogFlow.value))
        return true
    }

    fun onPlaceRefusedOk() {
        (dialogFlow.value as? RecoveryDialogState.PlaceRefused)?.let { show(it.back) }
    }

    fun onSaveNewVersionAsCopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch
            if (refused(target)) return@launch
            val outcome = saver.saveNewVersionAsCopy(target)
            if (outcome == SaveOutcome.CopySaved) lastCopyAddress = target
            handle(outcome)
            if (outcome == SaveOutcome.CopySaved) onResolve()
        }
    }

    fun onSaveOldVersionAsCopy() {
        scope.launch {
            val target = pickCopyTarget() ?: return@launch
            if (refused(target)) return@launch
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
            if (refused(target)) return@launch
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
    fun onDiscardTapped() = show(RecoveryDialogState.ConfirmDiscard(savePending = saver.unfinishedSave()))

    fun onDiscardConfirmed() {
        scope.launch {
            show(if (saver.discardChanges()) RecoveryDialogState.None else RecoveryDialogState.Failed(FailReason.Unknown))
        }
    }

    /** Leaving a document with unsaved changes (D-02). */
    fun onLeaving(canSaveOver: Boolean) = show(RecoveryDialogState.UnsavedLeaving(canSaveOver))
}
