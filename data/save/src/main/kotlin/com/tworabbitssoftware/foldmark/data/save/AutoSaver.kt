// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * "Save automatically" (F-70, OD-03, WO-11): saves a few seconds after the last change, and when the user leaves the document. It is **off unless [enabled] says so** (`save_automatically`, off
 * by default), read at the moment of every attempt, so switching it off stops the very next one.
 *
 * It does no saving of its own. Every attempt is [DocumentSaver.save] with `automatic = true`, which means (INV-1, technical-approach section 5):
 * - it runs under the saver's lock, the same one a manual Save, Restore and Save a copy hold, and the session counts it as a save running ([DocumentSession.saveRunning]), so a Discard waits for it;
 * - it **never runs while a save is pending** (or its note cannot be read), and never while the document is read-only: "Save isn't available", no mark, no swap, no backup, no journal, **no retry**;
 * - editing does not wait for it, apart from the write and the switch to the saved file; the mark covers the seq the write returned together with its snapshot, never a separately read one.
 *
 * **A new automatic save never starts while one is still writing or checking** ([running]). A change that comes while one runs is not lost: it is in the journal, and its own attempt follows when
 * the quiet time after it has passed. A save that did not end in "saved" (low storage, changed elsewhere, a failure) is not repeated by a timer: the next change, or leaving, tries again.
 */
class AutoSaver(
    private val saver: DocumentSaver,
    private val session: DocumentSession,
    scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val quietMillis: Long = QUIET_MILLIS,
    private val onOutcome: (SaveOutcome) -> Unit = {},
) {
    private val running = Mutex()

    private val watching: Job = scope.launch {
        try {
            session.edits.lastSeq.collectLatest { seq ->
                if (seq <= 0L) return@collectLatest
                delay(quietMillis)
                // a save that started is never cancelled by the next change: that would leave its files to the recovery
                withContext(NonCancellable) { attempt() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // the stand-in edit layer (no ledger) cannot say; nothing to watch then
        }
    }

    /** Stops watching (the document is closed). A save that is running is not cancelled. */
    fun stop() {
        watching.cancel()
    }

    /** The user is leaving the document (Back, or the app goes to the background): one attempt now, without waiting for the quiet time. Returns what it did, or null when it did nothing. */
    suspend fun saveWhenLeaving(): SaveOutcome? = withContext(NonCancellable) { attempt(waitForARunningOne = true) }

    /** One attempt. Null when nothing was started: off, not open, read-only, nothing unsaved, or another automatic save is still running (unless [waitForARunningOne]: leaving waits for it, so the document is not closed under it). */
    private suspend fun attempt(waitForARunningOne: Boolean = false): SaveOutcome? {
        if (!enabled()) return null
        if (session.state.value !is SessionState.Open || session.readOnly.value) return null
        if (unsaved() == 0) return null
        if (waitForARunningOne) running.lock() else if (!running.tryLock()) return null // one is still writing or checking: never a second
        try {
            return saver.save(automatic = true).also(onOutcome)
        } finally {
            running.unlock()
        }
    }

    private fun unsaved(): Int = try {
        session.edits.unsavedCount.value
    } catch (_: com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet) {
        0
    }

    companion object {
        /** A few seconds after the last change (ESTIMATE). */
        const val QUIET_MILLIS = 3_000L
    }
}
