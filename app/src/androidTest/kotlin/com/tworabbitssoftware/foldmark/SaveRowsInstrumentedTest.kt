// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.SaveRowsScenarios
import java.io.File

/**
 * The Save, Finish saving and Save a copy rows, the fake-provider modes and the P3b cases, on the emulator against a documents provider in its own process
 * (`:provider`). The rows are the ones the unit tests run in memory.
 */
class SaveRowsInstrumentedTest : SaveRowsScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean): Harness {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return Harness(root, DeviceProvider(context, preset, original), original, repaired, patience = DEVICE_PATIENCE, realLedger = true).also { it.evidenceDir = context.getExternalFilesDir("evidence") }
    }
}
