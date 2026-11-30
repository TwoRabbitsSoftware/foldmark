// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.KillScenarios
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * INV-1 row 10 with a real kill. An instrumented test runs inside the app it would kill, so the HOST drives it (scripts/android/kill-scenarios.ps1):
 *
 *   am instrument -e class ...KillScenarioInstrumentedTest -e scenario <name> -e phase start    (stops at the step and waits)
 *   kill -9 <the app's process>                                                                   (the host)
 *   am instrument -e class ...KillScenarioInstrumentedTest -e scenario <name> -e phase verify    (a new process checks what is left)
 *
 * Without those arguments the test is skipped, so an ordinary run of the whole suite is not affected.
 */
class KillScenarioInstrumentedTest {
    @Test fun scenario() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("scenario")
        val phase = args.getString("phase")
        assumeTrue("a real-kill scenario is started by the host script", name != null && phase != null)
        name!!
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "kill-scenarios/$name")
        val original = KillScenarios.originalFor(name)
        // The scenario's folder is wiped BEFORE the Harness is built (the reviewer's F-9): the Harness reads the folder when it is made, so what an earlier run left (a run whose kills were refused) was read first,
        // and 10 of 13 scenarios failed in their start.
        if (phase == "start") root.deleteRecursively()
        val h = Harness(root, DeviceProvider(context, "normal", original, token = "kill-$name", seed = phase == "start"), original, patience = DEVICE_PATIENCE, realLedger = true)
        if (phase == "start") {
            runBlocking {
                KillScenarios.start(h, name) {
                    File(root, "REACHED").also { it.parentFile?.mkdirs() }.writeText(name)
                    Thread.sleep(10 * 60_000L) // the host kills the process here
                }
            }
        } else {
            val problems = runBlocking { KillScenarios.verify(h, name) }
            h.close()
            assertTrue("kill scenario $name: ${problems.joinToString("; ")}", problems.isEmpty())
        }
    }
}
