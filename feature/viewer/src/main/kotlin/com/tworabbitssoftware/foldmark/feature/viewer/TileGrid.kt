// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Place
import kotlin.math.roundToInt

/** One tile of a page: its grid position and its pixel rectangle inside the page. */
data class TileCell(val column: Int, val row: Int, val left: Int, val top: Int, val width: Int, val height: Int)

/** Cuts a page of a known pixel size into 512-pixel tiles (technical-approach section 4). The last column and row may be smaller. */
object TileGrid {
    const val TILE = 512

    fun cells(pageWidthPx: Int, pageHeightPx: Int): List<TileCell> {
        require(pageWidthPx > 0 && pageHeightPx > 0) { "page size in pixels must be positive" }
        val columns = (pageWidthPx + TILE - 1) / TILE
        val rows = (pageHeightPx + TILE - 1) / TILE
        val out = ArrayList<TileCell>(columns * rows)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val left = column * TILE
                val top = row * TILE
                out += TileCell(column, row, left, top, minOf(TILE, pageWidthPx - left), minOf(TILE, pageHeightPx - top))
            }
        }
        return out
    }

    /**
     * The cells of a page that touch the rectangle ([left], [top]) to ([right], [bottom]) in page pixels (the part of the page on screen, with a margin). At
     * a high zoom a page has hundreds of cells and only a few are seen, so only those are drawn and asked for. Nearest the rectangle's centre first.
     */
    fun cellsIn(pageWidthPx: Int, pageHeightPx: Int, left: Int, top: Int, right: Int, bottom: Int): List<TileCell> {
        require(pageWidthPx > 0 && pageHeightPx > 0) { "page size in pixels must be positive" }
        val l = left.coerceIn(0, pageWidthPx - 1)
        val t = top.coerceIn(0, pageHeightPx - 1)
        val r = right.coerceIn(l + 1, pageWidthPx)
        val b = bottom.coerceIn(t + 1, pageHeightPx)
        val firstColumn = l / TILE
        val lastColumn = (r - 1) / TILE
        val firstRow = t / TILE
        val lastRow = (b - 1) / TILE
        val out = ArrayList<TileCell>((lastColumn - firstColumn + 1) * (lastRow - firstRow + 1))
        for (row in firstRow..lastRow) {
            for (column in firstColumn..lastColumn) {
                val cl = column * TILE
                val ct = row * TILE
                out += TileCell(column, row, cl, ct, minOf(TILE, pageWidthPx - cl), minOf(TILE, pageHeightPx - ct))
            }
        }
        val cx = (l + r) / 2
        val cy = (t + b) / 2
        return out.sortedBy { c ->
            val dx = (c.left + c.width / 2) - cx
            val dy = (c.top + c.height / 2) - cy
            dx.toLong() * dx + dy.toLong() * dy
        }
    }
}

/**
 * Where a page that does not fit its layout box is drawn: [scale] pixels per PDF point, its top left at ([offsetX], [offsetY]) in the box, [drawWidth] by
 * [drawHeight] pixels. See [PageMath.fit].
 */
class PageFit(val scale: Float, val offsetX: Int, val offsetY: Int, val drawWidth: Int, val drawHeight: Int)

/** Page and place arithmetic at fit width. Pure, so it is tested without a screen. */
object PageMath {
    /** The lowest and highest aspect (height divided by width) a page is laid out with (technical-approach section 4, "Page shape"). ESTIMATE. */
    const val MIN_ASPECT = 1f / 50f
    const val MAX_ASPECT = 50f

    /**
     * The tallest layout box in pixels. Compose cannot lay out an item taller than 262,143 pixels, and a 50:1 page at 800% zoom on a wide window would be
     * higher than that, so the box is cut here and the page is drawn inside it like any other that does not fit.
     */
    const val MAX_BOX_PX = 200_000

    /** The aspect the page is laid out with: its own, held between [MIN_ASPECT] and [MAX_ASPECT]. A hostile file may declare a page of 1 pt by 10,000,000 pt. */
    fun layoutAspect(size: PageSize): Float = size.aspect.coerceIn(MIN_ASPECT, MAX_ASPECT)

    /** Page height in pixels when the page is [widthPx] wide: the layout box, which is the page's own shape unless that is extreme. At least 1. */
    fun heightPx(widthPx: Int, size: PageSize): Int = (widthPx.toDouble() * layoutAspect(size)).roundToInt().coerceIn(1, MAX_BOX_PX)

    /** Pixels per PDF point at fit width. */
    fun scale(widthPx: Int, size: PageSize): Float = widthPx / size.widthPt

    /**
     * Where the real page is drawn inside the layout box of a page [widthPx] wide, or null when it fills the box (every ordinary page, which is then drawn
     * exactly as before). The page is scaled to fit inside the box and centred; an extreme page becomes a thin strip, or nothing at all.
     */
    fun fit(widthPx: Int, size: PageSize): PageFit? {
        val boxH = heightPx(widthPx, size)
        val exactH = widthPx.toDouble() * size.aspect
        if (kotlin.math.abs(exactH - boxH) <= 1.5) return null
        val scale = minOf(widthPx / size.widthPt, boxH / size.heightPt)
        val drawW = (size.widthPt * scale).roundToInt()
        val drawH = (size.heightPt * scale).roundToInt()
        return PageFit(scale, (widthPx - drawW) / 2, (boxH - drawH) / 2, drawW, drawH)
    }

    /** The point of the page, in PDF points, under pixel ([x], [y]) of a layout box [widthPx] wide; null when it is outside the drawn page. */
    fun toPagePoint(x: Float, y: Float, widthPx: Int, size: PageSize): Pair<Float, Float>? {
        val fit = fit(widthPx, size)
        if (fit == null) return Pair(x * size.widthPt / widthPx, y * size.heightPt / heightPx(widthPx, size))
        val px = (x - fit.offsetX) / fit.scale
        val py = (y - fit.offsetY) / fit.scale
        return if (px < 0f || py < 0f || px > size.widthPt || py > size.heightPt) null else Pair(px, py)
    }

    /**
     * The place for a window whose centre lies [centerOffsetPx] below the top of page [page], which is [pageHeightPx] high.
     * (The offset may be negative or beyond the page; it is brought into range.)
     */
    fun placeAt(page: Int, centerOffsetPx: Float, pageHeightPx: Int): Place =
        Place(page = page, centerX = 0.5f, centerY = (centerOffsetPx / pageHeightPx).coerceIn(0f, 1f), zoom = 1f)

    /**
     * How far the top of page [place].page must sit above the top of the window so that the place is in the window's centre.
     * Negative means the page top is below the window top (it cannot be, for the first page: the list clamps it).
     */
    fun scrollOffsetPx(place: Place, pageHeightPx: Int, windowHeightPx: Int, topPaddingPx: Int = 0): Int =
        (topPaddingPx - windowHeightPx / 2f + place.centerY * pageHeightPx).roundToInt()
}
