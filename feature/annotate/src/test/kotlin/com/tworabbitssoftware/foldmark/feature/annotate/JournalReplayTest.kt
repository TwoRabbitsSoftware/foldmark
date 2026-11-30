// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import android.graphics.Bitmap
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

/** An engine that records which annotation call was made with what, and can say that an annotation is not there. */
private class CallEngine : PdfEngine {
    override val events: Flow<EngineEvent> = emptyFlow()
    val calls = mutableListOf<String>()
    var missing: AnnotationId? = null

    override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(1), 3, wasRepaired = false, epoch = 1)
    override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap = throw UnsupportedOperationException()
    override suspend fun close(handle: DocumentHandle) = Unit
    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
    override fun shutdown() = Unit

    private fun check(id: AnnotationId) {
        if (id == missing) throw AnnotationNotFoundException(id)
    }

    override suspend fun addHighlight(handle: DocumentHandle, page: Int, quads: List<Quad>, colorArgb: Int, createdAtMillis: Long) {
        calls += "highlight $page $colorArgb"
    }

    override suspend fun addMarkup(handle: DocumentHandle, page: Int, kind: MarkupKind, quads: List<Quad>, colorArgb: Int, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        calls += "markup $page $kind $colorArgb $opacity ${id.value}"
    }

    override suspend fun addInk(handle: DocumentHandle, page: Int, strokes: List<List<InkPoint>>, colorArgb: Int, thicknessPt: Float, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        calls += "ink $page ${strokes.size} $colorArgb $thicknessPt $opacity ${id.value}"
    }

    /** The engine's view of an annotation of ours: it is object 91 in this run, whatever the journal says. */
    override suspend fun annotation(handle: DocumentHandle, id: AnnotationId): com.tworabbitssoftware.foldmark.core.model.AnnotationInfo? =
        if (id == missing) null else com.tworabbitssoftware.foldmark.core.model.AnnotationInfo(id, 0, com.tworabbitssoftware.foldmark.core.model.AnnotationKind.Ink, 0, 1f, null, null, PageRect(0f, 0f, 1f, 1f), true, objectNumber = 91, indexOnPage = 0)

    override suspend fun deleteAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int) {
        check(id)
        calls += "delete $page ${id.value} $obj"
    }

    override suspend fun restoreAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int, at: Int) {
        check(id)
        calls += "restore $page ${id.value} $obj $at"
    }

    override suspend fun moveAnnotation(handle: DocumentHandle, id: AnnotationId, dx: Float, dy: Float) {
        check(id)
        calls += "move ${id.value} $dx $dy"
    }

    override suspend fun resizeAnnotation(handle: DocumentHandle, id: AnnotationId, to: PageRect) {
        check(id)
        calls += "resize ${id.value} ${to.left} ${to.top} ${to.right} ${to.bottom}"
    }

    override suspend fun recolourAnnotation(handle: DocumentHandle, id: AnnotationId, colorArgb: Int, opacity: Float) {
        check(id)
        calls += "recolour ${id.value} $colorArgb $opacity"
    }
}

/** WO-17: the journal replay applies every operation, each to the engine call that matches it, and an operation whose annotation is gone fails the replay. */
class JournalReplayTest {
    private val quad = Quad(1f, 2f, 30f, 2f, 1f, 14f, 30f, 14f)
    private val id = AnnotationId("fm-a")
    private val doc = DocumentId("Čačak")
    private val handle = DocumentHandle(1)

    private fun entries(vararg ops: EditOp) = ops.mapIndexed { i, op -> EditJournalEntry(doc, i + 1L, 0L, op) }

    private fun replay(engine: CallEngine, vararg ops: EditOp) = runBlocking { JournalReplay(engine).onReloaded(handle, entries(*ops)) }

    @Test fun everyOperationIsReplayedThroughItsEngineCallInOrder() {
        val engine = CallEngine()
        replay(
            engine,
            EditOp.AddHighlight(0, listOf(quad), 7),
            EditOp.AddMarkup(1, MarkupKind.Squiggly, listOf(quad), 8, 0.5f, AnnotationId("fm-m")),
            EditOp.AddInk(2, listOf(listOf(InkPoint(1f, 1f), InkPoint(2f, 2f))), 9, 3f, 1f, id),
            EditOp.MoveAnnotation(2, id, 4f, -5f),
            EditOp.ResizeAnnotation(2, id, PageRect(0f, 0f, 1f, 1f), PageRect(1f, 2f, 3f, 4f)),
            EditOp.RecolourAnnotation(2, id, 9, 10, 1f, 0.25f),
            EditOp.DeleteAnnotation(2, id, 57, 3),
            EditOp.RestoreAnnotation(2, id, 57, 3),
        )
        assertEquals(
            listOf(
                "highlight 0 7", "markup 1 Squiggly 8 0.5 fm-m", "ink 2 1 9 3.0 1.0 fm-a", "move fm-a 4.0 -5.0", "resize fm-a 1.0 2.0 3.0 4.0", "recolour fm-a 10 0.25", "delete 2 fm-a 91",
                "restore 2 fm-a 91 3",
            ),
            engine.calls,
        )
    }

    @Test fun anOperationOnAnAnnotationThatIsGoneFailsTheReplay() {
        for (op in listOf(
            EditOp.MoveAnnotation(0, id, 1f, 1f),
            EditOp.ResizeAnnotation(0, id, PageRect(0f, 0f, 1f, 1f), PageRect(0f, 0f, 2f, 2f)),
            EditOp.RecolourAnnotation(0, id, 1, 2, 1f, 1f),
            EditOp.DeleteAnnotation(0, id, 57, 3),
            EditOp.RestoreAnnotation(0, id, 57, 3),
        )) {
            val engine = CallEngine().also { it.missing = id }
            assertThrows("$op", AnnotationNotFoundException::class.java) { replay(engine, op) }
        }
    }

    @Test fun aJournalLineThatCouldNotBeReadFailsTheReplay() {
        val engine = CallEngine()
        assertThrows(java.io.IOException::class.java) { replay(engine, EditOp.AddHighlight(0, listOf(quad), 7), EditOp.Unreadable("2\t7\tZ\tfrom a newer version")) }
        assertEquals("what came before it was applied, the replay stops there", listOf("highlight 0 7"), engine.calls)
    }

    @Test fun nothingAfterAFailedOperationIsReplayed() {
        val engine = CallEngine().also { it.missing = id }
        assertThrows(AnnotationNotFoundException::class.java) { replay(engine, EditOp.MoveAnnotation(0, id, 1f, 1f), EditOp.AddHighlight(0, listOf(quad), 7)) }
        assertEquals(emptyList<String>(), engine.calls)
    }
}
