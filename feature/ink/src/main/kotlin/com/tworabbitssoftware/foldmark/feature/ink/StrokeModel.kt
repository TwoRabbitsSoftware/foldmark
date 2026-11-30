// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import com.tworabbitssoftware.foldmark.core.model.InkPoint
import kotlin.math.hypot
import kotlin.math.max

/**
 * **Our own stroke model** (F-41; P9 found that Jetpack Ink would be allowed, but this first cut adds no library, see the evidence): a stroke is the points the finger or the stylus passed,
 * in PDF points from the top-left corner of the page as shown (the space of [InkPoint]). Everything here is plain Kotlin, so it is tested without a phone.
 */
class StrokeBuilder(val page: Int) {
    private val all = ArrayList<InkPoint>()

    /** The points kept so far, in order. */
    val points: List<InkPoint> get() = all

    val size: Int get() = all.size

    /**
     * Adds a point. A point closer than [MIN_SPACING_PT] to the last one is dropped (a finger that rests makes no pile of points), whatever its pressure. Returns true when the point was kept.
     */
    fun add(x: Float, y: Float, pressure: Float?): Boolean {
        val last = all.lastOrNull()
        if (last != null && hypot(x - last.x, y - last.y) < MIN_SPACING_PT) return false
        all += InkPoint(x, y, pressure?.coerceIn(0f, 1f))
        return true
    }

    /** True when the stroke has no point at all. */
    val isEmpty: Boolean get() = all.isEmpty()

    companion object {
        /** Points closer than this (a fifth of a point: far below what a screen shows) are one. */
        const val MIN_SPACING_PT = 0.2f
    }
}

/** What a finished stroke becomes: its points, simplified so the saved list stays small (a long stroke at 120 Hz is thousands of points), and the width the pressure asks for. */
object StrokeFinish {
    /** The most points a saved stroke keeps (a stroke is sent to the engine in one piece: its binder reply and call stay far below the limit at this size). */
    const val MAX_POINTS = 2000

    /** How far the simplified line may be from the drawn one: a tenth of a point is under a tenth of a pixel at 100 % zoom. */
    const val TOLERANCE_PT = 0.1f

    /**
     * The points to save for [drawn]: a single tap becomes a dot (two equal points: MuPDF draws a dot for them), a longer stroke is simplified with [TOLERANCE_PT] and, if it is still
     * longer than [MAX_POINTS], with a wider tolerance until it fits.
     */
    fun simplified(drawn: List<InkPoint>): List<InkPoint> {
        if (drawn.isEmpty()) return emptyList()
        if (drawn.size == 1) return listOf(drawn[0], drawn[0])
        var tolerance = TOLERANCE_PT
        var result = douglasPeucker(drawn, tolerance)
        while (result.size > MAX_POINTS) {
            tolerance *= 2f
            result = douglasPeucker(drawn, tolerance)
        }
        return result
    }

    /** Ramer-Douglas-Peucker, without recursion (a stroke can be long), keeping the first and the last point and every point's own pressure. */
    internal fun douglasPeucker(points: List<InkPoint>, tolerance: Float): List<InkPoint> {
        if (points.size < 3) return points
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val work = ArrayDeque<IntArray>()
        work.addLast(intArrayOf(0, points.size - 1))
        while (work.isNotEmpty()) {
            val (from, to) = work.removeLast()
            var farthest = -1
            var farthestDistance = tolerance
            for (i in from + 1 until to) {
                val d = distanceToSegment(points[i], points[from], points[to])
                if (d > farthestDistance) {
                    farthestDistance = d
                    farthest = i
                }
            }
            if (farthest >= 0) {
                keep[farthest] = true
                work.addLast(intArrayOf(from, farthest))
                work.addLast(intArrayOf(farthest, to))
            }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }

    internal fun distanceToSegment(p: InkPoint, a: InkPoint, b: InkPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }
}

/**
 * **How pressure changes the width** (F-84, the choice WO-17 left to this order): **one width for the whole stroke**, because a PDF ink annotation holds one width (`/BS /W`) and the engine's
 * add-ink takes one. The chosen thickness is the **widest** the pen makes; the width of a stroke is the thickness times a factor between [MIN_FACTOR] and 1 that follows the **average
 * pressure** the stylus reported along the stroke. A stroke with no reported pressure (a finger, a pen that does not report it) has the chosen thickness itself, and the highlighter pen
 * ignores pressure (07). The live stroke is drawn with the same rule, from the points so far, so what the person sees while drawing is what is saved (the width settles as the average does).
 * A width that varies **inside** one stroke would need an appearance stream of our own: a later round, if the lead wants it.
 */
object PressureWidth {
    /** The thinnest a pen goes, as a fraction of the chosen thickness (a very light touch is still visible). */
    const val MIN_FACTOR = 0.35f

    /** The width in points of a stroke of [points] drawn at [thicknessPt], or [thicknessPt] when there is no pressure to follow or [followsPressure] is false. */
    fun widthPt(thicknessPt: Float, points: List<InkPoint>, followsPressure: Boolean = true): Float {
        if (!followsPressure) return thicknessPt
        var sum = 0f
        var count = 0
        for (p in points) {
            val pressure = p.pressure ?: continue
            sum += pressure
            count++
        }
        if (count == 0) return thicknessPt
        val mean = sum / count
        return max(thicknessPt * (MIN_FACTOR + (1f - MIN_FACTOR) * mean), MIN_WIDTH_PT)
    }

    /** No stroke is thinner than this: a hairline the screen cannot show. */
    const val MIN_WIDTH_PT = 0.25f
}
