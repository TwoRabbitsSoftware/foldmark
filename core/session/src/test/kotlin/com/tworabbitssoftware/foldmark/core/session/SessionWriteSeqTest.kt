// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * The seq a write covers (cycle 22): the session takes the snapshot and the seq together under the reload lock, so an edit is either in the written
 * version and covered by the seq, or after it and still unsaved; and the second guard of [DocumentSession.applyEdit].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionWriteSeqTest {
    private val pending = File("pending-Šabac.pdf")
    private val copy = File("working-copies/Čačak.pdf")

    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = ledger)

    /** One highlight edit, applied to the fake engine's document the way the highlight tool does it. */
    private suspend fun DocumentSession.highlight(engine: FakeEngine, colour: Int = 0xFFFF00, then: () -> Unit = {}) =
        applyEdit(EditOp.AddHighlight(0, emptyList(), colour)) { handle: DocumentHandle ->
            engine.addHighlight(handle, 0, emptyList(), colour)
            then()
        }

    @Test fun `a write returns the seq of the edits made before it, and the file holds exactly those`() = runTest {
        val engine = FakeEngine().also { it.writeSucceeds = true }
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        s.highlight(engine)
        s.highlight(engine)
        val written = s.writeNewVersion(pending)
        assertEquals(2L, written.coveredSeq)
        assertEquals(2, engine.writtenSnapshots.single().size)
        s.close()
    }

    @Test fun `a write with no edits covers seq 0`() = runTest {
        val engine = FakeEngine().also { it.writeSucceeds = true }
        val s = session(engine, FakeLedger())
        s.open(noFile, null)
        assertEquals(0L, s.writeNewVersion(pending).coveredSeq)
        s.close()
    }

    /** The edit holds the lock (its engine call is slow) when the write is asked for: the write waits, and then the file holds the edit and the seq covers it. */
    @Test fun `an edit that is being applied when a write is asked for is in the file and covered`() = runTest {
        val engine = FakeEngine().also { it.writeSucceeds = true }
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        val gate = CompletableDeferred<Unit>()
        engine.addGate = gate // the edit's engine call is slow
        val edit = async { s.highlight(engine) }
        advanceTimeBy(100)
        val write = async { s.writeNewVersion(pending) }
        advanceTimeBy(100)
        assertTrue("the write waits for the edit", engine.writtenSnapshots.isEmpty())
        gate.complete(Unit)
        val written = write.await()
        edit.await()
        assertEquals("the edit is in the file", 1, engine.writtenSnapshots.single().size)
        assertEquals("and the seq covers it", 1L, written.coveredSeq)
        s.close()
    }

    /** The write is already running when the edit is submitted: the edit waits for the lock, is after the write, and stays unsaved. */
    @Test fun `an edit submitted while a write runs is after it and not covered`() = runTest {
        val engine = FakeEngine().also { it.writeSucceeds = true }
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        s.highlight(engine) // seq 1, before the write
        val hold = CompletableDeferred<Unit>()
        engine.writeHold = hold
        val write = async { s.writeNewVersion(pending) }
        advanceTimeBy(100)
        val edit = async { s.highlight(engine, colour = 0x00FF00) }
        advanceTimeBy(100)
        assertEquals("the edit has not been applied while the write runs", 1, engine.highlights.values.single().size)
        hold.complete(Unit)
        val written = write.await()
        val entry = edit.await()
        assertEquals("the file holds only the first edit", 1, engine.writtenSnapshots.single().size)
        assertEquals(1L, written.coveredSeq)
        assertEquals("the later edit has a later seq", 2L, entry.seq)
        assertTrue("and it is still unsaved: its seq is after the covered seq", entry.seq > written.coveredSeq)
        s.close()
    }

    /** Every interleaving gives the same law: the number of edits in the file equals the covered seq. */
    @Test fun `the covered seq always equals the number of edits in the file whatever the order`() = runTest {
        for (editsBefore in 0..2) for (editDuring in listOf(false, true)) {
            val engine = FakeEngine().also { it.writeSucceeds = true }
            val s = session(engine, FakeLedger())
            s.open(noFile, null)
            repeat(editsBefore) { s.highlight(engine) }
            val hold = CompletableDeferred<Unit>()
            engine.writeHold = hold
            val write = async { s.writeNewVersion(pending) }
            advanceTimeBy(50)
            val extra = if (editDuring) async { s.highlight(engine) } else null
            advanceTimeBy(50)
            hold.complete(Unit)
            val written = write.await()
            extra?.await()
            assertEquals("before=$editsBefore during=$editDuring", written.coveredSeq.toInt(), engine.writtenSnapshots.single().size)
            s.close()
        }
    }

    // ---------------------------------------------------------------- the second guard

    @Test fun `a manual Save that starts between the wait and the lock holds the edit back`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        val replayGate = CompletableDeferred<Unit>()
        s.reloadHook = ReloadHook { _, _ -> replayGate.await() } // a swap is running and holds the reload lock
        val swap = async { s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 0) }
        advanceTimeBy(100)
        var applied = false
        val edit = async { s.highlight(engine) { applied = true } } // passed the first wait (no save yet), now waits for the lock
        advanceTimeBy(100)
        val saveRelease = CompletableDeferred<Unit>()
        val save = async { s.runSave { saveRelease.await() } } // a manual Save starts meanwhile
        advanceTimeBy(100)
        replayGate.complete(Unit) // the swap ends: the edit gets the lock
        swap.await()
        advanceTimeBy(100)
        assertFalse("the edit saw the Save under the lock and waited again", applied)
        assertTrue(ledger.calls.none { it.startsWith("append") })
        saveRelease.complete(Unit)
        save.await()
        edit.await()
        assertTrue("it went through after the Save", applied)
        assertEquals(listOf("entriesAfter(0)", "commitSwap(0, promote=false)", "append(1)"), ledger.calls)
        s.close()
    }

    // ---------------------------------------------------------------- a journal write that fails

    @Test fun `an edit whose journal write fails is dropped by a reload and never reaches a later write`() = runTest {
        val engine = FakeEngine().also { it.writeSucceeds = true }
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.reloadHook = ReloadHook { handle, entries -> entries.forEach { engine.addHighlight(handle, 0, emptyList(), 0xFFFF00) } }
        s.open(noFile, null)
        s.highlight(engine) // seq 1, journaled
        ledger.failOnAppend = true
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { s.highlight(engine, colour = 0x00FF00) } }
        ledger.failOnAppend = false
        advanceUntilIdle()
        assertEquals("the session reopened its document from the journal", 1, s.reloads.value)
        assertEquals(SessionState.Open(3), s.state.value)
        val written = s.writeNewVersion(pending)
        assertEquals(1L, written.coveredSeq)
        assertEquals("the file holds only the journaled edit", listOf(0 to 0xFFFF00), engine.writtenSnapshots.single())
        assertEquals("the old document was let go", 1, engine.openDocuments.size)
        s.close()
    }

    @Test fun `an edit that fails to apply changes nothing and does not reload`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        engine.failNextAdd = true
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { s.highlight(engine) } }
        advanceUntilIdle()
        assertEquals(0, s.reloads.value)
        assertTrue(ledger.calls.isEmpty())
        assertNull(engine.highlights.values.firstOrNull()?.firstOrNull())
        s.close()
    }
}
