// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether a file that did not come from Home is on its way to one window (the "Opening…" screen shows meanwhile, never Home). Every open takes it with a token of its own, **set together with the flag, under one
 * lock**, and an open that completes clears the flag only if its token is still the latest: a first open that completes just as a second one begins can never clear the second one's flag (the reviewer's NIT-1 of
 * rq-c99ccd98b913: the flag used to be set a moment before the job was stored, and a completion in that moment cleared it).
 */
internal class ArrivingOpens(
    /** A test seam: runs when a completing open has found its token the latest and is about to clear the flag. */
    private val atCompletionCheck: () -> Unit = {},
) {
    private val flow = MutableStateFlow(false)
    private var latest: Any? = null

    val arriving: StateFlow<Boolean> get() = flow

    /** An open begins; [arriving] says whether its file comes from outside. The token goes to [finish] when the open completes. */
    fun begin(arriving: Boolean): Any {
        val token = Any()
        synchronized(this) {
            latest = token
            flow.value = arriving
        }
        return token
    }

    /** The open of [token] has completed: the flag goes, unless a later open has begun since. */
    fun finish(token: Any) {
        synchronized(this) {
            if (latest === token) {
                atCompletionCheck()
                flow.value = false
            }
        }
    }
}
