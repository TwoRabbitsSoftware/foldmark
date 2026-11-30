// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.tooloptions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.ThicknessFamily
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import com.tworabbitssoftware.foldmark.core.model.ToolStyle
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlin.math.PI
import kotlin.math.sin

/** Test tags of SH-02 (the tests, the real-touch tests and the Accessibility checks find the controls by them). */
object ToolOptionsTags {
    const val SHEET = "tool-options-sheet"
    const val PANEL = "tool-options-panel"
    const val TITLE = "tool-options-title"
    const val CLOSE = "tool-options-close"
    const val PREVIEW = "tool-options-preview"
    const val OPACITY = "tool-options-opacity"
    const val OPACITY_VALUE = "tool-options-opacity-value"

    fun colour(key: String) = "tool-options-colour-$key"

    fun thickness(index: Int) = "tool-options-thickness-$index"
}

/**
 * SH-02 on a Compact window (F-44, 04): a **sheet over the page** with the options of the active tool. The page stays visible behind it. Close, Back or a tap outside close it.
 * Wider windows use [ToolOptionsPanel] instead, beside the page (`:app` decides with the same rule as the contents panel).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolOptionsSheet(controller: ToolOptionsController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val tool by controller.toolChanges.collectAsState()
    if (!ToolOptionsController.hasOptions(tool)) return
    val title = stringResource(R.string.options_title, stringResource(toolNameRes(tool)))
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = controller::close,
        sheetState = sheetState,
        containerColor = colors.bar,
        contentColor = colors.text,
        // the grabber of the design is a picture drawn in the content: the default handle is a control of 32 dp (too small a touch target), and the sheet is dragged by its whole surface anyway
        dragHandle = null,
        // the sheet reaches the bottom edge of the window (its content keeps clear of the navigation bar itself): the scrim is not left as a 24 dp strip below it, a touch target that is too small
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        modifier = modifier.testTag(ToolOptionsTags.SHEET).semantics { paneTitle = title },
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.outline).clearAndSetSemantics { })
        }
        ToolOptionsBody(controller, tool, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp))
    }
}

/** SH-02 on a Medium or Expanded window: an aside beside the page (the frames of the expanded and unfolded windows). It stays open while the person marks. */
@Composable
fun ToolOptionsPanel(controller: ToolOptionsController, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    val tool by controller.toolChanges.collectAsState()
    if (!ToolOptionsController.hasOptions(tool)) return
    val title = stringResource(R.string.options_title, stringResource(toolNameRes(tool)))
    Column(
        modifier
            .width(PanelWidth)
            .fillMaxHeight()
            .background(colors.bar)
            .testTag(ToolOptionsTags.PANEL)
            .semantics { paneTitle = title },
    ) {
        ToolOptionsBody(controller, tool, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 16.dp))
    }
}

/** The width of the aside on a wide window. */
val PanelWidth: Dp = 320.dp

