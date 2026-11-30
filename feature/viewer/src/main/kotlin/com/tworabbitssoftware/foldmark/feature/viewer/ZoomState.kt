// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset

/** A request to change the committed zoom, made by a button, a key or a double tap, and carried out by the page list (which knows the layout). */
data class ZoomRequest(val id: Long, val zoom: Float, val focal: Offset?, val anchor: Offset? = null)

/** Where a double tap on a column zooms to: the [zoom], the [anchor] (the centre of the column, in window pixels) that ends at the middle of the window. */
class ColumnTarget(val zoom: Float, val anchor: Offset)

/**
 * What the viewer holds about zoom for one document screen. Written by the page list (the gestures, the restore of the place) and read by the
 * Document menu and the keys. The **zoom is a fraction of fit width** (see [ZoomMath]), and it is part of the place held by the session.
 */
@Stable
class ZoomState {
    /** The committed zoom: what the pages are laid out and drawn at. */
    var zoom by mutableFloatStateOf(ZoomMath.FIT_WIDTH)
        internal set

    /** The left edge of the pages in the window, in pixels. */
    var panX by mutableFloatStateOf(0f)
        internal set

    /** A pinch in progress: the picture is scaled and moved by this until the fingers lift, then the real zoom is set. */
    var pinch by mutableStateOf(ZoomMath.Pinch.None)
        internal set

    /** The lowest zoom for the page in the middle of the window (the whole page visible), and the zoom of "Fit page". */
    var minZoom by mutableFloatStateOf(ZoomMath.FIT_WIDTH)
        internal set
    var fitPage by mutableFloatStateOf(ZoomMath.FIT_WIDTH)
        internal set

    /** The request waiting for the page list. */
    var request by mutableStateOf<ZoomRequest?>(null)
        internal set
    private var nextId by mutableLongStateOf(1L)

    /** Where the first double tap came from, so the second one goes back there. Cleared by any other change of zoom (see [endReturn]). */
    internal var returnZoom: Float? = null

    /**
     * Ends the double tap's "back to where it was": called by every change of zoom that is not the double tap's own request, the ones that do not go through
     * [ask] (a pinch that lifts, the restore of the place). Without it a double tap after a pinch would go back to a zoom from before the pinch.
     */
    internal fun endReturn() {
        returnZoom = null
    }

    /** The percent shown and spoken: "150% of fit width" is 150. */
    val percent: Int get() = ZoomMath.percent(zoom)

    /** True when the Fit button's next action is "Fit page". */
    val offersFitPage: Boolean get() = ZoomMath.offersFitPage(zoom, fitPage)

    /** True when the zoom is the one of "Fit page" and that differs from fit width (in a window that is not taller than the page). */
    val atFitPage: Boolean get() = ZoomMath.same(zoom, fitPage) && !ZoomMath.same(fitPage, ZoomMath.FIT_WIDTH)

    /** False at the smallest zoom (the whole page is visible): the − button is unavailable there, with its reason (SH-04, cycle 65). */
    val canZoomOut: Boolean get() = zoom > minZoom && !ZoomMath.same(zoom, minZoom)

    /** False at the largest zoom ([ZoomMath.MAX_ZOOM]): the + button is unavailable there, with its reason. */
    val canZoomIn: Boolean get() = zoom < ZoomMath.MAX_ZOOM && !ZoomMath.same(zoom, ZoomMath.MAX_ZOOM)

    fun zoomIn() = ask(ZoomMath.zoomIn(zoom, minZoom), null)

    fun zoomOut() = ask(ZoomMath.zoomOut(zoom, minZoom), null)

    fun fitWidth() = ask(ZoomMath.FIT_WIDTH, null)

    fun toggleFit() = ask(ZoomMath.toggleFit(zoom, fitPage), null)

    /** A double tap at [focal] (window pixels): in, and the next one back. */
    internal fun doubleTap(focal: Offset, column: ColumnTarget? = null, windowCentreX: Float = focal.x) {
        val back = returnZoom
        if (back != null && !ZoomMath.same(back, zoom)) {
            ask(back, focal)
            returnZoom = null
        } else {
            val from = zoom
            if (column != null) {
                // into the column under the finger: the column's centre goes to the middle of the window, the finger's height stays
                ask(ZoomMath.clamp(column.zoom, minZoom), Offset(windowCentreX, focal.y), column.anchor)
            } else {
                ask(ZoomMath.doubleTapTarget(from, minZoom), focal)
            }
            returnZoom = from
        }
    }

    internal fun ask(target: Float, focal: Offset?, anchor: Offset? = null) {
        returnZoom = null // any change of zoom other than the double tap that sets it again ends "back to where it was"
        request = ZoomRequest(nextId++, target, focal, anchor)
    }
}
