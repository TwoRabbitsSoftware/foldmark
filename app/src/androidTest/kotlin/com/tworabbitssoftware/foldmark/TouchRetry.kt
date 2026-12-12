// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.util.Log
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.ComposeTestRule
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Real touches that may be lost while the window is still settling (viewer-flakes). A real touch (`input tap`, `input swipe`) goes to the place a control had when its bounds were read; if the
 * keyboard is still sliding up, the bars are still coming in, or a display change is still laying out, the control is no longer there and the touch lands on nothing. The tests that
 * wait for the effect of such a touch then time out after 30 to 40 s, once in a long suite and never when the class is run alone. [until] does the touch, waits a few seconds for its effect, and
 * does it again if the effect did not come; **every lost touch is logged** (`FOLDMARK-TOUCH`) with where it went, so a run that needed a second try says so and shows whether the control
 * had moved (a race of the test) or was where the first touch went (a touch the app lost: a bug).
 */
internal object TouchRetry {
    private const val TAG = "FOLDMARK-TOUCH"

    /**
     * Does [touch] (it returns a few words on where it touched, for the log) and waits up to [waitMillis] for [effect]; if the effect did not come, the touch is done again, up to [attempts]
     * times in all. Only for a touch that is safe to repeat: one that, if it did land, has already had its effect (so the effect is there, and nothing is repeated).
     */
    fun until(compose: ComposeTestRule, what: String, attempts: Int = 3, waitMillis: Long = 8_000, touch: () -> String, effect: () -> Boolean) {
        for (attempt in 1..attempts) {
            val where = touch()
            try {
                compose.waitUntil(waitMillis) { runCatching(effect).getOrDefault(false) }
                touches.incrementAndGet()
                if (attempt > 1) {
                    Log.w(TAG, "$what: the touch worked at attempt $attempt of $attempts ($where); the earlier ones were lost")
                    lost(what, attempt - 1, where)
                }
                return
            } catch (e: ComposeTimeoutException) {
                Log.w(TAG, "$what: no effect $waitMillis ms after the touch $where (attempt $attempt of $attempts)")
                if (attempt == attempts) {
                    touches.incrementAndGet()
                    lost(what, attempts, where)
                    throw AssertionError("$what: $attempts touches had no effect (the last: $where)", e)
                }
            }
        }
    }

    private val touches = java.util.concurrent.atomic.AtomicInteger()
    private val retries = java.util.concurrent.atomic.AtomicInteger()
    private val lines = java.util.Collections.synchronizedList(ArrayList<String>())

    /** [count] touches of the test were lost at [where] before one took: counted, and kept for the summary of the test. */
    fun lost(what: String, count: Int, where: String) {
        retries.addAndGet(count)
        lines += "$what: $count lost ($where)"
    }

    /**
     * What the test's touches did, written into the **instrumentation's own output** (a status line, which the run's output file keeps) when at least one touch was lost, then forgotten: a touch that
     * is always lost can no longer hide in the log (viewer-flakes round 2). Nothing is written for a test whose touches all took the first time.
     */
    fun flushSummary(test: String) {
        val lost = lines.toList()
        val touched = touches.getAndSet(0)
        val repeated = retries.getAndSet(0)
        lines.clear()
        if (lost.isEmpty()) return
        val text = "\nFOLDMARK-TOUCH summary of $test: $touched touch(es) with a wait counted, $repeated lost: ${lost.joinToString("; ")}\n"
        Log.w(TAG, text.trim())
        runCatching {
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendStatus(
                0, android.os.Bundle().apply { putString(android.app.Instrumentation.REPORT_KEY_STREAMRESULT, text) },
            )
        }
    }
}

