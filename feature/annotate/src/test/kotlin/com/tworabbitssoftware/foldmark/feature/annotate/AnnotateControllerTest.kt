// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.annotate

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InMemoryToolStyles
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SelectedPart
import com.tworabbitssoftware.foldmark.core.model.SelectedText
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.model.SimpleActiveTool
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.EngineReplay
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PageText
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TextSelection
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * An engine with a list of annotations per document and a text finder that gives what the test sets: enough for the annotate controller's logic (WO-18). Sample text uses place names.
 * It holds one open document (handle 1); the annotations are the page's `/Annots` list in order.
 */
private class AnnotationEngine : PdfEngine {
    override val events: Flow<EngineEvent> = emptyFlow()
    val annotations = mutableListOf<AnnotationInfo>()
    var text: TextSelection = TextSelection("", emptyList())
    var pageHasText = true
    var failEdits = false
    var annotateAllowedAnswer = true

    /** When set, the permission questions fail with it (an engine error: the answer is not "allowed", it is no answer). */
    var permissionFailure: Exception? = null
    var copyAllowedAnswer = true
    private var nextObject = 100

    override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(1), 2, wasRepaired = false, epoch = 1)
    override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
    override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap = throw UnsupportedOperationException()
    override suspend fun close(handle: DocumentHandle) = Unit
    override suspend fun annotateAllowed(handle: DocumentHandle): Boolean = permissionFailure?.let { throw it } ?: annotateAllowedAnswer
    override suspend fun copyAllowed(handle: DocumentHandle): Boolean = permissionFailure?.let { throw it } ?: copyAllowedAnswer
    override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
    override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
    override suspend fun textBetween(handle: DocumentHandle, from: TextPoint, to: TextPoint): TextSelection = text
    override suspend fun pageText(handle: DocumentHandle, page: Int): PageText =
        if (pageHasText) PageText(listOf(com.tworabbitssoftware.foldmark.engine.api.TextBlock(listOf(com.tworabbitssoftware.foldmark.engine.api.TextLine(listOf(com.tworabbitssoftware.foldmark.engine.api.TextWord("Čačak", 50f, 100f, 90f, 112f))))))) else PageText(emptyList())

    private fun check() {
        if (failEdits) throw IOException("the engine refused it")
    }

    override suspend fun addMarkup(handle: DocumentHandle, page: Int, kind: MarkupKind, quads: List<Quad>, colorArgb: Int, opacity: Float, id: AnnotationId, createdAtMillis: Long) {
        check()
        val box = PageRect(quads.minOf { it.ulX }, quads.minOf { it.ulY }, quads.maxOf { it.lrX }, quads.maxOf { it.lrY })
        val akind = when (kind) {
            MarkupKind.Highlight -> AnnotationKind.Highlight
            MarkupKind.Underline -> AnnotationKind.Underline
            MarkupKind.StrikeOut -> AnnotationKind.StrikeOut
            MarkupKind.Squiggly -> AnnotationKind.Squiggly
        }
        annotations += AnnotationInfo(id, page, akind, colorArgb, opacity, null, null, box, movable = false, quads = quads, objectNumber = nextObject++, indexOnPage = annotations.size)
    }

    override suspend fun annotationsAt(handle: DocumentHandle, page: Int, x: Float, y: Float): List<AnnotationInfo> =
        annotations.filter { it.page == page && it.bounds.contains(x, y) }.reversed() // the one drawn last is on top, so first

    override suspend fun annotation(handle: DocumentHandle, id: AnnotationId): AnnotationInfo? = annotations.firstOrNull { it.id == id }

    override suspend fun annotationsOn(handle: DocumentHandle, page: Int): List<AnnotationInfo> = annotations.filter { it.page == page } // the page's order: the last drawn last

    override suspend fun deleteAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int) {
        check()
        annotations.removeAll { it.id == id }
    }

    override suspend fun restoreAnnotation(handle: DocumentHandle, page: Int, id: AnnotationId, obj: Int, at: Int) = throw UnsupportedOperationException("the tests keep the deleted ones")

    override suspend fun moveAnnotation(handle: DocumentHandle, id: AnnotationId, dx: Float, dy: Float) {
        check()
        replace(id) { it.copy(bounds = it.bounds.moved(dx, dy)) }
    }

    /** What the engine was asked to resize to, in order: the rectangle the operation names. */
    val resizeTargets = mutableListOf<PageRect>()

    override suspend fun resizeAnnotation(handle: DocumentHandle, id: AnnotationId, to: PageRect) {
        check()
        resizeTargets += to
        replace(id) { it.copy(bounds = to) }
    }

    fun ink(obj: Int, points: List<InkPoint>, margin: Float) {
        val box = PageRect(points.minOf { it.x } - margin, points.minOf { it.y } - margin, points.maxOf { it.x } + margin, points.maxOf { it.y } + margin)
        annotations += AnnotationInfo(AnnotationId.ofObject(obj), 0, AnnotationKind.Ink, 0xFF000000.toInt(), 1f, null, null, box, true, strokes = listOf(points), strokeWidthPt = 2f * margin, objectNumber = obj, indexOnPage = annotations.size)
    }

    override suspend fun recolourAnnotation(handle: DocumentHandle, id: AnnotationId, colorArgb: Int, opacity: Float) {
        check()
        replace(id) { it.copy(colorArgb = colorArgb, opacity = opacity) }
    }

    private fun replace(id: AnnotationId, change: (AnnotationInfo) -> AnnotationInfo) {
        val i = annotations.indexOfFirst { it.id == id }
        if (i >= 0) annotations[i] = change(annotations[i])
    }

    fun foreign(obj: Int, kind: AnnotationKind, bounds: PageRect, movable: Boolean) {
        annotations += AnnotationInfo(AnnotationId.ofObject(obj), 0, kind, 0xFFFFEB3B.toInt(), 1f, "Zrenjanin", 1_700_000_000_000L, bounds, movable, objectNumber = obj, indexOnPage = annotations.size)
    }

    override fun shutdown() = Unit
}

