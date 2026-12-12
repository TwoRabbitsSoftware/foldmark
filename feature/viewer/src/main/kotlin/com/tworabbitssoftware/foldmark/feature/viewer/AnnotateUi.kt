// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import android.content.ClipData
import android.content.ClipboardManager
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateNotice
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.RefreshOnThisWindow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

/** Test tags of S-03 and SH-06 (the instrumented, real-touch and accessibility tests find the controls by them). */
object AnnotateTags {
    const val TOOL_ROW = "annotate-tool-row"
    const val RAIL = "annotate-rail"
    const val ACTIVE_LINE = "annotate-active-line"
    const val OPTIONS = "annotate-options"
    const val UNDO = "annotate-undo"
    const val REDO = "annotate-redo"
    const val DONE = "annotate-done"
    const val NOTICE = "annotate-notice"
    const val NOTICE_UNDO = "annotate-notice-undo"
    const val COMPACT_START = "annotate-compact-start"
    const val COMPACT_END = "annotate-compact-end"
    const val MORE_TOOLS = "annotate-more-tools"
    const val MORE_PANEL = "annotate-more-panel"
    const val TOOL_NAME_TIP = "annotate-tool-name-tip"
    const val SHEET = "annotation-sheet"
    const val SHEET_TYPE = "annotation-sheet-type"
    const val SHEET_COLOUR = "annotation-sheet-colour"
    const val SHEET_COPY = "annotation-sheet-copy"
    const val SHEET_DELETE = "annotation-sheet-delete"
    const val SHEET_REASON = "annotation-sheet-reason"
    const val SHEET_CLOSE = "annotation-sheet-close"
    const val SHEET_EDIT = "annotation-sheet-edit"
    const val MARKS_LIST = "marks-on-page-list"
    const val MARKS_NONE = "marks-on-page-none"

    fun markRow(index: Int) = "marks-on-page-row-$index"

    fun tool(tool: ToolKind) = "annotate-tool-" + tool.name.lowercase()

    fun colour(key: String) = "annotation-colour-$key"
}

/** The tools S-03 shows, in the fixed order of the tool row and of TalkBack: Select, Highlight, Underline, Strike-out, Squiggly, Pen, Highlighter pen, Eraser. The last three are WO-20's drawing input (WO-18 is the entry point to it: choosing one sets the active tool, which the ink overlay reads, and this overlay declines their touches); they were hidden until WO-20 was merged. */
fun annotateToolsShown(): List<ToolKind> = ToolKind.entries

/** How S-03's tools are arranged in a bar [widthDp] wide: one row at 400 dp and wider, two rows of four below it (C2); with five tools or fewer, one row always. */
fun annotateToolRows(widthDp: Float, toolCount: Int): List<Int> =
    if (widthDp >= TWO_ROWS_BELOW_DP || toolCount <= 5) listOf(toolCount) else listOf(4, toolCount - 4).filter { it > 0 }

/** Below this width the eight tools go in two rows of four (spec 04, S-03). */
const val TWO_ROWS_BELOW_DP = 400f

/** Each colour of SH-06's colour row is a touch target this wide and high (spec 08: 48 dp). */
const val COLOUR_TARGET_DP = 48f

/**
 * How SH-06's [count] colours are arranged in a row [widthDp] wide (the card's inner width): one row when every colour gets its 48 dp target, else two rows, the first one the longer (eight colours: two
 * rows of four, as the tool row). At 360 dp the card's row is 328 dp, and eight colours side by side were 41 dp targets (narrow-360, finding B); one row needs 384 dp, a window of 416 dp.
 */
fun colourRows(widthDp: Float, count: Int): List<Int> =
    if (count <= 1 || widthDp >= count * COLOUR_TARGET_DP) listOf(count) else listOf((count + 1) / 2, count / 2)

@StringRes
internal fun annotateToolName(tool: ToolKind): Int = when (tool) {
    ToolKind.Select -> R.string.annotate_tool_select
    ToolKind.Highlight -> R.string.annotate_tool_highlight
    ToolKind.Underline -> R.string.annotate_tool_underline
    ToolKind.StrikeOut -> R.string.annotate_tool_strike_out
    ToolKind.Squiggly -> R.string.annotate_tool_squiggly
    ToolKind.Pen -> R.string.annotate_tool_pen
    ToolKind.HighlighterPen -> R.string.annotate_tool_highlighter_pen
    ToolKind.Eraser -> R.string.annotate_tool_eraser
}

@StringRes
internal fun annotateColourName(key: String): Int = when (key) {
    "yellow" -> R.string.annotate_colour_yellow
    "orange" -> R.string.annotate_colour_orange
    "red" -> R.string.annotate_colour_red
    "pink" -> R.string.annotate_colour_pink
    "purple" -> R.string.annotate_colour_purple
    "blue" -> R.string.annotate_colour_blue
    "teal" -> R.string.annotate_colour_teal
    "green" -> R.string.annotate_colour_green
    "black" -> R.string.annotate_colour_black
    "grey" -> R.string.annotate_colour_grey
    else -> error("A colour of ToolPalette has no spoken name: $key")
}

@StringRes
private fun annotateThicknessName(index: Int): Int = when (ToolPalette.thicknessKeys[index]) {
    "extra_fine" -> R.string.annotate_thickness_extra_fine
    "fine" -> R.string.annotate_thickness_fine
    "medium" -> R.string.annotate_thickness_medium
    "bold" -> R.string.annotate_thickness_bold
    else -> R.string.annotate_thickness_extra_bold
}

/**
 * The detail of the active-tool line (04 S-03, cycle 64): the thickness for the Pen; the opacity for Highlight; colour only for Underline, Strike-out and Squiggly (they have no thickness and no opacity, F-44); thickness and
 * opacity for the Highlighter pen; nothing for Select and the Eraser.
 */
