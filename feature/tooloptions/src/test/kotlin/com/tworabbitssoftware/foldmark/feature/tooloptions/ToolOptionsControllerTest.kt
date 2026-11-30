// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.tooloptions

import com.tworabbitssoftware.foldmark.core.model.InMemoryToolStyles
import com.tworabbitssoftware.foldmark.core.model.SimpleActiveTool
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What SH-02's choices do to a tool's style (F-44), and which tools have options at all (04, SH-02: "only the options that apply to the active tool"). */
class ToolOptionsControllerTest {
    private val tools = SimpleActiveTool(ToolKind.Pen)
    private val styles = InMemoryToolStyles()
    private val controller = ToolOptionsController(tools, styles)

    @Test fun selectAndTheEraserHaveNoOptionsAndOpenNothing() {
        for (tool in listOf(ToolKind.Select, ToolKind.Eraser)) {
            tools.tool = tool
            assertFalse("$tool has no options", ToolOptionsController.hasOptions(tool))
            assertFalse(controller.open())
            assertFalse(controller.shown)
        }
        for (tool in listOf(ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen)) assertTrue("$tool", ToolOptionsController.hasOptions(tool))
    }

    @Test fun openAndCloseFollowTheActiveTool() {
        assertTrue(controller.open())
        assertTrue(controller.shown)
        controller.close()
        assertFalse(controller.shown)
    }

    @Test fun aColourChoiceChangesTheColourAndKeepsTheThicknessAndTheOpacity() {
        tools.tool = ToolKind.HighlighterPen
        controller.chooseThickness(ToolKind.HighlighterPen, 4)
        controller.chooseOpacity(ToolKind.HighlighterPen, 70)
        controller.chooseColour(ToolKind.HighlighterPen, "teal")
        val style = styles.styleOf(ToolKind.HighlighterPen)
        assertEquals(ToolPalette.markupColours.first { it.key == "teal" }.argb, style.colorArgb)
        assertEquals(22f, style.thicknessPt)
        assertEquals(0.7f, style.opacity)
    }

    @Test fun thePensThirdColourIsRedAndItsKeyIsTheOneChosen() {
        controller.chooseColour(ToolKind.Pen, ToolPalette.penColours[2].key)
        assertEquals("red", ToolOptionsController.colourKeyOf(ToolKind.Pen, styles.styleOf(ToolKind.Pen)))
    }

    @Test fun anUnknownColourOrAColourOfAnotherToolsListChangesNothing() {
        controller.chooseColour(ToolKind.Pen, "yellow") // yellow is a markup colour, not a pen colour
        controller.chooseColour(ToolKind.Pen, "no-such-colour")
        assertEquals(ToolStyleDefaults.of(ToolKind.Pen), styles.styleOf(ToolKind.Pen))
        assertEquals(0L, styles.styleVersion.value)
    }

    @Test fun thicknessStepsAreThoseOfTheToolsFamilyAndOutOfRangeChangesNothing() {
        controller.chooseThickness(ToolKind.Pen, 0)
        assertEquals(0.5f, styles.styleOf(ToolKind.Pen).thicknessPt)
        // the four text markups have no thickness (cycle 64 round 2): a choice changes nothing
        val before = styles.styleVersion.value
        for (tool in listOf(ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly)) controller.chooseThickness(tool, 4)
        assertEquals(before, styles.styleVersion.value)
        controller.chooseThickness(ToolKind.HighlighterPen, 0)
        assertEquals(6f, styles.styleOf(ToolKind.HighlighterPen).thicknessPt)
        val version = styles.styleVersion.value
        controller.chooseThickness(ToolKind.Pen, 5)
        controller.chooseThickness(ToolKind.Pen, -1)
        controller.chooseThickness(ToolKind.Highlight, 2) // the Highlight fills a text shape: no thickness
        assertEquals(version, styles.styleVersion.value)
    }

    @Test fun opacityGoesToTheNearestStepOfTenAndOnlyTheHighlighterToolsHaveOne() {
        controller.chooseOpacity(ToolKind.Highlight, 100)
        assertEquals(1f, styles.styleOf(ToolKind.Highlight).opacity)
        controller.chooseOpacity(ToolKind.Highlight, 33)
        assertEquals(0.3f, styles.styleOf(ToolKind.Highlight).opacity)
        controller.chooseOpacity(ToolKind.Highlight, 0)
        assertEquals("never below 10 %", 0.1f, styles.styleOf(ToolKind.Highlight).opacity)
        val version = styles.styleVersion.value
        controller.chooseOpacity(ToolKind.Pen, 50)
        controller.chooseOpacity(ToolKind.Underline, 50)
        assertEquals(version, styles.styleVersion.value)
    }

    @Test fun whatTheSheetReadsBackIsWhatWasChosen() {
        controller.chooseThickness(ToolKind.Pen, 3)
        assertEquals(3, ToolOptionsController.thicknessIndexOf(ToolKind.Pen, controller.style(ToolKind.Pen)))
        assertNull("the Highlight has no thickness", ToolOptionsController.thicknessIndexOf(ToolKind.Highlight, controller.style(ToolKind.Highlight)))
        assertEquals("Highlight starts at 40 %", 40, ToolOptionsController.opacityPercentOf(controller.style(ToolKind.Highlight)))
        assertEquals("Highlighter pen starts at 50 %", 50, ToolOptionsController.opacityPercentOf(controller.style(ToolKind.HighlighterPen)))
    }

    @Test fun everyStyleDefaultIsOneOfTheChoicesTheSheetShows() {
        for (tool in listOf(ToolKind.Highlight, ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly, ToolKind.Pen, ToolKind.HighlighterPen)) {
            val style = ToolStyleDefaults.of(tool)
            assertTrue("$tool's default colour is in its list", ToolOptionsController.colourKeyOf(tool, style) != null)
            ToolOptionsController.thicknessIndexOf(tool, style)?.let { assertEquals("$tool's default is the Medium step", ToolPalette.MEDIUM, it) }
        }
    }
}
