// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

/** Where SH-07's card is: docked to the top edge, docked to the bottom edge, or at a place of its own ([topPx] from the top of the page area) when both edges are taken by a handle. */
sealed interface MenuPlacement {
    data object Top : MenuPlacement

    data object Bottom : MenuPlacement

    data class At(val topPx: Int) : MenuPlacement
}

/** The vertical extent of one handle in the page area, in pixels: from the top of its line's end ([top]) down to the middle of its knob ([bottom]). The whole of it takes a touch (the handle is the target, stem and knob). */
data class HandleSpan(val top: Float, val bottom: Float)

/**
 * Where the card's top is, in pixels from the top of the page area, for [placement]. **This is the one place that says it**: [chooseMenuPlacement] tests a place with it, and the screen draws the same
 * place with the same two gaps (the architect's MIN-1: the bottom was tested at one height and drawn 64 dp higher).
 *
 * The card lies inside the page pane, from [paneTop] to [paneBottom] (the whole area when no fold separates the window; with a half-open fold lying across the window, the larger pane: never across the
 * hinge, 06 rule 1). [topGap] is how far from the pane's top edge the card is when docked to the top; [bottomGap] how far from its bottom edge when docked to the bottom.
 */
fun menuTopOf(placement: MenuPlacement, paneTop: Int, paneBottom: Int, cardHeight: Int, topGap: Int, bottomGap: Int): Int = when (placement) {
    MenuPlacement.Top -> paneTop + topGap
    MenuPlacement.Bottom -> paneBottom - bottomGap - cardHeight
    is MenuPlacement.At -> placement.topPx
}

/**
 * **The card must never lie on a handle** (the operator's intermittent "the selection cannot be changed", APK 30, 2026-11-22: a touch on a knob under the card was the card's, and ran its
 * action; reproduced with real touch). The side is chosen from where the handles are NOW on the screen, not from where the selection was on the page when it was read: the reader may have
 * scrolled since, and a selection that runs over most of the window has a handle near each edge.
 *
 * - [preferBottom]: the side the old rule gave (the edge away from the selection); tried first, then the other one;
 * - [handles]: the vertical extent of each handle in the page area, in pixels (a handle on a page that is not shown is not here). **The whole handle is a target** (the stem from the top of the line, and
 *   the knob), so on a tall line (a title, or any line zoomed in) the card keeps clear of all of it, not only of the knob;
 * - [paneTop], [paneBottom]: the page pane in the page area's pixels; [cardHeight]: the card (0, or a pane with no height: not measured yet: the preferred edge);
 * - [topGap], [bottomGap]: see [menuTopOf];
 * - [clearance]: how far from a handle the card must stay (a touch within 28 dp of it takes the handle: more than that, plus a margin).
 *
 * When both edges are taken, the card goes to the nearest place inside the pane between the handles, or beside them, where it touches none (a place on the hinge is never offered: it is outside the
 * pane); and when there is none (a window too short for the card and two handles), to the preferred edge.
 */
fun chooseMenuPlacement(preferBottom: Boolean, handles: List<HandleSpan>, paneTop: Int, paneBottom: Int, cardHeight: Int, topGap: Int, bottomGap: Int, clearance: Float): MenuPlacement {
    val preferred = if (preferBottom) MenuPlacement.Bottom else MenuPlacement.Top
    if (paneBottom <= paneTop || cardHeight <= 0 || handles.isEmpty()) return preferred
    val topY = menuTopOf(MenuPlacement.Top, paneTop, paneBottom, cardHeight, topGap, bottomGap)
    val bottomY = menuTopOf(MenuPlacement.Bottom, paneTop, paneBottom, cardHeight, topGap, bottomGap)
    fun free(y: Int) = handles.none { it.bottom + clearance > y && it.top - clearance < y + cardHeight }
    val order = if (preferBottom) listOf(MenuPlacement.Bottom to bottomY, MenuPlacement.Top to topY) else listOf(MenuPlacement.Top to topY, MenuPlacement.Bottom to bottomY)
    order.firstOrNull { free(it.second) }?.let { return it.first }
    // both edges are taken: the places just above and just below each handle, and the middle of the pane, nearest to the preferred edge first
    val low = minOf(topY, bottomY)
    val high = maxOf(topY, bottomY)
    val candidates = (handles.map { (it.bottom + clearance).toInt() + 1 } + handles.map { (it.top - clearance).toInt() - cardHeight - 1 } + (paneTop + paneBottom - cardHeight) / 2)
        .map { it.coerceIn(low, high) }
        .distinct()
    val from = if (preferBottom) bottomY else topY
    candidates.filter { free(it) }.minByOrNull { kotlin.math.abs(it - from) }?.let { return MenuPlacement.At(it) }
    return preferred
}
