// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.RefreshOnThisWindow

/** Test tags of the Document menu (SH-04). */
object MenuTags {
    const val BUTTON = "document-menu-button"
    const val MENU = "document-menu"
    const val ZOOM_OUT = "zoom-out"
    const val ZOOM_FIT = "zoom-fit"
    const val ZOOM_IN = "zoom-in"
    const val ZOOM_ANNOUNCEMENT = "zoom-announcement"
    const val TEXT_SMALLER = "text-size-smaller"
    const val TEXT_LARGER = "text-size-larger"
    const val TEXT_ANNOUNCEMENT = "text-size-announcement"
    const val PAGE_COLORS_ANNOUNCEMENT = "page-colours-announcement"
    fun pageColors(choice: PageColors) = "page-colours-${choice.key}"
    fun row(id: DocumentMenuRowId) = "menu-row-${id.name}"
}

/**
 * The rows of SH-04 in the fixed order of 04: **Annotate**, Save a copy, Share, **Zoom**, Settings, Help, Discard changes. [rows] are contributions by the modules that
 * own them; a row nobody contributed is **not shown** (never a dead item). Zoom is drawn here, at its fixed place, because it has three buttons and
 * keeps the menu open; nobody contributes it, and a contributed row with that id is ignored.
 */
internal fun orderedMenuRows(rows: List<DocumentMenuRow>): List<DocumentMenuRowId> {
    val contributed = rows.map { it.id }.toSet()
    return DocumentMenuRowId.entries.filter { it == DocumentMenuRowId.Zoom || it in contributed }
}

