// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import com.tworabbitssoftware.foldmark.core.model.FormField

/** The field a tap landed on and which of its widgets it was (a radio group has several). */
data class FieldHit(val field: FormField, val widgetIndex: Int)

/**
 * Which field a touch on a page means (F-50). Pure, so it is tested without a phone. Points are PDF points from the page's top-left corner as shown, the viewer's space.
 *
 * A field is small on a phone (a 20-point box is about 12 dp at fit width), so a tap **near** a field counts: every widget is taken [SLOP_POINTS] larger on each side. A tap inside the real box
 * always beats one that is only near; among several that are only near, the closest to the tap's point wins.
 */
object FormGeometry {
    /** How far outside a field's box (in points) a tap still means it. */
    const val SLOP_POINTS = 8f

    fun fieldAt(fields: List<FormField>, x: Float, y: Float, slop: Float = SLOP_POINTS): FieldHit? {
        var best: FieldHit? = null
        var bestInside = false
        var bestDistance = Float.MAX_VALUE
        for (field in fields) {
            for ((i, widget) in field.widgets.withIndex()) {
                val r = widget.rect
                val dx = maxOf(r.left - x, 0f, x - r.right)
                val dy = maxOf(r.top - y, 0f, y - r.bottom)
                if (dx > slop || dy > slop) continue
                val inside = dx == 0f && dy == 0f
                val distance = dx * dx + dy * dy
                // inside beats near; near is judged by distance; on a tie the field that comes later in the page's order (drawn on top) wins
                val better = best == null || (inside && !bestInside) || (inside == bestInside && distance <= bestDistance)
                if (better) {
                    best = FieldHit(field, i)
                    bestInside = inside
                    bestDistance = distance
                }
            }
        }
        return best
    }
}