@Composable
private fun toolDetail(tool: ToolKind, thicknessPt: Float, opacity: Float): String? {
    val thickness = ToolPalette.thicknessFamilyOf(tool)?.let { family ->
        val steps = ToolPalette.thicknessSteps(family)
        stringResource(annotateThicknessName(steps.indices.minBy { abs(steps[it] - thicknessPt) }))
    }
    val opacityText = if (ToolPalette.hasOpacity(tool)) stringResource(R.string.annotate_opacity, (opacity * 100f).toInt()) else null
    return listOfNotNull(thickness, opacityText).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** What the active tool is now: its name, the one line ("tool · colour · detail", 04 S-03), its colour, and whether SH-02 has anything for it. */
private class ActiveToolState(val tool: ToolKind, val toolName: String, val text: String, val colourKey: String?, val argb: Int, val hasOptions: Boolean, val colourName: String? = null)

@Composable
private fun rememberActiveToolState(controller: AnnotateController): ActiveToolState {
    val tool by controller.tools.toolChanges.collectAsState()
    val version by controller.styles.styleVersion.collectAsState()
    val style = remember(tool, version) { controller.styles.styleOf(tool) }
    val toolName = stringResource(annotateToolName(tool))
    val colourKey = ToolPalette.coloursOf(tool).firstOrNull { it.argb == style.colorArgb }?.key ?: ToolPalette.nearestColour(style.colorArgb, tool)?.key
    val colourName = colourKey?.let { stringResource(annotateColourName(it)) }
    val detail = toolDetail(tool, style.thicknessPt, style.opacity)
    val text = when {
        tool == ToolKind.Select -> stringResource(R.string.annotate_active_line_select, toolName, stringResource(R.string.annotate_tool_hint_select))
        colourName == null -> toolName // the Eraser: its name only (it has one mode, F-41)
        detail == null -> stringResource(R.string.annotate_active_line_select, toolName, colourName)
        else -> stringResource(R.string.annotate_active_line, toolName, colourName, detail)
    }
    return ActiveToolState(tool, toolName, text, colourKey, style.colorArgb, ToolPalette.coloursOf(tool).isNotEmpty(), colourName.takeIf { tool != ToolKind.Select })
}

/**
 * **The tool and its colour, for annotate mode's top bar in a window with the rail** ("Highlight · Yellow"; cycle 71, the lead's decision: no thickness or opacity): the tool's name alone for Select and the Eraser, which have no colour.
 */
@Composable
fun rememberAnnotateToolAndColour(controller: AnnotateController): String {
    val active = rememberActiveToolState(controller)
    return if (active.colourName == null) active.toolName else "${active.toolName} \u00b7 ${active.colourName}"
}

/** The title of annotate mode's top bar, in place of the file name (04 S-03). */
@Composable
fun annotateTopBarTitle(): String = stringResource(R.string.annotate_top_bar_title)

// ---------------------------------------------------------------- S-03: the tool bar, the rail, the compact-height strips, the active-tool line

/**
 * **S-03's tool bar** for a Compact window (F-40, F-43, F-44, 04): the active-tool line (the colour swatch, "tool · colour · detail", and **Options**) above the tools, which stand **in one row at 400 dp and
 * wider and in two rows of four below it** (48 x 48 dp, four equal columns, 4 dp between the rows: C2). The order, and TalkBack's, is fixed: Select, Highlight, Underline, Strike-out, Squiggly, Pen, Highlighter
 * pen, Eraser (the last three are the pen's entry point: WO-20's input). Undo, Redo and Done are in the top bar ([AnnotateTopActions]).
 *
 * @param onOptions opens SH-02 (the slot `:app` fills with WO-19's sheet); for a tool with no options Options is unavailable and says why.
 */
@Composable
fun AnnotateToolBar(controller: AnnotateController, onOptions: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val groupName = stringResource(R.string.annotate_tools_group)
    BoxWithConstraints(modifier.fillMaxWidth().background(colors.bar).testTag(AnnotateTags.TOOL_ROW)) {
        val tools = annotateToolsShown()
        val rows = annotateToolRows(maxWidth.value, tools.size)
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 7.dp)) {
            ActiveToolLine(controller, onOptions)
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = groupName }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                var at = 0
                for (count in rows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (tool in tools.subList(at, at + count)) ToolButton(controller, tool, labelled = false)
                    }
                    at += count
                }
            }
        }
    }
}

/**
 * **S-03's tool rail** for a wider window (C3, 06 rule 6): the tools stacked, with their names only when the window is at least 640 dp tall and text is at 130 % or less; otherwise icon-only, 72 dp wide, 48 x 48 dp
 * tools. **Nothing but the eight tools; it fits from 480 dp tall** (8 x 48 + 7 x 4 = 412 dp, under the 64 dp top bar of 480), **and the column scrolls where the bars leave less** (a 48 dp three-button bar leaves about 408 dp): the active tool is named at the top of its options panel, and
 * Options is the swatch in the top bar ([AnnotateTopActions]). Each icon-only tool shows its name on a long press (and speaks it). Under 480 dp tall the compact-height layout applies instead ([AnnotateCompactStart]).
 */
