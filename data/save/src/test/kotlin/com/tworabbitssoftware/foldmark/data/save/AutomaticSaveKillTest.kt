// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import com.tworabbitssoftware.foldmark.testing.scenarios.KillScenarios
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The architect's LOW-1 (WO-11): a kill during the copy step of an AUTOMATIC save, then the next start, in memory (the real kill is the device scenario `auto-mid-copy`, driven by
 * scripts/android/kill-scenarios.ps1). The scenario makes an edit while the automatic save runs; the next start must recover as after a manual save's kill, with nothing lost and that
 * edit still after the mark.
 */
class AutomaticSaveKillTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aKillDuringTheCopyOfAnAutomaticSaveIsRecoveredLikeAManualOneAndTheEditMadeDuringItIsStillAfterTheMark() = runBlocking {
        val name = "auto-mid-copy"
        val original = KillScenarios.originalFor(name)
        val provider = MemoryProvider("normal", original)
        val first = Harness(tmp.root, provider, original, realLedger = true)
        try {
            KillScenarios.start(first, name) { throw Crash("killed in the middle of the copy") }
            fail("expected the kill")
        } catch (_: Crash) {
        }
        first.close()
        val second = Harness(tmp.root, provider, original, realLedger = true)
        assertEquals(emptyList<String>(), KillScenarios.verify(second, name))
        second.close()
    }
}