/**
 * Writes what every thread of the app is doing into the log (`FOLDMARK-HANG`) when a test has run [afterMillis] without ending, so a test that hangs in Espresso's idle wait for the 300 s of its
 * time limit says what the main thread was waiting for. Costs nothing when the test ends in time. The tests run in the app's own process, so the stacks are the app's.
 *
 * **The dump is readable** (`tk-de1bc0ff16dc`): the Settings hang of 2026-11-27 left a dump of ten threads without the main thread, because it was one message and the log cuts a message at about 4 KB.
 * It is now written in pieces under that limit (`HangDumpText`), **the main thread first**, then `dumpsys window` (is there a window, does it have a surface, did it draw).
 *
 * **[idleLimitMillis] bounds Espresso's idle wait** (null: not bounded, as before). A test thread that stays inside `Espresso.onIdle` for that long **while none of its waits returns** (a window that stopped drawing after a display turn, or
 * a blocked main thread: `Espresso.onIdle` waits for a task of the main thread for ever, and the test's own `waitUntil` cannot cut it, it is inside one call) gets the dump and is **interrupted**, and
 * the count of waits that returned ([MainTasksServed]) is what tells that from many short waits on a busy main thread (the reviewer's NIT-1, lesson kn-a9c295df5790), which are left alone. **A spin is stopped too**: waits that
 * return at once, a thousand a second or more, and never leave one call (Compose's `waitForIdle` when Compose never becomes idle: `OpeningInstrumentedTest` hung 300 s that way, 570,000 waits that all returned). The
 * test fails with a clear message instead of after 300 s plus a failure of the next test. **There is no retry**: a frozen screen must fail (the reviewer's MIN-1 on `WindowsInstrumentedTest.awaitComposeIdle`).
 *
 * **A trip does not spread to the next tests** (the reviewer's NIT-1, lesson kn-01453675ab89): the interrupt ends the test thread's wait, but Espresso's idle loop on the main thread goes on until its own idling timeout, and every `Espresso.onIdle` of the tests after fails at once with "Already interrogating!"
 * (Android 10) or "TestLooperManager already held for this looper" (API 37). Before the test is failed the rule therefore waits ([awaitEspressoFree], at most [cleanupLimitMillis]) until Espresso takes an idle wait again, and says how long that took. Measured on api29:
 * a never-idle idling resource keeps Espresso busy for **57 s** (its master timeout, 60 s), a blocked main thread for as long as it is blocked; hence the 75 s limit, not 30. A task posted to the main looper is no sign that it is free: it runs at once while Espresso holds the loop.
 */
