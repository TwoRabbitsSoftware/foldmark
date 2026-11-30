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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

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
    fun row(id: DocumentMenuRowId) = "menu-row-${id.name}"
}

/**
 * The rows of SH-04 in the fixed order of 04: Save a copy, Share, **Zoom**, Settings, Help, Discard changes. [rows] are contributions by the modules that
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
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.width(300.dp).testTag(MenuTags.MENU),
            shape = RoundedCornerShape(16.dp),
        ) {
            for (id in orderedMenuRows(rows)) {
                if (id == DocumentMenuRowId.Zoom) {
                    ZoomRow(zoom)
                    if (textSize != null) TextSizeRow(textSize)
                } else {
                    val row = rows.first { it.id == id }
                    MenuRow(row) {
                        onExpandedChange(false)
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
        Text(row.label, color = if (row.enabled) colors.text else colors.muted)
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