private object NoFileForAnnotate : FdProvider {
    override fun open(): ParcelFileDescriptor = throw IOException("the fake engine never opens a descriptor")
}

@OptIn(ExperimentalCoroutinesApi::class)
class AnnotateControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private class Setup(val engine: AnnotationEngine, val session: DocumentSession, val tools: SimpleActiveTool, val styles: InMemoryToolStyles, val controller: AnnotateController)

    /** [answered]: whether the engine has been asked what the author allows (annotate mode cannot begin until it has said yes). */
    private suspend fun TestScope.setup(answered: Boolean = true): Setup {
        val engine = AnnotationEngine()
        val ledger = FileEditLedger(DocumentId("doc"), File(folder.root, "ledger"), io = kotlinx.coroutines.Dispatchers.Unconfined)
        val session = DocumentSession(DocumentId("doc"), engine, this, edits = ledger).also { it.reloadHook = EngineReplay(engine) }
        session.open(NoFileForAnnotate, null)
        val tools = SimpleActiveTool()
        val styles = InMemoryToolStyles()
        val controller = AnnotateController(session, tools, styles)
        if (answered) controller.refreshAnnotateAllowed()
        return Setup(engine, session, tools, styles, controller)
    }

    private val line1 = Quad(50f, 100f, 300f, 100f, 50f, 112f, 300f, 112f)
    private val line2 = Quad(50f, 114f, 200f, 114f, 50f, 126f, 200f, 126f)
    private val twoLines = TextSelection("Čačak Ćuprija\nĐurđevdan Šabac", listOf(TextRange(0, "Čačak Ćuprija\nĐurđevdan Šabac", listOf(line1, line2))))

    @Test fun `annotate mode starts with Select and Done leaves with no selection and the tool back to Select`() = runTest {
        val s = setup()
        assertFalse(s.controller.active.value)
        s.controller.enter()
        assertTrue(s.controller.active.value)
        assertEquals(ToolKind.Select, s.tools.tool)
        s.controller.chooseTool(ToolKind.Underline)
        assertEquals(ToolKind.Underline, s.tools.tool)
        s.controller.done()
        assertFalse(s.controller.active.value)
        assertEquals(ToolKind.Select, s.tools.tool)
    }

    @Test fun `a drag with Highlight marks both lines in the tool's colour and opacity, in one operation, and it can be undone`() = runTest {
        val s = setup()
        s.engine.text = twoLines
        s.controller.enter()
        s.controller.chooseTool(ToolKind.Highlight)
        val made = s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f))
        assertEquals(1, made.size)
        val mark = s.engine.annotations.single()
        assertEquals(AnnotationKind.Highlight, mark.kind)
        assertEquals("both lines, exactly the shapes the engine gave", listOf(line1, line2), mark.quads)
        val style = s.styles.styleOf(ToolKind.Highlight)
        assertEquals(style.colorArgb, mark.colorArgb)
        assertEquals(0.4f, mark.opacity, 0f)
        assertTrue(s.session.canUndo.value)
        assertTrue(s.controller.undo())
        assertEquals(emptyList<AnnotationInfo>(), s.engine.annotations)
        assertFalse(s.session.canUndo.value)
    }

    @Test fun `Underline Strike-out and Squiggly are opaque and take the colour of their own tool`() = runTest {
        val s = setup()
        s.engine.text = twoLines
        s.styles.setStyle(ToolKind.StrikeOut, ToolStyle(0xFF1E88E5.toInt(), 1f, 1f))
        for (tool in listOf(ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly)) s.controller.markBetween(tool, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f))
        val marks = s.engine.annotations
        assertEquals(listOf(AnnotationKind.Underline, AnnotationKind.StrikeOut, AnnotationKind.Squiggly), marks.map { it.kind })
        assertEquals(listOf(1f, 1f, 1f), marks.map { it.opacity })
        assertEquals(0xFF1E88E5.toInt(), marks[1].colorArgb)
        assertEquals(s.styles.styleOf(ToolKind.Squiggly).colorArgb, marks[2].colorArgb)
    }

    @Test fun `a drag across two pages makes one mark on each page`() = runTest {
        val s = setup()
        s.engine.text = TextSelection("a\nb", listOf(TextRange(0, "a", listOf(line1)), TextRange(1, "b", listOf(line2))))
        val made = s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(1, 150f, 120f))
        assertEquals(2, made.size)
        assertEquals(listOf(0, 1), s.engine.annotations.map { it.page })
    }

    @Test fun `a drag over empty space of a page with text marks nothing`() = runTest {
        val s = setup()
        assertEquals(emptyList<AnnotationId>(), s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 10f, 10f), TextPoint(0, 20f, 20f)))
        assertEquals(emptyList<AnnotationInfo>(), s.engine.annotations)
        assertNull(s.controller.notice.value)
    }

    @Test fun `on a scanned page Highlight draws a rectangle where the finger went and says so once`() = runTest {
        val s = setup()
        s.engine.pageHasText = false
        val first = s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 100f, 200f), TextPoint(0, 300f, 230f))
        assertEquals(1, first.size)
        val rectangle = s.engine.annotations.single().quads.single()
        assertEquals(Quad(100f, 200f, 300f, 200f, 100f, 230f, 300f, 230f), rectangle)
        assertEquals(AnnotateNotice.ScannedPageRectangle, s.controller.notice.value)
        s.controller.clearNotice()
        s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 100f, 300f), TextPoint(0, 300f, 330f))
        assertEquals(2, s.engine.annotations.size)
        assertNull("said once", s.controller.notice.value)
        // the other three tools do nothing on a scanned page
        assertEquals(emptyList<AnnotationId>(), s.controller.markBetween(ToolKind.Underline, TextPoint(0, 100f, 400f), TextPoint(0, 300f, 430f)))
    }

    @Test fun `a refused mark is a notice and changes nothing`() = runTest {
        val s = setup()
        s.engine.text = twoLines
        s.engine.failEdits = true
        assertEquals(emptyList<AnnotationId>(), s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f)))
        assertEquals(AnnotateNotice.ChangeFailed, s.controller.notice.value)
        assertEquals(emptyList<AnnotationInfo>(), s.engine.annotations)
    }

    @Test fun `a tap selects the annotation under it, a second tap on the same spot the next one underneath, and the first again after the last`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 200f, 200f), movable = true)
        s.engine.foreign(8, AnnotationKind.Other, PageRect(50f, 50f, 120f, 120f), movable = true)
        s.engine.foreign(9, AnnotationKind.Other, PageRect(60f, 60f, 100f, 100f), movable = true)
        val order = listOf(9, 8, 7).map { AnnotationId.ofObject(it) } // the engine lists the top one first
        assertEquals(order[0], s.controller.tapAt(0, 70f, 70f)!!.id)
        assertEquals(order[1], s.controller.tapAt(0, 70f, 70f)!!.id)
        assertEquals(order[2], s.controller.tapAt(0, 70f, 70f)!!.id)
        assertEquals("the first again", order[0], s.controller.tapAt(0, 70f, 70f)!!.id)
        // a tap where only one is
        assertEquals(order[2], s.controller.tapAt(0, 15f, 15f)!!.id)
        // a tap on nothing lets go
        assertNull(s.controller.tapAt(0, 400f, 400f))
        assertNull(s.controller.selected.value)
    }

    // ---------------------------------------------------------------- F-43, cycle marks-in-reading: a mark changed or removed from reading mode

    @Test fun `in reading mode a tap selects the mark under it, a second tap the next one underneath, a tap elsewhere lets go and keeps the bars, and a tap on nothing is the bars'`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 200f, 200f), movable = true)
        s.engine.foreign(8, AnnotationKind.Other, PageRect(50f, 50f, 120f, 120f), movable = true)
        assertFalse("reading mode", s.controller.active.value)
        assertTrue("the tap was the marks'", s.controller.readingTap(0, 70f, 70f))
        assertEquals(AnnotationId.ofObject(8), s.controller.selected.value?.id)
        assertTrue(s.controller.readingTap(0, 70f, 70f))
        assertEquals("the next one underneath", AnnotationId.ofObject(7), s.controller.selected.value?.id)
        assertTrue("a tap elsewhere lets go of the mark: still the marks' tap, the bars stay", s.controller.readingTap(0, 400f, 400f))
        assertNull(s.controller.selected.value)
        assertFalse("with nothing selected and nothing under the finger the tap is the bars'", s.controller.readingTap(0, 400f, 400f))
    }

    @Test fun `in annotate mode the reading tap does nothing (the overlay decides there), and a file type with no marks has none`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 200f, 200f), movable = true)
        s.controller.enter()
        assertFalse(s.controller.readingTap(0, 70f, 70f))
        assertNull(s.controller.selected.value)
    }

    @Test fun `choosing a mark from the list selects it as the document has it now, and in annotate mode a drawing tool gives way to Select`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 200f, 200f), movable = true)
        val listed = s.controller.marksOn(0).single()
        s.controller.enter()
        s.controller.chooseTool(ToolKind.Pen)
        assertEquals(AnnotationId.ofObject(7), s.controller.select(listed)?.id)
        assertEquals(ToolKind.Select, s.tools.tool)
        s.engine.annotations.clear()
        assertNull("a mark that is gone by then selects nothing", s.controller.select(listed))
        assertNull(s.controller.selected.value)
    }

    @Test fun `Edit in annotate mode opens S-03 with the mark selected, nothing when it is gone, and nothing at all while annotate mode is not available`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Ink, PageRect(10f, 10f, 200f, 200f), movable = true)
        assertTrue(s.controller.readingTap(0, 70f, 70f))
        s.controller.editInAnnotateMode()
        assertTrue(s.controller.active.value)
        assertEquals(ToolKind.Select, s.tools.tool)
        assertEquals("the mark stays selected, with its handles", AnnotationId.ofObject(7), s.controller.selected.value?.id)
        s.controller.done()
        assertTrue(s.controller.readingTap(0, 70f, 70f))
        s.engine.annotations.clear()
        s.controller.editInAnnotateMode()
        assertTrue(s.controller.active.value)
        assertNull("a mark that is gone by then: S-03 with nothing selected", s.controller.selected.value)
        s.controller.done()
        val r = setup(answered = false)
        r.engine.foreign(7, AnnotationKind.Ink, PageRect(10f, 10f, 200f, 200f), movable = true)
        assertTrue(r.controller.readingTap(0, 70f, 70f))
        r.controller.editInAnnotateMode()
        assertFalse("while Foldmark checks what the file allows it does not open", r.controller.active.value)
    }

    @Test fun `the marks of a page are listed in reading order, by the top, then the left, and the engine's order on a tie`() = runTest {
        val s = setup()
        s.engine.foreign(1, AnnotationKind.Other, PageRect(300f, 500f, 350f, 520f), movable = true) // low on the page
        s.engine.foreign(2, AnnotationKind.Other, PageRect(300f, 100f, 350f, 120f), movable = true) // high, on the right
        s.engine.foreign(3, AnnotationKind.Other, PageRect(50f, 100f, 90f, 120f), movable = true) // high, on the left
        s.engine.foreign(4, AnnotationKind.Other, PageRect(50f, 100f, 90f, 120f), movable = true) // the same place: after 3
        assertEquals(listOf(3, 4, 2, 1).map { AnnotationId.ofObject(it) }, s.controller.marksOn(0).map { it.id })
        assertTrue("a page with none", s.controller.marksOn(1).isEmpty())
    }

    @Test fun `a movable annotation moves and resizes with undo, a text markup is refused`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 110f, 60f), movable = true)
        s.controller.tapAt(0, 20f, 20f)
        assertTrue(s.controller.moveSelected(30f, 40f))
        assertEquals(PageRect(40f, 50f, 140f, 100f), s.engine.annotations.single().bounds)
        assertEquals("the selection reads the annotation again", PageRect(40f, 50f, 140f, 100f), s.controller.selected.value!!.bounds)
        assertTrue(s.controller.resizeSelected(PageRect(40f, 50f, 240f, 150f)))
        assertEquals(PageRect(40f, 50f, 240f, 150f), s.engine.annotations.single().bounds)
        assertFalse("too small to be an annotation", s.controller.resizeSelected(PageRect(40f, 50f, 42f, 52f)))
        assertTrue(s.controller.undo())
        assertEquals(PageRect(40f, 50f, 140f, 100f), s.engine.annotations.single().bounds)
        assertTrue(s.controller.undo())
        assertEquals(PageRect(10f, 10f, 110f, 60f), s.engine.annotations.single().bounds)

        s.engine.text = twoLines
        s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f))
        s.controller.tapAt(0, 100f, 105f)
        assertEquals(AnnotationKind.Highlight, s.controller.selected.value!!.kind)
        assertFalse("text markup is not moved (F-43)", s.controller.moveSelected(5f, 5f))
        assertFalse("nor resized", s.controller.resizeSelected(PageRect(0f, 0f, 400f, 400f)))
    }

    @Test fun `resizing ink names the rectangle its points fill, by the margin the stroke has, so the frame lands where the finger put it and the undo puts the points back`() = runTest {
        val s = setup()
        s.engine.ink(31, listOf(InkPoint(100f, 100f), InkPoint(150f, 130f), InkPoint(200f, 150f)), margin = 3f) // the frame is 97,97 to 203,153
        s.controller.tapAt(0, 150f, 130f)
        assertEquals(PageRect(97f, 97f, 203f, 153f), s.controller.selected.value!!.bounds)
        assertTrue(s.controller.resizeSelected(PageRect(97f, 97f, 303f, 203f)))
        assertEquals("the points fill the frame less the margin", PageRect(100f, 100f, 300f, 200f), s.engine.resizeTargets.single())
        assertTrue(s.controller.undo())
        assertEquals("the undo names the points' own rectangle of before", PageRect(100f, 100f, 200f, 150f), s.engine.resizeTargets.last())
    }

    @Test fun `Colour recolours any selected annotation, keeps its opacity, and undo puts the old colour back`() = runTest {
        val s = setup()
        s.engine.text = twoLines
        s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f))
        val before = s.engine.annotations.single()
        s.controller.tapAt(0, 100f, 105f)
        val blue = 0xFF1E88E5.toInt()
        assertTrue(s.controller.recolourSelected(blue))
        assertEquals(blue, s.engine.annotations.single().colorArgb)
        assertEquals(before.opacity, s.engine.annotations.single().opacity, 0f)
        assertFalse("the same colour changes nothing", s.controller.recolourSelected(blue))
        assertTrue(s.controller.undo())
        assertEquals(before.colorArgb, s.engine.annotations.single().colorArgb)
    }

    @Test fun `Delete asks nothing, ends the selection, and Undo is available`() = runTest {
        val s = setup()
        s.engine.text = twoLines
        s.controller.markBetween(ToolKind.Highlight, TextPoint(0, 60f, 105f), TextPoint(0, 150f, 120f))
        s.controller.tapAt(0, 100f, 105f)
        assertTrue(s.controller.deleteSelected())
        assertNull(s.controller.selected.value)
        assertEquals(emptyList<AnnotationInfo>(), s.engine.annotations)
        assertTrue("Undo is offered", s.session.canUndo.value)
    }

    @Test fun `choosing a tool other than Select lets go of the selection`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Other, PageRect(10f, 10f, 110f, 60f), movable = true)
        s.controller.tapAt(0, 20f, 20f)
        assertEquals(AnnotationId.ofObject(7), s.controller.selected.value!!.id)
        s.controller.chooseTool(ToolKind.Highlight)
        assertNull(s.controller.selected.value)
    }

    @Test fun `SH-07's three rows mark the selected text with the same operation as the tools, and are off while read-only`() = runTest {
        val s = setup()
        val labels = MarkupRowLabels("Underline", "Strike-out", "Squiggly", "This file can't be changed")
        val rows = markupSelectionActions(s.session, s.styles, labels, readOnly = false)
        assertEquals(listOf(SelectionActionId.Underline, SelectionActionId.StrikeOut, SelectionActionId.Squiggly), rows.map { it.id })
        assertEquals(listOf("Underline", "Strike-out", "Squiggly"), rows.map { it.label })
        val selected = SelectedText("Čačak", listOf(SelectedPart(0, "Čačak", listOf(line1)), SelectedPart(1, "Šabac", listOf(line2))))
        for (row in rows) row.action(selected)
        assertEquals(listOf(AnnotationKind.Underline, AnnotationKind.Underline, AnnotationKind.StrikeOut, AnnotationKind.StrikeOut, AnnotationKind.Squiggly, AnnotationKind.Squiggly), s.engine.annotations.map { it.kind })
        assertEquals(s.styles.styleOf(ToolKind.Underline).colorArgb, s.engine.annotations.first().colorArgb)
        val off = markupSelectionActions(s.session, s.styles, labels, readOnly = true)
        assertTrue(off.none { it.enabled })
        assertEquals("This file can't be changed", off.first().disabledReason)
    }

    // ---------------------------------------------------------------- fix round 1 (cycle 64): the Annotate button's states, Delete's message, the reason of Options

    @Test fun `the Annotate button is hidden for another file type, unavailable when changes are held back or the author restricts them, and else available`() {
        assertEquals(AnnotateAvailability.Available, annotateAvailability(ReadOnlyReason.None, annotateAllowed = true))
        assertEquals("another file type: not shown", AnnotateAvailability.Hidden, annotateAvailability(ReadOnlyReason.Format, annotateAllowed = true))
        assertEquals("earlier changes held back: unavailable", AnnotateAvailability.HeldBack, annotateAvailability(ReadOnlyReason.HeldBack, annotateAllowed = true))
        assertEquals("the author's restriction: unavailable", AnnotateAvailability.Restricted, annotateAvailability(ReadOnlyReason.None, annotateAllowed = false))
        assertEquals("the type first", AnnotateAvailability.Hidden, annotateAvailability(ReadOnlyReason.Format, annotateAllowed = false))
        assertEquals("then the held-back changes", AnnotateAvailability.HeldBack, annotateAvailability(ReadOnlyReason.HeldBack, annotateAllowed = false))
    }

    @Test fun `until the engine has answered the button is Checking, and the pure table says so`() {
        assertEquals(AnnotateAvailability.Checking, annotateAvailability(ReadOnlyReason.None, annotateAllowed = null))
        assertEquals("another file type is still hidden", AnnotateAvailability.Hidden, annotateAvailability(ReadOnlyReason.Format, annotateAllowed = null))
        assertEquals("held-back changes are still the reason", AnnotateAvailability.HeldBack, annotateAvailability(ReadOnlyReason.HeldBack, annotateAllowed = null))
    }

    @Test fun `annotate mode cannot begin while the engine has not answered or its answer failed, whoever calls enter`() = runTest {
        val s = setup(answered = false)
        s.controller.enter()
        assertFalse("not asked yet: the guard fails closed by itself", s.controller.active.value)
        s.engine.permissionFailure = IOException("the engine could not say")
        s.controller.refreshAnnotateAllowed()
        s.controller.enter()
        assertFalse("the answer failed: still closed", s.controller.active.value)
        s.engine.permissionFailure = null
        s.controller.refreshAnnotateAllowed()
        s.controller.enter()
        assertTrue("the engine said yes", s.controller.active.value)
    }

    @Test fun `a document the author restricts cannot be annotated, and annotate mode is entered once it is allowed`() = runTest {
        val s = setup(answered = false)
        assertEquals("before the engine has answered the button is unavailable with no reason (it fails closed)", AnnotateAvailability.Checking, s.controller.availability())
        assertNull("and nothing is known yet", s.controller.annotateAllowed.value)
        s.engine.annotateAllowedAnswer = false
        s.controller.refreshAnnotateAllowed()
        assertEquals(false, s.controller.annotateAllowed.value)
        assertEquals(AnnotateAvailability.Restricted, s.controller.availability())
        s.controller.enter()
        assertFalse("annotate mode cannot be entered", s.controller.active.value)
        s.engine.annotateAllowedAnswer = true
        s.controller.refreshAnnotateAllowed()
        s.controller.enter()
        assertTrue(s.controller.active.value)
    }

    @Test fun `a failed answer about annotating counts as no answer, not as allowed, and asking again can settle it`() = runTest {
        val s = setup(answered = false)
        s.engine.permissionFailure = IOException("the engine could not say")
        s.controller.refreshAnnotateAllowed()
        assertNull("an engine error is not \"allowed\"", s.controller.annotateAllowed.value)
        assertEquals("the button stays unavailable with no reason", AnnotateAvailability.Checking, s.controller.availability())
        s.engine.permissionFailure = null
        s.controller.refreshAnnotateAllowed() // what a tap on the unavailable button does
        assertEquals(true, s.controller.annotateAllowed.value)
        assertEquals(AnnotateAvailability.Available, s.controller.availability())
        s.engine.permissionFailure = IOException("it fails later")
        s.controller.refreshAnnotateAllowed()
        assertNull("a later failure takes the answer back: it is not known again", s.controller.annotateAllowed.value)
    }

    @Test fun `a failed answer about copying counts as no answer, and the next question can settle it`() = runTest {
        val s = setup()
        s.engine.permissionFailure = IOException("the engine could not say")
        assertNull("an engine error is not \"allowed\"", s.controller.copyAllowed())
        s.engine.permissionFailure = null
        assertEquals(true, s.controller.copyAllowed())
        s.engine.copyAllowedAnswer = false
        assertEquals(false, s.controller.copyAllowed())
    }

    @Test fun `Delete leaves the selection and says Mark deleted, the message that carries Undo`() = runTest {
        val s = setup()
        s.engine.foreign(7, AnnotationKind.Highlight, PageRect(50f, 100f, 300f, 112f), movable = false)
        s.controller.enter()
        s.controller.tapAt(0, 60f, 105f)
        assertTrue(s.controller.selected.value != null)
        assertTrue(s.controller.deleteSelected())
        assertEquals("a short message with Undo", AnnotateNotice.MarkDeleted, s.controller.notice.value)
        assertNull("the selection ends", s.controller.selected.value)
    }

    @Test fun `Options of a tool with none says why`() = runTest {
        val s = setup()
        s.controller.sayNoOptions()
        assertEquals(AnnotateNotice.NoOptions, s.controller.notice.value)
    }
}