class HangDump(private val afterMillis: Long = 120_000, private val idleLimitMillis: Long? = null, private val cleanupLimitMillis: Long = 75_000, private val slowSpinReturns: Long = SPIN_RETURNS_IN_ONE_RUN) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val done = AtomicBoolean(false)
            val tripped = AtomicReference<String?>(null)
            val watcher = Thread({
                try {
                    Thread.sleep(afterMillis)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (!done.get()) log("${description.methodName} has run $afterMillis ms; every thread of the app, the main thread first:", allThreadStacks())
            }, "hang-dump").also {
                it.isDaemon = true
                it.start()
            }
            // this phone's spin line (measured once per process, on the test thread, before the counter is installed: see spinLinePerSecond)
            val spinLine = idleLimitMillis?.let { spinLinePerSecond() }
            // the count of waits that returned: installed before the test body, taken away after it
            val served = idleLimitMillis?.let { MainTasksServed.install() }
            val idle = idleLimitMillis?.let { limit -> Thread({ watchIdle(description.methodName, limit, done, tripped, served!!, spinLine!!) }, "idle-bound").also { it.isDaemon = true; it.start() } }
            // after a trip: wait (once) until Espresso takes an idle wait again, so the stop does not spread to the next tests; the text says how long it took
            var cleanup: String? = null
            fun withCleanup(why: String): String = "$why ${cleanup ?: awaitEspressoFree().also { cleanup = it }}"
            try {
                base.evaluate()
                // the bound tripped but the test's own code swallowed the interrupt (a `runCatching` around a wait) and went on to the end: it still fails, a frozen screen is not passed (tk-f42c2aa7c944)
                tripped.get()?.let { why ->
                    Thread.interrupted()
                    throw AssertionError("${withCleanup(why)} The test's own code went on after the stop and ended without a failure, so the rule fails it.")
                }
            } catch (e: Throwable) {
                val why = tripped.get() ?: throw e
                Thread.interrupted() // the interrupt that ended the wait
                if (e is AssertionError && e.message?.startsWith(why) == true) throw e // the swallowed-stop failure above: it already has the cleanup text
                throw AssertionError(withCleanup(why), e)
            } finally {
                done.set(true)
                watcher.interrupt()
                idle?.interrupt()
                served?.remove()
                TouchRetry.flushSummary(description.methodName)
            }
        }
    }

    /**
     * **After a trip, before the test is failed** (the reviewer's NIT-1, lesson kn-01453675ab89): the interrupt ended the test thread's wait, but Espresso's idle loop on the main thread goes on until its own
     * idling timeout (about 26 s), and every `Espresso.onIdle` of the tests that come after fails at once while it does: "Already interrogating!" (Android 10), "TestLooperManager already held for this looper"
     * (API 37). **A task posted to the main looper is no sign that it is free** (measured on api29: it runs at once while Espresso still holds the loop), so this asks Espresso itself: an idle wait is tried every
     * 250 ms, on a thread of its own, until one **returns** (a try that throws "Already interrogating!" or the like is tried again; one that blocks, because the app is not idle, is stopped at the limit and counts as not free) or [cleanupLimitMillis] has passed. Returns the sentence for the failure message.
     */
    private fun awaitEspressoFree(): String {
        val started = System.nanoTime()
        val free = AtomicBoolean(false)
        val asker = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try {
                    Espresso.onIdle()
                    free.set(true)
                    return@Thread
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (e: Throwable) {
                    if (Thread.currentThread().isInterrupted || e.cause is InterruptedException) return@Thread
                    // "Already interrogating!" and the like: Espresso is still busy with the wait that was stopped
                    try {
                        Thread.sleep(250)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                }
            }
        }, "idle-bound-cleanup").also { it.isDaemon = true; it.start() }
        asker.join(cleanupLimitMillis)
        val took = (System.nanoTime() - started) / 1_000_000
        if (asker.isAlive) asker.interrupt()
        return if (free.get()) "The stop left Espresso busy for $took ms; the rule waited until it took an idle wait again, so the next test starts clean."
        else "Espresso still did not take an idle wait after $took ms: the next tests may fail with \"Already interrogating!\" (Android 10) or \"TestLooperManager already held for this looper\" (API 37) because of this one."
    }

    /**
     * Looks every half second for a thread that is inside `Espresso.onIdle`, and judges it **once per [limit] ms of being there without a break** (the same thread seen inside on every look). Three cases:
     * - **no wait of it returned** ([MainTasksServed] counts the tasks the main thread ran for the test thread, which is when `Espresso.onIdle` returns): one wait that never ends, a blocked main thread or a window
     *   that does not draw. **Trips.**
     * - **waits returned, but at least [spinLine] a second** (this phone's line: [spinLinePerSecond]): a **spin**. Compose's `waitForIdle` calls `Espresso.onIdle` again and again until Compose is idle; when it never is, every call
     *   returns at once (about 2,800 a second on api29) and the call does not end, and the test's own `waitUntil` cannot time out because it is inside the condition (`OpeningInstrumentedTest`, 2026-11-27: 570,000
     *   waits that all returned in 300 s). **Trips.**
     * - **waits returned slowly** (a few hundred a second at most, as on a main thread that is busy in turns: the reviewer's NIT-1, a healthy test whose 3,638 waits all returned was stopped): the test is alive.
     *   The window starts again. **Left alone.** But the **total** of one unbroken call is counted across windows ([SPIN_RETURNS_IN_ONE_RUN] returned waits since the thread was first seen inside): a spin that is slower than
     *   the rate line still **trips** when that total is passed. **The stop falls on the end of the window in which the total was passed, not at the moment it was passed**, so it comes up to one [limit] later
     *   (the reviewer's NIT-1 of rq-52cc2e20b6f1).
     * Only a test that polls `Espresso.onIdle` in a loop with no pause on a free main thread would look like the spin: no test does (`waitUntil` sleeps between its polls).
     */
    private fun watchIdle(test: String, limit: Long, done: AtomicBoolean, tripped: AtomicReference<String?>, served: MainTasksServed, spinLine: Double) {
        var since = 0L
        var servedAtSince = served.count()
        var runSince = 0L // where the thread was first seen inside without a break (a slow-but-alive window does not move it)
        var servedAtRun = served.count()
        var who: Thread? = null
        try {
            while (!done.get()) {
                Thread.sleep(500)
                val stuck = Thread.getAllStackTraces().entries.firstOrNull { (_, frames) -> frames.any { it.className == "androidx.test.espresso.Espresso" && it.methodName == "onIdle" } }?.key
                val now = System.currentTimeMillis()
                val nowServed = served.count()
                if (stuck == null || stuck !== who) {
                    who = stuck
                    since = now
                    servedAtSince = nowServed
                    runSince = now
                    servedAtRun = nowServed
                } else if (now - since >= limit && !done.get()) {
                    val returned = nowServed - servedAtSince
                    val perSecond = returned * 1000.0 / (now - since)
                    // a spin slower than the rate line (about 1,620 a second on API 37, less on a slower or busier phone) still adds up: the same call, seen on every look, with this many waits returned
                    val inRun = nowServed - servedAtRun
                    val slowSpin = inRun > slowSpinReturns
                    if (!slowSpin && returned > 0 && perSecond < spinLine) {
                        since = now // alive, only slow: start a new window
                        servedAtSince = nowServed
                        continue
                    }
                    val what = if (slowSpin) "Espresso's idle wait returned $inRun times in ${(now - runSince) / 1000} s in thread '${stuck.name}' and the call still did not end: Compose never became idle (a slow spin)"
                    else if (returned == 0L) "Espresso's idle wait never returned in thread '${stuck.name}'"
                    else "Espresso's idle wait returned $returned times in ${(now - since) / 1000} s in thread '${stuck.name}' and the call still did not end: Compose never became idle"
                    val message = "Compose was not idle for ${limit / 1000} s in $test ($what): the window may have stopped drawing after a display change, or the main thread is blocked. " +
                        "FOLDMARK-HANG in the log has every thread (the main thread first) and the window. The test is stopped, and not retried: a frozen screen must fail."
                    tripped.set(message)
                    log(message, allThreadStacks())
                    stuck.interrupt()
                    return
                }
            }
        } catch (_: InterruptedException) {
            // the test ended
        }
    }

    companion object {
        private const val TAG = "FOLDMARK-HANG"

        /**
         * The FLOOR of the spin line: from this many returned waits a second, a thread that never leaves `Espresso.onIdle` is spinning, not waiting (on the emulators a busy main thread gives about 110 a second,
         * a spin about 2,800 on api29 and 1,620 on API 37). Drawn on the emulators; a faster phone gets a higher line ([spinLinePerSecond]).
         */
        private const val SPIN_RETURNS_PER_SECOND = 1000

        /**
         * **The spin line of THIS phone** (tk-b4cc88c04f57): the 1,000 line was drawn on the emulators, and a real Galaxy Z Fold8 returned about 1,030 waits a second on a main thread that was only busy in
         * turns (450 ms of work, 50 ms free), and 3,800 a second in the slowed spin of the probe, so a healthy test there was stopped as a spin (Test Lab, 2026-12-02, matrix-1uavap00ur8ah). The line is now
         * relative: once per process the rule lets a loop of idle waits run for 300 ms on a free main thread, and a spin is from [SPIN_SHARE_OF_FREE] of that rate, never under the emulators' 1,000. A busy main
         * thread returns waits only in its free gaps (a tenth of the time in the busy probe, a fifth in the slowed spin), a real spin almost all the time, so the line sits between them on every phone. A
         * measurement that fails (no instrumentation, Espresso busy) leaves the floor. The rule logs the rate and the line (FOLDMARK-HANG).
         */
        fun spinLinePerSecond(): Double = spinLine ?: synchronized(this) { spinLine ?: measureSpinLine().also { spinLine = it } }

        @Volatile
        private var spinLine: Double? = null

        /** Of the free-thread spin rate, the share from which a thread that never leaves `Espresso.onIdle` is spinning: twice the slowed spin's share (a fifth), well under a real spin's (nearly all). */
        private const val SPIN_SHARE_OF_FREE = 0.4

        private fun measureSpinLine(): Double {
            val free = runCatching {
                val started = System.nanoTime()
                var n = 0
                while (System.nanoTime() - started < 300_000_000L) {
                    Espresso.onIdle()
                    n++
                }
                n * 1_000_000_000.0 / (System.nanoTime() - started)
            }.getOrNull()
            val line = maxOf(SPIN_RETURNS_PER_SECOND.toDouble(), (free ?: 0.0) * SPIN_SHARE_OF_FREE)
            Log.i(TAG, "the spin line of this phone: ${free?.toInt() ?: "no measurement"} idle waits a second on a free main thread, so a spin is from ${line.toInt()} a second (the floor is $SPIN_RETURNS_PER_SECOND)")
            return line
        }

        /**
         * **A slower spin** (the reviewer's NIT-1, rq-b813f293ab3a): a spin ran about 1,620 returns a second on API 37, against the 1,000 line, and a slower or busier phone could fall under it and wait out the 300 s. So a thread seen inside
         * `Espresso.onIdle` on every look without a break, with more than this many waits returned since the first look, is a spin whatever its rate (at 600 a second: after about 34 s). A busy main thread gives 160 to 430 a second
         * and 29 on API 37, and a loop of waits with nothing between them is not what a test does (`waitUntil` sleeps between its polls), so a healthy test never gets near it.
         */
        private const val SPIN_RETURNS_IN_ONE_RUN = 20_000L

        /** What every thread of the app is doing, as text, **the main thread first** (the log used to cut the dump before it). For a test that gives up as well as for the rule's own dump. */
        fun allThreadStacks(): String {
            val main = android.os.Looper.getMainLooper().thread
            return HangDumpText.render(
                Thread.getAllStackTraces().entries.map { (thread, stack) -> HangDumpText.ThreadStack(thread.name, thread.state.toString(), stack.take(30).map { it.toString() }) },
                mainName = main.name,
            )
        }

        /** `dumpsys window`, the lines that say whether a window exists, has a surface and has drawn; with a limit, because the system may be as stuck as the app. */
        fun windows(): String {
            var text = "(dumpsys window did not answer in 10 s)"
            val reader = Thread({
                text = runCatching {
                    val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window windows")
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }.toString(Charsets.UTF_8)
                        .lineSequence().filter { Regex("Window #|mHasSurface|isReadyForDisplay|mDrawState|mViewVisibility|mCurrentFocus|mFocusedApp").containsMatchIn(it) }.joinToString("\n")
                }.getOrElse { "(dumpsys window failed: $it)" }
            }, "hang-dump-window").also { it.isDaemon = true; it.start() }
            reader.join(10_000)
            return text
        }

        /** Writes [title], the window and [stacks] to the log in pieces under the limit, so that none of it is cut. */
        fun log(title: String, stacks: String) {
            // the threads first (the main thread is the first of them), the window after: the window list is long and must not push the stacks out of the first pieces
            val pieces = HangDumpText.pieces("$title\nevery thread, the main thread first:\n$stacks\nthe window:\n${windows()}")
            pieces.forEachIndexed { i, piece -> Log.e(TAG, "${i + 1}/${pieces.size}\n$piece") }
        }
    }
}

