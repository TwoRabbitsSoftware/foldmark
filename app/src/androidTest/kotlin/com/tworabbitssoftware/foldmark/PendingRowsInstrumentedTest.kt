// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.PendingRowsScenarios
import java.io.File

/** Restore, Later, Discard, closing, S1, "Not available" and the start-up leftovers, on the emulator against a documents provider in its own process. */
class PendingRowsInstrumentedTest : PendingRowsScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean): Harness {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return Harness(root, DeviceProvider(context, preset, original), original, repaired, patience = DEVICE_PATIENCE, realLedger = true).also { it.evidenceDir = context.getExternalFilesDir("evidence") }
    }
}