@Composable
private fun ToolOptionsBody(controller: ToolOptionsController, tool: ToolKind, modifier: Modifier) {
    val colors = FoldmarkTheme.colors
    val version by controller.styleVersion.collectAsState()
    val style = remember(tool, version) { controller.style(tool) }
    val toolName = stringResource(toolNameRes(tool))
    val markup = tool.markup != null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    stringResource(R.string.options_title, toolName), color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag(ToolOptionsTags.TITLE).semantics { heading() },
                )
                Text(stringResource(if (markup) R.string.options_subtitle_marks else R.string.options_subtitle_strokes), color = colors.muted, fontSize = 14.sp)
            }
            val closeLabel = stringResource(R.string.options_close)
            Box(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(role = Role.Button, onClick = controller::close)
                    .semantics { contentDescription = closeLabel }
                    .testTag(ToolOptionsTags.CLOSE),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(20.dp)) { cross(colors.text) } }
        }

        // the preview: what the next stroke or mark looks like (an image with its own spoken description)
        val colourKey = ToolOptionsController.colourKeyOf(tool, style)
        val colourWord = colourKey?.let { stringResource(colourNameRes(it)).lowercase() } ?: ""
        val thicknessIndex = ToolOptionsController.thicknessIndexOf(tool, style)
        val thicknessWord = thicknessIndex?.let { stringResource(thicknessNameRes(it)).lowercase() }
        val opacityWord = if (ToolPalette.hasOpacity(tool)) stringResource(R.string.options_opacity_value, ToolOptionsController.opacityPercentOf(style)) else null
        val previewText = when {
            opacityWord != null && thicknessWord != null -> stringResource(R.string.options_preview_opacity, colourWord, thicknessWord, opacityWord)
            opacityWord != null -> stringResource(R.string.options_preview, colourWord, opacityWord)
            thicknessWord != null -> stringResource(R.string.options_preview, colourWord, thicknessWord)
            else -> colourWord
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
                .background(colors.page)
                .semantics { contentDescription = previewText }
                .testTag(ToolOptionsTags.PREVIEW),
        ) { Canvas(Modifier.matchParentSize()) { drawPreview(tool, style, colors.muted) } }

        // colour: eight named swatches, two rows of four; the name under each, and the chosen one is ringed AND ticked AND bold (never colour alone)
        Text(stringResource(R.string.options_colour), color = colors.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        val swatches = ToolPalette.coloursOf(tool)
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (row in swatches.chunked(4)) {
                Row(Modifier.fillMaxWidth()) {
                    for (colour in row) {
                        Swatch(
                            toolName = toolName, colourName = stringResource(colourNameRes(colour.key)), argb = colour.argb, selected = colour.key == colourKey,
                            tag = ToolOptionsTags.colour(colour.key), modifier = Modifier.weight(1f),
                        ) { controller.chooseColour(tool, colour.key) }
                    }
                }
            }
        }

        // thickness: five steps with a sample line each
        val family = ToolPalette.thicknessFamilyOf(tool)
        if (family != null) {
            Text(stringResource(R.string.options_thickness), color = colors.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            val steps = ToolPalette.thicknessSteps(family)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, colors.outline, RoundedCornerShape(14.dp)).selectableGroup().padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (index in steps.indices) {
                    ThicknessCell(
                        name = stringResource(thicknessNameRes(index)), points = steps[index], family = family, selected = index == thicknessIndex,
                        tag = ToolOptionsTags.thickness(index), modifier = Modifier.weight(1f),
                    ) { controller.chooseThickness(tool, index) }
                }
            }
        }

        // opacity for the highlighter tools: 10 % to 100 % in steps of 10
        if (ToolPalette.hasOpacity(tool)) {
            val percent = ToolOptionsController.opacityPercentOf(style)
            val label = stringResource(R.string.options_opacity)
            val valueText = stringResource(R.string.options_opacity_value, percent)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = colors.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                Text(valueText, color = colors.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clearAndSetSemantics { }.testTag(ToolOptionsTags.OPACITY_VALUE))
            }
            Slider(
                value = percent / 100f,
                onValueChange = { controller.chooseOpacity(tool, Math.round(it * 100f)) },
                valueRange = 0.1f..1f,
                steps = 8,
                colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent, inactiveTrackColor = colors.border, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = valueText }.testTag(ToolOptionsTags.OPACITY),
            )
        }
    }
}