@Composable
fun AnnotateToolRail(controller: AnnotateController, windowHeightDp: Float, fontScale: Float, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val labelled = windowHeightDp >= 640f && fontScale <= 1.3f
    val tools = annotateToolsShown()
    val groupName = stringResource(R.string.annotate_tools_group)
    Column(modifier.width(if (labelled) 96.dp else 72.dp).background(colors.bar).padding(vertical = 4.dp).testTag(AnnotateTags.RAIL), horizontalAlignment = Alignment.CenterHorizontally) {
        // **The tools scroll when they do not fit** the space the bars leave (a window of exactly 480 dp with a 48 dp three-button bar leaves about 408 dp for the 412 dp of eight tools: the reviewer's second verdict,
        // the architect's NIT-1): every tool stays reachable. Where they fit nothing scrolls. (The switch to the strips under 480 dp is the spec's and does not move.)
        Column(
            Modifier.verticalScroll(rememberScrollState()).selectableGroup().semantics { contentDescription = groupName },
            verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (tool in tools) ToolButton(controller, tool, labelled = labelled)
        }
    }
}

/**
 * **S-03 under 480 dp tall, at any width** (06 rule 6 and its S-03 row, the frame `S-03_compact-height`): **no top bar**; at the start edge a slim strip with the active tool, its swatch (Options) and **More tools**
 * (the tools collapse to the active one plus "more"); [AnnotateCompactEnd] is the other edge's. SH-02 is a sheet here (the side panel is off in this class).
 */
@Composable
fun AnnotateCompactStart(controller: AnnotateController, onOptions: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val active = rememberActiveToolState(controller)
    var more by remember { mutableStateOf(false) }
    val moreName = stringResource(R.string.annotate_more_tools)
    Column(
        modifier.width(COMPACT_STRIP_WIDTH).background(colors.bar).padding(vertical = 4.dp).testTag(AnnotateTags.COMPACT_START),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // the active tool: its picture, named by the whole line ("tool · colour · detail")
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(colors.accent).testTag(AnnotateTags.ACTIVE_LINE).semantics(mergeDescendants = true) { contentDescription = active.text },
            contentAlignment = Alignment.Center,
        ) { ToolIcon(active.tool, colors.onAccent, Modifier.size(24.dp)) }
        OptionsButton(controller, active, onOptions, swatchOnly = true)
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = { more = !more }).testTag(AnnotateTags.MORE_TOOLS).semantics { contentDescription = moreName },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(24.dp).clearAndSetSemantics { }) {
                for (i in 0..2) drawCircle(colors.text, radius = size.width * 0.08f, center = Offset(size.width * (0.2f + 0.3f * i), size.height * 0.5f))
            }
        }
        if (more) MoreToolsPopup(controller, offsetX = with(androidx.compose.ui.platform.LocalDensity.current) { COMPACT_STRIP_WIDTH.roundToPx() }, onDismiss = { more = false })
    }
}

/** The other edge of the compact-height layout: Done, Undo and Redo (in that order) in a slim strip. */
@Composable
fun AnnotateCompactEnd(controller: AnnotateController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Column(
        modifier.width(COMPACT_STRIP_WIDTH).background(colors.bar).padding(vertical = 4.dp).testTag(AnnotateTags.COMPACT_END),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { UndoRedoDone(controller, doneFirst = true) }
}

private val COMPACT_STRIP_WIDTH = 72.dp

/** "More tools": all eight tools, named, in two columns beside the strip; choosing one closes it. */
@Composable
private fun MoreToolsPopup(controller: AnnotateController, offsetX: Int, onDismiss: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val groupName = stringResource(R.string.annotate_tools_group)
    // four rows of tools can be taller than a short window: no taller than the bars leave, and scrolling inside
    val maxHeight = menuMaxHeight()
    Popup(alignment = Alignment.TopStart, offset = IntOffset(offsetX, 0), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(Modifier.heightIn(max = maxHeight).testTag(AnnotateTags.MORE_PANEL), shape = RoundedCornerShape(16.dp), color = colors.bar, contentColor = colors.text, shadowElevation = 6.dp) {
            RefreshOnThisWindow()
            Row(Modifier.verticalScroll(rememberScrollState()).padding(8.dp).selectableGroup().semantics { contentDescription = groupName }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (column in annotateToolsShown().chunked(4)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (tool in column) ToolButton(controller, tool, labelled = true, modifier = Modifier.width(112.dp), onChosen = onDismiss)
                    }
                }
            }
        }
    }
}

/**
 * Options (SH-02): the word "Options" or just the swatch ([swatchOnly]); **spoken "Options for <tool>"**. For Select and the Eraser, which have none, it is dim, says **"This tool has no options"** when it is
 * read by a screen reader, and shows that line when it is tapped (04 S-03, cycle 64).
 */
@Composable
private fun OptionsButton(controller: AnnotateController, active: ActiveToolState, onOptions: () -> Unit, swatchOnly: Boolean = false) {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(R.string.annotate_options_for, active.toolName)
    val none = stringResource(R.string.annotate_options_none)
    val label = stringResource(R.string.annotate_options)
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = { if (active.hasOptions) onOptions() else controller.sayNoOptions() })
            .testTag(AnnotateTags.OPTIONS).semantics { contentDescription = spoken; if (!active.hasOptions) stateDescription = none },
        contentAlignment = Alignment.Center,
    ) {
        if (swatchOnly) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(if (active.colourKey == null) Color.Transparent else Color(active.argb)).border(if (active.hasOptions) 2.dp else 1.dp, if (active.hasOptions) colors.accent else colors.outline, CircleShape))
        } else {
            Text(label, color = if (active.hasOptions) colors.accent else colors.muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp).clearAndSetSemantics { })
        }
    }
}

/** The active-tool line: the colour swatch, "tool · colour · detail" and Options (designer addition 4). */
@Composable
private fun ActiveToolLine(controller: AnnotateController, onOptions: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val active = rememberActiveToolState(controller)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp).testTag(AnnotateTags.ACTIVE_LINE).semantics(mergeDescendants = true) { contentDescription = active.text },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(if (active.colourKey == null) Color.Transparent else Color(active.argb)).border(1.dp, colors.outline, CircleShape).clearAndSetSemantics { })
        Text(active.text, color = colors.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        OptionsButton(controller, active, onOptions)
    }
}

