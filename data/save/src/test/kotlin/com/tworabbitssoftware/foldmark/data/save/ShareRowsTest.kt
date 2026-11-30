// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.ShareScenarios
import java.io.File

/** The Share rows (F-73, SH-05), in memory. */
class ShareRowsTest : ShareScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean) =
        Harness(root, MemoryProvider(preset, original), original, repaired).also { it.evidenceDir = File("build/evidence") }
}
