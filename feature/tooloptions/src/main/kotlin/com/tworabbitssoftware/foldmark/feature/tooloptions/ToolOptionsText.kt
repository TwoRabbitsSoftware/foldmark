// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.tooloptions

import androidx.annotation.StringRes
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette

/** The spoken name of a tool in SH-02 ("Highlight", "Highlighter pen"). Select and the Eraser have no options, so no name here. */
@StringRes
internal fun toolNameRes(tool: ToolKind): Int = when (tool) {
    ToolKind.Highlight -> R.string.tool_highlight
    ToolKind.Underline -> R.string.tool_underline
    ToolKind.StrikeOut -> R.string.tool_strike_out
    ToolKind.Squiggly -> R.string.tool_squiggly
    ToolKind.Pen -> R.string.tool_pen
    ToolKind.HighlighterPen -> R.string.tool_highlighter_pen
    ToolKind.Select, ToolKind.Eraser -> R.string.tool_pen
}

/** The spoken name of a colour of [ToolPalette], by its stable key (F-44: "Yellow", "Black"). */
@StringRes
internal fun colourNameRes(key: String): Int = when (key) {
    "yellow" -> R.string.colour_yellow
    "orange" -> R.string.colour_orange
    "red" -> R.string.colour_red
    "pink" -> R.string.colour_pink
    "purple" -> R.string.colour_purple
    "blue" -> R.string.colour_blue
    "teal" -> R.string.colour_teal
    "green" -> R.string.colour_green
    "black" -> R.string.colour_black
    "grey" -> R.string.colour_grey
    else -> error("A colour of ToolPalette has no spoken name: $key")
}

/** The spoken name of the thickness step [index] (0 to 4: Extra fine to Extra bold), by the keys of [ToolPalette.thicknessKeys]. */
@StringRes
internal fun thicknessNameRes(index: Int): Int = when (ToolPalette.thicknessKeys[index]) {
    "extra_fine" -> R.string.thickness_extra_fine
    "fine" -> R.string.thickness_fine
    "medium" -> R.string.thickness_medium
    "bold" -> R.string.thickness_bold
    "extra_bold" -> R.string.thickness_extra_bold
    else -> error("A thickness of ToolPalette has no spoken name: ${ToolPalette.thicknessKeys[index]}")
}

/** A thickness in points as it is spoken and written: "0.5", "1", "3.5" (no trailing zero). */
internal fun pointsText(points: Float): String = if (points % 1f == 0f) points.toInt().toString() else points.toString().trimEnd('0').trimEnd('.')