/**
 * One tool of the row, the rail or "More tools": 48 x 48 dp (with a label under the icon when [labelled]), a radio button of its group, spoken by its name; **an icon-only tool shows its name on a long press**
 * (06 rule 6). [onChosen] runs after the tool is chosen (the popup closes).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolButton(controller: AnnotateController, tool: ToolKind, labelled: Boolean, modifier: Modifier = Modifier, onChosen: () -> Unit = {}) {
    val colors = FoldmarkTheme.colors
    val chosen by controller.tools.toolChanges.collectAsState()
    val selected = chosen == tool
    val name = stringResource(annotateToolName(tool))
    val selectedText = stringResource(R.string.annotate_tool_selected)
    val notSelectedText = stringResource(R.string.annotate_tool_not_selected)
    val tint = if (selected) colors.onAccent else colors.text
    val button: @Composable () -> Unit = {
        Column(
            modifier
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (selected) colors.accent else Color.Transparent)
                .selectable(selected = selected, role = Role.RadioButton, onClick = { controller.chooseTool(tool); onChosen() })
                .padding(horizontal = if (labelled) 8.dp else 0.dp)
                .testTag(AnnotateTags.tool(tool))
                .semantics { contentDescription = name; stateDescription = if (selected) selectedText else notSelectedText },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            ToolIcon(tool, tint, Modifier.size(24.dp))
            if (labelled) Text(name, color = tint, fontSize = 11.sp, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
        }
    }
    if (labelled) {
        button()
    } else {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip(Modifier.testTag(AnnotateTags.TOOL_NAME_TIP).clearAndSetSemantics { }) { Text(name) } },
            state = rememberTooltipState(),
            content = button,
        )
    }
}

/** A tool's picture: line art drawn here (no icon file), in [tint]. Text bars with a mark for the four text tools, an arrow for Select, a pen, a thick pen and an eraser. */
@Composable
private fun ToolIcon(tool: ToolKind, tint: Color, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics { }) {
        val w = size.width
        val line = w * 0.09f
        fun textBars() {
            drawLine(tint, Offset(w * 0.12f, w * 0.34f), Offset(w * 0.88f, w * 0.34f), strokeWidth = line, cap = StrokeCap.Round)
            drawLine(tint, Offset(w * 0.12f, w * 0.52f), Offset(w * 0.70f, w * 0.52f), strokeWidth = line, cap = StrokeCap.Round)
        }
        when (tool) {
            ToolKind.Select -> {
                val arrow = Path().apply {
                    moveTo(w * 0.22f, w * 0.12f); lineTo(w * 0.22f, w * 0.82f); lineTo(w * 0.40f, w * 0.64f); lineTo(w * 0.56f, w * 0.92f); lineTo(w * 0.66f, w * 0.86f)
                    lineTo(w * 0.50f, w * 0.58f); lineTo(w * 0.76f, w * 0.58f); close()
                }
                drawPath(arrow, tint)
            }
            ToolKind.Highlight -> {
                drawRect(tint.copy(alpha = 0.45f), Offset(w * 0.08f, w * 0.22f), androidx.compose.ui.geometry.Size(w * 0.84f, w * 0.36f))
                textBars()
                drawLine(tint, Offset(w * 0.12f, w * 0.80f), Offset(w * 0.55f, w * 0.80f), strokeWidth = line, cap = StrokeCap.Round)
            }
            ToolKind.Underline -> { textBars(); drawLine(tint, Offset(w * 0.12f, w * 0.76f), Offset(w * 0.88f, w * 0.76f), strokeWidth = line * 1.2f, cap = StrokeCap.Round) }
            ToolKind.StrikeOut -> { textBars(); drawLine(tint, Offset(w * 0.06f, w * 0.43f), Offset(w * 0.94f, w * 0.43f), strokeWidth = line * 1.2f, cap = StrokeCap.Round) }
            ToolKind.Squiggly -> { textBars(); drawWave(tint, w, line) }
            ToolKind.Pen -> drawLine(tint, Offset(w * 0.20f, w * 0.82f), Offset(w * 0.80f, w * 0.20f), strokeWidth = line * 1.6f, cap = StrokeCap.Round)
            ToolKind.HighlighterPen -> drawLine(tint.copy(alpha = 0.7f), Offset(w * 0.22f, w * 0.80f), Offset(w * 0.78f, w * 0.22f), strokeWidth = line * 3.2f, cap = StrokeCap.Butt)
            ToolKind.Eraser -> {
                val body = Path().apply { moveTo(w * 0.15f, w * 0.62f); lineTo(w * 0.52f, w * 0.20f); lineTo(w * 0.88f, w * 0.50f); lineTo(w * 0.52f, w * 0.88f); close() }
                drawPath(body, tint, style = Stroke(width = line * 1.2f))
            }
        }
    }
}

private fun DrawScope.drawWave(tint: Color, w: Float, line: Float) {
    val wave = Path().apply {
        moveTo(w * 0.10f, w * 0.76f)
        var x = w * 0.10f
        var up = true
        while (x < w * 0.88f) {
            val nx = x + w * 0.1f
            lineTo(nx, if (up) w * 0.68f else w * 0.84f)
            up = !up
            x = nx
        }
    }
    drawPath(wave, tint, style = Stroke(width = line, cap = StrokeCap.Round))
}

// ---------------------------------------------------------------- Undo, Redo, Done, and the notice

