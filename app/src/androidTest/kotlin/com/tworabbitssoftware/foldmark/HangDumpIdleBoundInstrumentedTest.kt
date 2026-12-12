// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Handler
import android.os.Looper
import androidx.test.espresso.Espresso
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement

/**
 * The bound on Espresso's idle wait ([HangDump] with `idleLimitMillis`), shown working with a probe that makes the idle wait last: **the main thread is blocked** (a task that sleeps), so the task that
 * `Espresso.onIdle` posts to it is not run, which is how the 300-second hang of the Settings tests looked from the test thread (a window that stopped drawing gives Compose no frame to wait for). The
 * rule must stop the wait after the limit with the dump (`FOLDMARK-HANG`: the main thread first, in the sleep) and a clear failure; and it must leave an ordinary test alone.
 */
@RunWith(AndroidJUnit4::class)
class HangDumpIdleBoundInstrumentedTest {
    private fun run(rule: HangDump, body: () -> Unit): Throwable? {
        val statement = object : Statement() {
            override fun evaluate() = body()
        }
        return try {
            rule.apply(statement, Description.createTestDescription(javaClass, "probe")).evaluate()
            null
        } catch (e: Throwable) {
            e
        }
    }

    @Test fun aBlockedMainThreadEndsTheIdleWaitAfterTheLimitWithAClearFailure() {
        val started = System.currentTimeMillis()
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000)) {
            Handler(Looper.getMainLooper()).post { Thread.sleep(9_000) } // the main thread is blocked: Espresso's task waits behind it
            Thread.sleep(300)
            Espresso.onIdle()
        }
        val took = System.currentTimeMillis() - started
        android.util.Log.i("FOLDMARK-HANG-PROBE", "the bound ended the idle wait after $took ms with: ${failure?.message}")
        assertTrue("the idle wait failed (not passed, not retried): $failure", failure is AssertionError)
        assertTrue("the message says what happened: ${failure?.message}", failure?.message?.contains("Compose was not idle for 3 s") == true && failure.message?.contains("not retried") == true)
        assertTrue("it ended after the limit, and after the rule saw Espresso take an idle wait again, which waited for the blocked main thread ($took ms)", took in 3_000..45_000)
        assertTrue("the message says the rule waited for Espresso: ${failure?.message}", failure?.message?.contains("waited until it took an idle wait again") == true)
        Espresso.onIdle() // the next test's first wait: the main thread is free and Espresso takes it
    }

    /**
     * **The reviewer's probe (rq-ca72a02ddba7, NIT-1, lesson kn-a9c295df5790) as a test:** the main thread is busy 450 ms and free 50 ms, again and again, so every idle wait of the test RETURNS, but the
     * test thread is inside `Espresso.onIdle` nine times in ten. A watcher that only samples where the thread is seen cannot tell that from one wait that never returns (it stopped a test whose 3,638
     * idle waits had all returned). The bound must count the waits that return: a healthy test is left alone for as long as the waits keep returning.
     */
    @Test fun manyShortIdleWaitsOnABusyMainThreadAreNotOneStuckWait() {
        val main = Handler(Looper.getMainLooper())
        var busy = true
        fun work() {
            if (!busy) return
            Thread.sleep(450)
            main.postDelayed({ work() }, 50)
        }
        main.post { work() }
        Thread.sleep(200)
        var returned = 0
        val started = System.currentTimeMillis()
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000)) {
            while (System.currentTimeMillis() - started < 10_000) {
                Espresso.onIdle()
                returned++
            }
        }
        busy = false
        Thread.sleep(1_000)
        val flagLeft = Thread.interrupted()
        android.util.Log.i("FOLDMARK-HANG-PROBE", "busy in turns, 3 s bound: $returned idle waits returned in ${System.currentTimeMillis() - started} ms, failure: $failure, interrupt flag left: $flagLeft")
        assertEquals("a test whose idle waits keep returning is not stopped: $failure", null, failure)
        assertTrue("the waits did return, many times ($returned)", returned > 10)
        assertTrue("the interrupt flag is not left set for the next test", !flagLeft)
    }

    /**
     * **The spin** (`OpeningInstrumentedTest.turningThePhoneWhileTyping…`, 2026-11-27): Compose's `waitForIdle` calls `Espresso.onIdle` again and again while Compose is not idle; each call returns at once, so a
     * count of returns alone saw a test that was alive, and the test hung for the 300 s of its guard (570,000 waits, all returned). The probe: a free main thread and a loop of waits with no pause. It must be stopped,
     * and the message says what happened. **Only the rate rule can stop it here** (`slowSpinReturns = Long.MAX_VALUE`; the reviewer's NIT-1 in rq-bf7e0427c004): the window
     * stays 3 to 45 s (the stop, then the rule's wait for Espresso), and inside it the slow-spin total can no longer be what stopped the loop.
     */
    @Test fun aSpinOfIdleWaitsThatAllReturnAtOnceButNeverEndsIsStopped() {
        val started = System.currentTimeMillis()
        var returned = 0
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000, slowSpinReturns = Long.MAX_VALUE)) {
            while (System.currentTimeMillis() - started < 60_000) {
                Espresso.onIdle()
                returned++
            }
        }
        val took = System.currentTimeMillis() - started
        android.util.Log.i("FOLDMARK-HANG-PROBE", "spin, 3 s bound: $returned idle waits returned, stopped after $took ms with: ${failure?.message?.take(260)}")
        assertTrue("the spin failed (not passed, not retried): $failure", failure is AssertionError)
        assertTrue("the message says the waits returned: ${failure?.message}", failure?.message?.contains("Compose was not idle for 3 s") == true && failure.message?.contains("returned") == true && failure.message?.contains("not retried") == true)
        assertTrue("it was stopped after the limit and long before the loop would have ended ($took ms)", took in 3_000..45_000)
        assertTrue("the interrupt flag is not left set for the next test", !Thread.interrupted())
    }

    /**
     * **A spin slower than the rate line** (the reviewer's NIT-1 on the spin, rq-b813f293ab3a): the same endless run of idle waits that all return, but the main thread is slowed (200 ms of work, then a 50 ms gap, again and again), so
     * the waits return a few hundred to under a thousand a second, under the 1,000 line, as on a slower or busier phone (a spin ran about 1,620 a second on API 37). The rate alone called it "alive" and let it wait out
     * the 300 s. The bound must add up the waits of the call it sees on every look, and stop it after its total (the probe lowers the total to 5,000, so a slower emulator, with fewer waits a second, still reaches it inside the 100 s; the rule's own is 20,000). The loop would run 100 s if it were not stopped.
     */
    @Test fun aSpinSlowerThanTheRateLineIsStoppedByItsTotal() {
        val main = Handler(Looper.getMainLooper())
        val slow = java.util.concurrent.atomic.AtomicBoolean(true)
        fun burn() {
            if (!slow.get()) return
            val end = android.os.SystemClock.elapsedRealtimeNanos() + 200_000_000
            while (android.os.SystemClock.elapsedRealtimeNanos() < end) { /* the main thread works for 200 ms */ }
            main.postDelayed({ burn() }, 50) // a gap of 50 ms with nothing due (the busy probe above has the same gap): Espresso's waits return in it, a fifth of the time
        }
        main.post { burn() }
        Thread.sleep(200)
        val started = System.currentTimeMillis()
        var returned = 0
        val failure = run(HangDump(afterMillis = 300_000, idleLimitMillis = 10_000, slowSpinReturns = 5_000)) {
            while (System.currentTimeMillis() - started < 100_000) {
                Espresso.onIdle()
                returned++
            }
        }
        val took = System.currentTimeMillis() - started
        slow.set(false)
        Thread.sleep(500)
        android.util.Log.i("FOLDMARK-HANG-PROBE", "slow spin, 10 s bound: $returned idle waits returned (${returned * 1000L / took} a second), stopped after $took ms with: ${failure?.message?.take(300)}")
        // under THIS phone's spin line (1,000 on the emulators; higher on a faster phone, tk-b4cc88c04f57): a spin the rate rule lets through, which is the point of the probe
        val line = HangDump.spinLinePerSecond()
        assertTrue("the rate was under this phone's spin line (${line.toInt()} a second), which is the point of the probe (${returned * 1000L / took} a second)", returned * 1000L / took < line)
        assertTrue("the slow spin failed (not passed, not retried): $failure", failure is AssertionError)
        assertTrue("the message says it was a slow spin: ${failure?.message}", failure?.message?.contains("a slow spin") == true && failure.message?.contains("not retried") == true)
        assertTrue("it was stopped long before the loop would have ended ($took ms)", took < 95_000)
        assertTrue("the interrupt flag is not left set for the next test", !Thread.interrupted())
    }

    /**
     * **A test that swallows the stop is still failed** (`OpeningInstrumentedTest.turningThePhoneWhileTyping…`, api29 2026-11-27: the bound tripped at 20 s, the test's own `runCatching` around the wait
     * swallowed the interrupt, the test went on and ended green). A frozen screen must fail, not be retried.
     */
    @Test fun aTestThatSwallowsTheStopAndGoesOnIsStillFailed() {
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000)) {
            Handler(Looper.getMainLooper()).post { Thread.sleep(6_000) }
            Thread.sleep(300)
            runCatching { Espresso.onIdle() } // the interrupt that stops the wait is swallowed here
            Thread.interrupted()
        }
        assertTrue("the test ended without an exception, and the rule failed it: $failure", failure is AssertionError)
        assertTrue("the message says what happened: ${failure?.message}", failure?.message?.contains("Compose was not idle for 3 s") == true && failure.message?.contains("went on after the stop") == true)
        Espresso.onIdle() // the next test's first wait takes: the rule waited for the blocked main thread
    }

    /** A resource that is never idle: Espresso's idle wait goes on with the main thread free (the reviewer's probe of rq-fa96a76b334b: "an idling resource that is never idle"). */
    private class NeverIdle : IdlingResource {
        override fun getName() = "never-idle"
        override fun isIdleNow() = false
        override fun registerIdleTransitionCallback(callback: IdlingResource.ResourceCallback) {}
    }

    /**
     * **The trip must not spread** (the reviewer's NIT-1, lesson kn-01453675ab89). The bound trips on a wait whose main thread is free but never idle; the test thread is interrupted, but Espresso's idle loop
     * on the main thread goes on for about 26 s, and every later `Espresso.onIdle` failed at once with "Already interrogating!" (Android 10) or "TestLooperManager already held for this looper" (API 37).
     * The probe, then an ordinary test's first wait in the same run: the ordinary wait must take. Before the fix it failed with "Already interrogating!" (measured on api29: right after the trip).
     */
    @Test fun afterATripOnAWaitThatNeverGoesIdleTheNextTestsIdleWaitStillWorks() {
        val resource = NeverIdle()
        val started = System.currentTimeMillis()
        val failure = run(HangDump(afterMillis = 120_000, idleLimitMillis = 3_000)) {
            IdlingRegistry.getInstance().register(resource)
            try {
                Espresso.onIdle()
            } finally {
                IdlingRegistry.getInstance().unregister(resource) // the probe's own cleanup, as a test's would be
            }
        }
        val took = System.currentTimeMillis() - started
        android.util.Log.i("FOLDMARK-HANG-PROBE", "never idle: the rule ended the test after $took ms with: ${failure?.message?.takeLast(260)}")
        assertTrue("the probe failed: $failure", failure is AssertionError && failure.message?.contains("Compose was not idle for 3 s") == true)
        assertTrue("the message says how long the rule waited for Espresso: ${failure?.message}", failure?.message?.contains("waited until it took an idle wait again") == true)
        // the next test's first wait, as an ordinary test would make it
        Espresso.onIdle()
        assertTrue("the interrupt flag is not left set for the next test", !Thread.interrupted())
    }

    /** When Espresso does not take an idle wait within the cleanup limit, the failure says so and warns that the next tests may fail with "Already interrogating!". */
    @Test fun whenEspressoStaysBusyTheFailureWarnsThatTheNextTestsMayFail() {
        val failure = run(HangDump(afterMillis = 120_000, idleLimitMillis = 3_000, cleanupLimitMillis = 1_500)) {
            Handler(Looper.getMainLooper()).post { Thread.sleep(8_000) } // the main thread stays blocked longer than the rule waits
            Thread.sleep(300)
            Espresso.onIdle()
        }
        assertTrue("the failure is the bound's: $failure", failure is AssertionError && failure.message?.contains("Compose was not idle for 3 s") == true)
        assertTrue("it warns about the next tests: ${failure?.message}", failure?.message?.contains("may fail with \"Already interrogating!\"") == true)
        Thread.sleep(6_000) // the blocked main thread is free again for the next test
        Espresso.onIdle()
    }

    @Test fun onlyTheLooperLineOfAFutureTaskCountsAsAWaitThatReturned() {
        assertTrue(MainTasksServed.isServedTask(">>>>> Dispatching to Handler (android.os.Handler) {1a2b3c4} java.util.concurrent.FutureTask@5d6e7f8[Not completed, task = x]: 0"))
        assertTrue(!MainTasksServed.isServedTask("<<<<< Finished to Handler (android.os.Handler) {1a2b3c4} java.util.concurrent.FutureTask@5d6e7f8"))
        assertTrue(!MainTasksServed.isServedTask(">>>>> Dispatching to Handler (android.view.Choreographer\$FrameHandler) {1a2b3c4} null: 0"))
    }

    @Test fun anOrdinaryTestIsLeftAlone() {
        var ran = false
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000)) {
            Espresso.onIdle()
            ran = true
        }
        assertEquals("no failure: $failure", null, failure)
        assertTrue(ran)
    }

    @Test fun aFailureThatIsNotTheBoundIsPassedOnAsItWas() {
        val failure = run(HangDump(afterMillis = 60_000, idleLimitMillis = 3_000)) { throw IllegalStateException("something else") }
        assertTrue("$failure", failure is IllegalStateException && failure.message == "something else")
    }
}
