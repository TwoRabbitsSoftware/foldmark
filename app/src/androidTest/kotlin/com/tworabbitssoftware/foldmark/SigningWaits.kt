// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry

/** How long a wait of the signing tests may take before it is a failure: a whole-suite run loads four fonts and a document under load, and a test that passes alone has taken more than 30 s there. */
internal const val SIGNING_WAIT_MILLIS = 90_000L

/** A wait that took this long is reported (below), so a slow run shows where the time went before any test fails. */
private const val LONG_WAIT_MILLIS = 5_000L

/**
 * A long wait goes to **the log (tag `FOLDMARK-WAIT`) and into the test result**: as a line of the instrumentation's own output (an instrumentation status with a `stream` text, which `am instrument`
 * prints between the dots), so the run's result file shows it without the phone's log (the review's NIT-1 on the waits).
 */
private fun report(line: String) {
    Log.w("FOLDMARK-WAIT", line)
    runCatching {
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "FOLDMARK-WAIT: $line\n") })
    }
}

/**
 * Waits until [condition] holds, **by the condition and not by a fixed time**, for at most [millis]. A wait longer than [LONG_WAIT_MILLIS] is reported with what it waited for and for how long; a wait
 * that runs out calls [onTimeout] (a screenshot, say) and fails with how long it waited.
 */
internal fun ComposeTestRule.waitLogged(what: String, millis: Long = SIGNING_WAIT_MILLIS, onTimeout: () -> Unit = {}, condition: () -> Boolean) {
    val started = System.currentTimeMillis()
    try {
        waitUntil(millis, condition)
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        val waited = System.currentTimeMillis() - started
        report("gave up waiting for $what after $waited ms")
        runCatching { onTimeout() }
        throw AssertionError("Timed out waiting for $what (waited $waited ms)", e)
    }
    val waited = System.currentTimeMillis() - started
    if (waited > LONG_WAIT_MILLIS) report("waited $waited ms for $what")
}
