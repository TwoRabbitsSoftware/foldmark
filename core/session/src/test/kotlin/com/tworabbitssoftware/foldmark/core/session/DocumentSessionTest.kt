// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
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
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DocumentSessionTest {
    private val tile = TileRequest(page = 0, scale = 1f, left = 0, top = 0, width = 512, height = 512)

    private fun TestScope.session(engine: FakeEngine, notes: PlaceNoteStore? = null) =
        DocumentSession(DocumentId("doc-1"), engine, this, notes, retryDelayMillis = 10)

    @Test fun `opening a document makes the state Open with the page count`() = runTest {
        val engine = FakeEngine(pages = 3)
        val s = session(engine)
        assertEquals(3, (s.open(noFile, null) as OpenResult.Opened).pageCount)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    @Test fun `a file that needs a password asks, and a wrong password asks again`() = runTest {
        val engine = FakeEngine(needsPassword = "secret")
        val s = session(engine)
        assertEquals(OpenResult.NeedsPassword, s.open(noFile, null))
        assertEquals(SessionState.NeedsPassword(wrong = false), s.state.value)
        assertEquals(OpenResult.WrongPassword, s.open(noFile, "nope"))
        assertEquals(SessionState.NeedsPassword(wrong = true), s.state.value)
        assertEquals(3, (s.open(noFile, "secret") as OpenResult.Opened).pageCount)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    @Test fun `the place survives the Activity being rebuilt because the holder returns the same session`() = runTest {
        val holder = DocumentSessions()
        val engine = FakeEngine()
        val first = holder.getOrCreate("window-1") { session(engine) }
        first.open(noFile, null)
        val here = Place(page = 2, centerX = 0.4f, centerY = 0.6f, zoom = 1f)
        first.updatePlace(here)
        // the Activity is destroyed and a new one asks for the session of its window
        val second = holder.getOrCreate("window-1") { error("a second session must not be created") }
        assertSame(first, second)
        assertEquals(here, second.place.value)
        assertEquals(SessionState.Open(3), second.state.value)
        assertEquals(1, engine.openCalls)
        assertEquals(setOf("window-1"), holder.windowKeys)
        assertSame(first, holder.release("window-1"))
        assertNull(holder.peek("window-1"))
        first.close()
    }

    @Test fun `when the engine process dies the session shows Reloading, reopens the same file and keeps the place`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val here = Place(page = 1, centerX = 0.5f, centerY = 0.3f, zoom = 1f)
        s.updatePlace(here)
        engine.failNextOpens = 1 // the new engine process is not ready on the first try
        val seen = mutableListOf<SessionState>()
        val collector = async { s.state.collect { seen += it } }
        advanceUntilIdle()
        engine.emitDied()
        advanceUntilIdle()
        collector.cancel()
        assertTrue("a Reloading state was shown: $seen", seen.any { it is SessionState.Reloading })
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals(here, s.place.value)
        assertEquals(3, engine.openCalls) // first open, a failed reopen, a good reopen
        s.close()
    }

    @Test fun `the password is held in memory and sent again after an engine restart`() = runTest {
        val engine = FakeEngine(needsPassword = "secret")
        val s = session(engine)
        s.open(noFile, "secret")
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals(listOf<String?>("secret", "secret"), engine.openedWithPasswords)
        s.close()
    }

    @Test fun `a tile request that meets a dying engine reloads and then succeeds`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.dieOnNextRender = true
        val bitmap = s.renderTile(tile)
        assertNotNull(bitmap)
        assertEquals(2, engine.renderCalls)
        assertEquals(2, engine.openCalls)
        assertEquals(SessionState.Open(3), s.state.value)
        s.close()
    }

    @Test fun `two waiting tile requests cause one reload, not two`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.dieOnNextRender = true
        val a = async { s.renderTile(tile) }
        val b = async { s.renderTile(tile.copy(left = 512)) }
        advanceUntilIdle()
        assertNotNull(a.await())
        assertNotNull(b.await())
        assertEquals("one open at the start and one reload", 2, engine.openCalls)
        s.close()
    }

    @Test fun `when the engine never comes back the session fails and tile requests fail clearly`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.failNextOpens = 10
        engine.emitDied()
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Failed)
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { s.renderTile(tile) } }
        s.close()
    }

    @Test fun `page sizes are remembered, so no engine call is needed after a restart`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val first = s.pageSize(0)
        assertEquals(first, s.knownPageSize(0))
        assertNull(s.knownPageSize(1))
        s.close()
    }

    @Test fun `the place note brings the reader back after the app was closed`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("notes").toFile()
        val notes = PlaceNoteStore(dir)
        val before = session(FakeEngine(), notes)
        before.open(noFile, null)
        before.updatePlace(Place(page = 2, centerX = 0.5f, centerY = 0.25f, zoom = 1f))
        before.saveNote() // what onStop does
        // the process died; a new session for the same document starts from the note
        val after = session(FakeEngine(pages = 3), notes)
        after.open(noFile, null)
        assertTrue(after.restoredFromNote)
        assertEquals(Place(2, 0.5f, 0.25f, 1f), after.place.value)
        before.close()
        after.close()
        dir.deleteRecursively()
    }

    @Test fun `a saved page beyond the end of a shorter document is brought back to the last page`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("notes").toFile()
        val notes = PlaceNoteStore(dir)
        notes.save(DocumentId("doc-1"), Place(page = 40, centerX = 0.5f, centerY = 0.5f, zoom = 1f))
        val s = session(FakeEngine(pages = 3), notes)
        s.open(noFile, null)
        assertEquals(2, s.place.value.page)
        s.close()
        dir.deleteRecursively()
    }

    @Test fun `closing forgets the file and the password`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.close()
        assertEquals(SessionState.Closed, s.state.value)
        assertEquals(1, engine.closeCalls)
        assertFalse(s.state.value is SessionState.Open)
    }
}
