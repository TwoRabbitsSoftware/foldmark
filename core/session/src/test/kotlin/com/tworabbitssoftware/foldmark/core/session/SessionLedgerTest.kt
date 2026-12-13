// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A ledger kept in memory, for tests: it follows the rules written in [EditLedger] and records every call in [calls]. */
internal class FakeLedger(initialEntries: Int = 0) : EditLedger {
    private val seqs = (1..initialEntries).map { it.toLong() }.toMutableList()
    private var pending: Long? = null
    private val _base = MutableStateFlow(0L)
    private val _saved = MutableStateFlow(0L)
    private val _last = MutableStateFlow(initialEntries.toLong())
    private val _unsaved = MutableStateFlow(initialEntries)
    private val _discardable = MutableStateFlow(initialEntries)
    val calls = mutableListOf<String>()
    var recordWritten: OpenRecord? = null

    /** The working-copy address as the ledger persisted it (set by [commitSwap]). */
    var address: File? = null
        private set

    /** When true, [commitSwap] fails before it writes anything (it is one step: all or none). */
    var failOnCommit = false

    /** When set, [commitSwap] waits for this (a slow disk) before it writes. */
    @Volatile var commitGate: CompletableDeferred<Unit>? = null

    override val unsavedCount: StateFlow<Int> get() = _unsaved
    override val discardableCount: StateFlow<Int> get() = _discardable
    override val lastSeq: StateFlow<Long> get() = _last
    override val baseUpToSeq: StateFlow<Long> get() = _base
    override val savedUpToSeq: StateFlow<Long> get() = _saved

    /** The operation of each entry appended through [append] (WO-17: undo and replay tests need to see the real operations); entries made by [initialEntries] are plain highlights. */
    private val opsBySeq = HashMap<Long, EditOp>()

    private fun entry(seq: Long) = EditJournalEntry(DocumentId("doc-1"), seq, 0L, opsBySeq[seq] ?: EditOp.AddHighlight(0, emptyList(), 0))

    private fun refresh() {
        _unsaved.value = seqs.count { it > maxOf(_saved.value, pending ?: 0L) }
        _discardable.value = seqs.count { it > maxOf(_base.value, _saved.value, pending ?: 0L) }
    }

    override suspend fun markSavedNotSwapped(upToSeq: Long, record: OpenRecord) {
        calls += "markSavedNotSwapped($upToSeq)"
        pending = upToSeq
        recordWritten = record
        refresh()
    }

    override suspend fun savedNotSwappedUpTo(): Long? = pending

    override suspend fun openRecord(): OpenRecord? = recordWritten

    /** When true, [entriesAfterBase] fails (the journal file cannot be read). */
    var failOnRead = false

    override suspend fun entriesAfterBase(): List<EditJournalEntry> {
        calls += "entriesAfterBase"
        if (failOnRead) throw java.io.IOException("the journal could not be read")
        return seqs.filter { it > _base.value }.map { entry(it) }
    }

    override suspend fun entriesAfter(seq: Long): List<EditJournalEntry> {
        calls += "entriesAfter($seq)"
        return seqs.filter { it > seq }.map { entry(it) }
    }

    /** When true, [append] fails before it writes anything (the disk is full). */
    var failOnAppend = false

    override suspend fun append(op: EditOp): EditJournalEntry {
        if (failOnAppend) throw java.io.IOException("the journal could not be written")
        val seq = _last.value + 1 // never reused, also after a discard
        calls += "append($seq)"
        opsBySeq[seq] = op
        seqs += seq
        _last.value = seq
        refresh()
        return entry(seq)
    }

    override suspend fun commitSwap(newWorkingCopy: File, baseUpToSeq: Long, promoteSaved: Boolean) {
        commitGate?.await()
        if (failOnCommit) throw java.io.IOException("the ledger could not be written")
        calls += "commitSwap($baseUpToSeq, promote=$promoteSaved)"
        address = newWorkingCopy
        _base.value = baseUpToSeq
        if (promoteSaved) {
            _saved.value = baseUpToSeq
            pending = null
        }
        refresh()
    }

