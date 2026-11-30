// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageSpace
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import kotlin.math.max
import kotlin.math.min

/**
 * The marks of a search on the pages (F-30, S-04), drawn above the page's tiles as a [PageOverlay] of the layer [OverlayLayer.SearchMarks] (WO-15's page overlay; `feature/viewer` is never edited).
 *
 * **The current match is marked by shape, not only by colour** (F-30): every match is a plain yellow block, and the current one is a larger orange block (straight corners, the outline's joins are the round ones) **and a dark outline**, so it
 * is told apart with no colour vision, in greyscale and at any zoom. The marks are drawn with a multiplying blend, so the text under them stays readable. A **tap on a mark makes it the current match**
 * ([PageOverlay.touch]: the first thing that takes a tap on a page after ink and the selection's handles); a touch that is not on a mark, or that moves, is the viewer's.
 *
 * It reads [SearchModel.state], which is Compose state, so the pages redraw when a match arrives or the current one changes.
 */
class SearchMarksOverlay(private val model: SearchModel) : PageOverlay {
    override val layer: OverlayLayer = OverlayLayer.SearchMarks

    // the matches of each page, found again only when the list of matches is a new one
    private var indexedFor: List<SearchHit>? = null
    private var byPage: Map<Int, List<Int>> = emptyMap()

    private fun indicesOf(hits: List<SearchHit>, page: Int): List<Int> {
        if (hits !== indexedFor) {
            val map = HashMap<Int, MutableList<Int>>()
            hits.forEachIndexed { i, h -> map.getOrPut(h.page) { ArrayList() }.add(i) }
            byPage = map
            indexedFor = hits
        }
        return byPage[page].orEmpty()
    }

    override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
        val state = model.state
        if (state.hits.isEmpty()) return
        val indices = indicesOf(state.hits, page)
        if (indices.isEmpty()) return
        // the current match is drawn last, on top of the others
        for (i in indices) if (i != state.current) for (q in state.hits[i].quads) scope.drawPath(path(q, space, grow = 0f), MARK, blendMode = BlendMode.Multiply)
        val current = state.hits.getOrNull(state.current)
        if (current != null && current.page == page) {
            val grow = with(scope) { 1.5.dp.toPx() }
            val outline = with(scope) { 2.dp.toPx() }
            for (q in current.quads) {
                val p = path(q, space, grow)
                scope.drawPath(p, CURRENT, blendMode = BlendMode.Multiply)
                scope.drawPath(p, CURRENT_OUTLINE, style = Stroke(width = outline, join = StrokeJoin.Round))
            }
        }
    }

    override fun touch(touch: PageTouch): PageGesture? {
        val state = model.state
        if (state.hits.isEmpty()) return null
        val hit = indicesOf(state.hits, touch.page).map { state.hits[it] }.firstOrNull { h -> h.quads.any { contains(it, touch.x, touch.y) } } ?: return null
        return object : PageGesture {
            override val takesDrags: Boolean = false
            override fun ended(page: Int, x: Float, y: Float) = model.select(hit)
        }
    }

    /** True when ([x], [y]) is on [quad] or within a few points of it (a finger is wider than a word). */
    private fun contains(quad: Quad, x: Float, y: Float): Boolean {
        val left = min(min(quad.ulX, quad.llX), min(quad.urX, quad.lrX)) - SLOP_POINTS
        val right = max(max(quad.ulX, quad.llX), max(quad.urX, quad.lrX)) + SLOP_POINTS
        val top = min(min(quad.ulY, quad.urY), min(quad.llY, quad.lrY)) - SLOP_POINTS
        val bottom = max(max(quad.ulY, quad.urY), max(quad.llY, quad.lrY)) + SLOP_POINTS
        return x in left..right && y in top..bottom
    }

    /** The quad as a path in pixels, grown by [grow] pixels on every side (the current match is a little bigger than the others). */
    private fun path(q: Quad, space: PageSpace, grow: Float): Path {
        val ul = space.toPixels(q.ulX, q.ulY)
        val ur = space.toPixels(q.urX, q.urY)
        val lr = space.toPixels(q.lrX, q.lrY)
        val ll = space.toPixels(q.llX, q.llY)
        val centre = Offset((ul.x + ur.x + lr.x + ll.x) / 4f, (ul.y + ur.y + lr.y + ll.y) / 4f)
        fun out(p: Offset): Offset {
            if (grow == 0f) return p
            val dx = p.x - centre.x
            val dy = p.y - centre.y
            val length = kotlin.math.sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
            return Offset(p.x + dx / length * grow, p.y + dy / length * grow)
        }
        return Path().apply {
            val a = out(ul)
            moveTo(a.x, a.y)
            val b = out(ur)
            lineTo(b.x, b.y)
            val c = out(lr)
            lineTo(c.x, c.y)
            val d = out(ll)
            lineTo(d.x, d.y)
            close()
        }
    }

    private companion object {
        /** A plain match: yellow, multiplied over the page so the text stays black. */
        val MARK = Color(0xFFFFE45C)

        /** The current match: orange, with a dark outline (shape, not only colour). */
        val CURRENT = Color(0xFFFFA24A)
        val CURRENT_OUTLINE = Color(0xFF8A3B00)

        /** How far a tap may miss a mark and still be on it, in PDF points. */
        const val SLOP_POINTS = 6f
    }
}
