// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.test.internal.platform.app.ActivityInvoker
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * **The first launch of a run, guarded** (tk-a1e81814824e). On a Test Lab Xiaomi 14 (HyperOS) every `ActivityScenario.launch` of the run hung in `Instrumentation.startActivitySync` until
 * the test's 300 s guard: Xiaomi's own background-start permission refused the start ("MIUILOG- Permission Denied Activity", "Abort background activity starts"), and the whole 45-minute run went
 * on nine hangs (2026-12-04, matrix-2tnd9uxul4s6a; lesson kn-2628e4f52c6b). So, before the first launch of a run:
 * - **(a) on a Xiaomi phone** (its maker or brand Xiaomi, Redmi or POCO) the app under test is given MIUI's background-start permission through the instrumentation's shell
 *   (`appops set <package> 10021 allow`; 10021 is MIUI's own op number), and what the phone answered is logged. On any other phone nothing is done, and that is logged too;
 * - **(b) fail fast:** the first launch has [FIRST_LAUNCH_LIMIT_MS]. When it does not come in time, it fails, and **every later launch of the run fails at once** with the same reason,
 *   instead of each waiting for the test's own guard. The other tests of the run (the engine's, the files') still run. **A first launch that was only slow** (it comes after the limit) costs
 *   only the test that made it: when it does come, the run is no longer blocked and later launches go through (the review's NIT-1 of rq-793759336af9, tk-03d0835de5ff).
 *
 * Every launch of an `ActivityScenario` passes here: androidx.test loads its activity launcher as a service ([LaunchGuardActivityInvoker], listed in
 * `META-INF/services/androidx.test.internal.platform.app.ActivityInvoker` of the test APK), so no test and no runner had to change. The tag of the log is FOLDMARK-LAUNCH.
 */
object LaunchGuard {
    /**
     * How long the first launch of a run may take. Day 3 in Test Lab (2026-12-04): about 400 launches on each of four phones, the slowest "Displayed" 1.0 s (OnePlus Nord CE 3 Lite) and 0.64 s on the
     * slowest phone (moto g04), so 30 s is far above any real start and far below the 300 s each blocked test waited.
     */
    const val FIRST_LAUNCH_LIMIT_MS = 30_000L

    private const val TAG = "FOLDMARK-LAUNCH"

    /** MIUI's own app op "start activities in the background". */
    private const val MIUI_BACKGROUND_START_OP = 10021

    private val lock = Any()

    /** Guards [firstDone] and [blocked] together: the test thread sets [blocked] after the limit, the first launch's own thread clears it if that launch comes after all. */
    private val stateLock = Any()

    @Volatile private var firstDone = false

    /** Why every launch of this run fails, once the first one did not come in time (and has not come since). */
    @Volatile private var blocked: String? = null

    /** Runs [start], the launch of [intent]: the first one of the run within [FIRST_LAUNCH_LIMIT_MS], the later ones as they are, or not at all once the run is [blocked]. */
    fun launch(intent: Intent, start: () -> Unit) {
        blocked?.let { throw AssertionError(it) }
        if (firstDone) return start()
        synchronized(lock) {
            blocked?.let { throw AssertionError(it) }
            if (firstDone) return start()
            grantXiaomiBackgroundStart()
            val failure = AtomicReference<Throwable?>()
            val done = CountDownLatch(1)
            val began = SystemClock.elapsedRealtime()
            Thread({
                var came = false
                try {
                    start()
                    came = true
                } catch (e: Throwable) {
                    failure.set(e)
                } finally {
                    synchronized(stateLock) {
                        done.countDown()
                        // it came after the limit: its test has already failed, but the run is not blocked any more
                        if (came && blocked != null) {
                            blocked = null
                            firstDone = true
                            Log.w(TAG, "the first launch came late, after ${SystemClock.elapsedRealtime() - began} ms; later launches are no longer blocked")
                        }
                    }
                }
            }, "first-launch").apply { isDaemon = true }.start()
            val inTime = done.await(FIRST_LAUNCH_LIMIT_MS, TimeUnit.MILLISECONDS)
            synchronized(stateLock) {
                // done.count is read under the same lock the first launch's thread counts it down under: it either came before this (and is taken as in time) or clears [blocked] after
                if (!inTime && done.count > 0L) {
                    val reason = "the first launch of this run (${intent.component?.className ?: intent}) did not come within ${FIRST_LAUNCH_LIMIT_MS / 1000} s, so every launch of this run fails at once " +
                        "until it comes (the phone does not start the app's screen for the test: look in its log for 'Abort background activity starts' or 'Permission Denied Activity')"
                    blocked = reason
                    Log.e(TAG, reason)
                    throw AssertionError(reason)
                }
            }
            firstDone = true
            Log.i(TAG, "the first launch of this run came after ${SystemClock.elapsedRealtime() - began} ms (the limit is $FIRST_LAUNCH_LIMIT_MS ms)")
            failure.get()?.let { throw it }
        }
    }

    /** (a): MIUI's background-start permission for the app under test, on a Xiaomi, Redmi or POCO phone only; what the phone answered goes to the log. */
    private fun grantXiaomiBackgroundStart() {
        val makers = listOf(Build.MANUFACTURER, Build.BRAND).map { (it ?: "").lowercase() }
        if (makers.none { it in setOf("xiaomi", "redmi", "poco") }) {
            Log.i(TAG, "not a Xiaomi, Redmi or POCO phone (${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL}): nothing done before the first launch")
            return
        }
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val command = "appops set $pkg $MIUI_BACKGROUND_START_OP allow"
        val answer = runCatching { shell(command).trim().ifEmpty { "nothing (accepted)" } }.getOrElse { "an error: $it" }
        val now = runCatching { shell("appops get $pkg $MIUI_BACKGROUND_START_OP").trim() }.getOrElse { "an error: $it" }
        Log.i(TAG, "a ${Build.MANUFACTURER} phone (${Build.BRAND} ${Build.MODEL}): '$command' answered $answer; 'appops get' now says: $now")
    }

    private fun shell(command: String): String =
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes().toString(Charsets.UTF_8) }
}

/**
 * The activity launcher of every `ActivityScenario` in our tests: androidx.test's own ([delegate], `InstrumentationActivityInvoker`, made through reflection because its class is not public),
 * with each start passing through [LaunchGuard]. Everything else (resume, pause, stop, recreate, finish, the result) is androidx.test's, unchanged.
 */
class LaunchGuardActivityInvoker : ActivityInvoker {
    private val delegate: ActivityInvoker =
        Class.forName("androidx.test.core.app.InstrumentationActivityInvoker").getDeclaredConstructor().apply { isAccessible = true }.newInstance() as ActivityInvoker

    override fun getIntentForActivity(activityClass: Class<out Activity>): Intent = delegate.getIntentForActivity(activityClass)

    override fun startActivity(intent: Intent, activityOptions: Bundle?) = LaunchGuard.launch(intent) { delegate.startActivity(intent, activityOptions) }

    override fun startActivity(intent: Intent) = LaunchGuard.launch(intent) { delegate.startActivity(intent) }

    override fun startActivityForResult(intent: Intent, activityOptions: Bundle?) = LaunchGuard.launch(intent) { delegate.startActivityForResult(intent, activityOptions) }

    override fun startActivityForResult(intent: Intent) = LaunchGuard.launch(intent) { delegate.startActivityForResult(intent) }

    override fun getActivityResult(): Instrumentation.ActivityResult = delegate.activityResult

    override fun resumeActivity(activity: Activity) = delegate.resumeActivity(activity)

    override fun pauseActivity(activity: Activity) = delegate.pauseActivity(activity)

    override fun stopActivity(activity: Activity) = delegate.stopActivity(activity)

    override fun recreateActivity(activity: Activity) = delegate.recreateActivity(activity)

    override fun finishActivity(activity: Activity) = delegate.finishActivity(activity)
}
