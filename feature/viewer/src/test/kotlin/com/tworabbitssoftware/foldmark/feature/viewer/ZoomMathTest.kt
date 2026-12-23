// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import androidx.compose.ui.geometry.Offset
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The zoom-as-fraction maths (F-11): range, steps, fit page, double tap, the position kept under the fingers. */
class ZoomMathTest {
    @Test fun `zoom is a fraction of fit width and shows as a percent`() {
        assertEquals(100, ZoomMath.percent(1f))
        assertEquals(150, ZoomMath.percent(1.5f))
        assertEquals(800, ZoomMath.percent(8f))
        assertEquals(25, ZoomMath.percent(0.25f))
    }

    @Test fun `the range runs from the whole page visible up to 800 percent and never beyond`() {
        assertEquals(8f, ZoomMath.clamp(20f, 1f), 0f)
        assertEquals(8f, ZoomMath.zoomIn(8f, 1f), 0f)
        assertEquals("a pinch past 800 stays at 800", 8f, ZoomMath.clamp(8.0001f, 0.5f), 0f)
        assertEquals(0.5f, ZoomMath.clamp(0.1f, 0.5f), 0f)
        assertEquals(0.5f, ZoomMath.zoomOut(0.5f, 0.5f), 0f)
        assertEquals(1f, ZoomMath.clamp(Float.NaN, 0.5f), 0f)
    }

    @Test fun `plus and minus step by a quarter and undo each other`() {
        val up = ZoomMath.zoomIn(1f, 0.5f)
        assertEquals(1.25f, up, 0.0001f)
        assertEquals(1f, ZoomMath.zoomOut(up, 0.5f), 0.0001f)
        assertTrue(ZoomMath.zoomIn(2f, 1f) > 2f)
        assertTrue(ZoomMath.zoomOut(2f, 1f) < 2f)
    }

    @Test fun `on a window taller than the page fit page is fit width`() {
        // an A4 page 1527 px high at 1080 px wide, in a window 2400 px high
        assertEquals(1f, ZoomMath.fitPage(2400, 1527), 0f)
    }

    @Test fun `on a landscape window fit page is below fit width and is the lowest zoom`() {
        val fit = ZoomMath.fitPage(visibleHeightPx = 700, pageHeightAtFitWidthPx = 2000)
        assertEquals(0.35f, fit, 0.0001f)
        assertEquals(fit, ZoomMath.minZoom(fit), 0f)
        assertEquals("a page with no size known yet is fit width", 1f, ZoomMath.fitPage(0, 0), 0f)
    }

    @Test fun `the fit button goes from fit width to fit page and from anywhere else to fit width`() {
        assertEquals(0.35f, ZoomMath.toggleFit(1f, 0.35f), 0f)
        assertEquals(1f, ZoomMath.toggleFit(0.35f, 0.35f), 0f)
        assertEquals(1f, ZoomMath.toggleFit(3f, 0.35f), 0f)
        assertEquals("where fit page is fit width the button stays at fit width", 1f, ZoomMath.toggleFit(1f, 1f), 0f)
        assertTrue(ZoomMath.offersFitPage(1f, 0.35f))
        assertFalse(ZoomMath.offersFitPage(1f, 1f))
        assertFalse(ZoomMath.offersFitPage(2f, 0.35f))
    }

    @Test fun `a double tap zooms in and a second one goes back to the zoom it came from`() {
        val state = ZoomState()
        state.doubleTap(Offset(300f, 400f))
        val first = state.request!!
        assertEquals(ZoomMath.DOUBLE_TAP_FACTOR, first.zoom, 0.0001f)
        assertEquals(Offset(300f, 400f), first.focal)
        state.zoom = first.zoom // the page list carried it out
        state.doubleTap(Offset(310f, 420f))
        assertEquals("back to where it was", 1f, state.request!!.zoom, 0.0001f)
    }

    @Test fun `two double taps return to the start from any zoom`() {
        for (start in listOf(0.4f, 1f, 1.7f, 3.2f, 7.9f, 8f)) {
            val state = ZoomState().also { it.zoom = start; it.minZoom = 0.4f }
            state.doubleTap(Offset(1f, 1f))
            val out = state.request!!.zoom
            assertFalse("a double tap always changes the zoom (from $start)", ZoomMath.same(out, start))
            state.zoom = out
            state.doubleTap(Offset(1f, 1f))
            assertEquals("from $start", start, state.request!!.zoom, 0.0001f)
        }
    }

