// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

/** The double tap's "back to where it was", and what ends it (WO-4 round 2, MIN-2). */
class ZoomStateTest {
    private val at = Offset(100f, 100f)

    @Test fun `a second double tap goes back to where the first one came from`() {
        val z = ZoomState()
        z.doubleTap(at)
        assertEquals(2.5f, z.request!!.zoom, 0.001f)
        z.zoom = 2.5f // carried out by the page list
        z.doubleTap(at)
        assertEquals(1f, z.request!!.zoom, 0.001f)
    }

    @Test fun `a pinch that ends the return makes the next double tap go in and the one after it come back to the pinched zoom`() {
        val z = ZoomState()
        z.doubleTap(at)
        z.zoom = 2.5f
        z.endReturn() // a pinch lifts at 4x
        z.zoom = 4f
        z.doubleTap(at)
        assertEquals("in, not back to 1x from before the pinch", 8f, z.request!!.zoom, 0.001f)
        z.zoom = 8f
        z.doubleTap(at)
        assertEquals("and back to where the reader was", 4f, z.request!!.zoom, 0.001f)
    }

    @Test fun `a button or a key ends the return too`() {
        val z = ZoomState()
        z.doubleTap(at)
        z.zoom = 2.5f
        z.zoomIn() // 3.125x
        z.zoom = 3.125f
        z.doubleTap(at)
        assertEquals("in again, not back to 1x", 7.8125f, z.request!!.zoom, 0.001f)
    }

    @Test fun `a double tap on a column goes to the column's zoom with its centre at the middle of the window, and the next one goes back`() {
        val z = ZoomState()
        z.doubleTap(at, ColumnTarget(2.3f, Offset(200f, 100f)), windowCentreX = 540f)
        val request = z.request!!
        assertEquals(2.3f, request.zoom, 0.001f)
        assertEquals("the finger's height stays", 100f, request.focal!!.y, 0.001f)
        assertEquals("the column's centre ends at the middle of the window", 540f, request.focal!!.x, 0.001f)
        assertEquals(Offset(200f, 100f), request.anchor)
        z.zoom = 2.3f // carried out by the page list
        z.doubleTap(at, ColumnTarget(2.3f, Offset(200f, 100f)), windowCentreX = 540f)
        assertEquals("back to where it was", 1f, z.request!!.zoom, 0.001f)
    }

    @Test fun `a double tap with no column keeps the fixed factor`() {
        val z = ZoomState()
        z.doubleTap(at)
        assertEquals(2.5f, z.request!!.zoom, 0.001f)
        assertEquals(null, z.request!!.anchor)
    }

    @Test fun `minus is unavailable at the smallest zoom and plus at the largest`() {
        val z = ZoomState().also { it.minZoom = 0.5f }
        z.zoom = 0.5f
        assertEquals(false, z.canZoomOut)
        assertEquals(true, z.canZoomIn)
        z.zoom = 1f
        assertEquals(true, z.canZoomOut)
        assertEquals(true, z.canZoomIn)
        z.zoom = ZoomMath.MAX_ZOOM
        assertEquals(true, z.canZoomOut)
        assertEquals(false, z.canZoomIn)
        val whole = ZoomState() // a page that is not taller than the window: fit width is also the smallest zoom
        assertEquals(false, whole.canZoomOut)
        assertEquals(true, whole.canZoomIn)
    }
}
