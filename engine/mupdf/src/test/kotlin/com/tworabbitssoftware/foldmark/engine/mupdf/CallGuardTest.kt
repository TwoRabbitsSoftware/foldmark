// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The deadline rules of the engine calls. Most run in virtual time, with the guard's work and its clock on the test's scheduler; the two "whoever calls"
 * tests use the app's real-time work context and a caller on a test clock.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallGuardTest {
    /** The guard works in a scope of its own whose failures stay with the caller, like the engine's, so a test can see them. */
    private fun TestScope.guard() = CallGuard(CoroutineScope(SupervisorJob()), StandardTestDispatcher(testScheduler))

    @Test fun `a call that answers in time returns its result and kills nothing`() = runTest {
        val kills = AtomicInteger()
        val result = guard().call(10_000, onDeadline = { kills.incrementAndGet() }) {
            delay(50)
            "Čačak"
        }
        assertEquals("Čačak", result)
        assertEquals(0, kills.get())
    }

    @Test fun `a call that never answers is killed once at its deadline and reported`() = runTest {
        val kills = AtomicInteger()
        val g = guard()
        var caught: Throwable? = null
        launch {
            try {
                g.call(10_000, onDeadline = { kills.incrementAndGet() }) { delay(Long.MAX_VALUE) }
            } catch (e: DeadlinePassed) {
                caught = e
            }
        }.join()
        assertTrue(caught is DeadlinePassed)
        assertEquals(1, kills.get())
        assertEquals("the deadline is counted from the start of the call", 10_000L, currentTime)
    }

    @Test fun `calls waiting behind a long write do not time out and nobody is killed`() = runTest {
        val kills = AtomicInteger()
        val g = guard()
        // a write that takes 25 s (its deadline is 60 s) and three tiles (deadline 10 s each) that queue behind it at once
        val write = async {
            g.call(60_000, onDeadline = { kills.incrementAndGet() }) {
                delay(25_000)
                "written"
            }
        }
        val tiles = (1..3).map { n ->
            async {
                g.call(10_000, onDeadline = { kills.incrementAndGet() }) {
                    delay(1_000)
                    "tile $n"
                }
            }
        }
        assertEquals("written", write.await())
        assertEquals(listOf("tile 1", "tile 2", "tile 3"), tiles.map { it.await() })
        assertEquals("no deadline was counted while a call waited", 0, kills.get())
        assertEquals(25_000L + 3 * 1_000L, currentTime)
    }

    @Test fun `a call that throws passes its exception on and kills nothing`() = runTest {
        val kills = AtomicInteger()
        val g = guard()
        var caught: Throwable? = null
        launch {
            try {
                g.call<Unit>(10_000, onDeadline = { kills.incrementAndGet() }) { throw IOException("page 99 does not exist") }
            } catch (e: IOException) {
                caught = e
            }
        }.join()
        assertEquals("page 99 does not exist", caught?.message)
        assertEquals(0, kills.get())
    }

    @Test fun `a cancellation thrown by the work itself is a failure of the call, not the caller cancelling`() = runTest {
        val kills = AtomicInteger()
        val cancels = AtomicInteger()
        val g = guard()
        var caught: Throwable? = null
        launch {
            try {
                g.call<Unit>(10_000, onDeadline = { kills.incrementAndGet() }, onCancel = { cancels.incrementAndGet() }) {
                    throw CancellationException("an inner timeout the work did not convert")
                }
            } catch (e: IllegalStateException) {
                caught = e
            }
        }.join()
        assertTrue("an ordinary failure, not a cancellation: $caught", caught is IllegalStateException)
        assertEquals("nothing was aborted: the caller did not cancel", 0, cancels.get())
        assertEquals(0, kills.get())
        // the lock was released: the next call runs
        assertEquals("next", g.call(10_000, onDeadline = { kills.incrementAndGet() }) { "next" })
    }

    @Test fun `a cancelled call asks the engine to stop, waits for it to end, and then lets the next call run`() = runTest {
        val kills = AtomicInteger()
        val cancels = AtomicInteger()
        val g = guard()
        var ended = false
        val first = launch {
            try {
                g.call(10_000, onDeadline = { kills.incrementAndGet() }, onCancel = { cancels.incrementAndGet() }) {
                    while (cancels.get() == 0) delay(100) // a render that runs until it is told to abort
                    delay(1_000) // and needs a moment to stop
                    ended = true
                }
            } catch (_: CancellationException) {
                // expected
            }
        }
        testScheduler.runCurrent()
        val second = async { g.call(10_000, onDeadline = { kills.incrementAndGet() }) { "next" } }
        delay(2_000)
        first.cancel()
        assertEquals("next", second.await())
        first.join()
        assertEquals(1, cancels.get())
        assertTrue("the next call ran only after the aborted render had ended", ended)
        assertEquals(0, kills.get())
    }

    @Test fun `a cancelled call that cannot be aborted is given only the short wait, not its whole deadline`() = runTest {
        val kills = AtomicInteger()
        val g = guard()
        val first = launch {
            try {
                g.call(30_000, onDeadline = { kills.incrementAndGet() }, cancelWaitMillis = 2_000) { delay(Long.MAX_VALUE) }
            } catch (_: CancellationException) {
                // expected
            }
        }
        delay(1_000)
        val cancelledAt = currentTime
        first.cancel()
        first.join()
        assertEquals(1, kills.get())
        assertEquals("the engine was given 2 s to stop, then killed", 2_000L, currentTime - cancelledAt)
    }

    @Test fun `the write deadline grows with the size of the document`() {
        val deadlines = Deadlines()
        assertEquals(Deadlines.WRITE_BASE_MILLIS, deadlines.forWrite(0))
        assertTrue(deadlines.forWrite(100L * 1024 * 1024) > deadlines.forWrite(1L * 1024 * 1024))
        assertEquals(Deadlines.WRITE_BASE_MILLIS + 100 * Deadlines.WRITE_MILLIS_PER_MEGABYTE, deadlines.forWrite(100L * 1024 * 1024))
        assertTrue("a write is given longer than a tile", deadlines.forWrite(0) > deadlines.tileMillis)
    }

    /**
     * **The deadline is real time, whoever calls** (the reviewer's trace rq-2bb98b64865c): a caller on a test dispatcher that nobody moves forward (a screen's
     * effect under the v2 Compose test rule) must not lose the deadline. The guard is the app's: its work on [Dispatchers.IO].
     */
    @Test fun `a caller whose clock never moves still gets the deadline in real time`() {
        val callerDispatcher = StandardTestDispatcher() // its scheduler is never advanced after the call has started
        val callerScope = CoroutineScope(SupervisorJob() + callerDispatcher)
        val g = CallGuard(CoroutineScope(SupervisorJob()), Dispatchers.IO)
        val killed = CountDownLatch(1)
        val killedAfterMillis = AtomicLong(-1)
        val started = System.nanoTime()
        try {
            callerScope.launch {
                g.call(500, onDeadline = {
                    killedAfterMillis.set((System.nanoTime() - started) / 1_000_000)
                    killed.countDown()
                }) { Thread.sleep(3_000) } // a blocking engine call that never answers in time
            }
            callerDispatcher.scheduler.runCurrent() // only lets the call start and reach its wait
            // about 3 s, not 1.5 s: room for a loaded build computer (the reviewer's NIT-1 in rq-6562e199fa7e); a deadline on the caller's frozen clock never fires at all
            assertTrue("the deadline (500 ms) must fire within about 3 s of real time", killed.await(3_000, TimeUnit.MILLISECONDS))
            assertTrue("not before the deadline: ${killedAfterMillis.get()} ms", killedAfterMillis.get() >= 450)
        } finally {
            callerScope.cancel()
        }
    }

    /**
     * **A killed call lets go of the lock in real time too** (the reviewer's MIN-1 in rq-6562e199fa7e): the reload after the kill, and every other engine call,
     * must not wait until the frozen caller's dispatcher moves again.
     */
    @Test fun `a frozen caller's killed call lets go of the lock in real time, so the next call runs`() {
        val callerDispatcher = StandardTestDispatcher() // never advanced after the call has started
        val callerScope = CoroutineScope(SupervisorJob() + callerDispatcher)
        val g = CallGuard(CoroutineScope(SupervisorJob()), Dispatchers.IO)
        val killed = CountDownLatch(1)
        try {
            callerScope.launch { g.call(500, onDeadline = { killed.countDown() }) { Thread.sleep(3_000) } }
            callerDispatcher.scheduler.runCurrent()
            assertTrue("the deadline fired in real time", killed.await(3_000, TimeUnit.MILLISECONDS))
            // the reload: a call from a real-time caller while the frozen caller has still not resumed
            val next = runBlocking(Dispatchers.Default) { withTimeoutOrNull(3_000) { g.call(10_000, onDeadline = {}) { "Ćuprija" } } }
            assertEquals("the lock was let go when the call was killed, not when its frozen caller resumes", "Ćuprija", next)
        } finally {
            callerScope.cancel()
        }
    }

    /** The other way round: `runTest` skips its virtual time ahead, so a deadline on the caller's clock would kill a healthy engine at once. */
    @Test fun `a caller whose clock skips ahead does not kill a call that ends in time`() = runTest {
        val kills = AtomicInteger()
        val g = CallGuard(CoroutineScope(SupervisorJob()), Dispatchers.IO)
        val result = g.call(3_000, onDeadline = { kills.incrementAndGet() }) {
            Thread.sleep(1_000) // a blocking engine call that takes 1 s of real time
            "Šabac"
        }
        assertEquals("Šabac", result)
        assertEquals("a 1 s call with a 3 s deadline is not killed", 0, kills.get())
    }

    @Test fun `a cancelled call whose work does not end is killed at its deadline`() = runTest {
        val kills = AtomicInteger()
        val g = guard()
        val first = launch {
            try {
                g.call(5_000, onDeadline = { kills.incrementAndGet() }) { delay(Long.MAX_VALUE) }
            } catch (_: CancellationException) {
                // expected
            }
        }
        delay(1_000)
        first.cancel()
        first.join()
        assertEquals(1, kills.get())
    }
}
