// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The shape that covers a run of letters of one line: **a rectangle along the line** (the operator's report on APK 27, 2026-11-21: a line that starts with a bullet was drawn as a slanted band).
 *
 * A letter's four corners are those of its font's box at its size, and a small glyph (a bullet, a superscript) has a box that is shorter and sits at another height than its neighbours'. The old shape
 * took the left corners of the first letter and the right corners of the last one, so when the two differed the four corners were a trapezoid, and a highlight made from it would have been saved in the
 * file with that shape. Now the **start and end are the first letter's left edge and the last letter's right edge, and the top and the bottom are the highest top and the lowest bottom of every letter of
 * the run**, measured along the line's own direction (taken from the letters' corners, which turn with the text), so a rotated or vertical line gets a rectangle that follows it, not one of the page's axes.
 *
 * The corners come back in the order of a [Glyph] (upper-left, upper-right, lower-left, lower-right: x, y each). "Upper" is the letters' own up, "left" the start of the run.
 */
internal object LineQuad {
    fun of(glyphs: List<Glyph>, from: Int, to: Int): FloatArray {
        val first = glyphs[from].corners
        val last = glyphs[to].corners
        val direction = directionOf(glyphs, from, to) ?: return floatArrayOf(first[0], first[1], last[2], last[3], first[4], first[5], last[6], last[7]) // letters with no size at all: as before
        val (dx, dy) = direction // along the line, from its start to its end
        // up: perpendicular to the line, on the side where the letters' tops are (from the lower-left corner to the upper-left one of the first letter that has a size)
        var nx = -dy
        var ny = dx
        val up = upOf(glyphs, from, to)
        if (up != null && nx * up.first + ny * up.second < 0f) {
            nx = -nx
            ny = -ny
        }
        var start = Float.MAX_VALUE
        var end = -Float.MAX_VALUE
        var top = -Float.MAX_VALUE
        var bottom = Float.MAX_VALUE
        for (g in from..to) {
            val c = glyphs[g].corners
            if (!hasSize(c)) continue // a letter with no box (a space the engine gave no shape) says nothing about the line's height
            for (k in 0 until 4) {
                val x = c[2 * k]
                val y = c[2 * k + 1]
                val along = x * dx + y * dy
                val across = x * nx + y * ny
                if (g == from) start = minOf(start, along)
                if (g == to) end = maxOf(end, along)
                top = maxOf(top, across)
                bottom = minOf(bottom, across)
            }
        }
        // the edges of the run: the first letter's left edge and the last letter's right edge; when those letters have no box, the run's own extent
        if (start == Float.MAX_VALUE || end == -Float.MAX_VALUE) {
            for (g in from..to) {
                val c = glyphs[g].corners
                if (!hasSize(c)) continue
                for (k in 0 until 4) {
                    val along = c[2 * k] * dx + c[2 * k + 1] * dy
                    start = minOf(start, along)
                    end = maxOf(end, along)
                }
            }
        }
        fun x(along: Float, across: Float) = along * dx + across * nx
        fun y(along: Float, across: Float) = along * dy + across * ny
        return floatArrayOf(
            x(start, top), y(start, top), // upper-left
            x(end, top), y(end, top), // upper-right
            x(start, bottom), y(start, bottom), // lower-left
            x(end, bottom), y(end, bottom), // lower-right
        )
    }

    /** The unit vector along the letters (from the upper-left to the upper-right corner), of the first letter of the run that has a size, or null when none has. */
    private fun directionOf(glyphs: List<Glyph>, from: Int, to: Int): Pair<Float, Float>? {
        for (g in from..to) {
            val c = glyphs[g].corners
            val x = c[2] - c[0]
            val y = c[3] - c[1]
            val length = sqrt(x * x + y * y)
            if (length > MIN_SIZE) return (x / length) to (y / length)
        }
        // no letter has a width (a run of letters the engine gave only a height): the direction along the lower edge, then the line from the first to the last letter
        for (g in from..to) {
            val c = glyphs[g].corners
            val x = c[6] - c[4]
            val y = c[7] - c[5]
            val length = sqrt(x * x + y * y)
            if (length > MIN_SIZE) return (x / length) to (y / length)
        }
        return null
    }

    private fun upOf(glyphs: List<Glyph>, from: Int, to: Int): Pair<Float, Float>? {
        for (g in from..to) {
            val c = glyphs[g].corners
            val x = c[0] - c[4]
            val y = c[1] - c[5]
            if (sqrt(x * x + y * y) > MIN_SIZE) return x to y
        }
        return null
    }

    /** A letter has a box when its corners are not all on one point. */
    private fun hasSize(c: FloatArray): Boolean {
        for (k in 1 until 4) if (abs(c[2 * k] - c[0]) > MIN_SIZE || abs(c[2 * k + 1] - c[1]) > MIN_SIZE) return true
        return false
    }

    private const val MIN_SIZE = 0.001f
}
