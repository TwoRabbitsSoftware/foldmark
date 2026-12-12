// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import kotlin.math.sqrt

/** A list of annotations as flat arrays, which is what crosses the process boundary (WO-17). The same arrays are read back by [AnnotationMapping.unflatten]. */
internal class FlatAnnotations(
    val ids: Array<String>,
    val pages: IntArray,
    val kinds: IntArray,
    val colors: IntArray,
    val opacities: FloatArray,
    val authors: Array<String?>,
    val dates: LongArray,
    val bounds: FloatArray,
    val movable: IntArray,
    val quadCounts: IntArray,
    val quads: FloatArray,
    val strokeCounts: IntArray,
    val strokeLengths: IntArray,
    val points: FloatArray,
    val widths: FloatArray,
    val objects: IntArray,
    val indexes: IntArray,
    /** The ordinal of [com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind], -1 for none; may be shorter than the list (an older reply), then none. */
    val otherKinds: IntArray = IntArray(0),
    /** A note's first words, null for none; may be shorter than the list. */
    val noteTexts: Array<String?> = emptyArray(),
)

/**
 * Pure helpers of the engine's annotation calls (WO-17): colours, flat arrays, and which annotation lies under a point. Tested without the engine.
 */
internal object AnnotationMapping {
    /** A date that is not known, in [FlatAnnotations.dates]. */
    const val NO_DATE = Long.MIN_VALUE

    /** A width that is not known, in [FlatAnnotations.widths]. */
    val NO_WIDTH = Float.NaN

    /** How far (in points) a touch may be from an annotation and still be on it. */
    const val TOUCH_SLOP = 4f

    /** 0xAARRGGBB with full alpha from MuPDF's colour (0 components: none, black; 1: grey; 3: RGB; 4: CMYK). */
    fun argbOf(components: FloatArray?): Int {
        val c = components ?: return 0xFF000000.toInt()
        val (r, g, b) = when (c.size) {
            1 -> Triple(c[0], c[0], c[0])
            3 -> Triple(c[0], c[1], c[2])
            4 -> Triple((1f - c[0]) * (1f - c[3]), (1f - c[1]) * (1f - c[3]), (1f - c[2]) * (1f - c[3]))
            else -> Triple(0f, 0f, 0f)
        }
        return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    /** The three RGB components of [argb] (the alpha is the annotation's opacity, apart). */
    fun rgbOf(argb: Int): FloatArray = floatArrayOf(((argb shr 16) and 0xFF) / 255f, ((argb shr 8) and 0xFF) / 255f, (argb and 0xFF) / 255f)

    /** The first words of a note's text for its name in a list (F-43): one line, at most [NOTE_TEXT_CHARS] characters, null when there is none. */
    fun noteTextOf(contents: String?): String? = contents?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }?.take(NOTE_TEXT_CHARS)

    /** How much of a note's text crosses the process boundary for its name. */
    const val NOTE_TEXT_CHARS = 120

    private fun channel(v: Float): Int = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    fun flatten(list: List<AnnotationInfo>): FlatAnnotations {
        val quadList = ArrayList<Float>()
        val pointList = ArrayList<Float>()
        val strokeCounts = IntArray(list.size)
        val strokeLengths = ArrayList<Int>()
        val quadCounts = IntArray(list.size)
        list.forEachIndexed { i, a ->
            quadCounts[i] = a.quads.size
            for (q in a.quads) quadList += listOf(q.ulX, q.ulY, q.urX, q.urY, q.llX, q.llY, q.lrX, q.lrY)
            strokeCounts[i] = a.strokes.size
            for (s in a.strokes) {
                strokeLengths += s.size
                for (p in s) {
                    pointList += p.x
                    pointList += p.y
                }
            }
        }
        return FlatAnnotations(
            ids = Array(list.size) { list[it].id.value },
            pages = IntArray(list.size) { list[it].page },
            kinds = IntArray(list.size) { list[it].kind.ordinal },
            colors = IntArray(list.size) { list[it].colorArgb },
            opacities = FloatArray(list.size) { list[it].opacity },
            authors = Array(list.size) { list[it].author },
            dates = LongArray(list.size) { list[it].dateMillis ?: NO_DATE },
            bounds = FloatArray(list.size * 4).also { out -> list.forEachIndexed { i, a -> out[i * 4] = a.bounds.left; out[i * 4 + 1] = a.bounds.top; out[i * 4 + 2] = a.bounds.right; out[i * 4 + 3] = a.bounds.bottom } },
            movable = IntArray(list.size) { if (list[it].movable) 1 else 0 },
            quadCounts = quadCounts,
            quads = quadList.toFloatArray(),
            strokeCounts = strokeCounts,
            strokeLengths = strokeLengths.toIntArray(),
            points = pointList.toFloatArray(),
            widths = FloatArray(list.size) { list[it].strokeWidthPt ?: NO_WIDTH },
            objects = IntArray(list.size) { list[it].objectNumber },
            indexes = IntArray(list.size) { list[it].indexOnPage },
            otherKinds = IntArray(list.size) { list[it].otherKind?.ordinal ?: -1 },
            noteTexts = Array(list.size) { list[it].noteText },
        )
    }

