// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.engine.api.AnnotationNotFoundException
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * WO-17 (F-45, F-43 as cycle 55 has it): undo and redo in the session. Each undo appends the opposite operation, each redo appends the opposite of the undo's entry; **a delete keeps the
 * annotation's object and its undo puts the same object back at the same place**. The history lives in the session. Sample text and places use place names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionUndoRedoTest {
    private val quad = Quad(10f, 20f, 60f, 20f, 10f, 32f, 60f, 32f)
    private val strokeA = listOf(InkPoint(5f, 5f), InkPoint(15f, 25f))
    private val colour = 0xFF1E88E5.toInt()

    private fun ledger() = FakeLedger()

    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger = ledger()) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = ledger).also { s ->
            s.reloadHook = EngineReplay(engine)
        }

    private suspend fun DocumentSession.make(op: EditOp) = perform(op)

    private fun ink(n: Int, page: Int = 0) = EditOp.AddInk(page, listOf(strokeA), 0xFF000000.toInt(), 2f, 1f, AnnotationId("fm-ink-$n"))

    private fun idOf(n: Int) = AnnotationId("fm-ink-$n")

    private fun ops(l: FakeLedger) = kotlinx.coroutines.runBlocking { l.entriesAfterBase().map { it.op } }

    /** The annotations of the newest open document (a reload opens a new handle, the highest one): the page's `/Annots` list. */
    private fun FakeEngine.current() = annotations.maxByOrNull { it.key.id }!!.value

    private fun live(engine: FakeEngine) = engine.current().map { it.id.value }

    private fun objectOf(engine: FakeEngine, id: AnnotationId) = engine.current().first { it.id == id }.objectNumber

    private fun placeOf(engine: FakeEngine, id: AnnotationId) = engine.current().indexOfFirst { it.id == id }

    /** Another app's annotation (a note, say) in the document: an object of its own that no operation of ours made. */
    private fun FakeEngine.addForeign(objectNumber: Int, page: Int = 0) {
        current() += AnnotationInfo(AnnotationId.ofObject(objectNumber), page, AnnotationKind.Other, 0xFFFFFF00.toInt(), 1f, "Zrenjanin", 1_700_000_000_000L, PageRect(5f, 5f, 25f, 25f), true, objectNumber = objectNumber)
    }

    @Test fun `undo of an add deletes its object, redo restores the same object, and the flags follow`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        assertFalse(s.canUndo.value)
        assertFalse(s.canRedo.value)
        val add = EditOp.AddMarkup(0, MarkupKind.Squiggly, listOf(quad), colour, 1f, AnnotationId("fm-1"))
        s.make(add)
        val obj = objectOf(engine, AnnotationId("fm-1"))
        assertTrue(s.canUndo.value)
        assertFalse(s.canRedo.value)
        val undone = s.undo()!!
        assertEquals("the delete names the object and the place the engine reported", EditOp.DeleteAnnotation(0, AnnotationId("fm-1"), obj, 0), undone.op)
        assertEquals(emptyList<String>(), live(engine))
        assertFalse(s.canUndo.value)
        assertTrue(s.canRedo.value)
        val redone = s.redo()!!
        assertEquals("the redo of an undone add is the restore of the same object", EditOp.RestoreAnnotation(0, AnnotationId("fm-1"), obj, 0), redone.op)
        assertEquals(listOf("fm-1"), live(engine))
        assertEquals("no second object with that name was made", obj, objectOf(engine, AnnotationId("fm-1")))
        assertTrue(s.canUndo.value)
        assertFalse(s.canRedo.value)
        // the add is journaled with the time it was made (the date of a mark never moves); otherwise it is the op that was made
        val journalledAdd = ops(l).first() as EditOp.AddMarkup
        assertTrue(journalledAdd.createdAtMillis > 0L)
        assertEquals("the journal holds all three", listOf(add.copy(createdAtMillis = journalledAdd.createdAtMillis), undone.op, redone.op), ops(l))
        s.close()
    }

    /** WO-22: a typed signature is an add like ink: undo deletes its object, redo restores the same one, and the journal holds all three. */
    @Test fun `a typed signature is undone, redone and journalled like any add`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        val add = EditOp.AddTypedSignature(0, PageRect(10f, 10f, 190f, 60f), "Cacak", com.tworabbitssoftware.foldmark.core.model.TypeStyle.Caveat, colour, AnnotationId("fm-sig"))
        s.make(add)
        val obj = objectOf(engine, AnnotationId("fm-sig"))
        val undone = s.undo()!!
        assertEquals(EditOp.DeleteAnnotation(0, AnnotationId("fm-sig"), obj, 0), undone.op)
        assertEquals(emptyList<String>(), live(engine))
        val redone = s.redo()!!
        assertEquals(EditOp.RestoreAnnotation(0, AnnotationId("fm-sig"), obj, 0), redone.op)
        assertEquals("no second object with that name", obj, objectOf(engine, AnnotationId("fm-sig")))
        assertEquals(listOf(add, undone.op, redone.op), ops(l))
        s.close()
    }

    @Test fun `a typed signature the engine refuses is not journalled`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        engine.failNextAnnotationAdd = true
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { s.make(EditOp.AddTypedSignature(0, PageRect(10f, 10f, 190f, 60f), "Cacak", com.tworabbitssoftware.foldmark.core.model.TypeStyle.Caveat, colour, AnnotationId("fm-sig"))) }
        }
        assertEquals(emptyList<EditOp>(), ops(l))
        assertFalse(s.canUndo.value)
        s.close()
    }

    @Test fun `the user's delete carries the object and the place the engine reports, and its undo puts the object back at that place`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        for (n in 1..3) s.make(ink(n))
        val second = objectOf(engine, idOf(2))
        val deleted = s.deleteAnnotation(idOf(2))
        assertEquals(EditOp.DeleteAnnotation(0, idOf(2), second, 1), deleted.op)
        assertEquals(listOf("fm-ink-1", "fm-ink-3"), live(engine))
        val undone = s.undo()!!
        assertEquals(EditOp.RestoreAnnotation(0, idOf(2), second, 1), undone.op)
        assertEquals("the same place in the list", listOf("fm-ink-1", "fm-ink-2", "fm-ink-3"), live(engine))
        assertEquals("the same object", second, objectOf(engine, idOf(2)))
        assertEquals(deleted.op, s.redo()!!.op)
        assertEquals(listOf("fm-ink-1", "fm-ink-3"), live(engine))
        s.close()
    }

    @Test fun `another app's annotation can be deleted and undone, and the history goes on`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.addForeign(42)
        s.make(ink(1))
        val foreign = AnnotationId.ofObject(42)
        val deleted = s.deleteAnnotation(foreign)
        assertEquals(EditOp.DeleteAnnotation(0, foreign, 42, 0), deleted.op)
        assertTrue("a delete of another app's note is undoable (F-43)", s.canUndo.value)
        assertEquals(listOf("fm-ink-1"), live(engine))
        s.undo()
        assertEquals("back as the same object, at the same place", listOf("obj-42", "fm-ink-1"), live(engine))
        assertEquals(42, objectOf(engine, foreign))
        assertEquals("the undo of the stroke is still there", EditOp.DeleteAnnotation(0, idOf(1), objectOf(engine, idOf(1)), 1), s.undo()!!.op)
        s.close()
    }

    @Test fun `deleting an annotation that is not there is not found and not journaled`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        assertThrows(AnnotationNotFoundException::class.java) { kotlinx.coroutines.runBlocking { s.deleteAnnotation(AnnotationId("fm-nothing")) } }
        assertEquals(emptyList<EditOp>(), ops(l))
        s.close()
    }

    @Test fun `undo of a move moves back and undo of a recolour restores the old colour`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val id = idOf(1)
        s.make(ink(1))
        val before = engine.current().single()
        s.make(EditOp.MoveAnnotation(0, id, 12f, -3f))
        s.make(EditOp.RecolourAnnotation(0, id, before.colorArgb, colour, before.opacity, 0.5f))
        s.undo()
        assertEquals(before.colorArgb, engine.current().single().colorArgb)
        assertEquals(before.opacity, engine.current().single().opacity, 0f)
        s.undo()
        assertEquals(before.bounds, engine.current().single().bounds)
        assertEquals(before.strokes, engine.current().single().strokes)
        s.redo()
        assertEquals("redo moves again", PageRect(before.bounds.left + 12f, before.bounds.top - 3f, before.bounds.right + 12f, before.bounds.bottom - 3f), engine.current().single().bounds)
        s.close()
    }

    @Test fun `three strokes are undone one by one and redone in the order they were made, each the same object`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        for (n in 1..3) s.make(ink(n))
        val objects = (1..3).map { objectOf(engine, idOf(it)) }
        s.undo()
        s.undo()
        s.undo()
        assertEquals(emptyList<String>(), live(engine))
        assertNull("nothing more to undo", s.undo())
        s.redo()
        assertEquals("the first redo brings back the stroke made first", listOf("fm-ink-1"), live(engine))
        s.redo()
        s.redo()
        assertEquals("each at the place it had", listOf("fm-ink-1", "fm-ink-2", "fm-ink-3"), live(engine))
        assertEquals("each is the object it was", objects, (1..3).map { objectOf(engine, idOf(it)) })
        assertNull("nothing more to redo", s.redo())
        s.close()
    }

    @Test fun `a new edit after an undo ends the redo`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.undo()
        assertTrue(s.canRedo.value)
        s.make(ink(2))
        assertFalse(s.canRedo.value)
        assertNull(s.redo())
        assertEquals(listOf("fm-ink-2"), live(engine))
        s.close()
    }

    @Test fun `the history holds 100 steps and the oldest is forgotten`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val total = DocumentSession.MAX_HISTORY + 5
        for (n in 1..total) s.make(ink(n))
        assertEquals(100, DocumentSession.MAX_HISTORY)
        var undone = 0
        while (s.undo() != null) undone++
        assertEquals(100, undone)
        assertEquals("the first five strokes stay: their edits are older than the history", (1..5).map { "fm-ink-$it" }, live(engine))
        assertFalse(s.canUndo.value)
        s.close()
    }

    @Test fun `an undo that has nothing to undo does not touch the journal`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        assertNull(s.undo())
        assertNull(s.redo())
        assertEquals(emptyList<EditOp>(), ops(l))
        s.close()
    }

    @Test fun `an edit that cannot be undone ends the history, so undo never steps over it`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.make(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt()))
        assertFalse(s.canUndo.value)
        assertNull(s.undo())
        assertEquals("the first stroke is still there", listOf("fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `the history survives the engine dying and the reload, and undo then works on the new document`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.make(ink(2))
        engine.emitDied()
        advanceUntilIdle()
        assertEquals("the reload replayed the journal into the new document", listOf("fm-ink-1", "fm-ink-2"), live(engine))
        assertTrue(s.canUndo.value)
        s.undo()
        assertEquals(listOf("fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `what the journal replays after undos, a redo and a delete is the document as it was left, though the new document numbers its objects differently`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        for (n in 1..3) s.make(ink(n))
        s.undo()
        s.undo()
        s.redo()
        s.deleteAnnotation(idOf(1))
        val expected = live(engine)
        engine.emitDied() // the reload replays every entry in order, deletes and restores included
        advanceUntilIdle()
        assertFalse("the replay succeeded", s.readOnly.value)
        assertEquals(expected, live(engine))
        assertEquals(listOf("fm-ink-2"), live(engine))
        assertNotEquals("the new document numbers the objects differently", 101, objectOf(engine, idOf(2)))
        s.close()
    }

    @Test fun `a discard ends the history and the document goes back`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.make(ink(2))
        s.undo()
        s.discardUnsaved()
        assertFalse(s.canUndo.value)
        assertFalse(s.canRedo.value)
        assertNull(s.undo())
        assertEquals(emptyList<String>(), live(engine))
        s.close()
    }

    @Test fun `closing the document ends the history`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.close()
        assertFalse(s.canUndo.value)
        assertFalse(s.canRedo.value)
    }

    @Test fun `an undo waits while a manual Save runs`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        val release = CompletableDeferred<Unit>()
        val save = async { s.runSave { release.await() } }
        advanceUntilIdle()
        val undo = async { s.undo() }
        advanceUntilIdle()
        assertFalse("the undo waits", undo.isCompleted)
        assertEquals(listOf("fm-ink-1"), live(engine))
        release.complete(Unit)
        save.await()
        assertTrue(undo.await() != null)
        assertEquals(emptyList<String>(), live(engine))
        s.close()
    }

    @Test fun `an undo of an add whose annotation is gone ends the history and says so`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.make(ink(2))
        engine.current().removeAll { it.id.value == "fm-ink-2" } // another app took it out of the file
        assertThrows(AnnotationNotFoundException::class.java) { kotlinx.coroutines.runBlocking { s.undo() } }
        assertFalse(s.canUndo.value)
        assertFalse(s.canRedo.value)
        s.close()
    }

    @Test fun `an undo whose restore fails keeps the history and writes nothing to the journal`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val s = session(engine, l)
        s.open(noFile, null)
        s.make(ink(1))
        s.deleteAnnotation(idOf(1))
        engine.failNextRestore = true
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { s.undo() } }
        assertTrue("the step is still there to try again", s.canUndo.value)
        assertEquals(2, ops(l).size)
        assertTrue(s.undo() != null)
        assertEquals(listOf("fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `an undo whose object is no longer in the file ends the history`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        s.deleteAnnotation(idOf(1))
        engine.deletedObjects.getValue(engine.annotations.keys.maxByOrNull { it.id }!!).clear() // the object is gone from the file
        assertThrows(AnnotationNotFoundException::class.java) { kotlinx.coroutines.runBlocking { s.undo() } }
        assertFalse(s.canUndo.value)
        s.close()
    }

    @Test fun `a restore past the end of a shorter list puts the annotation last`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        for (n in 1..3) s.make(ink(n))
        val first = objectOf(engine, idOf(1))
        val third = objectOf(engine, idOf(3))
        s.deleteAnnotation(idOf(3)) // it stood at 2
        s.deleteAnnotation(idOf(2))
        s.deleteAnnotation(idOf(1)) // the list is empty now, shorter than 2
        s.make(EditOp.RestoreAnnotation(0, idOf(3), third, 2))
        assertEquals(listOf("fm-ink-3"), live(engine))
        s.make(EditOp.RestoreAnnotation(0, idOf(1), first, 9)) // 9 is past the end of a list of one
        assertEquals("the first stroke goes last", listOf("fm-ink-3", "fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `a read-only document refuses undo and redo`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        // a journal whose replay cannot be done: it moves an annotation the document does not have
        l.append(EditOp.MoveAnnotation(0, AnnotationId("fm-gone"), 1f, 1f))
        val s = session(engine, l)
        assertTrue(s.open(noFile, null) is OpenResult.Opened)
        assertTrue("the replay failed, so the document is read-only", s.readOnly.value)
        assertEquals("the entry is kept", 1, ops(l).size)
        assertThrows(DocumentReadOnlyException::class.java) { kotlinx.coroutines.runBlocking { s.undo() } }
        assertThrows(DocumentReadOnlyException::class.java) { kotlinx.coroutines.runBlocking { s.redo() } }
        assertThrows(DocumentReadOnlyException::class.java) { kotlinx.coroutines.runBlocking { s.deleteAnnotation(idOf(1)) } }
        s.close()
    }

    @Test fun `the journal of every operation replays into a new document`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        val id = AnnotationId("fm-a")
        val markupId = AnnotationId("fm-m")
        l.append(EditOp.AddInk(1, listOf(strokeA), 0xFF000000.toInt(), 2f, 1f, id)) // object 100
        l.append(EditOp.AddMarkup(1, MarkupKind.Underline, listOf(quad), colour, 1f, markupId)) // object 101
        l.append(EditOp.MoveAnnotation(1, id, 10f, 10f))
        l.append(EditOp.ResizeAnnotation(1, id, PageRect(15f, 15f, 25f, 35f), PageRect(0f, 0f, 100f, 100f)))
        l.append(EditOp.RecolourAnnotation(1, markupId, colour, 0xFFFF0000.toInt(), 1f, 0.5f))
        val s = session(engine, l)
        assertTrue(s.open(noFile, null) is OpenResult.Opened)
        assertFalse(s.readOnly.value)
        val byId = engine.current().associateBy { it.id }
        assertEquals(PageRect(0f, 0f, 100f, 100f), byId.getValue(id).bounds)
        assertEquals(0xFFFF0000.toInt(), byId.getValue(markupId).colorArgb)
        assertEquals(0.5f, byId.getValue(markupId).opacity, 0f)
        assertEquals(AnnotationKind.Underline, byId.getValue(markupId).kind)
        l.append(EditOp.DeleteAnnotation(1, id, byId.getValue(id).objectNumber, 0))
        l.append(EditOp.RestoreAnnotation(1, id, byId.getValue(id).objectNumber, 0))
        l.append(EditOp.DeleteAnnotation(1, markupId, byId.getValue(markupId).objectNumber, 1))
        engine.emitDied()
        advanceUntilIdle()
        assertEquals(listOf("fm-a"), live(engine))
        s.close()
    }

    @Test fun `the delete of an annotation the app made is found by its name, so the journalled object number does not have to match`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        l.append(EditOp.AddInk(0, listOf(strokeA), 0xFF000000.toInt(), 2f, 1f, idOf(1))) // object 100 in this run
        l.append(EditOp.DeleteAnnotation(0, idOf(1), 777, 0)) // the run that wrote the journal numbered it 777
        l.append(EditOp.RestoreAnnotation(0, idOf(1), 777, 0))
        val s = session(engine, l)
        s.open(noFile, null)
        assertFalse("the replay succeeded", s.readOnly.value)
        assertEquals(listOf("fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `the delete of another app's annotation names the object in the journal, and another object is not it`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        engine.addForeign(42)
        val handle = engine.annotations.keys.maxByOrNull { it.id }!!
        val foreign = AnnotationId.ofObject(42)
        assertThrows(AnnotationNotFoundException::class.java) { kotlinx.coroutines.runBlocking { engine.applyOp(handle, EditOp.DeleteAnnotation(0, foreign, 777, 0), AnnotationObjects()) } }
        assertEquals("nothing was deleted", listOf("obj-42"), live(engine))
        engine.applyOp(handle, EditOp.DeleteAnnotation(0, foreign, 42, 0), AnnotationObjects())
        assertEquals(emptyList<String>(), live(engine))
        s.close()
    }

    @Test fun `a restore of an annotation the app made with no entry in the map uses the journalled object number`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        val handle = engine.annotations.keys.maxByOrNull { it.id }!!
        val obj = objectOf(engine, idOf(1))
        s.deleteAnnotation(idOf(1))
        // a delete that is already in the base: this run has no entry for the annotation, so the restore names the object by the journalled number
        val fresh = AnnotationObjects()
        engine.applyOp(handle, EditOp.RestoreAnnotation(0, idOf(1), obj, 0), fresh)
        assertEquals(listOf("fm-ink-1"), live(engine))
        s.close()
    }

    @Test fun `a restore of an annotation the app made uses this run's number and not the journalled one`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        s.make(ink(1))
        val handle = engine.annotations.keys.maxByOrNull { it.id }!!
        val obj = objectOf(engine, idOf(1))
        s.deleteAnnotation(idOf(1)) // the session's map now says: fm-ink-1 is this object
        engine.applyOp(handle, EditOp.RestoreAnnotation(0, idOf(1), 777, 0), s.annotationObjects) // the journal says 777; this run knows better
        assertEquals(listOf("fm-ink-1"), live(engine))
        assertEquals(obj, objectOf(engine, idOf(1)))
        s.close()
    }

    @Test fun `a restore in the journal of an object that is not in the file fails the replay like any failed replay`() = runTest {
        val engine = FakeEngine()
        val l = ledger()
        l.append(EditOp.RestoreAnnotation(0, idOf(1), 123, 0))
        val s = session(engine, l)
        s.open(noFile, null)
        assertTrue(s.readOnly.value)
        assertEquals(1, ops(l).size)
        s.close()
    }
}