/** One colour: a 44 dp disc with its name under it. TalkBack reads "Highlight, yellow" and whether it is the chosen one (F-44). */
@Composable
private fun Swatch(toolName: String, colourName: String, argb: Int, selected: Boolean, tag: String, modifier: Modifier, onChoose: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(R.string.options_colour_spoken, toolName, colourName.lowercase())
    Column(
        modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onChoose)
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color(argb))
                .then(if (selected) Modifier.border(3.dp, colors.text, CircleShape) else Modifier.border(1.dp, colors.outline, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Canvas(Modifier.size(20.dp)) { tick(if (isLight(argb)) Color.Black else Color.White) }
        }
        Text(colourName, color = colors.text, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** One thickness: a sample line and the name. TalkBack reads "Extra fine, 0.5 point". */
@Composable
private fun ThicknessCell(name: String, points: Float, family: ThicknessFamily, selected: Boolean, tag: String, modifier: Modifier, onChoose: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(R.string.options_thickness_spoken, name, pointsText(points))
    Column(
        modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.soft else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onChoose)
            .padding(horizontal = 2.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.height(20.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxWidth(0.6f).height(20.dp)) {
                val width = (points * sampleScale(family)).dp.toPx().coerceAtLeast(1f)
                // the sample line is in the text colour (a pale highlighter colour would hardly show): the width is what it tells
                drawLine(colors.text, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = width, cap = StrokeCap.Round)
            }
        }
        Text(name, color = if (selected) colors.accent else colors.text, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 2, lineHeight = 14.sp, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** dp per point of the sample lines, so that the five steps of every family are told apart on a small control. */
private fun sampleScale(family: ThicknessFamily): Float = when (family) {
    ThicknessFamily.Line -> 2.5f
    ThicknessFamily.Pen -> 1.5f
    ThicknessFamily.HighlighterPen -> 0.6f
}

private fun isLight(argb: Int): Boolean {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return (0.299 * r + 0.587 * g + 0.114 * b) > 170
}

/** The preview of [style] for [tool]: a stroke for the pens, a marked word for the markups, at the style's colour, thickness and opacity. */
private fun DrawScope.drawPreview(tool: ToolKind, style: ToolStyle, text: Color) {
    val colour = Color(style.colorArgb)
    val w = size.width
    val h = size.height
    val line = h * 0.5f
    when (tool) {
        ToolKind.Pen, ToolKind.HighlighterPen -> {
            val scale = sampleScale(if (tool == ToolKind.Pen) ThicknessFamily.Pen else ThicknessFamily.HighlighterPen)
            val path = Path()
            val steps = 60
            for (i in 0..steps) {
                val x = w * 0.08f + (w * 0.84f) * i / steps
                val y = h / 2 + sin(i * 2.0 * PI / steps * 1.5).toFloat() * h * 0.22f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, colour.copy(alpha = style.opacity), style = Stroke((style.thicknessPt * scale).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        else -> {
            // a line of "text" made of bars, and the mark on the middle word
            val bar = h * 0.14f
            val words = listOf(0.08f to 0.26f, 0.30f to 0.56f, 0.60f to 0.80f, 0.84f to 0.92f)
            for ((from, to) in words) drawRoundRect(text.copy(alpha = 0.55f), Offset(w * from, line - bar / 2), Size(w * (to - from), bar), androidx.compose.ui.geometry.CornerRadius(bar / 2))
            val x0 = w * 0.28f
            val x1 = w * 0.58f
            when (tool) {
                ToolKind.Highlight -> drawRoundRect(colour.copy(alpha = style.opacity), Offset(x0, line - h * 0.22f), Size(x1 - x0, h * 0.44f), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                ToolKind.Underline -> drawLine(colour, Offset(x0, line + h * 0.2f), Offset(x1, line + h * 0.2f), strokeWidth = (style.thicknessPt * sampleScale(ThicknessFamily.Line)).dp.toPx(), cap = StrokeCap.Round)
                ToolKind.StrikeOut -> drawLine(colour, Offset(x0, line), Offset(x1, line), strokeWidth = (style.thicknessPt * sampleScale(ThicknessFamily.Line)).dp.toPx(), cap = StrokeCap.Round)
                else -> {
                    val path = Path()
                    val y = line + h * 0.2f
                    val amplitude = 3.dp.toPx()
                    val period = 8.dp.toPx()
                    var x = x0
                    path.moveTo(x, y)
                    var up = true
                    while (x < x1) {
                        x = (x + period / 2).coerceAtMost(x1)
                        path.lineTo(x, y + if (up) -amplitude else amplitude)
                        up = !up
                    }
                    drawPath(path, colour, style = Stroke((style.thicknessPt * sampleScale(ThicknessFamily.Line)).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

private fun DrawScope.cross(color: Color) {
    val stroke = size.minDimension / 9f
    drawLine(color, Offset(size.width * 0.2f, size.height * 0.2f), Offset(size.width * 0.8f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.8f, size.height * 0.2f), Offset(size.width * 0.2f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
}

private fun DrawScope.tick(color: Color) {
    val stroke = size.minDimension / 7f
    drawLine(color, Offset(size.width * 0.15f, size.height * 0.55f), Offset(size.width * 0.4f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.4f, size.height * 0.8f), Offset(size.width * 0.88f, size.height * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
}
