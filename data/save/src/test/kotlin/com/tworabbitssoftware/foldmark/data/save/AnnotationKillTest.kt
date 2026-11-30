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
 * WO-17: an ink operation and a markup operation, then a kill during the copy of a Save, then the next start, in memory (the real kill is the device scenario `annotations-mid-copy`, driven
 * by scripts/android/kill-scenarios.ps1). The next start finds the unfinished save, the journal still holds both operations whole and in order, and Finish saving writes both.
 */
class AnnotationKillTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aKillDuringTheCopyAfterAnInkAndAMarkupOperationIsRecoveredAndFinishSavingWritesBoth() = runBlocking {
        val name = KillScenarios.ANNOTATIONS_MID_COPY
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