/**
 * Undo, Redo and Done (04, S-03 "Also"): for the document's top bar in annotate mode. Undo and Redo are unavailable with nothing to undo or redo and **say so to a screen reader only** (cycle 64: "Nothing to undo",
 * no visible reason). With [onOptions] (a wide window: the rail has no Options of its own) the swatch of Options comes first.
 */
@Composable
fun AnnotateTopActions(controller: AnnotateController, modifier: Modifier = Modifier, onOptions: (() -> Unit)? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (onOptions != null) OptionsButton(controller, rememberActiveToolState(controller), onOptions, swatchOnly = true)
        UndoRedoDone(controller, doneFirst = false)
    }
}

/** Undo, Redo and Done as three buttons, in the order of the top bar (Undo, Redo, Done) or of the compact-height strip ([doneFirst]: Done, Undo, Redo). */
@Composable
private fun UndoRedoDone(controller: AnnotateController, doneFirst: Boolean) {
    val canUndo by controller.session.canUndo.collectAsState()
    val canRedo by controller.session.canRedo.collectAsState()
    val scope = rememberCoroutineScope()
    val done = @Composable { TextAction(stringResource(R.string.annotate_done), enabled = true, whyNot = null, tag = AnnotateTags.DONE, bold = true) { controller.done() } }
    if (doneFirst) done()
    TextAction(stringResource(R.string.annotate_undo), enabled = canUndo, whyNot = stringResource(R.string.annotate_nothing_to_undo), tag = AnnotateTags.UNDO) { scope.launch { controller.undo() } }
    TextAction(stringResource(R.string.annotate_redo), enabled = canRedo, whyNot = stringResource(R.string.annotate_nothing_to_redo), tag = AnnotateTags.REDO) { scope.launch { controller.redo() } }
    if (!doneFirst) done()
}

@Composable
private fun TextAction(label: String, enabled: Boolean, whyNot: String?, tag: String, bold: Boolean = false, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    // the visible word is the name (merged into the button), so it is not described a second time; an unavailable one says why to a screen reader only
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).testTag(tag)
            .semantics { if (!enabled && whyNot != null) stateDescription = whyNot },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) colors.accent else colors.muted, fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/**
 * A line over the page for what the person should know (the scanned-page rectangle, a change that failed, **"Mark deleted" with Undo**, the reason an Options button is unavailable): it goes by itself after a few
 * seconds, or with its close button.
 */
@Composable
fun AnnotateNoticeLine(controller: AnnotateController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val notice by controller.notice.collectAsState()
    val shown = notice ?: return
    val scope = rememberCoroutineScope()
    LaunchedEffect(shown) {
        kotlinx.coroutines.delay(ANNOTATE_NOTICE_MILLIS)
        controller.clearNotice()
    }
    val text = stringResource(
        when (shown) {
            AnnotateNotice.ScannedPageRectangle -> R.string.annotate_notice_scanned
            AnnotateNotice.ChangeFailed -> R.string.annotate_notice_failed
            AnnotateNotice.MarkDeleted -> R.string.annotation_deleted
            AnnotateNotice.NoOptions -> R.string.annotate_options_none
        },
    )
    val close = stringResource(R.string.annotate_notice_close)
    Surface(modifier.testTag(AnnotateTags.NOTICE), shape = RoundedCornerShape(12.dp), color = colors.warnBg, contentColor = colors.warnText, shadowElevation = 2.dp) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp).semantics { paneTitle = text })
            if (shown == AnnotateNotice.MarkDeleted) {
                // Undo brings the mark back (the top bar's Undo does the same)
                Box(
                    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = { scope.launch { controller.undo(); controller.clearNotice() } }).testTag(AnnotateTags.NOTICE_UNDO),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(R.string.annotate_undo), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp)) }
            }
            Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = controller::clearNotice).semantics { contentDescription = close }, contentAlignment = Alignment.Center) { Text("×", fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics { }) }
        }
    }
}

private const val ANNOTATE_NOTICE_MILLIS = 6_000L

// ---------------------------------------------------------------- SH-06: the actions of the selected annotation

/**
 * **SH-06 Annotation actions** (F-43): what is selected (its type, its colour **by name**, its author and its date) and Colour, Thickness, Copy and Delete. It is a card over the page's bottom, not a modal sheet,
 * so a tap on the page elsewhere still lets go of the selection and the page stays in reach ("Leaves: tap elsewhere, Back, or an action"). **Delete asks nothing** and the Undo button of the top bar is there;
 * the colours are the ones of F-44's list of the mark's family. An item that cannot be used is drawn dim and says why when it is tapped (Thickness: the engine has no way to change a drawn mark's width; Copy: the mark has
 * no text, or the author does not allow copying).
 */
