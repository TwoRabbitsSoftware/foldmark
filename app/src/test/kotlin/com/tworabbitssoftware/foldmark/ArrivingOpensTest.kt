// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** [ArrivingOpens]: a first open that completes never clears a later open's flag. */
class ArrivingOpensTest {
    @Test fun anOpenFromOutsideSetsTheFlagAndItsCompletionClearsIt() {
        val opens = ArrivingOpens()
        assertFalse(opens.arriving.value)
        val a = opens.begin(arriving = true)
        assertTrue(opens.arriving.value)
        opens.finish(a)
        assertFalse(opens.arriving.value)
    }

    @Test fun aFirstOpenThatCompletesAfterASecondBeganLeavesTheSecondsFlag() {
        val opens = ArrivingOpens()
        val first = opens.begin(arriving = true)
        val second = opens.begin(arriving = true)
        opens.finish(first)
        assertTrue("the second open is still on its way", opens.arriving.value)
        opens.finish(second)
        assertFalse(opens.arriving.value)
    }

    @Test fun anOpenFromHomeAfterOneFromOutsideClearsTheFlagAndTheFirstsCompletionChangesNothing() {
        val opens = ArrivingOpens()
        val outside = opens.begin(arriving = true)
        val home = opens.begin(arriving = false)
        assertFalse(opens.arriving.value)
        opens.finish(outside)
        assertFalse(opens.arriving.value)
        opens.finish(home)
        assertFalse(opens.arriving.value)
    }

    /**
     * The race, made to happen every time: the first open has found its token the latest and is about to clear the flag, and at that very moment a second open begins on another thread. The second must wait for the
     * first's completion to end (the flag and the token change together, under one lock), so its flag is the one that stands. With no lock it got in between, and its flag was cleared.
     */
    @Test fun aSecondOpenThatBeginsInTheMiddleOfAFirstsCompletionKeepsItsFlag() {
        val second = java.util.concurrent.atomic.AtomicReference<Any?>()
        var begun: Thread? = null
        lateinit var opens: ArrivingOpens
        opens = ArrivingOpens(atCompletionCheck = {
            begun = thread { second.set(opens.begin(arriving = true)) }
            begun!!.join(300) // every chance to get in; with the lock it cannot until this completion is over
        })
        val first = opens.begin(arriving = true)
        opens.finish(first)
        begun!!.join()
        assertTrue("the second open began", second.get() != null)
        assertTrue("the second open's flag stands", opens.arriving.value)
    }

    /** The first open completes on another thread at the very moment the second begins, 20,000 times: the second's flag always stands. */
    @Test fun aCompletionAtTheMomentASecondOpenBeginsNeverClearsTheSeconds() {
        val opens = ArrivingOpens()
        repeat(20_000) { round ->
            val first = opens.begin(arriving = true)
            val go = CountDownLatch(1)
            val completing = thread { go.await(); opens.finish(first) }
            go.countDown()
            val second = opens.begin(arriving = true)
            completing.join()
            assertTrue("round $round: the second open's flag was cleared", opens.arriving.value)
            opens.finish(second)
        }
    }
}