    @Test fun `another change of zoom between the two double taps ends the return`() {
        val state = ZoomState().also { it.minZoom = 0.5f }
        state.doubleTap(Offset(1f, 1f))
        state.zoom = state.request!!.zoom
        state.zoomIn() // a button between
        state.zoom = state.request!!.zoom
        state.doubleTap(Offset(1f, 1f))
        assertTrue("a new double tap zooms in from here, not back to 1", state.request!!.zoom > state.zoom || ZoomMath.same(state.request!!.zoom, ZoomMath.MAX_ZOOM))
    }

    @Test fun `the buttons ask for the next step from the committed zoom`() {
        val state = ZoomState().also { it.zoom = 2f; it.minZoom = 0.5f; it.fitPage = 0.5f }
        state.zoomIn()
        assertEquals(2.5f, state.request!!.zoom, 0.0001f)
        state.zoomOut()
        assertEquals(1.6f, state.request!!.zoom, 0.0001f)
        state.fitWidth()
        assertEquals(1f, state.request!!.zoom, 0f)
        assertNull(state.request!!.focal)
        state.zoom = 1f
        state.toggleFit()
        assertEquals(0.5f, state.request!!.zoom, 0f)
    }

    @Test fun `the announcement words come from the percent`() {
        val state = ZoomState().also { it.zoom = 1.5f }
        assertEquals(150, state.percent)
    }

    // ---------------------------------------------------------------- where the page is kept

    @Test fun `pages narrower than the window are centred, wider pages never leave an empty strip`() {
        assertEquals(100f, ZoomMath.clampPan(0f, 800f, 1000f), 0f)
        assertEquals(0f, ZoomMath.clampPan(50f, 2000f, 1000f), 0f)
        assertEquals(-1000f, ZoomMath.clampPan(-5000f, 2000f, 1000f), 0f)
        assertEquals(-300f, ZoomMath.clampPan(-300f, 2000f, 1000f), 0f)
    }

    @Test fun `the point under a finger stays under it when the zoom changes`() {
        // window 1000 wide; content 1000 wide at zoom 1 with its left edge at 0; the finger is at x = 700, which is 70 percent across
        val fraction = ZoomMath.fractionAt(700f, 0f, 1000f)
        assertEquals(0.7f, fraction, 0.0001f)
        val pan = ZoomMath.panThatKeeps(700f, fraction, 2500f, 1000f) // at 250 percent
        assertEquals(700f - 0.7f * 2500f, pan, 0.0001f)
        assertEquals("the same page point is under the finger", 700f, pan + fraction * 2500f, 0.0001f)
    }

    @Test fun `zooming near the edge is held inside the page`() {
        val pan = ZoomMath.panThatKeeps(50f, 0.01f, 3000f, 1000f)
        assertEquals("the page's left edge cannot go right of the window's", 0f, pan, 0f)
    }

    @Test fun `the scroll offset puts the anchor under the focal point`() {
        // the anchor is 40 percent down a page that is now 3000 px high; it must be at window y = 900; 120 px of padding above the first page
        val offset = ZoomMath.scrollOffsetThatKeeps(focalY = 900f, fractionY = 0.4f, itemHeightPx = 3000, topPaddingPx = 120)
        // the item's top is at padding - offset = 900 - 0.4 * 3000
        assertEquals(900f - 0.4f * 3000f, 120f - offset, 1f)
    }

    // ---------------------------------------------------------------- a pinch in progress

    @Test fun `fingers moving apart scale the picture about their centre`() {
        val start = ZoomMath.Pinch.None
        // the fingers' centre is at (500, 800) and does not move; they spread to twice the distance
        val p = start.moved(500f, 800f, 500f, 800f, 2f, 0.5f, 8f)
        assertEquals(2f, p.scale, 0f)
        assertEquals("the content point under the centre is still there", 500f, p.contentX(500f) * p.scale + p.translationX, 0.001f)
        assertEquals(800f, p.contentY(800f) * p.scale + p.translationY, 0.001f)
        assertEquals(500f, p.contentX(500f), 0.001f)
    }

    @Test fun `a pinch cannot take the zoom outside the range`() {
        val p = ZoomMath.Pinch.None.moved(0f, 0f, 0f, 0f, 100f, 0.5f, 8f)
        assertEquals(8f, p.scale, 0f)
        val q = ZoomMath.Pinch.None.moved(0f, 0f, 0f, 0f, 0.001f, 0.5f, 8f)
        assertEquals(0.5f, q.scale, 0f)
    }

    @Test fun `moving the centre of the fingers moves the picture with them`() {
        val p = ZoomMath.Pinch.None.moved(300f, 300f, 340f, 280f, 1f, 0.5f, 8f)
        assertEquals(1f, p.scale, 0f)
        assertEquals(40f, p.translationX, 0.001f)
        assertEquals(-20f, p.translationY, 0.001f)
    }