/** The button that opens the Document menu, and the menu (300 wide, rounded 16, SH-04). */
@Composable
fun DocumentMenuButton(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    rows: List<DocumentMenuRow>,
    zoom: ZoomState,
    modifier: Modifier = Modifier,
    /** The Text size row (F-98), for a flowing file only: null leaves it out. */
    textSize: TextSizeSetting? = null,
    /** The Page colours row (F-20); null leaves it out. */
    pageColors: PageColorsSetting? = null,
) {
    val colors = FoldmarkTheme.colors
    val description = stringResource(R.string.viewer_document_menu)
    Box(modifier) {
        Box(
            Modifier
                .size(48.dp)
                // A bar-coloured disc with an outline: the button sits over the page, whose colour is light in both themes.
                .background(colors.bar.copy(alpha = 0.92f), CircleShape)
                .border(1.dp, colors.outline, CircleShape)
                .clip(CircleShape)
                .clickable(onClickLabel = description, role = Role.Button) { onExpandedChange(true) }
                .semantics { contentDescription = description }
                .testTag(MenuTags.BUTTON),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(24.dp)) {
                val r = size.minDimension / 12f
                for (i in 0..2) drawCircle(colors.text, r, Offset(size.width / 2f, size.height * (0.2f + 0.3f * i)))
            }
        }
        // The menu keeps its scroll position between openings: one scrolled to Help and closed would open on Help, with Annotate, its first row, above the screen. It always opens at its first row. The reset is made
        // as it opens, before the popup's first frame: made as it closes, a scrolled menu was seen to jump to its top while it faded out.
        val scroll = rememberScrollState()
        LaunchedEffect(expanded) { if (expanded) scroll.scrollTo(0) }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.width(MENU_WIDTH).heightIn(max = menuMaxHeight()).testTag(MenuTags.MENU),
            shape = RoundedCornerShape(16.dp),
            scrollState = scroll,
        ) {
            RefreshOnThisWindow()
            for (id in orderedMenuRows(rows)) {
                if (id == DocumentMenuRowId.Zoom) {
                    ZoomRow(zoom)
                    if (textSize != null) TextSizeRow(textSize)
                    if (pageColors != null) PageColorsRow(pageColors)
                } else {
                    val row = rows.first { it.id == id }
                    MenuRow(row) {
                        if (!row.keepsMenuOpen) onExpandedChange(false)
                        row.action()
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(row: DocumentMenuRow, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(enabled = row.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics {
                contentDescription = row.spokenName
                if (!row.enabled) disabled()
            }
            .testTag(MenuTags.row(row.id)),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(row.label, color = if (row.enabled && !row.dimmed) colors.text else colors.muted)
        val reason = row.disabledReason
        if (!row.enabled && reason != null) Text(reason, color = colors.muted)
    }
}

/** SH-04's Zoom row: −, Fit width ↔ Fit page, +. The buttons keep the menu open and the zoom is announced as "N% of fit width". */
@Composable
private fun ZoomRow(zoom: ZoomState) {
    val colors = FoldmarkTheme.colors
    val rowName = stringResource(R.string.viewer_zoom)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(rowName, color = colors.muted)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ZoomButton("−", stringResource(R.string.viewer_zoom_out), MenuTags.ZOOM_OUT, Modifier.width(56.dp), unavailableBecause = if (zoom.canZoomOut) null else stringResource(R.string.viewer_zoom_smallest)) { zoom.zoomOut() }
            val atFitPage = zoom.atFitPage
            val fitLabel = stringResource(if (atFitPage) R.string.viewer_fit_page else R.string.viewer_fit_width)
            val fitName = stringResource(
                when {
                    atFitPage -> R.string.viewer_fit_page_tap_for_width
                    zoom.offersFitPage -> R.string.viewer_fit_width_tap_for_page
                    else -> R.string.viewer_fit_width_reset
                },
            )
            ZoomButton(fitLabel, fitName, MenuTags.ZOOM_FIT, Modifier.weight(1f)) { zoom.toggleFit() }
            ZoomButton("+", stringResource(R.string.viewer_zoom_in), MenuTags.ZOOM_IN, Modifier.width(56.dp), unavailableBecause = if (zoom.canZoomIn) null else stringResource(R.string.viewer_zoom_largest)) { zoom.zoomIn() }
        }
        // The announcement: a polite live region, so a screen reader says the new zoom after each step without moving the focus.
        Text(
            stringResource(R.string.viewer_zoom_percent, zoom.percent),
            Modifier
                .padding(top = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(MenuTags.ZOOM_ANNOUNCEMENT),
            color = colors.text,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** SH-04's Text size row for a flowing file (F-98): A−, A+. Like Zoom's buttons they keep the menu open and announce the new size ("Text size 115%"). */
@Composable
private fun TextSizeRow(setting: TextSizeSetting) {
    val colors = FoldmarkTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.viewer_text_size), color = colors.muted)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ZoomButton(
                stringResource(R.string.viewer_text_size_smaller_label), stringResource(R.string.viewer_text_size_smaller), MenuTags.TEXT_SMALLER, Modifier.weight(1f),
                unavailableBecause = if (TextSize.canSmaller(setting.percent)) null else stringResource(R.string.viewer_text_size_smallest),
            ) { setting.onChange(TextSize.smaller(setting.percent)) }
            ZoomButton(
                stringResource(R.string.viewer_text_size_larger_label), stringResource(R.string.viewer_text_size_larger), MenuTags.TEXT_LARGER, Modifier.weight(1f),
                unavailableBecause = if (TextSize.canLarger(setting.percent)) null else stringResource(R.string.viewer_text_size_largest),
            ) { setting.onChange(TextSize.larger(setting.percent)) }
        }
        Text(
            stringResource(R.string.viewer_text_size_percent, setting.percent),
            Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag(MenuTags.TEXT_ANNOUNCEMENT),
            color = colors.text,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * SH-04's Page colours row (F-20): Normal, Dim, Night. A choice keeps the menu open and is announced to a screen reader ("Page colours: Night"), **but no line of words says what is chosen** (the operator's change of
 * 2026-12-09: the chosen button already shows it): the announcement is the text of a live region that draws nothing. It is the same stored setting as S-06's row. For a picture file or a comic archive Night is shown
 * as Dim, and the announcement says so ("(pictures: Dim)").
 *
 * The three stand side by side, each a third of the row, while every label fits its third on one line; at a large text size they stand one under the other, full width (at 200 % text "Normal" broke inside the
 * word in its third of the 300 dp menu: "Norm" / "al", tk-f0b950741934; Go to page's jump buttons do the same). A third is 76 dp for its label, so with the English words the row stacks from about **140 to 150 %**
 * text ("Normal" is 69 dp at 130 %): at 130 % it is still one row (the review of rq-6aa8a8915eff, MINOR-1; with 8 dp inside each border it stacked from 130 %).
 */
@Composable
private fun PageColorsRow(setting: PageColorsSetting) {
    val colors = FoldmarkTheme.colors
    val names = mapOf(
        PageColors.Normal to stringResource(R.string.viewer_page_colours_normal),
        PageColors.Dim to stringResource(R.string.viewer_page_colours_dim),
        PageColors.Night to stringResource(R.string.viewer_page_colours_night),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = ROW_SIDE_PADDING, vertical = 8.dp)) {
        Text(stringResource(R.string.viewer_page_colours), color = colors.muted)
        // the row's width is the menu's less this row's side padding: the menu measures its rows' own sizes (intrinsics), which a BoxWithConstraints cannot answer (it crashed the menu)
        val sideBySide = pageColorLabelsFitInThirds(MENU_WIDTH - ROW_SIDE_PADDING * 2, PageColors.entries.map { names.getValue(it) })
        Box(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val choiceBox: @Composable (PageColors, Modifier) -> Unit = { choice, modifier -> PageColorChoice(names.getValue(choice), choice == setting.chosen, choice, modifier) { setting.onChange(choice) } }
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CHOICE_GAP), verticalAlignment = Alignment.CenterVertically) {
                    for (choice in PageColors.entries) choiceBox(choice, Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(CHOICE_GAP)) {
                    for (choice in PageColors.entries) choiceBox(choice, Modifier.fillMaxWidth())
                }
            }
        }
        // The announcement: a polite live region, so a screen reader says the new choice without moving the focus. It has no text to draw: a box of 1 dp, so it is still on the screen for the reader, whose live
        // regions are spoken only for what is visible. (The radio button's own "selected" is read when the choice is focused; this says it for a choice made by touch with the focus elsewhere, as Zoom's does.)
        val announced = stringResource(R.string.viewer_page_colours_announcement, names.getValue(setting.chosen)) +
            (if (setting.chosen == PageColors.Night && setting.picturesAsDim) " " + stringResource(R.string.viewer_page_colours_pictures_dim) else "")
        Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = announced }.testTag(MenuTags.PAGE_COLORS_ANNOUNCEMENT))
    }
}

