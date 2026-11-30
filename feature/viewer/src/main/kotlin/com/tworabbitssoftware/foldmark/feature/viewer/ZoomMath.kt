// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The arithmetic of zoom (F-11, technical-approach section 3). **Zoom is a fraction of fit width**: 1 means the page is as wide as the window, 2.5
 * means 250% of that, whatever the window size, so a fold or a resize keeps it. Pure, so it is tested without a screen.
 *
 * Range: from the whole page visible ([minZoom]) up to [MAX_ZOOM], 800% (ESTIMATE, F-11).
 */
object ZoomMath {
    const val MAX_ZOOM = 8f

    /** One press of + or Ctrl+= multiplies the zoom by this (and − divides by it). ESTIMATE. */
    const val STEP = 1.25f

    /** A double tap on the page at [FIT_WIDTH] or near it zooms in by this factor ("into the column"; ESTIMATE until the engine can say where a column is). */
    const val DOUBLE_TAP_FACTOR = 2.5f

    const val FIT_WIDTH = 1f

    /** Two zoom values closer than this are "the same" (a pinch never lands exactly). */
    const val SAME = 0.01f

    /**
     * The zoom at which the whole page is visible: the window's visible height divided by the page's height at fit width, never more than fit width
     * (a window taller than the page does not zoom in to fill it). In a landscape window this is below 1.
     */
    fun fitPage(visibleHeightPx: Int, pageHeightAtFitWidthPx: Int): Float {
        if (visibleHeightPx <= 0 || pageHeightAtFitWidthPx <= 0) return FIT_WIDTH
        return minOf(FIT_WIDTH, visibleHeightPx.toFloat() / pageHeightAtFitWidthPx)
    }

    /** The lowest zoom: the whole page visible. */
    fun minZoom(fitPage: Float): Float = fitPage.coerceIn(0.05f, FIT_WIDTH)

    fun clamp(zoom: Float, minZoom: Float): Float = if (zoom.isNaN()) FIT_WIDTH else zoom.coerceIn(minZoom, MAX_ZOOM)

    fun zoomIn(zoom: Float, minZoom: Float): Float = clamp(zoom * STEP, minZoom)

    fun zoomOut(zoom: Float, minZoom: Float): Float = clamp(zoom / STEP, minZoom)

    fun same(a: Float, b: Float): Boolean = abs(a - b) < SAME

    /** The percent shown and spoken: "150% of fit width" is 150. */
    fun percent(zoom: Float): Int = (zoom * 100f).roundToInt()

    /**
     * What the Fit width ↔ Fit page button does: from fit width it goes to fit page (when that differs), from anywhere else it goes to fit width.
     */
    fun toggleFit(zoom: Float, fitPage: Float): Float =
        if (same(zoom, FIT_WIDTH) && !same(fitPage, FIT_WIDTH)) fitPage else FIT_WIDTH

    /** True when the button's next action is "Fit page" (it is then labelled "Fit width", the state the reader is in). */
    fun offersFitPage(zoom: Float, fitPage: Float): Boolean = same(zoom, FIT_WIDTH) && !same(fitPage, FIT_WIDTH)

    /**
     * Where a double tap goes from [zoom]: in by [DOUBLE_TAP_FACTOR], or, when that is not possible (already at the top of the range), out by the same
     * factor. Always a different zoom, so a double tap always does something.
     */
    fun doubleTapTarget(zoom: Float, minZoom: Float): Float {
        val inward = clamp(zoom * DOUBLE_TAP_FACTOR, minZoom)
        return if (!same(inward, zoom)) inward else clamp(zoom / DOUBLE_TAP_FACTOR, minZoom)
    }

    // ---------------------------------------------------------------- horizontal position

    /**
     * The left edge of the content in the window when the content is [contentWidthPx] wide in a window [viewportWidthPx] wide: centred when it is
     * narrower, otherwise anywhere that leaves no empty strip at either side.
     */
    fun clampPan(panX: Float, contentWidthPx: Float, viewportWidthPx: Float): Float =
        if (contentWidthPx <= viewportWidthPx) (viewportWidthPx - contentWidthPx) / 2f else panX.coerceIn(viewportWidthPx - contentWidthPx, 0f)

    /** The left edge of the content that puts the point [fraction] of the way across it at window x [focalX]. */
    fun panThatKeeps(focalX: Float, fraction: Float, contentWidthPx: Float, viewportWidthPx: Float): Float =
        clampPan(focalX - fraction * contentWidthPx, contentWidthPx, viewportWidthPx)

    /** The fraction of the content width at window x [windowX], from the left edge [panX] and the width. */
    fun fractionAt(windowX: Float, panX: Float, contentWidthPx: Float): Float =
        if (contentWidthPx <= 0f) 0.5f else ((windowX - panX) / contentWidthPx).coerceIn(0f, 1f)

    /**
     * The scroll offset for `LazyListState.scrollToItem` that puts the point [fractionY] of the way down an item [itemHeightPx] high at window y [focalY],
     * with [topPaddingPx] of content padding above the first item.
     */
    fun scrollOffsetThatKeeps(focalY: Float, fractionY: Float, itemHeightPx: Int, topPaddingPx: Int): Int =
        (topPaddingPx - focalY + fractionY * itemHeightPx).roundToInt()

    // ---------------------------------------------------------------- a pinch in progress

    /**
     * A pinch in progress, drawn as a transform of the picture (cheap, no re-layout) and committed as a real zoom when the fingers lift: the content
     * is scaled by [scale] about the window's top-left corner and moved by ([translationX], [translationY]). Window point `w` shows content point
     * `(w - translation) / scale`.
     */
    data class Pinch(val scale: Float, val translationX: Float, val translationY: Float) {
        /** The content point that is shown at window point ([x], [y]). */
        fun contentX(x: Float): Float = (x - translationX) / scale
        fun contentY(y: Float): Float = (y - translationY) / scale

        /**
         * The pinch after the fingers moved: the content point that was under the previous centroid ([fromX], [fromY]) is now under the new one
         * ([toX], [toY]), and the scale changed by [zoomChange], kept so that the zoom it makes stays between [minScale] and [maxScale].
         */
        fun moved(fromX: Float, fromY: Float, toX: Float, toY: Float, zoomChange: Float, minScale: Float, maxScale: Float): Pinch {
            val newScale = (scale * zoomChange).coerceIn(minScale, maxScale)
            val px = contentX(fromX)
            val py = contentY(fromY)
            return Pinch(newScale, toX - px * newScale, toY - py * newScale)
        }

        companion object {
            val None = Pinch(1f, 0f, 0f)
        }
    }
}
