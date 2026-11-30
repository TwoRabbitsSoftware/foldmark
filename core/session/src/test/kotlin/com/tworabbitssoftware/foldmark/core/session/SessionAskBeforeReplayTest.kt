// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WO-11, D-03: replay at open is opt-in (technical-approach section 4, cycles 23, 25, 26, 27). A fresh open that is told to ask holds the entries, counted and unreplayed,
 * and the document is read-only until the question is answered; Restore replays them, Discard drops them; and a Save can never cover an entry that is held.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionAskBeforeReplayTest {
    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = ledger)

    private fun DocumentSession.withReplay(engine: FakeEngine) = apply {
        reloadHook = ReloadHook { handle, entries ->
            for (e in entries) {
                val op = e.op as EditOp.AddHighlight
                engine.addHighlight(handle, op.page, op.quads, op.colorArgb)
            }
        }
    }

    @Test fun `a fresh open that asks holds the entry counted and unreplayed, and the document is read-only until it is answered`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(engine, ledger).withReplay(engine)
        assertTrue(s.open(noFile, null, replayJournal = true, askBeforeReplay = true) is OpenResult.Opened)
        assertTrue("nothing was put into the document", engine.highlights.values.all { it.isEmpty() })
        assertTrue(s.awaitingAnswer.value)
        assertTrue("read-only until the question is answered", s.readOnly.value)
        assertEquals("counted", 1, s.unreplayedCount.value)
        assertEquals("the journal still holds it", listOf(1L), ledger.entriesAfterBase().map { it.seq })
        assertThrows(DocumentReadOnlyException::class.java) {
            kotlinx.coroutines.runBlocking { s.applyEdit(EditOp.AddHighlight(0, emptyList(), 1)) { engine.addHighlight(it, 0, emptyList(), 1) } }
        }
        assertThrows("a Save cannot cover a held entry", DocumentReadOnlyException::class.java) { kotlinx.coroutines.runBlocking { s.writeNewVersion(File("pending.pdf")) } }
        s.close()
    }

    @Test fun `an open that does not ask replays at once and is not read-only`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(engine, ledger).withReplay(engine)
        s.open(noFile, null, replayJournal = true, askBeforeReplay = false) // the return from recent apps
        assertEquals(1, engine.highlights.values.single().size)
        assertFalse(s.awaitingAnswer.value)
        assertFalse(s.readOnly.value)
        s.close()
    }

    @Test fun `a fresh open that asks but has no entry has nothing to ask about`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, FakeLedger(initialEntries = 0)).withReplay(engine)
        s.open(noFile, null, replayJournal = true, askBeforeReplay = true)
        assertFalse(s.awaitingAnswer.value)
        assertFalse(s.readOnly.value)
        s.close()
    }

    @Test fun `restore replays the held entries, then the document is editable`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger).withReplay(engine)
        s.open(noFile, null, replayJournal = true, askBeforeReplay = true)
        assertTrue(s.restoreHeld() is OpenResult.Opened)
        assertFalse(s.awaitingAnswer.value)
        assertFalse(s.readOnly.value)
        assertEquals(0, s.unreplayedCount.value)
        assertEquals("both entries are in the document, once", 2, engine.highlights.values.single().size)
        assertEquals("and counted once as unsaved", 2, ledger.unsavedCount.value)
        s.close()
    }

    @Test fun `discard drops the held entries, then the document is editable`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger).withReplay(engine)
        s.open(noFile, null, replayJournal = true, askBeforeReplay = true)
        s.discardUnsaved()
        assertFalse(s.awaitingAnswer.value)
        assertFalse(s.readOnly.value)
        assertEquals(0, s.unreplayedCount.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue(engine.highlights.values.all { it.isEmpty() })
        s.close()
    }

    @Test fun `a discard waits for an automatic save that is running, which does not make editing wait`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, FakeLedger(initialEntries = 0))
        s.open(noFile, null)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val saving = async { s.runSave(locksEditing = false) { gate.await() } }
        kotlinx.coroutines.yield()
        assertTrue("any save is running", s.saveRunning.value)
        assertFalse("but an automatic one does not make editing wait", s.saveInProgress.value)
        val discarded = async { s.discardUnsaved() }
        kotlinx.coroutines.yield()
        assertFalse("the discard waits for it", discarded.isCompleted)
        gate.complete(Unit)
        saving.await()
        discarded.await()
        assertFalse(s.saveRunning.value)
        s.close()
    }

    @Test fun `a manual save makes editing wait and counts as a save running`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, FakeLedger(initialEntries = 0))
        s.open(noFile, null)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val saving = async { s.runSave { gate.await() } }
        kotlinx.coroutines.yield()
        assertTrue(s.saveRunning.value)
        assertTrue(s.saveInProgress.value)
        gate.complete(Unit)
        saving.await()
        assertFalse(s.saveRunning.value)
        assertFalse(s.saveInProgress.value)
        s.close()
    }
}
