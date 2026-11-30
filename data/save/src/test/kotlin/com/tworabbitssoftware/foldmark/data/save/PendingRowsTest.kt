// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.PendingRowsScenarios
import com.tworabbitssoftware.foldmark.testing.scenarios.ProviderControl
import java.io.File

/** Restore, Later, Discard, closing, S1, "Not available" and the start-up leftovers, in memory. */
class PendingRowsTest : PendingRowsScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean) =
        Harness(root, MemoryProvider(preset, original), original, repaired).also { it.evidenceDir = File("build/evidence") }

    override fun makeUnreadable(provider: ProviderControl, unreadable: Boolean): Boolean {
        (provider as MemoryProvider).setUnreadable(unreadable)
        return true
    }
}
