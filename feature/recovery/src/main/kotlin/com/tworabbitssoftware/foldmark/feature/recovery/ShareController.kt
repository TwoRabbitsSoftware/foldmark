// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.data.save.DocumentSaver
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.data.save.ShareCopyOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** What Share needs to know and to make for one open document: the temporary copies themselves come from the saver (see [asShareSource]). */
interface ShareSource {
    /** What "Share original" would send now (the last saved file, the old version of a pending save, or nothing). */
    suspend fun originalShare(): OriginalShare

    /** The number of unsaved changes now. */
    fun unsavedChanges(): Int

    /** False for a read-only document: it has no version of its own to send, only its original. */
    fun canShareChanges(): Boolean

    suspend fun withChanges(target: File): ShareCopyOutcome

    suspend fun original(target: File): ShareCopyOutcome
}

/** The saver of an open document as a [ShareSource]. */
fun DocumentSaver.asShareSource(session: DocumentSession): ShareSource = object : ShareSource {
    override suspend fun originalShare() = this@asShareSource.originalShare()

    override fun unsavedChanges(): Int = try {
        session.edits.unsavedCount.value
    } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) {
        0
    }

    override fun canShareChanges(): Boolean = !session.readOnly.value

    override suspend fun withChanges(target: File) = shareWithChanges(target)

    override suspend fun original(target: File) = shareOriginal(target)
}

/** Which part of SH-05 shows now. */
sealed interface ShareState {
    data object Hidden : ShareState

    /**
     * SH-05 with its choices. [pending] is a save that did not finish: then "Share original" is [OriginalShare.OldVersion] ("Share the old version") or
     * [OriginalShare.Unavailable] (shown unavailable, with its reason).
     */
    data class Choosing(
        val fileName: String,
        val changes: Int,
        val original: OriginalShare,
        val canShareChanges: Boolean,
    ) : ShareState {
        val pending: Boolean get() = original != OriginalShare.LastSaved
    }

    /** "Preparing file": a copy is being made; the sheet stays until the share sheet of Android opens. */
    data object Preparing : ShareState

    /** "Could not prepare the file", with the reason. [reason] is null for the two "unavailable" answers, which have their own words. */
    data class Failed(val reason: FailReason?, val oldVersionUnavailable: Boolean = false) : ShareState
}

/**
 * The logic of SH-05 and of the Share row of SH-04 (F-73, INV-1): what is offered, which temporary copy is made, and when Android's share sheet opens.
 * With no unsaved changes and no pending save the share sheet opens directly, with the file as it was last saved.
 *
 * **It never hands out the file at its place** (the temporary copies come from [ShareSource], which reads a pending save's backup, never the file) and it
 * never removes anything: the temporary copies are swept by their own folder (about a day, F-73).
 *
 * @param fileName the name of the file, for the title and for the copy's name; read off the main thread.
 * @param newTarget a new, empty path for one temporary copy (named after the file).
 * @param launch opens Android's share sheet for the finished copy.
 */
class ShareController(
    private val source: ShareSource,
    private val scope: CoroutineScope,
    private val fileName: suspend () -> String,
    private val newTarget: suspend (String) -> File,
    private val launch: (File, String) -> Unit,
) {
    private val stateFlow = MutableStateFlow<ShareState>(ShareState.Hidden)
    val state: StateFlow<ShareState> = stateFlow.asStateFlow()

    @Volatile private var busy = false

    /** The tap on Share (SH-04's row, or Share in S-02). */
    fun open() {
        if (busy) return
        busy = true
        stateFlow.value = ShareState.Preparing
        scope.launch {
            try {
                val original = source.originalShare()
                val changes = source.unsavedChanges()
                val name = fileName()
                val canShareChanges = source.canShareChanges()
                if (original == OriginalShare.LastSaved && changes == 0) {
                    busy = false
                    prepareAndLaunch { source.original(it) } // no changes, nothing pending: the share sheet opens directly
                } else {
                    stateFlow.value = ShareState.Choosing(name, changes, original, canShareChanges)
                    busy = false
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                busy = false
                throw e
            } catch (_: Exception) {
                busy = false
                stateFlow.value = ShareState.Failed(FailReason.Unknown)
            }
        }
    }

    fun shareWithChanges() {
        val now = stateFlow.value as? ShareState.Choosing ?: return
        if (!now.canShareChanges) return
        prepareAndLaunch { source.withChanges(it) }
    }

    /** "Share original", or "Share the old version" while a save is pending. Does nothing when that is unavailable. */
    fun shareOriginal() {
        val now = stateFlow.value as? ShareState.Choosing ?: return
        if (now.original == OriginalShare.Unavailable) return
        prepareAndLaunch { source.original(it) }
    }

    /** Close (the X, Back, a tap outside). A copy that is being prepared continues: the sheet stays until Android's share sheet opens. */
    fun dismiss() {
        if (stateFlow.value is ShareState.Preparing) return
        stateFlow.value = ShareState.Hidden
    }

    private fun prepareAndLaunch(prepare: suspend (File) -> ShareCopyOutcome) {
        if (busy) return
        busy = true
        stateFlow.value = ShareState.Preparing
        scope.launch {
            try {
                val name = fileName()
                val target = newTarget(name)
                when (val outcome = prepare(target)) {
                    ShareCopyOutcome.Ready -> {
                        launch(target, name)
                        stateFlow.value = ShareState.Hidden
                    }
                    ShareCopyOutcome.OldVersionUnavailable -> stateFlow.value = ShareState.Failed(null, oldVersionUnavailable = true)
                    ShareCopyOutcome.ChangesUnavailable -> stateFlow.value = ShareState.Failed(null)
                    is ShareCopyOutcome.Failed -> stateFlow.value = ShareState.Failed(outcome.reason)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                stateFlow.value = ShareState.Failed(FailReason.Unknown)
            } finally {
                busy = false
            }
        }
    }
}