    override suspend fun discardUnsaved() {
        calls += "discardUnsaved"
        val keepUpTo = maxOf(_base.value, _saved.value, pending ?: 0L)
        seqs.removeAll { it > keepUpTo }
        refresh()
    }

    override suspend fun discardUpTo(seq: Long, restoredRecord: OpenRecord) {
        calls += "discardUpTo($seq)"
        recordWritten = restoredRecord
        seqs.removeAll { it <= seq }
        _base.value = 0
        _saved.value = 0
        pending = null
        refresh()
    }
}

/** What the swap does and marks, the edit path, the save-in-progress flag, the stale-handle retry and the stub ledger. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLedgerTest {
    private val tile = TileRequest(page = 0, scale = 1f, left = 0, top = 0, width = 512, height = 512)
    private val copy = File("working-copies/Čačak.pdf")

    private fun TestScope.session(engine: FakeEngine, ledger: EditLedger = EditLedger.NotBuiltYet) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = ledger)

    // ---------------------------------------------------------------- what the swap marks, and in which order

    @Test fun `the end of a save is one commitSwap that promotes the saved mark`() = runTest {
        val ledger = FakeLedger(initialEntries = 3)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        ledger.markSavedNotSwapped(3, OpenRecord(sizeBytes = 2_600, modifiedMillis = 1_700_000_000_000, sha256 = "ab"))
        assertEquals("not counted as unsaved from Match on", 0, ledger.unsavedCount.value)
        assertEquals("but not saved until the swap", 0L, ledger.savedUpToSeq.value)
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 3)
        assertTrue(result is OpenResult.Opened)
        assertEquals(3L, ledger.savedUpToSeq.value)
        assertEquals(3L, ledger.baseUpToSeq.value)
        assertEquals("the saved entries stop counting as unsaved", 0, ledger.unsavedCount.value)
        assertSame("the new address is persisted in the same step", copy, ledger.address)
        assertEquals(listOf("markSavedNotSwapped(3)", "commitSwap(3, promote=true)"), ledger.calls)
        s.close()
    }

    /** The order of the whole swap, with the replay in it: no mark call before the replay succeeded, and exactly one commitSwap after it. */
    @Test fun `no mark moves before the replay succeeded and exactly one commitSwap follows it`() = runTest {
        val ledger = FakeLedger(initialEntries = 4)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        ledger.markSavedNotSwapped(3, OpenRecord(null, null, null))
        s.reloadHook = ReloadHook { _, entries ->
            ledger.calls += "replay(${entries.map { it.seq }})"
            assertEquals("the base mark has not moved when the replay runs", 0L, ledger.baseUpToSeq.value)
        }
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 3)
        assertTrue(result is OpenResult.Opened)
        assertEquals(
            listOf("markSavedNotSwapped(3)", "entriesAfter(3)", "replay([4])", "commitSwap(3, promote=true)"),
            ledger.calls,
        )
        assertEquals(1, ledger.calls.count { it.startsWith("commitSwap") })
        s.close()
    }

    @Test fun `the switch to the working copy moves only the base mark and nothing counts as saved`() = runTest {
        val ledger = FakeLedger(initialEntries = 5) // five edits were made on the original before the working copy was ready
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 5)
        assertEquals("the base now contains those entries", 5L, ledger.baseUpToSeq.value)
        assertEquals("but none of them is saved", 0L, ledger.savedUpToSeq.value)
        assertEquals("and they still count as unsaved", 5, ledger.unsavedCount.value)
        assertEquals(listOf("commitSwap(5, promote=false)"), ledger.calls)
        s.close()
    }

    @Test fun `the base becoming the kept new version after Later or S1 marks nothing as saved either`() = runTest {
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 2)
        assertEquals(0L, ledger.savedUpToSeq.value)
        assertEquals(2, ledger.unsavedCount.value)
        s.close()
    }

    @Test fun `a saved-but-not-swapped mark for another seq is not promoted by a swap of this seq`() = runTest {
        val ledger = FakeLedger(initialEntries = 4)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        ledger.markSavedNotSwapped(2, OpenRecord(null, null, null))
        s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 4)
        assertEquals("the mark was for seq 2, the swap is for seq 4: nothing is promoted", 0L, ledger.savedUpToSeq.value)
        assertEquals(listOf("markSavedNotSwapped(2)", "commitSwap(4, promote=false)"), ledger.calls)
        s.close()
    }

    @Test fun `a swap without a seq does not touch the ledger`() = runTest {
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        s.swapBase(FakeFile(pages = 3))
        assertTrue(ledger.calls.isEmpty())
        s.close()
    }

    @Test fun `a swap that fails to open the new file moves no mark`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 3)
        val s = session(engine, ledger)
        s.open(noFile, null)
        ledger.markSavedNotSwapped(3, OpenRecord(null, null, null))
        engine.cannotOpenBecause = CannotOpenReason.Damaged
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 3)
        assertTrue(result is OpenResult.Failed)
        assertEquals("still not saved", 0L, ledger.savedUpToSeq.value)
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals(listOf("markSavedNotSwapped(3)"), ledger.calls)
        s.close()
    }

    @Test fun `a ledger that cannot be written keeps the old base, closes the new handle and passes the error on`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 1).also { it.failOnCommit = true }
        val s = session(engine, ledger)
        s.open(noFile, null)
        val oldHandle = engine.openDocuments.keys.single()
        assertThrows(java.io.IOException::class.java) {
            kotlinx.coroutines.runBlocking { s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 1) }
        }
        assertEquals("the old document is still the one open", listOf(oldHandle), engine.openDocuments.keys.toList())
        assertEquals(SessionState.Open(3), s.state.value)
        assertNull("nothing was persisted", ledger.address)
        s.close()
    }

    // ---------------------------------------------------------------- the replay before the swap

    @Test fun `a swap replays the entries after the new base onto the new handle before it commits, and the old document keeps showing`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 4)
        val s = session(engine, ledger)
        s.open(noFile, null)
        val oldHandle = engine.openDocuments.keys.single()
        val seen = mutableListOf<String>()
        val states = mutableListOf<SessionState>()
        s.reloadHook = ReloadHook { handle, entries ->
            seen += "hook(base=${ledger.baseUpToSeq.value}, entries=${entries.map { it.seq }}, openDocuments=${engine.openDocuments.size}, oldStillOpen=${oldHandle in engine.openDocuments})"
            states += s.state.value
            assertTrue("the hook gets the NEW handle", handle != oldHandle)
        }
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 2)
        assertTrue(result is OpenResult.Opened)
        assertEquals(
            "once, before any mark moved, with the entries after seq 2, with both documents open so the old one keeps showing",
            listOf("hook(base=0, entries=[3, 4], openDocuments=2, oldStillOpen=true)"),
            seen,
        )
        assertTrue("the screens never saw Reloading: $states", states.single() is SessionState.Open)
        assertEquals("then the old one was closed", 1, engine.openDocuments.size)
        assertEquals("a swap is not a reload", 0, s.reloads.value)
        s.close()
    }

    @Test fun `a replay that fails during a swap closes only the new handle, moves nothing, and the old document keeps showing`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger)
        val oldFile = FakeFile(pages = 3)
        s.open(oldFile, null)
        s.attachWorkingCopy(File("working-copies/Ćuprija.pdf"))
        val oldHandle = engine.openDocuments.keys.single()
        s.reloadHook = ReloadHook { _, _ -> throw IllegalStateException("the edits could not be put back") }
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 2)
        assertTrue("the caller must not take its last save step: $result", result is OpenResult.Failed)
        assertEquals("the old document goes on, like after a failed open", SessionState.Open(3), s.state.value)
        assertEquals("only the new handle was closed", listOf(oldHandle), engine.openDocuments.keys.toList())
        assertTrue("no mark moved and nothing was committed: ${ledger.calls}", ledger.calls.none { it.startsWith("commitSwap") })
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals(File("working-copies/Ćuprija.pdf"), s.workingCopy.value)
        assertNotNull(s.renderTile(tile))
        engine.emitDied()
        advanceUntilIdle()
        assertSame("a restart still reloads the old base", oldFile, engine.lastOpenedSource)
        s.close()
    }

    /**
     * The caller gives up while the replay hangs. Nothing has moved yet, so the old document and the old marks agree, and so do they after a restart.
     */
    @Test fun `a swap cancelled while its replay hangs changes nothing`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger)
        val oldFile = FakeFile(pages = 3)
        val newFile = FakeFile(pages = 3)
        s.open(oldFile, null)
        s.reloadHook = ReloadHook { _, _ -> awaitCancellation() } // the replay never finishes
        val swap = launch { s.swapBase(newFile, newWorkingCopy = copy, baseUpToSeq = 2) }
        advanceTimeBy(100) // the new file is open, the replay hangs
        swap.cancel() // the caller gives up
        advanceUntilIdle()
        s.reloadHook = null
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals("only the old document is open", 1, engine.openDocuments.size)
        engine.emitDied() // the engine restarts
        advanceUntilIdle()
        assertEquals(SessionState.Open(3), s.state.value)
        assertSame("the old base is reopened, and the old marks agree with it", oldFile, engine.lastOpenedSource)
        s.close()
    }

    /** A replay that never finishes and is not cancelled is cut off, and the swap fails without changing anything. */
    @Test fun `a replay that never finishes is cut off and the swap fails without changing anything`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger)
        s.open(noFile, null)
        s.reloadHook = ReloadHook { _, _ -> awaitCancellation() }
        val result = async { s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 2) }
        advanceTimeBy(DocumentSession.REPLAY_TIMEOUT_MILLIS + 1_000)
        assertTrue(result.await() is OpenResult.Failed)
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals(1, engine.openDocuments.size)
        assertTrue(ledger.calls.none { it.startsWith("commitSwap") })
        s.close()
    }

    /**
     * builder-2's probe, in its new form: the ledger call and the switch cannot be cancelled. The caller gives up while the ledger is writing; the write
     * finishes, the session switches to the new base, and after an engine restart the session reopens the NEW file, in agreement with the marks.
     */
    @Test fun `a swap cancelled while the ledger writes still completes as one step`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2).also { it.commitGate = CompletableDeferred() }
        val s = session(engine, ledger)
        val oldFile = FakeFile(pages = 3)
        val newFile = FakeFile(pages = 3)
        s.open(oldFile, null)
        val swap = launch { s.swapBase(newFile, newWorkingCopy = copy, baseUpToSeq = 2) }
        advanceTimeBy(100) // the new file is open and the ledger is writing (slowly)
        swap.cancel() // the caller gives up
        advanceUntilIdle()
        ledger.commitGate!!.complete(Unit) // the write finishes
        advanceUntilIdle()
        assertEquals("the marks moved", 2L, ledger.baseUpToSeq.value)
        assertEquals("only the new document is open", 1, engine.openDocuments.size)
        assertEquals(SessionState.Open(3), s.state.value)
        assertSame("the address is the new one", copy, s.workingCopy.value)
        engine.emitDied()
        advanceUntilIdle()
        assertSame("a restart reopens the new base, in agreement with the marks", newFile, engine.lastOpenedSource)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    // ---------------------------------------------------------------- the edit path

    @Test fun `an edit is applied to the live handle and then journaled`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(engine, ledger)
        s.open(noFile, null)
        var appliedTo: DocumentHandle? = null
        val entry = s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0xFFFF00)) { handle ->
            appliedTo = handle
            ledger.calls += "apply"
        }
        assertEquals(engine.openDocuments.keys.single(), appliedTo)
        assertEquals(2L, entry.seq)
        assertEquals(listOf("apply", "append(2)"), ledger.calls)
        s.close()
    }

    @Test fun `an edit that fails to apply is not journaled`() = runTest {
        val ledger = FakeLedger()
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        assertThrows(java.io.IOException::class.java) {
            kotlinx.coroutines.runBlocking { s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0)) { throw java.io.IOException("the engine refused it") } }
        }
        assertTrue(ledger.calls.isEmpty())
        s.close()
    }

    @Test fun `an edit submitted during a manual save waits and lands after it`() = runTest {
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        val release = CompletableDeferred<Unit>()
        val save = async { s.runSave { release.await(); ledger.calls += "save done" } }
        advanceUntilIdle()
        assertTrue(s.saveInProgress.value)
        val edit = async { s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0)) { ledger.calls += "apply" } }
        advanceUntilIdle()
        assertTrue("the edit has not been applied while the save runs: ${ledger.calls}", ledger.calls.isEmpty())
        release.complete(Unit)
        save.await()
        edit.await()
        assertEquals(listOf("save done", "apply", "append(2)"), ledger.calls)
        s.close()
    }

    @Test fun `a save that swaps inside runSave is not blocked by a waiting edit`() = runTest {
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(FakeEngine(), ledger)
        s.open(noFile, null)
        val gate = CompletableDeferred<Unit>()
        val save = async { s.runSave { gate.await(); s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 1) } }
        advanceUntilIdle()
        val edit = async { s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0)) { } }
        advanceUntilIdle()
        gate.complete(Unit)
        assertTrue(save.await() is OpenResult.Opened)
        edit.await()
        assertEquals(listOf("commitSwap(1, promote=false)", "append(2)"), ledger.calls)
        s.close()
    }

    @Test fun `after discardUpTo the open record is the restored one`() = runTest {
        val ledger = FakeLedger(initialEntries = 3)
        val saved = OpenRecord(sizeBytes = 2_600, modifiedMillis = 1_700_000_000_000, sha256 = "ab")
        val restored = OpenRecord(sizeBytes = 2_100, modifiedMillis = 1_600_000_000_000, sha256 = "cd")
        ledger.markSavedNotSwapped(3, saved)
        assertEquals(saved, ledger.openRecord())
        ledger.discardUpTo(3, restored)
        assertEquals(restored, ledger.openRecord())
        assertNull("the pending mark is gone too", ledger.savedNotSwappedUpTo())
        assertEquals(0L, ledger.baseUpToSeq.value)
        assertEquals(0L, ledger.savedUpToSeq.value)
    }

    @Test fun `an edit submitted during a swap waits and lands on the new handle`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 2)
        val s = session(engine, ledger)
        s.open(noFile, null)
        val oldHandle = engine.openDocuments.keys.single()
        val replayGate = CompletableDeferred<Unit>()
        s.reloadHook = ReloadHook { _, _ -> replayGate.await() } // the swap is busy replaying
        val swap = async { s.swapBase(FakeFile(pages = 3), newWorkingCopy = copy, baseUpToSeq = 2) }
        advanceTimeBy(1_000) // not advanceUntilIdle: that would run the 60 s replay time limit out
        var appliedTo: DocumentHandle? = null
        val edit = async {
            s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0)) { handle ->
                appliedTo = handle
                ledger.calls += "apply"
            }
        }
        advanceTimeBy(1_000)
        assertNull("the edit waits while the swap runs", appliedTo)
        replayGate.complete(Unit)
        assertTrue(swap.await() is OpenResult.Opened)
        edit.await()
        assertNotNull(appliedTo)
        assertTrue("the edit went to the NEW handle, not the old one", appliedTo != oldHandle)
        assertEquals(engine.openDocuments.keys.single(), appliedTo)
        assertEquals("and it was journaled after the swap committed", listOf("entriesAfter(2)", "commitSwap(2, promote=false)", "apply", "append(3)"), ledger.calls)
        s.close()
    }

    @Test fun `an edit submitted during a reload waits for the new document`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger(initialEntries = 1)
        val s = session(engine, ledger)
        s.open(noFile, null)
        engine.openGate = CompletableDeferred() // the new engine process is slow
        engine.emitDied()
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Reloading)
        var appliedTo: DocumentHandle? = null
        val edit = async { s.applyEdit(EditOp.AddHighlight(0, emptyList(), 0)) { appliedTo = it } }
        advanceUntilIdle()
        assertNull(appliedTo)
        engine.openGate!!.complete(Unit)
        advanceUntilIdle()
        edit.await()
        assertEquals("the edit went to the document of the new process", engine.openDocuments.keys.single(), appliedTo)
        s.close()
    }

    // ---------------------------------------------------------------- the stub ledger

    @Test fun `the stub ledger fails loudly instead of answering`() = runTest {
        val ledger = EditLedger.NotBuiltYet
        assertThrows(NotImplementedYet::class.java) { ledger.unsavedCount }
        assertThrows(NotImplementedYet::class.java) { ledger.lastSeq }
        assertThrows(NotImplementedYet::class.java) { ledger.baseUpToSeq }
        assertThrows(NotImplementedYet::class.java) { ledger.savedUpToSeq }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.markSavedNotSwapped(1, OpenRecord(null, null, null)) } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.savedNotSwappedUpTo() } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.openRecord() } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.entriesAfterBase() } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.entriesAfter(1) } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.append(EditOp.AddHighlight(0, emptyList(), 0)) } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.commitSwap(File("x.pdf"), 1, false) } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.discardUnsaved() } }
        assertThrows(NotImplementedYet::class.java) { kotlinx.coroutines.runBlocking { ledger.discardUpTo(3, OpenRecord(null, null, null)) } }
        // and a session with the stub still opens, reloads without a hook, and swaps without a seq
        val s = session(FakeEngine())
        s.open(noFile, null)
        s.swapBase(FakeFile(pages = 3))
        s.close()
    }

    // ---------------------------------------------------------------- editing waits during a manual save

    @Test fun `a save is in progress exactly while the save block runs, also when it fails`() = runTest {
        val s = session(FakeEngine())
        assertFalse(s.saveInProgress.value)
        val release = CompletableDeferred<Unit>()
        val save = async { s.runSave { release.await() } }
        advanceUntilIdle()
        assertTrue(s.saveInProgress.value)
        var edited = false
        val waiting = launch {
            s.awaitNoSave()
            edited = true
        }
        advanceUntilIdle()
        assertFalse("an edit tool waits while the save runs", edited)
        release.complete(Unit)
        save.await()
        waiting.join()
        assertTrue(edited)
        assertFalse(s.saveInProgress.value)
        assertThrows(java.io.IOException::class.java) { kotlinx.coroutines.runBlocking { s.runSave<Unit> { throw java.io.IOException("disk full") } } }
        assertFalse("a failed save is not in progress any more", s.saveInProgress.value)
    }

    // ---------------------------------------------------------------- a tile racing a swap

    @Test fun `a tile request that raced a swap is drawn with the new handle`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.renderGate = CompletableDeferred() // the render has read the old handle and waits for the engine
        val tileRequest = async { s.renderTile(tile) }
        advanceUntilIdle()
        s.swapBase(FakeFile(pages = 3)) // the old handle is closed
        engine.renderGate!!.complete(Unit)
        advanceUntilIdle()
        assertNotNull("the tile was drawn, not left blank", tileRequest.await())
        assertEquals("one try with the old handle, one with the new", 2, engine.renderCalls)
        assertNull((s.state.value as? SessionState.Failed))
        s.close()
    }

    @Test fun `a render that fails with the handle unchanged is a real failure and is passed on`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.openDocuments.clear() // the engine forgot the document without anyone swapping: a real failure
        assertThrows(java.io.IOException::class.java) { kotlinx.coroutines.runBlocking { s.renderTile(tile) } }
        assertEquals("not retried", 1, engine.renderCalls)
        s.close()
    }
}

/** The ledger of each document: the same id gives the same ledger. */
class EditLedgersTest {
    @Test fun `the stub gives the same stub ledger for every id`() {
        val ledgers = EditLedgers.NotBuiltYet
        val a = ledgers.forDocument(DocumentId("Čačak"))
        assertTrue(a === ledgers.forDocument(DocumentId("Čačak")))
        assertTrue(a === ledgers.forDocument(DocumentId("Ćuprija")))
        assertTrue(a === EditLedger.NotBuiltYet)
    }
}
