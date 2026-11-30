// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Switching the base file after a save, the edit layer's reload hook, and the reload and close rules that need tests which can fail. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionBaseAndReloadTest {
    private val tile = TileRequest(page = 0, scale = 1f, left = 0, top = 0, width = 512, height = 512)

    private fun TestScope.session(engine: FakeEngine, id: String = "doc-1", ledger: EditLedger = FakeLedger()) =
        DocumentSession(DocumentId(id), engine, this, null, retryDelayMillis = 10, edits = ledger)

    // ---------------------------------------------------------------- swapBase

    @Test fun `a swap keeps the place and the revision, shows no Opening, and closes the old document`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        val oldFile = FakeFile(pages = 3)
        s.open(oldFile, null)
        val here = Place(page = 2, centerX = 0.4f, centerY = 0.6f, zoom = 1f)
        s.updatePlace(here)
        val revision = s.revision.value
        val oldHandle = engine.openDocuments.keys.single()
        val seen = mutableListOf<SessionState>()
        val recording = launch { s.state.collect { seen += it } }
        advanceUntilIdle()
        val newFile = FakeFile(pages = 3)
        val result = s.swapBase(newFile)
        advanceUntilIdle()
        recording.cancel()
        assertTrue(result is OpenResult.Opened)
        assertEquals("the place is untouched", here, s.place.value)
        assertEquals("the pictures are the same: the revision is kept", revision, s.revision.value)
        assertTrue("Opening was never shown: $seen", seen.none { it is SessionState.Opening || it is SessionState.Reloading })
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals("only the new document is open in the engine", 1, engine.openDocuments.size)
        assertNotEquals(oldHandle, engine.openDocuments.keys.single())
        assertNotNull("and it draws", s.renderTile(tile))
        s.close()
    }

    @Test fun `a swap carries what the engine keeps for the old handle to the new one before the old one is closed`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val oldHandle = engine.openDocuments.keys.single()
        s.swapBase(FakeFile(pages = 3))
        advanceUntilIdle()
        val newHandle = engine.openDocuments.keys.single()
        val (from, to, stillOpen) = engine.carriedAuthors.single()
        assertEquals(oldHandle, from)
        assertEquals(newHandle, to)
        assertTrue("the old handle was still open when the engine was asked (its memory is dropped when it closes)", stillOpen)
        s.close()
    }

    @Test fun `the new base follows the repaired answer and an engine restart reloads from it`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 3, repaired = true), null)
        assertTrue(s.wasRepaired.value)
        val newFile = FakeFile(pages = 3, repaired = false)
        s.swapBase(newFile)
        assertFalse("the saved copy is not repaired", s.wasRepaired.value)
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(SessionState.Open(3), s.state.value)
        assertSame("the restart reopened the new base, not the old one", newFile, engine.lastOpenedSource)
        s.close()
    }

    @Test fun `a swap that fails keeps the old document open and drawing, and says why`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val revision = s.revision.value
        val oldHandle = engine.openDocuments.keys.single()
        engine.cannotOpenBecause = CannotOpenReason.Damaged
        val result = s.swapBase(FakeFile(pages = 3))
        engine.cannotOpenBecause = null
        assertEquals(OpenResult.Failed(CannotOpenReason.Damaged), result)
        assertEquals("still open", SessionState.Open(3), s.state.value)
        assertEquals(revision, s.revision.value)
        assertEquals("the old document is still the one in the engine", listOf(oldHandle), engine.openDocuments.keys.toList())
        assertNotNull("and it still draws", s.renderTile(tile))
        s.close()
    }

    @Test fun `a swap that fails does not change what a restart reloads`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        val oldFile = FakeFile(pages = 3)
        s.open(oldFile, null)
        engine.cannotOpenBecause = CannotOpenReason.NotFound
        s.swapBase(FakeFile(pages = 3))
        engine.cannotOpenBecause = null
        engine.emitDied()
        advanceUntilIdle()
        assertSame(oldFile, engine.lastOpenedSource)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    @Test fun `a swap that fails leaves the old working-copy address, the old handle and the old source in place`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        val oldFile = FakeFile(pages = 3)
        val oldCopy = File("working-copies/Čačak.pdf")
        s.open(oldFile, null)
        s.attachWorkingCopy(oldCopy)
        val oldHandle = engine.openDocuments.keys.single()
        engine.cannotOpenBecause = CannotOpenReason.Damaged
        val result = s.swapBase(FakeFile(pages = 3), newWorkingCopy = File("working-copies/Ćuprija.pdf"))
        engine.cannotOpenBecause = null
        assertTrue("the failure is what the caller gets, so it writes no 'saved up to here' mark", result is OpenResult.Failed)
        assertSame("the old address stays", oldCopy, s.workingCopy.value)
        assertEquals("the old handle stays", listOf(oldHandle), engine.openDocuments.keys.toList())
        engine.emitDied()
        advanceUntilIdle()
        assertSame("a restart still reloads the old base", oldFile, engine.lastOpenedSource)
        s.close()
    }

    @Test fun `a swap that works sets the new address, the new source and the new handle together and says so`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        val oldCopy = File("working-copies/Čačak.pdf")
        val newCopy = File("working-copies/Ćuprija.pdf")
        s.open(FakeFile(pages = 3), null)
        s.attachWorkingCopy(oldCopy)
        val newFile = FakeFile(pages = 3)
        val result = s.swapBase(newFile, newWorkingCopy = newCopy)
        assertTrue("Opened is the success signal the journal's 'saved up to here' mark hangs on", result is OpenResult.Opened)
        assertSame(newCopy, s.workingCopy.value)
        assertEquals((result as OpenResult.Opened).handle, engine.openDocuments.keys.single())
        engine.emitDied()
        advanceUntilIdle()
        assertSame(newFile, engine.lastOpenedSource)
        s.close()
    }

    @Test fun `a swap without a new address leaves the working-copy address as it is`() = runTest {
        val s = session(FakeEngine())
        val copy = File("working-copies/Šabac.pdf")
        s.open(noFile, null)
        s.attachWorkingCopy(copy)
        s.swapBase(FakeFile(pages = 3))
        assertSame(copy, s.workingCopy.value)
        s.close()
    }

    @Test fun `a swap takes the repaired answer of the new file, both ways`() = runTest {
        val s = session(FakeEngine())
        s.open(FakeFile(pages = 3, repaired = false), null)
        assertFalse(s.wasRepaired.value)
        s.swapBase(FakeFile(pages = 3, repaired = true))
        assertTrue(s.wasRepaired.value)
        s.swapBase(FakeFile(pages = 3, repaired = false))
        assertFalse(s.wasRepaired.value)
        s.close()
    }

    @Test fun `a swap with no document open is refused`() = runTest {
        val s = session(FakeEngine())
        var refused = false
        try {
            s.swapBase(FakeFile(pages = 3))
        } catch (_: IllegalStateException) {
            refused = true
        }
        assertTrue(refused)
    }

    // ---------------------------------------------------------------- the reload hook

    @Test fun `the hook runs once per reload with the new handle, while the state is Reloading`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val calls = mutableListOf<DocumentHandle>()
        val stateInHook = mutableListOf<SessionState>()
        s.reloadHook = ReloadHook { handle, _ ->
            calls += handle
            stateInHook += s.state.value
        }
        assertEquals(0, s.reloads.value)
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals("once", 1, calls.size)
        assertEquals("with the handle of the document the engine just opened", engine.openDocuments.keys.single(), calls.single())
        assertTrue("the screens still show Reloading while it runs: $stateInHook", stateInHook.single() is SessionState.Reloading)
        assertEquals(1, s.reloads.value)
        engine.emitDied()
        advanceUntilIdle()
        assertEquals("a second reload runs it a second time", 2, calls.size)
        assertEquals(2, s.reloads.value)
        s.close()
    }

    @Test fun `the hook runs once for open, with the entries after the base mark, and not for a swap that has no seq`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, ledger = FakeLedger(initialEntries = 2))
        val seen = mutableListOf<List<Long>>()
        s.reloadHook = ReloadHook { _, entries -> seen += entries.map { it.seq } }
        s.open(noFile, null)
        assertEquals("open replays the journal's entries before Open", listOf(listOf(1L, 2L)), seen)
        s.swapBase(FakeFile(pages = 3))
        assertEquals("a swap without a seq replays nothing", 1, seen.size)
        assertEquals("open is not a reload", 0, s.reloads.value)
        s.close()
    }

    @Test fun `an open whose replay throws opens the file again read-only, and is not Failed`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, ledger = FakeLedger(initialEntries = 1))
        s.reloadHook = ReloadHook { _, _ -> throw IllegalStateException("the edits could not be put back") }
        val result = s.open(noFile, null)
        assertTrue("opened: $result", result is OpenResult.Opened)
        assertEquals(SessionState.Open(3), s.state.value)
        assertTrue(s.readOnly.value)
        assertEquals("the half-restored document was closed again; only the read-only one is open", 1, engine.openDocuments.size)
        s.close()
    }

    @Test fun `a hook that throws leaves the session Failed, never Open and silent`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.reloadHook = ReloadHook { _, _ -> throw IllegalStateException("the edit journal could not be replayed") }
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(SessionState.Failed(CannotOpenReason.Unknown), s.state.value)
        assertEquals("a failed reload does not count", 0, s.reloads.value)
        assertTrue("the half-restored document was closed again", engine.openDocuments.isEmpty())
        assertFalse(s.wasRepaired.value)
        s.close()
    }

    @Test fun `a hook that throws is not tried again by the reload loop`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        var calls = 0
        s.reloadHook = ReloadHook { _, _ ->
            calls++
            throw IllegalStateException("replay failed")
        }
        engine.emitDied()
        advanceUntilIdle()
        assertEquals("one try of the hook, no hidden retry", 1, calls)
        assertEquals("one open for the session and one for the reload", 2, engine.openCalls)
        s.close()
    }

    // ---------------------------------------------------------------- tests that need the fix to pass

    /**
     * Only the session's own scope can finish this reload: the engine dies WITHOUT announcing it (no Died event, so the watcher does nothing),
     * the caller that found out is cancelled while the reload waits for the engine, and the engine then answers.
     */
    @Test fun `a reload finishes in the session's scope when the caller is cancelled and no Died event was sent`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.openGate = CompletableDeferred()
        engine.dieSilentlyOnNextRender = true
        val caller = async { s.renderTile(tile) }
        advanceUntilIdle()
        assertTrue("the caller found the engine dead and the reload waits for it", s.state.value is SessionState.Reloading)
        caller.cancel()
        advanceUntilIdle()
        engine.openGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the reload went on without its caller", SessionState.Open(3), s.state.value)
        s.close()
    }

    /** A reload that waits for an engine that never answers must not hold up close(): it returns without sitting out the engine's deadlines. */
    @Test fun `close returns at once while a reload waits for an engine that never answers`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.openGate = CompletableDeferred() // never completed: the new engine process hangs
        engine.emitDied()
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Reloading)
        val timeBefore = testScheduler.currentTime
        val closing = launch { s.close() }
        advanceTimeBy(1_000)
        assertTrue("close finished within a virtual second, not after the engine's three tries", closing.isCompleted)
        assertTrue(testScheduler.currentTime - timeBefore <= 1_000)
        assertEquals(SessionState.Closed, s.state.value)
    }

    @Test fun `close returns at once while a reload keeps failing`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.failNextOpens = 100
        engine.emitDied()
        advanceTimeBy(5) // the first reload try has failed and the reload waits for its next try
        val closing = launch { s.close() }
        advanceTimeBy(1_000)
        assertTrue(closing.isCompleted)
        assertEquals(SessionState.Closed, s.state.value)
        advanceUntilIdle()
        assertEquals("it stays closed", SessionState.Closed, s.state.value)
    }
}
