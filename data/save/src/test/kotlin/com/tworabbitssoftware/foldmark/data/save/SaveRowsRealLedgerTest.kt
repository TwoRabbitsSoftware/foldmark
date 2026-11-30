// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.SaveRowsScenarios
import java.io.File

/** The same Save rows, in memory, with the REAL edit ledger of `core/session` (`FileEditLedger`). The tests that need the stand-in's fault injection are skipped here. */
class SaveRowsRealLedgerTest : SaveRowsScenarios() {
    override fun newHarness(root: File, preset: String, original: ByteArray, repaired: Boolean) =
        Harness(root, MemoryProvider(preset, original), original, repaired, realLedger = true).also { it.evidenceDir = File("build/evidence-real") }
}
