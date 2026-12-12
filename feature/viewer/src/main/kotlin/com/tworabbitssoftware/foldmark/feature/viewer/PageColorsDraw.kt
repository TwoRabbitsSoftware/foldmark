// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.toArgb
import com.tworabbitssoftware.foldmark.core.model.PageColors

/**
 * F-20 "Page colours" as the viewer draws them. **One `ColorFilter` given to each draw call of the page** (its paper, its preview, its tiles, and what is about to become page content: the ink stroke being drawn),
 * never a layer effect (`graphicsLayer`, a RenderEffect or an offscreen layer would allocate a layer) and never a second render: switching the choice changes no bitmap and asks the engine for nothing.
 */
private val FILTERS: Map<PageColors, ColorFilter?> by lazy { PageColors.entries.associateWith { colors -> colors.matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } } }

/** The filter to draw this choice's page pixels with, or null for [PageColors.Normal]. Made once for each choice. */
val PageColors.colorFilter: ColorFilter? get() = FILTERS[this]

/** [color] as this choice shows it. */
fun PageColors.shown(color: Color): Color = if (this == PageColors.Normal) color else Color(apply(color.toArgb()))

/**
 * The paper under or over a page, where no picture of the page is drawn (a page box before its pictures arrive, the form editor's box): [themePage] in Normal; in Dim and Night the colour a drawn blank page has, the
 * engine's white put through the page colours, so it is the same in the light and the dark theme (the dark theme's page colour is a shade off white).
 */
fun PageColors.paper(themePage: Color): Color = if (this == PageColors.Normal) themePage else shown(Color.White)

/** The colour around the pages (the gap between them) in Dim and Night: dark, whatever the app's theme (F-20 "Around the pages"); null in Normal (the theme's own). */
val PageColors.surround: Color? get() = if (this == PageColors.Normal) null else PAGE_SURROUND_DARK

private val PAGE_SURROUND_DARK = Color(0xFF0E0E0E)