@Composable
fun AnnotationActionsCard(
    controller: AnnotateController,
    modifier: Modifier = Modifier,
    /**
     * What the file allows (F-43, cycle marks-in-reading): in annotate mode it is always [AnnotateAvailability.Available]; **in reading mode** SH-06 opens for any mark, and Colour and Delete (and "Edit in
     * annotate mode") are unavailable while Foldmark checks what the file allows (no reason), when the author doesn't allow changes, or while earlier changes are held back (with the reason).
     */
    availability: AnnotateAvailability = AnnotateAvailability.Available,
    /** Reading mode only: "Edit in annotate mode" for a mark that can move (S-03 opens with it selected). Null in annotate mode. */
    onEditInAnnotateMode: (() -> Unit)? = null,
) {
    val info = controller.selected.collectAsState().value ?: return
    val colors = FoldmarkTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choosingColour by remember(info.id) { mutableStateOf(false) }
    var reason by remember(info.id) { mutableStateOf<String?>(null) }
    // the Pen's colours name a Pen stroke; a Highlighter-pen stroke (an ink mark with an opacity under 1) uses the markup colours, as F-44 says (the architect's MIN-9)
    val family = if (info.kind == AnnotationKind.Ink && info.opacity >= PEN_OPACITY_AT_LEAST) ToolPalette.penColours else ToolPalette.markupColours
    val nearest = ToolPalette.nearestColour(info.colorArgb, family)
    val colourName = stringResource(annotateColourName(nearest.key))
    val typeName = stringResource(annotationTypeName(info.kind))
    val title = stringResource(R.string.annotation_sheet_title)
    val noTextReason = stringResource(R.string.annotation_copy_no_text)
    val restrictedReason = stringResource(R.string.annotation_copy_restricted)
    val otherColourReason = stringResource(R.string.annotation_colour_other_reason)
    // reading mode (F-43): the changes follow what the file allows, as the Annotate row does
    val canChange = availability == AnnotateAvailability.Available
    val changeReason = when (availability) {
        AnnotateAvailability.Restricted -> stringResource(R.string.annotate_unavailable_restricted)
        AnnotateAvailability.HeldBack -> stringResource(R.string.annotate_unavailable_held_back)
        else -> null // Checking: unavailable with no reason (it fails closed)
    }
    // Copy on a copy-restricted file is unavailable BEFORE a tap, with its reason (04 "Restricted by author", the architect's MIN-10)
    var copyAllowed by remember(info.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(info.id) { copyAllowed = controller.copyAllowed() }
    val copiedText = stringResource(R.string.annotation_copied)
    val colourLabel = stringResource(R.string.annotation_colour)
    val closeLabel = stringResource(R.string.annotation_close)
    Surface(
        modifier.fillMaxWidth().testTag(AnnotateTags.SHEET).semantics { paneTitle = title },
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), color = colors.bar, contentColor = colors.text, shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // **One line**, as the frame has it (the architect's NIT-5): "Highlight · Yellow · today, 21:30"; the author comes last and only when there is one (a mark Foldmark makes has none unless the author name of
            // Settings is set; a file's own marks with an author show it, cycle 64); a mark with no date shows no date (not 1 January 1970)
            val resources = androidx.compose.ui.platform.LocalResources.current
            val dateText = info.dateMillis?.takeIf { it > 0L }?.let { annotationDateText(it, System.currentTimeMillis(), todayText = { time -> resources.getString(R.string.annotation_date_today, time) }) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(Color(info.colorArgb)).border(1.dp, colors.outline, CircleShape).clearAndSetSemantics { })
                Text(
                    annotationLine(typeName, colourName, dateText, info.author), fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    modifier = Modifier.padding(start = 8.dp).weight(1f).testTag(AnnotateTags.SHEET_TYPE).semantics { heading() },
                )
                Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = controller::deselect).testTag(AnnotateTags.SHEET_CLOSE).semantics { contentDescription = closeLabel }, contentAlignment = Alignment.Center) { Text("×", fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics { }) }
            }
            if (choosingColour) {
                // every colour is a 48 dp target (spec 08); when the card is too narrow for all of them side by side (under 384 dp inside it), two rows of four, as the tool row (narrow-360, finding B)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val rows = colourRows(maxWidth.value, family.size)
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        var first = 0
                        for (inRow in rows) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                for (c in family.subList(first, first + inRow)) {
                                    val name = stringResource(annotateColourName(c.key))
                                    val spoken = stringResource(R.string.annotation_colour_choice, colourLabel, name)
                                    val on = c.key == nearest.key
                                    Box(
                                        Modifier.size(COLOUR_TARGET_DP.dp).selectable(selected = on, role = Role.RadioButton, onClick = {
                                            choosingColour = false
                                            scope.launch { controller.recolourSelected(c.argb) }
                                        }).testTag(AnnotateTags.colour(c.key)).semantics { contentDescription = spoken },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(Modifier.size(28.dp).clip(CircleShape).background(Color(c.argb)).border(if (on) BorderStroke(3.dp, colors.accent) else BorderStroke(1.dp, colors.outline), CircleShape))
                                    }
                                }
                            }
                            first += inRow
                        }
                    }
                }
            }
            reason?.let { Text(it, fontSize = 14.sp, color = colors.warnText, modifier = Modifier.testTag(AnnotateTags.SHEET_REASON).semantics { paneTitle = it }) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                // no Thickness in the MVP (cycle 64, as in the frame); Colour is unavailable, with its reason, for another app's mark the engine cannot recolour (the reviewer's NIT-5)
                val canRecolour = info.kind != AnnotationKind.Other
                SheetButton(stringResource(R.string.annotation_colour), enabled = canRecolour && canChange, tag = AnnotateTags.SHEET_COLOUR, unavailableReason = if (!canChange) changeReason else if (canRecolour) null else otherColourReason) {
                    when {
                        !canChange -> { choosingColour = false; reason = changeReason }
                        canRecolour -> { reason = null; choosingColour = !choosingColour }
                        else -> { choosingColour = false; reason = otherColourReason }
                    }
                }
                val copy = annotationCopyState(info.kind, copyAllowed)
                val copyReason = when (copy) { CopyState.NoText -> noTextReason; CopyState.Restricted -> restrictedReason; else -> null }
                SheetButton(stringResource(R.string.annotation_copy), enabled = copy == CopyState.Available, tag = AnnotateTags.SHEET_COPY, unavailableReason = copyReason) {
                    choosingColour = false
                    scope.launch {
                        if (copy == CopyState.Restricted) {
                            reason = restrictedReason
                            return@launch
                        }
                        if (copy == CopyState.Checking) {
                            copyAllowed = controller.copyAllowed() // a tap on the unavailable Copy asks the engine again
                            return@launch
                        }
                        val text = controller.textOfSelected()
                        if (text == null) {
                            reason = noTextReason
                        } else {
                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, text))
                            reason = copiedText
                        }
                    }
                }
                SheetButton(stringResource(R.string.annotation_delete), enabled = canChange, danger = true, tag = AnnotateTags.SHEET_DELETE, unavailableReason = changeReason) {
                    if (canChange) scope.launch { controller.deleteSelected() } else { choosingColour = false; reason = changeReason }
                }
            }
            // moving and resizing stay in annotate mode (a drag in reading mode pans): a mark that can move offers the way there (text markup can't move, so it has no such row)
            if (onEditInAnnotateMode != null && info.movable) {
                SheetButton(stringResource(R.string.annotation_edit_in_annotate_mode), enabled = canChange, tag = AnnotateTags.SHEET_EDIT, unavailableReason = changeReason) {
                    if (canChange) onEditInAnnotateMode() else { choosingColour = false; reason = changeReason }
                }
            }
        }
    }
}

