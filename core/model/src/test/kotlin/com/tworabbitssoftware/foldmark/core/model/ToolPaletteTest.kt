// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-17, MIN-1: F-44's presets in one place, and the defaults taken from them. */
class ToolPaletteTest {
    @Test fun `the two colour lists have F-44's eight names in F-44's order`() {
        assertEquals(listOf("yellow", "orange", "red", "pink", "purple", "blue", "teal", "green"), ToolPalette.markupColours.map { it.key })
        assertEquals(listOf("black", "grey", "red", "orange", "green", "teal", "blue", "purple"), ToolPalette.penColours.map { it.key })
        for (list in listOf(ToolPalette.markupColours, ToolPalette.penColours)) {
            assertEquals("every colour of a list is different", list.size, list.map { it.argb }.toSet().size)
            assertTrue("full alpha", list.all { (it.argb ushr 24) == 0xFF })
        }
    }

    @Test fun `five named thicknesses with five rising steps in every family`() {
        assertEquals(listOf("extra_fine", "fine", "medium", "bold", "extra_bold"), ToolPalette.thicknessKeys)
        for (family in ThicknessFamily.entries) {
            val steps = ToolPalette.thicknessSteps(family)
            assertEquals(5, steps.size)
            assertEquals("rising: $family", steps.sorted(), steps)
            assertEquals("no step twice: $family", 5, steps.toSet().size)
        }
    }

    @Test fun `the opacity steps are 10 percent to 100 percent`() {
        assertEquals(10, ToolPalette.opacitySteps.size)
        assertEquals(0.1f, ToolPalette.opacitySteps.first(), 0f)
        assertEquals(1f, ToolPalette.opacitySteps.last(), 0f)
        assertTrue(ToolPalette.hasOpacity(ToolKind.Highlight) && ToolPalette.hasOpacity(ToolKind.HighlighterPen))
        assertTrue(ToolKind.entries.filter { it != ToolKind.Highlight && it != ToolKind.HighlighterPen }.none { ToolPalette.hasOpacity(it) })
    }

    @Test fun `each tool offers its own colours and thickness family`() {
        assertEquals(ToolPalette.penColours, ToolPalette.coloursOf(ToolKind.Pen))
        for (t in listOf(ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.HighlighterPen)) assertEquals(ToolPalette.markupColours, ToolPalette.coloursOf(t))
        assertEquals(emptyList<NamedColour>(), ToolPalette.coloursOf(ToolKind.Select))
        assertEquals(emptyList<NamedColour>(), ToolPalette.coloursOf(ToolKind.Eraser))
        assertEquals(ThicknessFamily.Pen, ToolPalette.thicknessFamilyOf(ToolKind.Pen))
        assertEquals(ThicknessFamily.HighlighterPen, ToolPalette.thicknessFamilyOf(ToolKind.HighlighterPen))
        for (tool in listOf(ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly)) assertNull("$tool has no thickness: the engine's text markup has no line width (cycle 64 round 2)", ToolPalette.thicknessFamilyOf(tool))
        assertNull("a highlight fills a text shape", ToolPalette.thicknessFamilyOf(ToolKind.Highlight))
    }

    @Test fun `every default is one of the choices the options screen shows`() {
        for (tool in ToolKind.entries) {
            val style = ToolStyleDefaults.of(tool)
            val colours = ToolPalette.coloursOf(tool)
            if (colours.isNotEmpty()) assertTrue("$tool's colour is in its list", colours.any { it.argb == style.colorArgb })
            ToolPalette.thicknessFamilyOf(tool)?.let { assertTrue("$tool's thickness is one of its five steps", style.thicknessPt in ToolPalette.thicknessSteps(it)) }
            if (ToolPalette.hasOpacity(tool)) assertTrue("$tool's opacity is one of the steps", ToolPalette.opacitySteps.any { kotlin.math.abs(it - style.opacity) < 1e-6f })
        }
        assertEquals("yellow", ToolPalette.nearestColour(ToolStyleDefaults.of(ToolKind.Highlight).colorArgb)!!.key)
        assertEquals("black", ToolPalette.nearestColour(ToolStyleDefaults.of(ToolKind.Pen).colorArgb, ToolKind.Pen)!!.key)
        assertEquals(0.4f, ToolStyleDefaults.of(ToolKind.Highlight).opacity, 0f)
        assertEquals(0.5f, ToolStyleDefaults.of(ToolKind.HighlighterPen).opacity, 0f)
    }

    @Test fun `the nearest named colour of any colour`() {
        assertEquals("red", ToolPalette.nearestColour(0xFFFF0000.toInt()).key)
        assertEquals("blue", ToolPalette.nearestColour(0xFF0000FF.toInt()).key)
        assertEquals("a colour of the list is its own nearest", "teal", ToolPalette.nearestColour(0xFF00897B.toInt()).key)
        assertEquals("the alpha does not count", "teal", ToolPalette.nearestColour(0x1000897B).key)
        assertEquals("a dark colour is black in the pen's list", "black", ToolPalette.nearestColour(0xFF101010.toInt(), ToolPalette.penColours).key)
        assertEquals("a mid grey is grey in the pen's list", "grey", ToolPalette.nearestColour(0xFF808080.toInt(), ToolPalette.penColours).key)
        assertNotNull(ToolPalette.nearestColour(0xFF123456.toInt(), ToolKind.Squiggly))
        assertNull("a tool with no colours has no nearest", ToolPalette.nearestColour(0xFF123456.toInt(), ToolKind.Eraser))
    }
}
