// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** An engine that only records the highlights it is asked to add, per handle. */
private class RecordingEngine : PdfEngine {
    override val events: Flow<EngineEvent> = emptyFlow()
    val added = mutableListOf<Triple<DocumentHandle, Int, Int>>()
    var failAdd = false
    private var next = 1L

    override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), 3, wasRepaired = false, epoch = 1)
    override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap = throw UnsupportedOperationException()
    override suspend fun close(handle: DocumentHandle) = Unit
    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? =
        if (x < 0f) null else TextRange(page, "Čačak", listOf(QUAD))
    override suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<Quad>, colorArgb: Int, createdAtMillis: Long) {
        if (failAdd) throw IOException("the engine refused it")
        added += Triple(handle, page, colorArgb)
    }
    override fun shutdown() = Unit

    companion object {
        val QUAD = Quad(10f, 10f, 60f, 10f, 10f, 22f, 60f, 22f)
    }
}

private object NoFile : FdProvider {
    override fun open(): ParcelFileDescriptor = throw IOException("the fake engine never opens a descriptor")
}

@OptIn(ExperimentalCoroutinesApi::class)
class HighlightToolTest {
    @get:Rule val folder = TemporaryFolder()

    // Unconfined: the file work runs inline, so the test's virtual clock cannot run the session's replay time limit out while a real thread is busy
    private fun ledger() = FileEditLedger(DocumentId("doc"), File(folder.root, "ledger"), io = kotlinx.coroutines.Dispatchers.Unconfined)

    @Test fun `a long press finds a word through the session and a highlight on it is applied and journaled`() = runTest {
        val engine = RecordingEngine()
        val ledger = ledger()
        val session = DocumentSession(DocumentId("doc"), engine, this, edits = ledger)
        session.open(NoFile, null)
        val tool = HighlightTool(engine)
        val range = tool.selectWord(session, 1, 30f, 15f)!!
        assertEquals("Čačak", range.text)
        assertEquals(null, tool.selectWord(session, 1, -5f, 15f))
        val revisionBefore = session.revision.value
        val entry = tool.highlight(session, range)
        assertEquals(1L, entry.seq)
        val journalled = entry.op as EditOp.AddHighlight
        assertTrue("the journal holds the time the highlight was made", journalled.createdAtMillis > 0L)
        assertEquals(EditOp.AddHighlight(1, listOf(RecordingEngine.QUAD), HighlightTool.YELLOW, journalled.createdAtMillis), journalled)
        assertEquals(listOf(Triple(DocumentHandle(1), 1, HighlightTool.YELLOW)), engine.added)
        assertEquals("the journal holds it", 1, ledger.unsavedCount.value)
        assertEquals("only the page of the highlight is marked changed (page 1, once)", mapOf(1 to 1), session.pageRevisions.value)
        assertEquals("and the document's own revision did not move", revisionBefore, session.revision.value)
        session.close()
    }

    @Test fun `a highlight the engine refuses is not journaled`() = runTest {
        val engine = RecordingEngine().also { it.failAdd = true }
        val ledger = ledger()
        val session = DocumentSession(DocumentId("doc"), engine, this, edits = ledger)
        session.open(NoFile, null)
        val revisionBefore = session.revision.value
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { HighlightTool(engine).highlight(session, TextRange(0, "x", listOf(RecordingEngine.QUAD))) }
        }
        assertEquals(0, ledger.unsavedCount.value)
        assertEquals("the page is marked changed also after a failure (page 0, once)", mapOf(0 to 1), session.pageRevisions.value)
        assertEquals(revisionBefore, session.revision.value)
        session.close()
    }

    @Test fun `a highlight with no shape is refused before anything happens`() = runTest {
        val engine = RecordingEngine()
        val session = DocumentSession(DocumentId("doc"), engine, this, edits = ledger())
        session.open(NoFile, null)
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { HighlightTool(engine).highlight(session, TextRange(0, "x", emptyList())) }
        }
        assertTrue(engine.added.isEmpty())
        session.close()
    }

    @Test fun `the replay adds every entry once, in order, to the handle it is given`() = runTest {
        val engine = RecordingEngine()
        val entries = listOf(
            EditJournalEntry(DocumentId("doc"), 4, 0, EditOp.AddHighlight(0, listOf(RecordingEngine.QUAD), 1)),
            EditJournalEntry(DocumentId("doc"), 5, 0, EditOp.AddHighlight(2, listOf(RecordingEngine.QUAD), 2)),
        )
        JournalReplay(engine).onReloaded(DocumentHandle(9), entries)
        assertEquals(listOf(Triple(DocumentHandle(9), 0, 1), Triple(DocumentHandle(9), 2, 2)), engine.added)
    }

    @Test fun `a replay that cannot add an entry throws, so the session does not open without the edits`() = runTest {
        val engine = RecordingEngine().also { it.failAdd = true }
        val entry = EditJournalEntry(DocumentId("doc"), 1, 0, EditOp.AddHighlight(0, listOf(RecordingEngine.QUAD), 1))
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { JournalReplay(engine).onReloaded(DocumentHandle(1), listOf(entry)) } }
    }

    @Test fun `a session with the replay hook shows its journal again after it is opened in a new process`() = runTest {
        // first process: one highlight
        val engine1 = RecordingEngine()
        val session1 = DocumentSession(DocumentId("doc"), engine1, this, edits = ledger())
        session1.open(NoFile, null)
        val tool = HighlightTool(engine1)
        tool.highlight(session1, TextRange(0, "x", listOf(RecordingEngine.QUAD)))
        session1.close()
        // second process: a new engine, a new ledger object over the same folder, the hook set before open
        val engine2 = RecordingEngine()
        val session2 = DocumentSession(DocumentId("doc"), engine2, this, edits = ledger())
        session2.reloadHook = JournalReplay(engine2)
        val opened = session2.open(NoFile, null)
        assertTrue("it opened: $opened", opened is OpenResult.Opened)
        assertEquals("the highlight is back, once", listOf(Triple(DocumentHandle(1), 0, HighlightTool.YELLOW)), engine2.added)
        session2.close()
    }
}
