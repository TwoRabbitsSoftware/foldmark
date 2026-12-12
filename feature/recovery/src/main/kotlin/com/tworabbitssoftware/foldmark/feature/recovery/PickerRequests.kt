// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The system pickers of the save screens ("Save as…" for Save a copy, "Find file") as suspending calls **that survive the Activity being rebuilt**.
 *
 * A fold, a rotation or a resize rebuilds the Activity while a picker is open. If the waiting coroutine and its state lived in the Activity, the picker's
 * result would go to a new Activity that knows nothing about it and the request would wait for ever. So the request lives here, in the app process
 * (one [PickerRequests] per window); an Activity only says **how to launch** a picker ([attach]) and **hands the result back** ([deliverCopy],
 * [deliverFind]). A rebuilt Activity attaches again and its picker callback delivers the result to the same waiting request.
 *
 * The waiting never happens inside the saver (its lock is taken only after the picker returned), and it always ends: with the result, with `null`
 * when the user cancelled, when a newer request replaces it, when the Activity is finishing for good ([cancelAll]), or after [timeoutMillis].
 */
class PickerRequests(
    private val timeoutMillis: Long = 10 * 60_000L,
    /**
     * A "Save as" result that arrives when nothing waits for it any more (after the timeout, or when a newer request replaced the old one): the system picker
     * has already created that (empty) file, so the app is told its address and may delete it. Never called for a cancelled picker (null).
     */
    private val onLateCopyResult: (address: String, requestedAtMillis: Long) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Launchers(val copy: (String) -> Unit, val find: () -> Unit)

    private val lock = Any()
    private var launchers: Launchers? = null

    /** [attempts]: launches that failed (the Activity was rebuilt at that moment); the first failure is tried again, the second ends the request as cancelled. */
    private class Request<T>(val result: CompletableDeferred<T?> = CompletableDeferred(), var launched: Boolean = false, var attempts: Int = 0)

    private var copyRequest: Request<String>? = null
    private var copyName: String = ""

    /** The type the "Save as" picker is asked for (a copy of a file that is not a PDF is of its own type): read by the Activity's contract when it launches the picker. */
    @Volatile var copyMimeType: String = "application/pdf"
        private set
    private var copyRequestedAt: Long = 0L
    private var findRequest: Request<String>? = null

    /** An Activity (or its composition) is there: this is how to start a picker. A request that is waiting and was not launched yet starts now. Returns a token for [detach]. */
    fun attach(launchCopy: (String) -> Unit, launchFind: () -> Unit): Any {
        val mine = Launchers(launchCopy, launchFind)
        var startCopy: Request<String>? = null
        var startFind: Request<String>? = null
        val name: String
        synchronized(lock) {
            launchers = mine
            name = copyName
            copyRequest?.let { if (!it.launched) { it.launched = true; startCopy = it } }
            findRequest?.let { if (!it.launched) { it.launched = true; startFind = it } }
        }
        // A launch that fails here is treated like the others: tried once more with the launcher that is attached then, and a second failure ends the request
        // as cancelled (a launcher that is disposed in the middle of this call must not leave the request waiting for the timeout).
        startCopy?.let { launchNow(it, mine) { l -> l.copy(name) } }
        startFind?.let { launchNow(it, mine) { l -> l.find() } }
        return mine
    }

    /** Calls [launch] on the calling thread (the one [attach] runs on); on a failure see [failedLaunch]. */
    private fun <T> launchNow(request: Request<T>, first: Launchers, launch: (Launchers) -> Unit) {
        var current: Launchers? = first
        while (current != null) {
            try {
                launch(current)
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                current = failedLaunch(request)
            }
        }
    }

    /** The Activity is gone (rebuilt or closed). A request that is open stays open: its result is delivered to whichever Activity comes next. */
    fun detach(token: Any) {
        synchronized(lock) { if (launchers === token) launchers = null }
    }

    /** Asks the user where to save a copy; the address of the new file, or null (cancelled, replaced, closed, or too long). [suggestedName] is the file name offered. */
    suspend fun pickCopyTarget(suggestedName: String, mimeType: String = "application/pdf"): String? {
        val request = Request<String>()
        val start: Launchers?
        synchronized(lock) {
            copyRequest?.result?.complete(null) // a newer request replaces an older one that never got its result
            copyRequest = request
            copyName = suggestedName
            copyMimeType = mimeType
            copyRequestedAt = clock()
            start = launchers
            if (start != null) request.launched = true
        }
        if (start != null) launchOnMain(request, start) { it.copy(suggestedName) }
        return await(request) { if (copyRequest === request) copyRequest = null }
    }

    /** Asks the user to pick a file ("Find file"); the address, or null. */
    suspend fun pickFile(): String? {
        val request = Request<String>()
        val start: Launchers?
        synchronized(lock) {
            findRequest?.result?.complete(null)
            findRequest = request
            start = launchers
            if (start != null) request.launched = true
        }
        if (start != null) launchOnMain(request, start) { it.find() }
        return await(request) { if (findRequest === request) findRequest = null }
    }

    /**
     * Starts a picker **on the main thread** (a launcher may only be used there; the requests run in the app scope, off it). If the launch fails (the Activity
     * was disposed or rebuilt between reading the launcher and calling it), it is tried **once more**: with the launcher that is there now, or, when none is
     * there yet, by the next Activity that attaches. A second failure ends the request at once as cancelled instead of waiting for the timeout.
     */
    private suspend fun <T> launchOnMain(request: Request<T>, from: Launchers, launch: (Launchers) -> Unit) {
        var current: Launchers? = from
        while (current != null) {
            val tried = current
            try {
                withContext(Dispatchers.Main) { launch(tried) }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                current = failedLaunch(request)
            }
        }
    }

    /**
     * A launch did not work. The first time the request is made ready to launch again and the launcher that is attached now
     * is returned to try at once; with none attached the next [attach] does it. The second time the request ends as cancelled. Returns null when the caller
     * has nothing more to do.
     */
    private fun <T> failedLaunch(request: Request<T>): Launchers? {
        val retry = synchronized(lock) {
            request.attempts += 1
            if (request.attempts >= 2) return@synchronized null
            request.launched = false
            launchers?.also { request.launched = true }
        }
        if (request.attempts >= 2) request.result.complete(null)
        return retry
    }

    private suspend fun <T> await(request: Request<T>, clear: () -> Unit): T? {
        try {
            return withTimeoutOrNull(timeoutMillis) { request.result.await() }
        } finally {
            synchronized(lock) { clear() }
        }
    }

    /** The result of the "Save as…" picker, from the Activity's callback ([address] null: the user cancelled). */
    fun deliverCopy(address: String?) {
        val request = synchronized(lock) { copyRequest }
        if (request == null || request.result.isCompleted) {
            // nothing waits for it any more (timeout, a newer request, or already answered): the empty file the picker made is the app's to tidy
            if (address != null) onLateCopyResult(address, synchronized(lock) { copyRequestedAt })
            return
        }
        request.result.complete(address)
    }

    /** The result of the file picker, from the Activity's callback. */
    fun deliverFind(address: String?) {
        val request = synchronized(lock) { findRequest }
        request?.result?.complete(address)
    }

    /** The Activity is finishing for good: nothing will deliver a result any more, so every open request ends (as cancelled). */
    fun cancelAll() {
        val (a, b) = synchronized(lock) { copyRequest to findRequest }
        a?.result?.complete(null)
        b?.result?.complete(null)
    }

    /** True while an Activity is attached (tests). */
    fun isAttached(): Boolean = synchronized(lock) { launchers != null }

    /** True while a request waits for its result (tests). */
    fun isWaiting(): Boolean = synchronized(lock) { copyRequest != null || findRequest != null }
}
