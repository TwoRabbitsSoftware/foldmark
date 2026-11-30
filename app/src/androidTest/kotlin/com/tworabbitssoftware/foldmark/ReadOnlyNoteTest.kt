// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentReadOnlyException
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.ReloadHook
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-3 round 2: a file that cannot take the journal's entries opens read-only. The screen says so, shows the pages, and offers no Highlight.
 */
@RunWith(AndroidJUnit4::class)
class ReadOnlyNoteTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private class WhiteEngine : PdfEngine {
        override val events: Flow<EngineEvent> = emptyFlow()
        private var next = 1L
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), 3, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap =
            Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? =
            TextRange(page, "Čačak", listOf(Quad(10f, 10f, 200f, 10f, 10f, 40f, 200f, 40f)))
        override fun shutdown() = Unit
    }

    /** Spec 04, "Notices": the note is above the pages, not over them (the pages start below it), it can be closed with OK, and it stays closed with the viewer state. */
    @Test fun theNoteIsAboveThePagesAndCanBeClosed() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = WhiteEngine()
        val folder = File(app().cacheDir, "read-only-note-close").also { it.deleteRecursively() }
        val ledger = FileEditLedger(DocumentId("note-close"), folder)
        runBlocking { ledger.append(EditOp.AddHighlight(99, listOf(Quad(1f, 1f, 9f, 1f, 1f, 9f, 9f, 9f)), 1)) }
        val session = DocumentSession(DocumentId("note-close"), engine, scope, edits = ledger)
        session.reloadHook = ReloadHook { _, entries -> if (entries.isNotEmpty()) throw IOException("page 99 does not exist") }
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        assertTrue(session.readOnly.value)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { ViewerScreen(session, viewer, highlightTool = HighlightTool(engine)) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(ViewerTags.READ_ONLY).fetchSemanticsNodes().isNotEmpty() && compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        val note = compose.onNodeWithTag(ViewerTags.READ_ONLY).fetchSemanticsNode()
        val noteBottom = note.positionOnScreen.y + note.size.height
        compose.waitUntil(10_000) { compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y >= noteBottom - 1f }
        val pageTopWithNote = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y
        compose.onNodeWithTag(OpeningTags.READ_ONLY_OK).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(ViewerTags.READ_ONLY).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(10_000) { compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y < pageTopWithNote - 20f }
        assertTrue("the closing is kept with the viewer state, so a rebuilt screen does not bring the note back", viewer.readOnlyNoteClosed)
        assertTrue("still read-only: closing the note changes nothing about editing", session.readOnly.value)
        scope.cancel()
        folder.deleteRecursively()
    }

    @Test fun aFileThatCannotTakeTheJournalShowsTheNoteAndOffersNoHighlight() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = WhiteEngine()
        val folder = File(app().cacheDir, "read-only-note").also { it.deleteRecursively() }
        val ledger = FileEditLedger(DocumentId("note"), folder)
        runBlocking { ledger.append(EditOp.AddHighlight(99, listOf(Quad(1f, 1f, 9f, 1f, 1f, 9f, 9f, 9f)), 1)) } // a page this file does not have
        val session = DocumentSession(DocumentId("note"), engine, scope, edits = ledger)
        session.reloadHook = ReloadHook { _, entries -> if (entries.isNotEmpty()) throw IOException("page 99 does not exist") }
        val opened = runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        assertTrue("it opened: $opened", opened is OpenResult.Opened)
        assertTrue(session.readOnly.value)
        assertEquals("the entry is still in the journal", 1, ledger.unsavedCount.value)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { ViewerScreen(session, viewer, highlightTool = HighlightTool(engine)) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Earlier unsaved changes can't be shown on this file.").assertIsDisplayed()
        compose.checkAccessibility()
        compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue("no Highlight button in a read-only document", compose.onAllNodesWithTag(ViewerTags.HIGHLIGHT).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("Highlight").fetchSemanticsNodes().isEmpty())
        // and no edit is accepted
        val refused = runCatching { compose.blockingWithClock { session.applyEdit(EditOp.AddHighlight(0, emptyList(), 1)) { } } }.exceptionOrNull()
        assertTrue("refused with the typed error: $refused", refused is DocumentReadOnlyException)
        scope.cancel()
        folder.deleteRecursively()
    }
}
