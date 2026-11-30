// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** WO-17: each edit operation's opposite (F-45), the annotation ids, and the tool types. Sample text and places use place names. */
class EditOpTest {
    private val id = AnnotationId("fm-test-1")
    private val quad = Quad(10f, 20f, 60f, 20f, 10f, 32f, 60f, 32f)
    private val stroke = listOf(InkPoint(5f, 5f), InkPoint(15f, 25f), InkPoint(40f, 30f))

    private fun reported(id: AnnotationId, page: Int, obj: Int, at: Int) =
        AnnotationInfo(id, page, AnnotationKind.Underline, 0xFFFF0000.toInt(), 1f, null, null, PageRect(10f, 20f, 60f, 32f), false, quads = listOf(quad), objectNumber = obj, indexOnPage = at)

    @Test fun `an add's opposite is the delete of the object the engine reports, and the delete's opposite is the restore of the same object`() {
        val add = EditOp.AddMarkup(3, MarkupKind.Underline, listOf(quad), 0xFFFF0000.toInt(), 1f, id)
        val delete = add.opposite(reported(id, 3, 57, 4)) as EditOp.DeleteAnnotation
        assertEquals(EditOp.DeleteAnnotation(3, id, 57, 4), delete)
        val restore = delete.opposite() as EditOp.RestoreAnnotation
        assertEquals("the restore names the same object at the same place", EditOp.RestoreAnnotation(3, id, 57, 4), restore)
        assertEquals("and its opposite is the delete again", delete, restore.opposite())
    }

    @Test fun `the same holds for ink`() {
        val add = EditOp.AddInk(0, listOf(stroke), 0xFF000000.toInt(), 2f, 1f, id)
        assertEquals(EditOp.DeleteAnnotation(0, id, 12, 0), add.opposite(reported(id, 0, 12, 0)))
    }

    @Test fun `an add has no opposite until the engine says where its object is`() {
        val add = EditOp.AddMarkup(3, MarkupKind.Underline, listOf(quad), 0xFFFF0000.toInt(), 1f, id)
        assertNull(add.opposite())
        assertNull("an annotation of another name is not it", add.opposite(reported(AnnotationId("fm-other"), 3, 57, 4)))
        assertNull("an object number that is not known", add.opposite(reported(id, 3, 0, 4)))
        assertNull("a place that is not known", add.opposite(reported(id, 3, 57, -1)))
    }

    @Test fun `the delete of another app's annotation of any kind has an opposite, the restore of its object`() {
        val foreign = AnnotationId.ofObject(42)
        assertEquals(EditOp.RestoreAnnotation(1, foreign, 42, 0), EditOp.DeleteAnnotation(1, foreign, 42, 0).opposite())
        assertEquals(EditOp.DeleteAnnotation(1, foreign, 42, 0), EditOp.RestoreAnnotation(1, foreign, 42, 0).opposite())
    }

    @Test fun `every operation of the annotation core can be undone, and the M1 highlight and an unreadable line cannot`() {
        val ops = listOf<EditOp>(
            EditOp.AddMarkup(0, MarkupKind.Highlight, listOf(quad), 1, 1f, id), EditOp.AddInk(0, listOf(stroke), 1, 1f, 1f, id), EditOp.DeleteAnnotation(0, id, 5, 0),
            EditOp.RestoreAnnotation(0, id, 5, 0), EditOp.MoveAnnotation(0, id, 1f, 1f), EditOp.ResizeAnnotation(0, id, PageRect(0f, 0f, 1f, 1f), PageRect(0f, 0f, 2f, 2f)),
            EditOp.RecolourAnnotation(0, id, 1, 2, 1f, 1f),
        )
        assertTrue(ops.all { it.isUndoable })
        assertFalse(EditOp.AddHighlight(0, listOf(quad), 1).isUndoable)
        assertFalse(EditOp.Unreadable("1\t2\tZ").isUndoable)
        assertNull(EditOp.Unreadable("1\t2\tZ").opposite())
    }

    @Test fun `a move's opposite is the move back, and a resize's and a recolour's swap their ends`() {
        val move = EditOp.MoveAnnotation(2, id, 12f, -7f)
        assertEquals(EditOp.MoveAnnotation(2, id, -12f, 7f), move.opposite())
        assertEquals(move, move.opposite()!!.opposite())
        val resize = EditOp.ResizeAnnotation(2, id, PageRect(0f, 0f, 10f, 10f), PageRect(0f, 0f, 30f, 20f))
        assertEquals(EditOp.ResizeAnnotation(2, id, PageRect(0f, 0f, 30f, 20f), PageRect(0f, 0f, 10f, 10f)), resize.opposite())
        assertEquals(resize, resize.opposite()!!.opposite())
        val recolour = EditOp.RecolourAnnotation(2, id, 0xFFFFFF00.toInt(), 0xFF00FF00.toInt(), 0.4f, 0.8f)
        assertEquals(EditOp.RecolourAnnotation(2, id, 0xFF00FF00.toInt(), 0xFFFFFF00.toInt(), 0.8f, 0.4f), recolour.opposite())
        assertEquals(recolour, recolour.opposite()!!.opposite())
    }

