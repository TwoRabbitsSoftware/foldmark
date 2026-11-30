// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.model.pages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * The page-flash review's MIN-1, and WO-22's bug on main: **every edit the session applies tells the viewer which page it changed**, so no tool can forget it. The viewer draws a page again only when
 * the document's revision or the page's count in [DocumentSession.pageRevisions] moves; a typed signature placed through the placer (which only called `perform`) was saved and journaled but never drawn.
 * Sample places are place names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionInvalidationTest {
    private val quad = Quad(10f, 20f, 60f, 20f, 10f, 32f, 60f, 32f)
    private val rect = PageRect(10f, 10f, 190f, 60f)
    private val colour = 0xFF1E88E5.toInt()
    private val id = AnnotationId("fm-s")

    private fun TestScope.open(engine: FakeEngine = FakeEngine()) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = FakeLedger()).also { it.reloadHook = EngineReplay(engine) }

    /** One operation of every kind, all on page 2. */
    private val everyKind: List<EditOp> = listOf(
        EditOp.AddHighlight(2, listOf(quad), colour),
        EditOp.AddMarkup(2, MarkupKind.Underline, listOf(quad), colour, 1f, id),
        EditOp.AddInk(2, listOf(listOf(InkPoint(5f, 5f), InkPoint(15f, 25f))), colour, 2f, 1f, id),
        EditOp.AddTypedSignature(2, rect, "Cacak", TypeStyle.Caveat, colour, id),
        EditOp.DeleteAnnotation(2, id, 57, 0),
        EditOp.RestoreAnnotation(2, id, 57, 0),
        EditOp.MoveAnnotation(2, id, 1f, 2f),
        EditOp.ResizeAnnotation(2, id, rect, PageRect(0f, 0f, 20f, 20f)),
        EditOp.RecolourAnnotation(2, id, colour, 0xFFFF0000.toInt(), 1f, 0.5f),
    )

    @Test fun `every kind of operation names its page`() {
        for (op in everyKind) assertEquals("$op", listOf(2), op.pages)
        assertEquals("a line a newer version wrote changes no page we know", emptyList<Int>(), EditOp.Unreadable("Z\twhat").pages)
    }

    @Test fun `every kind of operation applied by the session moves its page's count and no other, and not the revision`() = runTest {
        for (op in everyKind) {
            val s = open()
            s.open(noFile, null)
            val before = s.revision.value
            s.applyEdit(op) { }
            assertEquals("$op: its page's count", mapOf(2 to 1), s.pageRevisions.value)
            assertEquals("$op: the document's revision stays", before, s.revision.value)
            s.close()
        }
    }

    @Test fun `an operation that changes no page moves no count`() = runTest {
        val s = open()
        s.open(noFile, null)
        s.applyEdit(EditOp.Unreadable("Z\twhat")) { }
        assertEquals(emptyMap<Int, Int>(), s.pageRevisions.value)
        s.close()
    }

    @Test fun `perform, delete, undo and redo each move the page's count, whoever calls them`() = runTest {
        val s = open()
        s.open(noFile, null)
        val revision = s.revision.value
        val add = EditOp.AddTypedSignature(1, rect, "Cacak", TypeStyle.Caveat, colour, AnnotationId("fm-sig"))
        s.perform(add)
        assertEquals("perform", mapOf(1 to 1), s.pageRevisions.value)
        s.undo()
        assertEquals("undo", mapOf(1 to 2), s.pageRevisions.value)
        s.redo()
        assertEquals("redo", mapOf(1 to 3), s.pageRevisions.value)
        s.deleteAnnotation(AnnotationId("fm-sig"))
        assertEquals("deleteAnnotation", mapOf(1 to 4), s.pageRevisions.value)
        assertEquals("none of these is a change of every page", revision, s.revision.value)
        s.close()
    }

    @Test fun `an edit that fails to apply still moves the count, so the pictures follow what the document shows`() = runTest {
        val s = open()
        s.open(noFile, null)
        try {
            s.applyEdit(EditOp.AddHighlight(3, listOf(quad), colour)) { throw IOException("the engine refused") }
            fail("the failure reaches the caller")
        } catch (_: IOException) {
        }
        assertEquals(mapOf(3 to 1), s.pageRevisions.value)
        s.close()
    }

    @Test fun `an edit that nothing was done for moves nothing`() = runTest {
        val s = open()
        s.open(noFile, null)
        assertEquals("nothing to undo", null, s.undo())
        assertEquals(emptyMap<Int, Int>(), s.pageRevisions.value)
        s.close()
    }
}
