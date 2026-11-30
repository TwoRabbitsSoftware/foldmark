// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** WO-15: the input order of the page overlay, with three stand-in contributions: ink, then the selection's handles, then the search marks, then the viewer. */
class TouchRouterTest {
    private class Stand(override val layer: OverlayLayer, val name: String, var takes: Boolean = true, var takesLongPress: Boolean = false, var claimsIt: Boolean = false, var wouldTakeIt: Boolean = false) : PageOverlay {
        val offered = mutableListOf<String>()
        val gesture = object : PageGesture {
            override val takesDrags = layer != OverlayLayer.SearchMarks
            override fun ended(page: Int, x: Float, y: Float) {}
        }

        override fun touch(touch: PageTouch): PageGesture? {
            offered += name
            return if (takes) gesture else null
        }

        override fun claims(touch: PageTouch): Boolean = claimsIt

        override fun wouldTake(touch: PageTouch): Boolean = wouldTakeIt

        override fun longPress(touch: PageTouch): Boolean {
            offered += "$name-long"
            return takesLongPress
        }
    }

    private val touch = PageTouch(0, 10f, 10f, TouchKind.Finger)

    @Test fun `with all three taking everything a one-finger touch is inks`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val ink = Stand(OverlayLayer.Ink, "ink")
        val owned = TouchRouter.begin(listOf(marks, selection, ink), touch)!!
        assertSame(ink, owned.overlay)
        assertEquals("the others were not even asked", emptyList<String>(), marks.offered + selection.offered)
    }

    @Test fun `with no ink tool a touch on a handle is the selections`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val ink = Stand(OverlayLayer.Ink, "ink", takes = false)
        val owned = TouchRouter.begin(listOf(marks, selection, ink), touch)!!
        assertSame(selection, owned.overlay)
        assertEquals(listOf("ink"), ink.offered)
        assertEquals("the marks were not asked", emptyList<String>(), marks.offered)
    }

    @Test fun `with no ink tool and not on a handle a tap on a mark is the marks`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection", takes = false)
        val ink = Stand(OverlayLayer.Ink, "ink", takes = false)
        val owned = TouchRouter.begin(listOf(marks, selection, ink), touch)!!
        assertSame(marks, owned.overlay)
        assertEquals("asked in the order ink, selection, marks", listOf("ink", "selection", "marks"), ink.offered + selection.offered + marks.offered)
        assertEquals(false, owned.gesture.takesDrags)
    }

    @Test fun `when no contribution takes the touch the viewer has it`() {
        val all = listOf(Stand(OverlayLayer.SearchMarks, "marks", takes = false), Stand(OverlayLayer.Selection, "selection", takes = false), Stand(OverlayLayer.Ink, "ink", takes = false))
        assertNull(TouchRouter.begin(all, touch))
        assertNull(TouchRouter.begin(emptyList(), touch))
    }

    @Test fun `the order does not depend on the order of the list`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val ink = Stand(OverlayLayer.Ink, "ink")
        assertEquals(listOf(ink, selection, marks), TouchRouter.inputOrder(listOf(marks, ink, selection)))
        assertEquals(listOf(ink, selection, marks), TouchRouter.inputOrder(listOf(ink, selection, marks)))
    }

    @Test fun `inside one layer the contribution drawn last is asked first`() {
        val under = Stand(OverlayLayer.Ink, "under")
        val over = Stand(OverlayLayer.Ink, "over")
        assertEquals(listOf(over, under), TouchRouter.inputOrder(listOf(under, over)))
    }

    @Test fun `a long press is offered in the same order and the first that takes it ends the offer`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks", takesLongPress = true)
        val selection = Stand(OverlayLayer.Selection, "selection", takesLongPress = true)
        val ink = Stand(OverlayLayer.Ink, "ink")
        assertEquals(true, TouchRouter.longPress(listOf(marks, selection, ink), touch))
        assertEquals(listOf("ink-long"), ink.offered)
        assertEquals(listOf("selection-long"), selection.offered)
        assertEquals("the marks were not asked", emptyList<String>(), marks.offered)
        assertEquals("nobody takes it: the viewer's own word selection stays", false, TouchRouter.longPress(listOf(Stand(OverlayLayer.Selection, "s")), touch))
    }

    @Test fun `the drawing order is the layers from the marks up to ink`() {
        assertEquals(listOf(OverlayLayer.SearchMarks, OverlayLayer.Selection, OverlayLayer.Forms, OverlayLayer.Annotations, OverlayLayer.Ink), OverlayLayer.entries)
    }

    // ---------------------------------------------------------------- WO-21: the form fields join the order

    @Test fun `form fields are asked after ink and annotate mode and before the selection and the search marks`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val forms = Stand(OverlayLayer.Forms, "forms")
        val annotate = Stand(OverlayLayer.Annotations, "annotate")
        val ink = Stand(OverlayLayer.Ink, "ink")
        assertEquals(listOf(ink, annotate, forms, selection, marks), TouchRouter.inputOrder(listOf(marks, selection, forms, annotate, ink)))
    }

    @Test fun `a tap on a field is the forms' before a search mark takes it, and an annotation or a tool still comes first`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val forms = Stand(OverlayLayer.Forms, "forms")
        val annotate = Stand(OverlayLayer.Annotations, "annotate")
        assertSame(forms, TouchRouter.begin(listOf(marks, forms), touch)!!.overlay)
        assertSame("with annotate mode taking the touch it has it, not the forms", annotate, TouchRouter.begin(listOf(marks, forms, annotate), touch)!!.overlay)
    }

    // ---------------------------------------------------------------- WO-18: annotate mode joins the order

    @Test fun `annotate mode is asked after ink and before the selection and the search marks`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val annotate = Stand(OverlayLayer.Annotations, "annotate")
        val ink = Stand(OverlayLayer.Ink, "ink")
        assertEquals(listOf(ink, annotate, selection, marks), TouchRouter.inputOrder(listOf(marks, selection, annotate, ink)))
    }

    @Test fun `a tap on an annotation is annotate modes before a search mark takes the tap, and a selected annotations handles come before the selections`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection")
        val annotate = Stand(OverlayLayer.Annotations, "annotate")
        val owned = TouchRouter.begin(listOf(marks, selection, annotate), touch)!!
        assertSame("with all three taking the touch, annotate mode has it", annotate, owned.overlay)
        assertEquals("the selection and the marks were not even asked", emptyList<String>(), selection.offered + marks.offered)
    }

    @Test fun `when annotate mode declines a touch the selection and then the marks are asked as before`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection", takes = false)
        val annotate = Stand(OverlayLayer.Annotations, "annotate", takes = false)
        assertSame(marks, TouchRouter.begin(listOf(marks, selection, annotate), touch)!!.overlay)
        assertEquals(listOf("annotate", "selection", "marks"), annotate.offered + selection.offered + marks.offered)
    }

    @Test fun `a tap that annotate mode hands on goes to the contributions below it, never back to it or to ink`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection", takes = false)
        val annotate = Stand(OverlayLayer.Annotations, "annotate")
        val ink = Stand(OverlayLayer.Ink, "ink")
        val next = TouchRouter.beginAfter(listOf(marks, selection, annotate, ink), annotate, touch)!!
        assertSame(marks, next.overlay)
        assertEquals("ink and annotate mode were not asked again", emptyList<String>(), ink.offered + annotate.offered)
        val declining = Stand(OverlayLayer.SearchMarks, "m", takes = false)
        assertNull("nothing below takes it: the viewer's own tap follows", TouchRouter.beginAfter(listOf(declining, annotate), annotate, touch))
    }

    @Test fun `a gesture decides at the lift only when it says so`() {
        val plain = object : PageGesture {
            override val takesDrags = false
            override fun ended(page: Int, x: Float, y: Float) {}
        }
        assertEquals(false, plain.decidesAtLift)
        assertEquals("a gesture that does not ask owns the tap at once", true, kotlinx.coroutines.runBlocking { plain.owns(0, 1f, 1f) })
    }

    /** The operator's intermittent handle report (APK 30): a knob under a control that floats over the pages is the selection's, so the viewer's root asks the contributions that CLAIM a touch before any control. */
    @Test fun `a claim goes to the contribution that claims the touch, and only to it`() {
        val marks = Stand(OverlayLayer.SearchMarks, "marks")
        val selection = Stand(OverlayLayer.Selection, "selection", claimsIt = true)
        val ink = Stand(OverlayLayer.Ink, "ink")
        val owned = TouchRouter.claim(listOf(marks, selection, ink), touch)!!
        assertSame(selection, owned.overlay)
        assertEquals("the ones that do not claim are not asked to take it", emptyList<String>(), marks.offered + ink.offered)
    }

    @Test fun `with nothing claimed the controls over the pages have the touch and no contribution is asked`() {
        val selection = Stand(OverlayLayer.Selection, "selection")
        val ink = Stand(OverlayLayer.Ink, "ink")
        assertNull(TouchRouter.claim(listOf(selection, ink), touch))
        assertEquals(emptyList<String>(), selection.offered + ink.offered)
    }

    @Test fun `a contribution that claims but then declines the touch leaves it to the next one`() {
        val selection = Stand(OverlayLayer.Selection, "selection", takes = false, claimsIt = true)
        val marks = Stand(OverlayLayer.SearchMarks, "marks", claimsIt = true)
        val owned = TouchRouter.claim(listOf(marks, selection), touch)!!
        assertSame(marks, owned.overlay)
        assertEquals(listOf("selection"), selection.offered)
    }

    /** A contribution asked first that would take the touch (ink with a tool chosen) is not passed by a claim: a touch on a handle is ink's then. */
    @Test fun `a claim does not pass a contribution that would take the touch itself`() {
        val ink = Stand(OverlayLayer.Ink, "ink", wouldTakeIt = true)
        val selection = Stand(OverlayLayer.Selection, "selection", claimsIt = true)
        assertNull(TouchRouter.claim(listOf(selection, ink), touch))
        assertEquals(emptyList<String>(), selection.offered)
    }

    /** Annotate mode's corner knobs (WO-18): the contribution that claims a touch and would take it anyway gets the claim, before the selection's own claim that comes after it in the input order. */
    @Test fun `a contribution that both claims and would take a touch gets the claim before the ones below it`() {
        val annotate = Stand(OverlayLayer.Annotations, "annotate", claimsIt = true, wouldTakeIt = true)
        val selection = Stand(OverlayLayer.Selection, "selection", claimsIt = true)
        assertSame(annotate, TouchRouter.claim(listOf(selection, annotate), touch)!!.overlay)
        assertEquals(emptyList<String>(), selection.offered)
    }

    @Test fun `a contribution that would take a touch but does not claim it keeps the claim from the ones below it`() {
        val annotate = Stand(OverlayLayer.Annotations, "annotate", wouldTakeIt = true)
        val selection = Stand(OverlayLayer.Selection, "selection", claimsIt = true)
        assertNull(TouchRouter.claim(listOf(selection, annotate), touch))
        assertEquals(emptyList<String>(), selection.offered)
    }

    @Test fun `a touch carries a stylus's pressure and eraser flag, and a finger's carry none by default`() {
        val finger = PageTouch(0, 1f, 2f, TouchKind.Finger)
        assertEquals(null, finger.pressure)
        assertEquals(false, finger.eraser)
        val eraserEnd = PageTouch(0, 1f, 2f, TouchKind.Stylus, pressure = 0.4f, eraser = true)
        assertEquals(0.4f, eraserEnd.pressure)
        assertEquals(true, eraserEnd.eraser)
    }

    @Test fun `a move with a pressure reaches a gesture that reads only the position (the default forwards it)`() {
        val seen = mutableListOf<String>()
        val gesture = object : PageGesture {
            override val takesDrags = true
            override fun moved(page: Int, x: Float, y: Float) { seen += "moved $page $x $y" }
            override fun ended(page: Int, x: Float, y: Float) {}
        }
        gesture.moved(1, 3f, 4f, 0.7f)
        assertEquals(listOf("moved 1 3.0 4.0"), seen)
        val pressured = object : PageGesture {
            override val takesDrags = true
            var last: Float? = null
            override fun moved(page: Int, x: Float, y: Float, pressure: Float?) { last = pressure }
            override fun ended(page: Int, x: Float, y: Float) {}
        }
        pressured.moved(0, 1f, 1f, 0.25f)
        assertEquals(0.25f, pressured.last)
    }
}