    @Test fun `the M1 highlight has no id and no opposite`() {
        assertNull(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt()).opposite())
    }

    @Test fun `an id of ours is told from one of another app's and has no characters that break the journal`() {
        val ours = AnnotationId.newId()
        assertTrue(ours.isOurs)
        assertNotEquals(ours, AnnotationId.newId())
        assertFalse(AnnotationId.ofObject(12).isOurs)
        assertEquals("obj-12", AnnotationId.ofObject(12).value)
        for (bad in listOf("", " ", "a\tb", "a\nb", "a;b", "a,b")) {
            try {
                AnnotationId(bad)
                fail("'$bad' is not an id")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun `text markup cannot be moved and ink and others can`() {
        assertFalse(AnnotationKind.Highlight.canMove)
        assertFalse(AnnotationKind.Underline.canMove)
        assertFalse(AnnotationKind.StrikeOut.canMove)
        assertFalse(AnnotationKind.Squiggly.canMove)
        assertTrue(AnnotationKind.Ink.canMove)
        assertTrue(AnnotationKind.Other.canMove)
    }

    @Test fun `the tools are in the order of the tool row and each knows what it makes`() {
        assertEquals(
            listOf("Select", "Highlight", "Underline", "StrikeOut", "Squiggly", "Pen", "HighlighterPen", "Eraser"),
            ToolKind.entries.map { it.name },
        )
        assertEquals(MarkupKind.Squiggly, ToolKind.Squiggly.markup)
        assertNull(ToolKind.Pen.markup)
        assertTrue(ToolKind.Pen.drawsInk && ToolKind.HighlighterPen.drawsInk)
        assertFalse(ToolKind.Eraser.drawsInk)
        assertFalse(ToolKind.Select.takesOneFingerDrag)
        assertTrue(ToolKind.Eraser.takesOneFingerDrag)
    }

    @Test fun `the defaults follow F-44 and a chosen style is remembered`() {
        assertEquals(0.4f, ToolStyleDefaults.of(ToolKind.Highlight).opacity, 0f)
        assertEquals(0.5f, ToolStyleDefaults.of(ToolKind.HighlighterPen).opacity, 0f)
        val styles = InMemoryToolStyles()
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        val chosen = ToolStyle(0xFF1E88E5.toInt(), 4f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        assertEquals(chosen, styles.styleOf(ToolKind.Pen))
        assertEquals("another tool keeps its own", ToolStyleDefaults.of(ToolKind.Highlight), styles.styleOf(ToolKind.Highlight))
    }

    @Test fun `the tool switch starts on Select and the stylus setting starts off`() {
        val active: ActiveTool = SimpleActiveTool()
        assertEquals(ToolKind.Select, active.tool)
        active.tool = ToolKind.Pen
        assertEquals(ToolKind.Pen, active.tool)
        assertFalse(InMemoryStylusPrefs().drawWithStylusOnly)
    }

    @Test fun `the chosen tool is observable and agrees with the plain property`() {
        val active = SimpleActiveTool()
        assertEquals(ToolKind.Select, active.toolChanges.value)
        active.tool = ToolKind.Squiggly
        assertEquals(ToolKind.Squiggly, active.toolChanges.value)
        assertEquals(ToolKind.Squiggly, active.tool)
        active.tool = ToolKind.Pen
        assertEquals(ToolKind.Pen, active.toolChanges.value)
        assertEquals(ToolKind.Pen, active.tool)
    }

    @Test fun `a style change raises the version once, and setting the same style changes nothing`() {
        val styles = InMemoryToolStyles()
        assertEquals(0L, styles.styleVersion.value)
        val chosen = ToolStyle(0xFF1E88E5.toInt(), 3.5f, 1f)
        styles.setStyle(ToolKind.Pen, chosen)
        assertEquals(1L, styles.styleVersion.value)
        styles.setStyle(ToolKind.Pen, chosen)
        assertEquals("the same style again is no change", 1L, styles.styleVersion.value)
        styles.setStyle(ToolKind.Highlight, ToolStyle(0xFFFB8C00.toInt(), 1f, 0.7f))
        assertEquals(2L, styles.styleVersion.value)
        styles.setStyle(ToolKind.Pen, ToolStyleDefaults.of(ToolKind.Pen))
        assertEquals("back to the default is a change from the chosen one", 3L, styles.styleVersion.value)
    }

    @Test fun `an ink point may carry the pressure, between 0 and 1`() {
        assertNull(InkPoint(1f, 2f).pressure)
        assertEquals(0.5f, InkPoint(1f, 2f, 0.5f).pressure!!, 0f)
        for (bad in listOf(-0.1f, 1.5f)) {
            try {
                InkPoint(1f, 2f, bad)
                fail("$bad is not a pressure")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertNotEquals("the pressure is part of the point", InkPoint(1f, 2f), InkPoint(1f, 2f, 0.5f))
    }

    @Test fun `a style with an opacity outside 0 to 1 or no thickness is refused`() {
        for ((t, o) in listOf(1f to 1.5f, 1f to -0.1f, 0f to 0.5f)) {
            try {
                ToolStyle(0xFF000000.toInt(), t, o)
                fail("($t, $o) is not a style")
            } catch (_: IllegalArgumentException) {
            }
        }
    }
}
