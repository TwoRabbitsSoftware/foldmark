// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.tooloptions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tworabbitssoftware.foldmark.core.model.ActiveTool
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.core.model.ToolStyles
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * SH-02 Tool options (F-44, WO-19): what is open, and what a choice does. It reads WO-17's [ActiveTool] and [ToolStyles] and writes only to [ToolStyles]; **it writes nothing into the PDF.**
 *
 * - [shown] is whether SH-02 is on the screen. **S-03's Options button calls [open]** (WO-18, through the slot `:app` fills); the sheet leaves with [close], with Back, or when the person starts to draw
 *   (WO-20 calls [close] at the first touch of a stroke: 04, SH-02 "Leaves").
 * - **Only the options that apply to the active tool** (04, SH-02): [hasOptions] is false for Select and Eraser, and [open] then does nothing and says so. A tool with a colour list has colours; one with a
 *   thickness family has thicknesses ([ToolPalette.thicknessFamilyOf]); the highlighter tools have an opacity.
 * - A choice changes **one thing of one tool's style** and keeps the rest, so choosing a colour does not undo the thickness the person chose a moment ago.
 *
 * Main-thread use: [shown] is Compose state.
 */
class ToolOptionsController(private val tools: ActiveTool, private val styles: ToolStyles) {
    /** True while SH-02 is open. */
    var shown by mutableStateOf(false)
        private set

    /** The tool SH-02 is about: the active one. */
    val tool: ToolKind get() = tools.tool

    /** The active tool, as a flow: the sheet follows it when the person picks another tool with SH-02 open. */
    val toolChanges: StateFlow<ToolKind> get() = tools.toolChanges

    /** Rises each time any tool's style changes: the sheet reads the style again when it moves. */
    val styleVersion: StateFlow<Long> get() = styles.styleVersion

    /** Opens SH-02 for the active tool. False (and nothing opens) for a tool with no options: Select and the Eraser. */
    fun open(): Boolean {
        if (!hasOptions(tools.tool)) return false
        shown = true
        return true
    }

    /** Closes SH-02 (the close button, Back, or the first touch of a stroke). */
    fun close() {
        shown = false
    }

    /** The style [tool] draws with now. */
    fun style(tool: ToolKind): ToolStyle = styles.styleOf(tool)

    /** Chooses [colourKey] (a key of [ToolPalette.coloursOf] for [tool]) and keeps the thickness and the opacity. An unknown key changes nothing. */
    fun chooseColour(tool: ToolKind, colourKey: String) {
        val colour = ToolPalette.coloursOf(tool).firstOrNull { it.key == colourKey } ?: return
        styles.setStyle(tool, styles.styleOf(tool).copy(colorArgb = colour.argb))
    }

    /** Chooses the thickness step [index] (0 = Extra fine, 4 = Extra bold) of [tool]'s family; a tool with no thickness, or an index out of range, changes nothing. */
    fun chooseThickness(tool: ToolKind, index: Int) {
        val family = ToolPalette.thicknessFamilyOf(tool) ?: return
        val step = ToolPalette.thicknessSteps(family).getOrNull(index) ?: return
        styles.setStyle(tool, styles.styleOf(tool).copy(thicknessPt = step))
    }

    /** Chooses an opacity: [percent] of 10 to 100, in steps of 10 (anything else goes to the nearest step). Only the highlighter tools have one. */
    fun chooseOpacity(tool: ToolKind, percent: Int) {
        if (!ToolPalette.hasOpacity(tool)) return
        val step = ToolPalette.opacitySteps.minBy { abs(it * 100 - percent) }
        styles.setStyle(tool, styles.styleOf(tool).copy(opacity = step))
    }

    companion object {
        /** Whether SH-02 has anything to show for [tool]. */
        fun hasOptions(tool: ToolKind): Boolean = ToolPalette.coloursOf(tool).isNotEmpty()

        /** The key of the colour in [tool]'s list that [style] has, or null when it is none of them (a style from an earlier version). */
        fun colourKeyOf(tool: ToolKind, style: ToolStyle): String? = ToolPalette.coloursOf(tool).firstOrNull { it.argb == style.colorArgb }?.key

        /** The index (0 to 4) of the thickness step [style] has in [tool]'s family, or the nearest one. Null for a tool with no thickness. */
        fun thicknessIndexOf(tool: ToolKind, style: ToolStyle): Int? {
            val steps = ToolPalette.thicknessFamilyOf(tool)?.let { ToolPalette.thicknessSteps(it) } ?: return null
            return steps.indices.minBy { abs(steps[it] - style.thicknessPt) }
        }

        /** The opacity of [style] as a whole percent (10 to 100). */
        fun opacityPercentOf(style: ToolStyle): Int = (style.opacity * 100f).roundToInt().coerceIn(10, 100)
    }
}