    /** The annotations of [flat]; an entry that is cut short or odd is left out (never an exception: the reply came from another process). */
    fun unflatten(flat: FlatAnnotations): List<AnnotationInfo> {
        val n = listOf(flat.ids.size, flat.pages.size, flat.kinds.size, flat.colors.size, flat.opacities.size, flat.authors.size, flat.dates.size, flat.movable.size, flat.quadCounts.size, flat.strokeCounts.size, flat.widths.size, flat.objects.size, flat.indexes.size, flat.bounds.size / 4).min()
        val out = ArrayList<AnnotationInfo>(n)
        var quadAt = 0
        var strokeAt = 0
        var pointAt = 0
        for (i in 0 until n) {
            val kind = AnnotationKind.entries.getOrNull(flat.kinds[i]) ?: AnnotationKind.Other
            val quads = ArrayList<Quad>()
            repeat(flat.quadCounts[i]) {
                val o = quadAt * 8
                if (o + 8 <= flat.quads.size) quads += Quad(flat.quads[o], flat.quads[o + 1], flat.quads[o + 2], flat.quads[o + 3], flat.quads[o + 4], flat.quads[o + 5], flat.quads[o + 6], flat.quads[o + 7])
                quadAt++
            }
            val strokes = ArrayList<List<InkPoint>>()
            repeat(flat.strokeCounts[i]) {
                val length = flat.strokeLengths.getOrElse(strokeAt) { 0 }
                strokeAt++
                val stroke = ArrayList<InkPoint>(length)
                repeat(length) {
                    val o = pointAt * 2
                    if (o + 2 <= flat.points.size) stroke += InkPoint(flat.points[o], flat.points[o + 1])
                    pointAt++
                }
                strokes += stroke
            }
            val id = try {
                AnnotationId(flat.ids[i])
            } catch (_: IllegalArgumentException) {
                continue
            }
            out += AnnotationInfo(
                id = id, page = flat.pages[i], kind = kind, colorArgb = flat.colors[i], opacity = flat.opacities[i], author = flat.authors[i],
                dateMillis = flat.dates[i].takeIf { it != NO_DATE },
                bounds = PageRect(flat.bounds[i * 4], flat.bounds[i * 4 + 1], flat.bounds[i * 4 + 2], flat.bounds[i * 4 + 3]),
                movable = flat.movable[i] != 0, quads = quads, strokes = strokes, strokeWidthPt = flat.widths[i].takeIf { !it.isNaN() },
                objectNumber = flat.objects[i], indexOnPage = flat.indexes[i],
                otherKind = flat.otherKinds.getOrNull(i)?.let { k -> com.tworabbitssoftware.foldmark.core.model.OtherAnnotationKind.entries.getOrNull(k) },
                noteText = flat.noteTexts.getOrNull(i),
            )
        }
        return out
    }

    /** True when the point ([x], [y]) is on [info], within [slop] points: on a quad of a markup, near a stroke of ink, inside the rectangle of anything else. */
    fun hits(info: AnnotationInfo, x: Float, y: Float, slop: Float = TOUCH_SLOP): Boolean = when {
        info.kind.markup != null && info.quads.isNotEmpty() -> info.quads.any { q ->
            val xs = floatArrayOf(q.ulX, q.urX, q.llX, q.lrX)
            val ys = floatArrayOf(q.ulY, q.urY, q.llY, q.lrY)
            x >= xs.min() - slop && x <= xs.max() + slop && y >= ys.min() - slop && y <= ys.max() + slop
        }
        info.kind == AnnotationKind.Ink && info.strokes.isNotEmpty() -> {
            val reach = slop + (info.strokeWidthPt ?: 1f) / 2f
            info.strokes.any { stroke -> nearStroke(stroke, x, y, reach) }
        }
        else -> x >= info.bounds.left - slop && x <= info.bounds.right + slop && y >= info.bounds.top - slop && y <= info.bounds.bottom + slop
    }

    private fun nearStroke(stroke: List<InkPoint>, x: Float, y: Float, reach: Float): Boolean {
        if (stroke.size == 1) return distance(stroke[0].x, stroke[0].y, x, y) <= reach
        for (i in 0 until stroke.size - 1) if (distanceToSegment(x, y, stroke[i], stroke[i + 1]) <= reach) return true
        return false
    }

    private fun distance(ax: Float, ay: Float, bx: Float, by: Float): Float = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))

    private fun distanceToSegment(px: Float, py: Float, a: InkPoint, b: InkPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return distance(px, py, a.x, a.y)
        val t = (((px - a.x) * dx + (py - a.y) * dy) / lengthSquared).coerceIn(0f, 1f)
        return distance(px, py, a.x + t * dx, a.y + t * dy)
    }

    /** [strokes] moved by ([dx], [dy]). */
    fun translated(strokes: List<List<InkPoint>>, dx: Float, dy: Float): List<List<InkPoint>> = strokes.map { s -> s.map { InkPoint(it.x + dx, it.y + dy, it.pressure) } }

    /** [strokes] scaled from the rectangle they fill into [to] (a stroke along a line, with no width or height, keeps that coordinate). */
    fun scaled(strokes: List<List<InkPoint>>, to: PageRect): List<List<InkPoint>> {
        val points = strokes.flatten()
        if (points.isEmpty()) return strokes
        val left = points.minOf { it.x }
        val top = points.minOf { it.y }
        val width = points.maxOf { it.x } - left
        val height = points.maxOf { it.y } - top
        return strokes.map { s ->
            s.map { p ->
                val nx = if (width == 0f) to.left else to.left + (p.x - left) * (to.width / width)
                val ny = if (height == 0f) to.top else to.top + (p.y - top) * (to.height / height)
                InkPoint(nx, ny, p.pressure)
            }
        }
    }

    /** The smallest rectangle round [strokes], or an empty one. */
    fun boundsOf(strokes: List<List<InkPoint>>): PageRect {
        val points = strokes.flatten()
        if (points.isEmpty()) return PageRect(0f, 0f, 0f, 0f)
        return PageRect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
    }
}