/**
 * Counts the idle waits of the test thread that **returned** (reviewer NIT-1 on the idle bound, lesson kn-a9c295df5790). `Espresso.onIdle` hands a `FutureTask` to the main thread and waits for it; the wait
 * returns when the main thread has run that task. The main looper's message log shows every task it dispatches, so the number of dispatches of a `FutureTask` is the number of such waits that returned (and of
 * any other task the test had the main thread run and wait for). Nothing is sampled: a wait that never returns raises no count, and a thousand short ones raise a thousand.
 *
 * It replaces the main looper's message logging while the rule runs ([install]) and takes it away after ([remove]); nothing else of the app sets one (the log line costs a string per message, for the one test).
 */
class MainTasksServed private constructor() : android.util.Printer {
    private val served = java.util.concurrent.atomic.AtomicLong()

    /** How many tasks of this kind the main thread has run since [install]. */
    fun count(): Long = served.get()

    override fun println(x: String) {
        if (isServedTask(x)) served.incrementAndGet()
    }

    /** Stops counting and gives the looper back its (empty) message logging. */
    fun remove() {
        android.os.Looper.getMainLooper().setMessageLogging(null)
    }

    companion object {
        fun install(): MainTasksServed = MainTasksServed().also { android.os.Looper.getMainLooper().setMessageLogging(it) }

        /** The looper's line for the start of a message: `>>>>> Dispatching to Handler (...) {...} java.util.concurrent.FutureTask@...: 0`. */
        fun isServedTask(line: String): Boolean = line.startsWith(">>>>> Dispatching") && line.contains("java.util.concurrent.FutureTask")
    }
}