@Composable
private fun SheetButton(label: String, enabled: Boolean, tag: String, danger: Boolean = false, unavailableReason: String? = null, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val unavailable = stringResource(R.string.annotation_unavailable)
    // an unavailable item is dim, says "Unavailable" to a screen reader, and a tap on it shows why (the reason line above the row)
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 72.dp).clickable(role = Role.Button, onClick = onClick).testTag(tag)
            .semantics { if (!enabled) stateDescription = unavailableReason ?: unavailable }, // the reason is spoken when there is one (as the Annotate button's), else just "Unavailable"
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 8.dp),
            color = when { !enabled -> colors.muted; danger -> colors.danger; else -> colors.accent },
        )
    }
}

// ---------------------------------------------------------------- "Marks on this page" (F-43, cycle marks-in-reading)

/**
 * **"Marks on this page"** (F-43): the page's marks in reading order ([AnnotateController.marksOn]), each named in plain words ([markListName]), in a scrolling list with no cap; "No marks on this page" when there
 * is none. **Choosing one selects it, with SH-06** (in annotate mode a drawing tool gives way to Select). Opened by the page's accessibility action and by Menu or Shift+F10.
 */
@Composable
fun MarksOnPageDialog(controller: AnnotateController, page: Int, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val resources = androidx.compose.ui.platform.LocalResources.current
    var rows by remember(page) { mutableStateOf<List<Pair<AnnotationInfo, String>>?>(null) }
    LaunchedEffect(page) {
        val marks = controller.marksOn(page)
        rows = marks.map { info -> info to markListName(info, controller.textOf(info), System.currentTimeMillis()) { id, args -> resources.getString(id, *args) } }
    }
    val title = stringResource(R.string.marks_on_this_page)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, modifier = Modifier.semantics { heading() }) },
        text = {
            val shown = rows
            when {
                shown == null -> Unit // still being read: a moment
                shown.isEmpty() -> Text(stringResource(R.string.marks_none), modifier = Modifier.testTag(AnnotateTags.MARKS_NONE))
                else -> androidx.compose.foundation.lazy.LazyColumn(Modifier.testTag(AnnotateTags.MARKS_LIST)) {
                    items(shown.size) { i ->
                        val (info, name) = shown[i]
                        Box(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = {
                                // the list closes once the mark is selected: closing it first ended this dialog's scope, and with it the selection that was still asking the engine (TalkBack's flow found it)
                                scope.launch {
                                    try {
                                        controller.select(info)
                                    } finally {
                                        onDismiss()
                                    }
                                }
                            }).testTag(AnnotateTags.markRow(i)),
                            contentAlignment = Alignment.CenterStart,
                        ) { Text(name, fontSize = 16.sp, modifier = Modifier.padding(vertical = 8.dp)) }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.annotation_close)) } },
        modifier = Modifier.semantics { paneTitle = title },
    )
}

/**
 * The name of a mark in "Marks on this page" (F-43): markup by its kind and colour, then the first words of its text ("Highlight, yellow: The river runs…"); ink by its colour ("Ink, red"); a placed
 * signature "Signature"; a note "Note: <first words>"; other kinds by their type in plain words ("Stamp", "Text box"). **The date and the author are added only where SH-06's header shows them** (a date
 * when the mark has one, an author when it has one). [string] reads a string resource with its arguments.
 */
internal fun markListName(info: AnnotationInfo, text: String?, now: Long, string: (Int, Array<out Any>) -> String): String {
    fun s(id: Int, vararg args: Any) = string(id, args)
    val head = when (info.kind) {
        AnnotationKind.Highlight, AnnotationKind.Underline, AnnotationKind.StrikeOut, AnnotationKind.Squiggly -> {
            val colour = s(annotateColourName(ToolPalette.nearestColour(info.colorArgb, ToolPalette.markupColours).key)).lowercase()
            val kindAndColour = s(R.string.mark_name_kind_colour, s(annotationTypeName(info.kind)), colour)
            firstWords(text)?.let { s(R.string.mark_name_with_words, kindAndColour, it) } ?: kindAndColour
        }
        AnnotationKind.Ink -> {
            val family = if (info.opacity >= PEN_OPACITY_AT_LEAST) ToolPalette.penColours else ToolPalette.markupColours
            s(R.string.mark_name_kind_colour, s(annotationTypeName(info.kind)), s(annotateColourName(ToolPalette.nearestColour(info.colorArgb, family).key)).lowercase())
        }
        AnnotationKind.Other -> when (info.otherKind) {
            com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.Signature -> s(R.string.mark_kind_signature)
            com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.Note -> firstWords(info.noteText)?.let { s(R.string.mark_name_with_words, s(R.string.mark_kind_note), it) } ?: s(R.string.mark_kind_note)
            com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.Stamp -> s(R.string.mark_kind_stamp)
            com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.TextBox -> s(R.string.mark_kind_text_box)
            com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.Shape -> s(R.string.mark_kind_shape)
            else -> s(annotationTypeName(info.kind))
        }
    }
    val date = info.dateMillis?.takeIf { it > 0L }?.let { annotationDateText(it, now, todayText = { time -> s(R.string.annotation_date_today, time) }) }
    return listOfNotNull(head, date, info.author?.takeIf { it.isNotBlank() }).joinToString(", ")
}

