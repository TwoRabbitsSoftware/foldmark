// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.save

import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.scenarios.Harness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What the status line says after an AUTOMATIC save that did not end in "saved" (F-70, cycle 46 and 47): one wording for "the file changed" and for "the app can't tell", and no dialog
 * (a manual Save keeps asking with D-07).
 */
class AutomaticSaveStatusTest {
    @get:Rule val tmp = TemporaryFolder()

    private val original = TestPdf.build(pages = 3, padBytes = 4_000)

    @Test fun anAutomaticSaveThatCannotTellWhetherTheFileChangedSaysTheSameAsOneThatKnowsItDid() = runBlocking {
        // a provider that gives no size and no time, and a record taken without a checksum: nothing to compare, so the app cannot tell
        val h = Harness(tmp.root, MemoryProvider("no-size-no-mtime", original), original)
        h.openDocument(withChecksum = false)
        h.edit(1)
        val outcome = h.saver.save(automatic = true)
        assertEquals("it stopped because the app can't tell", SaveOutcome.ChangedElsewhere(canTell = false), outcome)
        assertEquals(SaveStatus.NotSaved(FailReason.ChangedElsewhere), h.saver.status.first())
        // the next manual Save asks (D-07), as before
        assertEquals(SaveOutcome.ChangedElsewhere(canTell = false), h.saver.save())
        h.close()
    }

    @Test fun aManualSaveThatStoppedBecauseTheFileChangedLeavesTheStatusLineAlone() = runBlocking {
        val provider = MemoryProvider("normal", original)
        val h = Harness(tmp.root, provider, original)
        h.openDocument()
        h.edit(1)
        provider.replaceExternally(original + ByteArray(8) { ' '.code.toByte() }, keepTime = false)
        assertTrue(h.saver.save() is SaveOutcome.ChangedElsewhere)
        assertTrue("a manual Save shows D-07 and the status line stays at the changes", h.saver.status.first() is SaveStatus.Unsaved)
        assertTrue(h.saver.save(automatic = true) is SaveOutcome.ChangedElsewhere)
        assertEquals("the automatic one says it in the line", SaveStatus.NotSaved(FailReason.ChangedElsewhere), h.saver.status.first())
        h.close()
    }
}