    @Test fun `two small steps are the same as one`() {
        val a = ZoomMath.Pinch.None.moved(400f, 600f, 420f, 590f, 1.2f, 0.5f, 8f).moved(420f, 590f, 450f, 560f, 1.5f, 0.5f, 8f)
        val b = ZoomMath.Pinch.None.moved(400f, 600f, 450f, 560f, 1.8f, 0.5f, 8f)
        assertEquals(b.scale, a.scale, 0.0001f)
        assertEquals(b.translationX, a.translationX, 0.01f)
        assertEquals(b.translationY, a.translationY, 0.01f)
    }
}

/** The tiles that touch the window at a high zoom, and the Document menu's fixed order. */
class VisibleCellsTest {
    @Test fun `only the cells that touch the rectangle are listed`() {
        val cells = TileGrid.cellsIn(8000, 11000, 1000, 2000, 1700, 2700)
        assertTrue(cells.size <= 9)
        assertTrue(cells.all { it.left < 1700 && it.left + it.width > 1000 && it.top < 2700 && it.top + it.height > 2000 })
        assertEquals("columns 1 to 3, rows 3 to 5", 3 * 3, cells.size)
    }

    @Test fun `the cells nearest the middle of the rectangle come first`() {
        val cells = TileGrid.cellsIn(8000, 11000, 0, 0, 2000, 2000)
        assertEquals(TileCell(1, 1, 512, 512, 512, 512), cells.first())
    }

    @Test fun `a rectangle outside the page is clamped to its edge`() {
        val cells = TileGrid.cellsIn(1080, 1527, -500, -500, 5000, 9000)
        assertEquals(TileGrid.cells(1080, 1527).size, cells.size)
        assertEquals(1, TileGrid.cellsIn(300, 400, 10, 10, 20, 20).size)
    }

    @Test fun `the last row and column are the smaller ones`() {
        val cells = TileGrid.cellsIn(1080, 1527, 1000, 1400, 1080, 1527)
        assertEquals(listOf(TileCell(2, 2, 1024, 1024, 56, 503), TileCell(1, 2, 512, 1024, 512, 503)), cells.sortedByDescending { it.column })
    }

    @Test fun `at 800 percent of a phone page about a dozen cells are drawn, not hundreds`() {
        val w = 8640
        val h = 12216
        assertTrue(TileGrid.cells(w, h).size > 300)
        val seen = TileGrid.cellsIn(w, h, 3000, 4000, 3000 + 1080 + 512, 4000 + 2400 + 512)
        assertTrue("${seen.size}", seen.size < 40)
    }
}

class DocumentMenuOrderTest {
    private fun row(id: DocumentMenuRowId) = DocumentMenuRow(id, id.name, id.name, true, null) {}

    @Test fun `Annotate is the first row, whatever order the rows were given in`() {
        val given = listOf(DocumentMenuRowId.Help, DocumentMenuRowId.Annotate, DocumentMenuRowId.SaveACopy)
        assertEquals(listOf(DocumentMenuRowId.Annotate, DocumentMenuRowId.SaveACopy, DocumentMenuRowId.Zoom, DocumentMenuRowId.Help), orderedMenuRows(given.map { row(it) }))
    }

    @Test fun `with no contributions only the Zoom row is shown`() {
        assertEquals(listOf(DocumentMenuRowId.Zoom), orderedMenuRows(emptyList()))
    }

    @Test fun `rows come in the fixed order of the specification whatever order they were given in`() {
        val shuffled = listOf(DocumentMenuRowId.DiscardChanges, DocumentMenuRowId.Help, DocumentMenuRowId.SaveACopy, DocumentMenuRowId.Settings, DocumentMenuRowId.Bookmark, DocumentMenuRowId.Share)
        assertEquals(
            listOf(
                DocumentMenuRowId.SaveACopy, DocumentMenuRowId.Share, DocumentMenuRowId.Bookmark, DocumentMenuRowId.Zoom,
                DocumentMenuRowId.Settings, DocumentMenuRowId.Help, DocumentMenuRowId.DiscardChanges,
            ),
            orderedMenuRows(shuffled.map(::row)),
        )
    }

    @Test fun `a row nobody contributed is not shown and Zoom is always there`() {
        val shown = orderedMenuRows(listOf(row(DocumentMenuRowId.Share), row(DocumentMenuRowId.Help)))
        assertEquals(listOf(DocumentMenuRowId.Share, DocumentMenuRowId.Zoom, DocumentMenuRowId.Help), shown)
        assertNotNull(shown.firstOrNull { it == DocumentMenuRowId.Zoom })
    }

    @Test fun `a contributed Zoom row does not draw a second Zoom row`() {
        assertEquals(listOf(DocumentMenuRowId.Zoom), orderedMenuRows(listOf(row(DocumentMenuRowId.Zoom))))
    }
}