/** The first few words of [text] for a name in a list, with "…" when there are more; null when there is no text. */
internal fun firstWords(text: String?, words: Int = MARK_NAME_WORDS): String? {
    val all = text?.trim()?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
    if (all.isEmpty()) return null
    return if (all.size <= words) all.joinToString(" ") else all.take(words).joinToString(" ") + "\u2026"
}

/** How many words of a mark's text name it in "Marks on this page". */
private const val MARK_NAME_WORDS = 4

@StringRes
private fun annotationTypeName(kind: AnnotationKind): Int = when (kind) {
    AnnotationKind.Highlight -> R.string.annotation_type_highlight
    AnnotationKind.Underline -> R.string.annotation_type_underline
    AnnotationKind.StrikeOut -> R.string.annotation_type_strike_out
    AnnotationKind.Squiggly -> R.string.annotation_type_squiggly
    AnnotationKind.Ink -> R.string.annotation_type_ink
    AnnotationKind.Other -> R.string.annotation_type_other
}

/** What SH-06's Copy is for a mark: usable, or unavailable for a reason that is shown when it is tapped (and spoken before). */
internal enum class CopyState { Available, NoText, Restricted, Checking }

/** SH-06's one line: the parts that are there, in order, with " · " between them (the type, the colour by name, the date, the author when there is one). */
internal fun annotationLine(type: String, colour: String, date: String?, author: String?): String = listOfNotNull(type, colour, date, author?.takeIf { it.isNotBlank() }).joinToString(" · ")

/**
 * The date of a mark for SH-06: "today, 21:30" for a mark made today ([todayText] puts the time in the phrase, so it is translated), else the date and the time in the phone's own short style. [millis] and
 * [now] are in milliseconds since 1970; [zone] is the phone's.
 */
internal fun annotationDateText(millis: Long, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault(), todayText: (String) -> String): String {
    val calendar = java.util.Calendar.getInstance(zone).apply { timeInMillis = millis }
    val today = java.util.Calendar.getInstance(zone).apply { timeInMillis = now }
    val sameDay = calendar.get(java.util.Calendar.YEAR) == today.get(java.util.Calendar.YEAR) && calendar.get(java.util.Calendar.DAY_OF_YEAR) == today.get(java.util.Calendar.DAY_OF_YEAR)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).apply { timeZone = zone }.format(Date(millis))
    return if (sameDay) todayText(time) else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).apply { timeZone = zone }.format(Date(millis))
}

/** Copy is for a text markup only (an ink mark covers no text we know); on a file whose author forbids copying it is unavailable **before** a tap, with the author's reason (04 "Restricted by author"). */
internal fun annotationCopyState(kind: AnnotationKind, copyAllowed: Boolean?): CopyState = when {
    kind.markup == null -> CopyState.NoText
    copyAllowed == null -> CopyState.Checking // the engine has not answered yet: unavailable, with no reason (fails closed)
    !copyAllowed -> CopyState.Restricted
    else -> CopyState.Available
}

/** Opacity of an ink mark from this up is a Pen stroke; below it, a Highlighter-pen stroke. */
private const val PEN_OPACITY_AT_LEAST = 0.99f

/**
 * S-02's "Annotate" (04): **the first row of the Document menu** (the operator's change of 2026-12-09; it was a text button in the top bar). It enters S-03; the page and the zoom stay. **Its states** (04 S-03, cycle
 * 64): [AnnotateAvailability.Available] (also for a read-only file): usable, the menu closes; [AnnotateAvailability.HeldBack] and [AnnotateAvailability.Restricted]: **unavailable**, dim, **the reason on a second line**
 * and spoken; [AnnotateAvailability.Checking]: the engine has not yet said what the author allows, so the row is unavailable **with no reason** (it fails closed), and a touch on it asks the engine again
 * ([onCheckAgain]) and keeps the menu open; [AnnotateAvailability.Hidden] (another file type): no row (null).
 */
fun annotateMenuRow(context: android.content.Context, availability: AnnotateAvailability, onEnter: () -> Unit, onCheckAgain: () -> Unit): DocumentMenuRow? {
    if (availability == AnnotateAvailability.Hidden) return null
    val label = context.getString(R.string.annotate_enter)
    val unavailable = context.getString(R.string.annotation_unavailable)
    val reason = when (availability) {
        AnnotateAvailability.HeldBack -> context.getString(R.string.annotate_unavailable_held_back)
        AnnotateAvailability.Restricted -> context.getString(R.string.annotate_unavailable_restricted)
        else -> null
    }
    return when {
        reason != null -> DocumentMenuRow(DocumentMenuRowId.Annotate, label, "$label, $unavailable. $reason", enabled = false, disabledReason = reason, action = {})
        availability == AnnotateAvailability.Checking -> DocumentMenuRow(DocumentMenuRowId.Annotate, label, "$label, $unavailable", enabled = true, disabledReason = null, action = onCheckAgain, dimmed = true, keepsMenuOpen = true)
        else -> DocumentMenuRow(DocumentMenuRowId.Annotate, label, label, enabled = true, disabledReason = null, action = onEnter)
    }
}