/** The Document menu's width (SH-04), and the side padding of its Page colours row. */
private val MENU_WIDTH = 300.dp
private val ROW_SIDE_PADDING = 16.dp

/** The gap between two Page colours choices, and the room between a choice's border and its label. */
private val CHOICE_GAP = 8.dp
private val CHOICE_TEXT_PADDING = 4.dp

/** Whether every label fits a third of a row [rowWidth] wide on one line, at the label's own text style (so it follows the font size). */
@Composable
private fun pageColorLabelsFitInThirds(rowWidth: Dp, labels: List<String>): Boolean {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontWeight = FontWeight.Medium))
    val density = LocalDensity.current
    val textPx = with(density) { ((rowWidth - CHOICE_GAP * (labels.size - 1)) / labels.size - CHOICE_TEXT_PADDING * 2).toPx() }.toInt()
    return remember(labels, textPx, style, density) {
        textPx > 0 && labels.all { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width <= textPx }
    }
}

/** One Page colours choice: a radio button at least 48 dp high, its label with room inside its border. */
@Composable
private fun PageColorChoice(name: String, chosen: Boolean, choice: PageColors, modifier: Modifier, onChoose: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(if (chosen) 2.dp else 1.dp, if (chosen) colors.accent else colors.outline, RoundedCornerShape(12.dp))
            .clickable(role = Role.RadioButton, onClick = onChoose)
            .semantics {
                contentDescription = name
                selected = chosen
            }
            .testTag(MenuTags.pageColors(choice))
            .padding(horizontal = CHOICE_TEXT_PADDING),
        contentAlignment = Alignment.Center,
    ) {
        Text(name, color = if (chosen) colors.accent else colors.text, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ZoomButton(label: String, spokenName: String, tag: String, modifier: Modifier, unavailableBecause: String? = null, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val enabled = unavailableBecause == null
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = spokenName
                // at the end of its range the button is unavailable, dimmed, and says why (SH-04: unavailable items show why)
                if (unavailableBecause != null) {
                    disabled()
                    stateDescription = unavailableBecause
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) colors.text else colors.muted, fontWeight = FontWeight.Medium)
    }
}
