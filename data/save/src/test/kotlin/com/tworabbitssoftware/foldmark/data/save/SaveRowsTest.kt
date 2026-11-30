// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.SaveRowsScenarios
import java.io.File

/** The Save, Finish saving, Save a copy rows, the provider modes and the P3b cases, in memory. */
class SaveRowsTest : SaveRowsScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean) =
        Harness(root, MemoryProvider(preset, original), original, repaired).also { it.evidenceDir = File("build/evidence") }
}
