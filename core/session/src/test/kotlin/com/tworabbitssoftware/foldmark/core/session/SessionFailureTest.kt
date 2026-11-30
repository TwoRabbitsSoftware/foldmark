// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** No failure of the engine may leave the session half way or close the app: every one becomes a state. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionFailureTest {
    private val tile = TileRequest(page = 0, scale = 1f, left = 0, top = 0, width = 512, height = 512)

    private fun TestScope.session(engine: FakeEngine, id: String = "doc-1") =
        DocumentSession(DocumentId(id), engine, this, null, retryDelayMillis = 10, edits = FakeLedger())

    // ---------------------------------------------------------------- an engine that dies while opening

    @Test fun `an engine that dies on two opens in a row leaves the state Failed and throws nothing`() = runTest {
        val engine = FakeEngine()
        engine.dieOnNextOpens = 2
        val s = session(engine)
        val result = s.open(noFile, null)
        assertEquals(OpenResult.Failed(CannotOpenReason.Damaged), result)
        assertEquals(SessionState.Failed(CannotOpenReason.Damaged), s.state.value)
        assertEquals("one try and one retry", 2, engine.openCalls)
        s.close()
    }

    @Test fun `an engine that dies once while opening is tried again and the document opens`() = runTest {
        val engine = FakeEngine()
        engine.dieOnNextOpens = 1
        val s = session(engine)
        assertTrue(s.open(noFile, null) is OpenResult.Opened)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    @Test fun `a file that cannot be read says why`() = runTest {
        for (reason in listOf(CannotOpenReason.NotFound, CannotOpenReason.NoAccess, CannotOpenReason.Empty)) {
            val engine = FakeEngine()
            engine.cannotOpenBecause = reason
            val s = session(engine)
            assertEquals(OpenResult.Failed(reason), s.open(noFile, null))
            assertEquals(SessionState.Failed(reason), s.state.value)
        }
    }

    @Test fun `the state is never left at Opening, also when the caller is cancelled`() = runTest {
        val engine = FakeEngine()
        engine.openGate = CompletableDeferred()
        val s = session(engine)
        val job = launch { s.open(noFile, null) }
        advanceUntilIdle()
        assertEquals(SessionState.Opening, s.state.value)
        job.cancel()
        advanceUntilIdle()
        assertFalse(s.state.value == SessionState.Opening)
    }

    @Test fun `a session can open the same file again after it failed`() = runTest {
        val engine = FakeEngine()
        engine.failNextOpens = 1
        val s = session(engine)
        assertTrue(s.open(noFile, null) is OpenResult.Failed)
        assertTrue(s.state.value is SessionState.Failed)
        assertTrue(s.open(noFile, null) is OpenResult.Opened)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    // ---------------------------------------------------------------- the picture revision

    @Test fun `the revision goes up on every open, stays through a reload and goes up on a page-changing edit`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        assertEquals(0, s.revision.value)
        s.open(noFile, null)
        assertEquals(1, s.revision.value)
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals("a reload reopens the same content", 1, s.revision.value)
        s.open(noFile, null) // the same document opened again, for example after a save
        assertEquals(2, s.revision.value)
        s.pagesChanged()
        assertEquals(3, s.revision.value)
        s.close()
    }

    @Test fun `a change of one page counts that page only, the document revision stays, and an open or a change of every page starts over`() = runTest {
        val s = session(FakeEngine())
        assertEquals(emptyMap<Int, Int>(), s.pageRevisions.value)
        s.open(noFile, null)
        val revision = s.revision.value
        s.pageChanged(1)
        s.pageChanged(1)
        s.pageChanged(2)
        assertEquals("page 1 twice, page 2 once, page 0 never (absent)", mapOf(1 to 2, 2 to 1), s.pageRevisions.value)
        assertEquals("the document's own revision did not move: no page but the changed ones is drawn again", revision, s.revision.value)
        s.pagesChanged() // every page (a discard, a restore): a new document revision
        assertEquals(revision + 1, s.revision.value)
        s.open(noFile, null)
        assertEquals("a new open starts the pages' counts over", emptyMap<Int, Int>(), s.pageRevisions.value)
        s.close()
    }

    @Test fun `the viewer says which count of a page it has drawn, it only goes up, and an open starts it over`() = runTest {
        val s = session(FakeEngine())
        s.open(noFile, null)
        assertEquals(emptyMap<Int, Int>(), s.pageRevisionsDrawn.value)
        s.pageDrawn(1, 2)
        s.pageDrawn(1, 1) // a late, older answer does not take it back
        s.pageDrawn(0, 1)
        assertEquals(mapOf(1 to 2, 0 to 1), s.pageRevisionsDrawn.value)
        s.open(noFile, null)
        assertEquals("a new open starts over", emptyMap<Int, Int>(), s.pageRevisionsDrawn.value)
        s.close()
    }

    @Test fun `opening another file in the same session closes the first one in the engine`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 3), null)
        val first = engine.openDocuments.keys.single()
        s.open(FakeFile(pages = 7), null)
        assertEquals(SessionState.Open(7), s.state.value)
        assertEquals("only the second document is open", 1, engine.openDocuments.size)
        assertNotEquals(first, engine.openDocuments.keys.single())
        s.close()
        assertTrue(engine.openDocuments.isEmpty())
    }

    // ---------------------------------------------------------------- sessions and the engine

    @Test fun `two sessions each keep their own document, and closing one leaves the other open`() = runTest {
        val engine = FakeEngine()
        val a = session(engine, "Čačak")
        val b = session(engine, "Ćuprija")
        a.open(FakeFile(pages = 3), null)
        b.open(FakeFile(pages = 9), null)
        assertEquals(2, engine.openDocuments.size)
        assertNotEquals(a.pageCountOrNull(), b.pageCountOrNull())
        a.close()
        assertEquals(1, engine.openDocuments.size)
        assertEquals(SessionState.Open(9), b.state.value)
        assertTrue(b.renderTile(tile) != null)
        b.close()
    }

    private fun DocumentSession.pageCountOrNull() = (state.value as? SessionState.Open)?.pageCount

    @Test fun `a close during which the engine dies still ends Closed`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.dieOnClose = true
        s.close()
        advanceUntilIdle()
        assertEquals(SessionState.Closed, s.state.value)
    }

    @Test fun `a session that is closed while it reloads never turns back into an open one`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.openGate = CompletableDeferred()
        engine.emitDied()
        advanceUntilIdle()
        assertTrue("the reload is waiting for the engine", s.state.value is SessionState.Reloading)
        val closing = launch { s.close() }
        advanceUntilIdle()
        engine.openGate!!.complete(Unit) // the engine answers after the session was closed
        advanceUntilIdle()
        closing.join()
        assertEquals(SessionState.Closed, s.state.value)
        assertTrue("the document the late reload opened was closed again", engine.openDocuments.isEmpty())
    }

    @Test fun `a reload goes on when the caller that asked for it is cancelled`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.openGate = CompletableDeferred()
        engine.dieOnNextRender = true
        val caller = async { s.renderTile(tile) }
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Reloading)
        caller.cancel() // a page scrolled away
        advanceUntilIdle()
        engine.openGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("the reload finished in the session's own scope", SessionState.Open(3), s.state.value)
        s.close()
    }

    // ---------------------------------------------------------------- writes

    @Test fun `a write is not repeated after the engine restarts`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.writeGate = CompletableDeferred<Unit>().also { it.complete(Unit) } // the engine dies during the write
        assertThrows(EngineDiedException::class.java) { kotlinx.coroutines.runBlocking { s.writeNewVersion(File("pending-Šabac.pdf")) } }
        assertEquals("one try only: a second one would write a version without the edits", 1, engine.writeCalls)
        advanceUntilIdle()
        assertEquals("the session reloads on its own", SessionState.Open(3), s.state.value)
        assertFalse(s.writeInFlight.value)
        s.close()
    }
}
