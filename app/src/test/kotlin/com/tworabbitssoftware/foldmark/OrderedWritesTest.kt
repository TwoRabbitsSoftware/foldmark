// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Collections

/**
 * F-20 (NIT-2 of rq-625a6a3fce5f): the writes a tap starts run in the order of the taps, whatever each one costs, so the last tap is the last value written. Deterministic: the lane promises the order, the test does
 * not depend on timing (the first writes are made the slowest on purpose, the case in which unordered writes would end on an older value).
 */
class OrderedWritesTest {
    @Test fun twoQuickWritesEndAtTheSecondValue() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var stored = "normal"
            val writes = OrderedWrites(scope)
            val jobs = listOf(
                writes.write { Thread.sleep(200); stored = "night" },
                writes.write { stored = "dim" },
            )
            runBlocking { jobs.joinAll() }
            assertEquals("the second tap is what is kept", "dim", stored)
        } finally {
            scope.cancel()
        }
    }

    @Test fun manyWritesRunOneAtATimeInTheOrderTheyWereAsked() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val done = Collections.synchronizedList(ArrayList<Int>())
            var running = 0
            var mostAtOnce = 0
            val lock = Any()
            val writes = OrderedWrites(scope)
            val jobs = (0 until 50).map { i ->
                writes.write {
                    synchronized(lock) { running++; mostAtOnce = maxOf(mostAtOnce, running) }
                    Thread.sleep(((50 - i) % 7).toLong()) // the earlier ones slower
                    done += i
                    synchronized(lock) { running-- }
                }
            }
            runBlocking { jobs.joinAll() }
            assertEquals("in the order asked", (0 until 50).toList(), done.toList())
            assertEquals("one at a time", 1, mostAtOnce)
        } finally {
            scope.cancel()
        }
    }
}
