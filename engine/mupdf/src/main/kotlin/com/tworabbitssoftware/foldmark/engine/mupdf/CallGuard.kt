// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** How long each kind of engine call may take (technical-approach section 4). All are ESTIMATES, to be tuned on real phones. */
data class Deadlines(
    val tileMillis: Long = TILE_MILLIS,
    val openMillis: Long = OPEN_MILLIS,
    val quickMillis: Long = QUICK_MILLIS,
    val writeBaseMillis: Long = WRITE_BASE_MILLIS,
    val writeMillisPerMegabyte: Long = WRITE_MILLIS_PER_MEGABYTE,
    /** How long a cancelled call (a render, an open) may take to stop before the engine counts as hung and is killed. */
    val cancelWaitMillis: Long = CANCEL_WAIT_MILLIS,
) {
    /** The deadline of a write of a file of [sizeBytes]: a base plus a share per megabyte (the numbers are WO-3's measurement-based ESTIMATE, see [WRITE_BASE_MILLIS]). */
    fun forWrite(sizeBytes: Long): Long = writeBaseMillis + writeMillisPerMegabyte * (sizeBytes / BYTES_PER_MEGABYTE)

    companion object {
        const val TILE_MILLIS = 10_000L
        const val OPEN_MILLIS = 30_000L
        const val QUICK_MILLIS = 10_000L
        /**
         * ESTIMATE, set in WO-3 from one measurement: on the x86_64 emulator a 99.9 MB, 1,000-page file took 1.0 to 1.2 s for an incremental write (copy of
         * the old bytes, append, checksum, prefix check, reopen with a second Document) and 0.4 to 0.5 s for a full rewrite (three runs). That is about
         * 85 MB/s. A phone with slow storage is taken as 20 times slower (about 4 MB/s, 25 s for 100 MB); the deadline is 30 s plus 0.5 s per megabyte,
         * so 80 s for that file, about three times the slow-phone estimate. It must be measured again on a real phone (OD-21).
         */
        const val WRITE_BASE_MILLIS = 30_000L
        const val WRITE_MILLIS_PER_MEGABYTE = 500L
        const val CANCEL_WAIT_MILLIS = 2_000L
        private const val BYTES_PER_MEGABYTE = 1024L * 1024L
    }
}

/** A call passed its deadline. The caller kills the engine process and treats it as a death. */
internal class DeadlinePassed(val deadlineMillis: Long) : RuntimeException("An engine call took longer than $deadlineMillis ms")

/**
 * Runs the engine calls one at a time, each with a deadline.
 *
 * - **The deadline starts when the call starts running**, that is after it got the lock, never while it waits behind another call. So a tile
 *   queued behind a long write does not "time out" and nobody kills the engine in the middle of the save.
 * - A call that passes its deadline: [call]'s `onDeadline` runs (the engine process is killed), the work is abandoned and [DeadlinePassed] is thrown.
 * - A call whose caller is cancelled: `onCancel` runs (it aborts a render), the guard waits for the work to end (so the next call does not
 *   overlap it), and the cancellation continues. If the work does not end within `cancelWaitMillis` (by default its deadline) either, `onDeadline`
 *   runs. A caller that is cancelled because the document is being closed must not wait for a hung engine for a whole deadline, so the calls
 *   that cannot be aborted pass a short wait.
 *
 * The work is blocking (a binder call); it runs on [workContext] so a stuck call does not hold the caller. Cancelling the caller never
 * leaves the lock held.
 *
 * **A call runs on [workContext], not on the caller's dispatcher** (the reviewer's trace rq-2bb98b64865c): the lock, both waits (the deadline
 * and `cancelWaitMillis`), `onDeadline` and `onCancel`. In the app [workContext] is `Dispatchers.IO`, so **the deadline is real time,
 * whatever the caller's dispatcher**: a caller on a clock that nobody moves forward (a screen's effect under the v2 Compose test rule) still
 * has its stuck call killed, and a caller on a clock that skips ahead (`runTest`) does not kill a healthy call early. **The lock is let go in
 * real time too** (the reviewer's MIN-1 in rq-6562e199fa7e): when a call ends or is killed, the next call (the reload after the kill) runs at
 * once, and only the frozen caller's own result waits for its clock. A test that wants virtual time gives the guard a test dispatcher as
 * [workContext].
 */
internal class CallGuard(private val scope: CoroutineScope, private val workContext: CoroutineContext) {
    private val lock = Mutex()

    /** Runs [work] when it is its turn. `onDeadline` kills the engine; `onCancel` asks the engine to stop what [work] is doing. */
    suspend fun <T> call(
        deadlineMillis: Long,
        onDeadline: () -> Unit,
        onCancel: () -> Unit = {},
        cancelWaitMillis: Long = deadlineMillis,
        work: suspend () -> T,
    ): T = withContext(workContext) {
        // the lock, the clock and the kill are the guard's own (workContext), not the caller's: see the class comment
        lock.withLock {
            val running = scope.async(workContext) { work() }
            try {
                val done = withTimeoutOrNull(deadlineMillis) { Done(running.await()) }
                if (done == null) {
                    onDeadline()
                    running.cancel()
                    throw DeadlinePassed(deadlineMillis)
                }
                done.value
            } catch (e: CancellationException) {
                // A cancellation is the caller's only if the caller was cancelled (this coroutine is the caller's child, so it is cancelled with it). If it
                // is still active, the work itself ended with a CancellationException (for example an inner timeout it did not convert): that is a failure
                // of the call, not a cancel, so nothing is aborted or waited for and the caller gets an ordinary exception.
                if (currentCoroutineContext().isActive) throw IllegalStateException("An engine call ended with a cancellation, but its caller was not cancelled", e)
                onCancel()
                withContext(NonCancellable) {
                    val ended = withTimeoutOrNull(cancelWaitMillis) {
                        running.join()
                        true
                    }
                    if (ended == null) {
                        onDeadline()
                        running.cancel()
                    }
                }
                throw e
            }
        }
    }

    /** Runs [action] once no call is running. Used to let go of the connection safely at the end. */
    suspend fun <T> whenIdle(action: () -> T): T = lock.withLock { action() }

    private class Done<T>(val value: T)
}
