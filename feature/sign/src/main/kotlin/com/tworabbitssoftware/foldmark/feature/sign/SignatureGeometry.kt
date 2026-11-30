// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import kotlin.math.max
import kotlin.math.min

/** A drawn signature as ink on the page: the strokes in PDF points and how wide they are. */
class PlacedInk(val strokes: List<List<InkPoint>>, val thicknessPt: Float)

/**
 * Where a signature goes on a page and how big it is (F-51, WO-22), **pure arithmetic** so it is tested without a phone. Page coordinates are PDF points, y downwards, as the engine gives them.
 *
 * - **Without a field:** the signature is [NATURAL_HEIGHT_PT] high (a typed one as wide as its name needs, a drawn one as wide as its drawing), kept inside 60% of the page's width, centred on the place the
 *   reader is at, and **kept inside the page** with a margin.
 * - **In a signature field:** the same natural size, **scaled to fit inside the field** (with a small margin, never bigger than three times the natural size) and **centred in it**: "it fits inside the field".
 * - A drawing keeps its own shape: the strokes are scaled by one number and centred in the box, so a resize never stretches it.
 */
object SignatureGeometry {
    const val NATURAL_HEIGHT_PT = 48f

    /** Of the page's width, the most a signature may take when it has no field. */
    private const val MAX_WIDTH_SHARE = 0.6f

    private const val PAGE_MARGIN_PT = 8f
    private const val FIELD_MARGIN_PT = 3f
    private const val MAX_ENLARGEMENT = 3f

    /** How much of the box's height the engine lets the letters of a typed signature take (the engine's layout, `SignatureLayout`): the box must be wide enough for the name at that size. */
    private const val TYPED_LETTER_SHARE = 0.7f

    /** The width of a stroke on the pad, in the pad's own units (the pad draws 3.2 dp on a pad of about 340 dp for 1000 units). */
    private const val PAD_STROKE_UNITS = 9f

    /** The natural size (width, height) of a typed name of [widthEm] em. */
    fun typedSize(widthEm: Float): Pair<Float, Float> {
        val height = NATURAL_HEIGHT_PT
        val width = (widthEm.coerceAtLeast(0.5f) * height * TYPED_LETTER_SHARE + 6f).coerceAtLeast(height)
        return width to height
    }

    /** The natural size of a drawing whose strokes cover [bounds] (in the pad's units). */
    fun drawnSize(bounds: PageRect): Pair<Float, Float> {
        val aspect = (bounds.right - bounds.left).coerceAtLeast(1f) / (bounds.bottom - bounds.top).coerceAtLeast(1f)
        return (NATURAL_HEIGHT_PT * aspect).coerceAtLeast(NATURAL_HEIGHT_PT / 2f) to NATURAL_HEIGHT_PT
    }

    /** The box of a signature of the natural [size]: in [field] when there is one, otherwise centred at ([centreX], [centreY]) of a page of [pageWidth] by [pageHeight] points. */
    fun box(size: Pair<Float, Float>, field: PageRect?, pageWidth: Float, pageHeight: Float, centreX: Float, centreY: Float): PageRect {
        var width = size.first
        var height = size.second
        if (field != null) {
            val fieldWidth = field.right - field.left
            val fieldHeight = field.bottom - field.top
            val k = min((fieldWidth - 2f * FIELD_MARGIN_PT) / width, (fieldHeight - 2f * FIELD_MARGIN_PT) / height).coerceIn(0.05f, MAX_ENLARGEMENT)
            width *= k
            height *= k
            val x = (field.left + field.right) / 2f
            val y = (field.top + field.bottom) / 2f
            return PageRect(x - width / 2f, y - height / 2f, x + width / 2f, y + height / 2f)
        }
        val widest = pageWidth * MAX_WIDTH_SHARE
        if (width > widest) {
            height *= widest / width
            width = widest
        }
        val x = centreX.coerceIn(PAGE_MARGIN_PT + width / 2f, max(PAGE_MARGIN_PT + width / 2f, pageWidth - PAGE_MARGIN_PT - width / 2f))
        val y = centreY.coerceIn(PAGE_MARGIN_PT + height / 2f, max(PAGE_MARGIN_PT + height / 2f, pageHeight - PAGE_MARGIN_PT - height / 2f))
        return PageRect(x - width / 2f, y - height / 2f, x + width / 2f, y + height / 2f)
    }

    /** The box that covers every point of [strokes], in the pad's units. */
    fun boundsOf(strokes: List<List<StrokePoint>>): PageRect {
        val all = strokes.flatten()
        return PageRect(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y })
    }

    /**
     * The ink of a drawing inside [box]: every point moved and scaled by **one number** so that the drawing's own bounds are centred in the box and fill it as far as its shape allows. A stroke of one
     * point (a dot) becomes a very short line, so the engine draws it.
     */
    fun ink(drawing: SignatureArt.Drawn, box: PageRect): PlacedInk {
        val bounds = boundsOf(drawing.strokes)
        val drawingWidth = (bounds.right - bounds.left).coerceAtLeast(1f)
        val drawingHeight = (bounds.bottom - bounds.top).coerceAtLeast(1f)
        val boxWidth = box.right - box.left
        val boxHeight = box.bottom - box.top
        val scale = min(boxWidth / drawingWidth, boxHeight / drawingHeight)
        val centreX = (bounds.left + bounds.right) / 2f
        val centreY = (bounds.top + bounds.bottom) / 2f
        val boxX = (box.left + box.right) / 2f
        val boxY = (box.top + box.bottom) / 2f
        val strokes = drawing.strokes.map { stroke ->
            val points = stroke.map { InkPoint(boxX + (it.x - centreX) * scale, boxY + (it.y - centreY) * scale) }
            if (points.size == 1) listOf(points[0], InkPoint(points[0].x + 0.1f, points[0].y)) else points
        }
        return PlacedInk(strokes, (PAD_STROKE_UNITS * scale).coerceIn(0.6f, 4f))
    }
}
