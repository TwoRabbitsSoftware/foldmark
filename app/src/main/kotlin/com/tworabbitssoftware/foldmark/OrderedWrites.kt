// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * **One lane for the setting writes a tap starts off the main thread** (F-20, NIT-2 of rq-625a6a3fce5f): the writes run one at a time **in the order they were asked**, so after two quick taps (Night, then Dim) the
 * file holds the second, and the settings' watcher never reads the first back. A plain `launch(Dispatchers.IO)` for each tap does not promise that order, and a `Mutex` around the write keeps two writes apart
 * without ordering them.
 */
internal class OrderedWrites(private val scope: CoroutineScope, dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val lane = dispatcher.limitedParallelism(1)

    /** Queues [write] behind every write asked before it. */
    fun write(write: () -> Unit): Job = scope.launch(lane) { write() }
}
