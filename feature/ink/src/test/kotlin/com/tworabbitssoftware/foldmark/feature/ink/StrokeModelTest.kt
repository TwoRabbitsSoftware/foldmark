// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.ink

import com.tworabbitssoftware.foldmark.core.model.InkPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StrokeModelTest {
    @Test fun aPointCloserThanTheSpacingIsDropped() {
        val b = StrokeBuilder(0)
        assertTrue(b.add(10f, 10f, null))
        assertFalse(b.add(10.05f, 10.05f, 0.9f))
        assertTrue(b.add(10.5f, 10f, null))
        assertEquals(2, b.size)
    }

    @Test fun aPressureIsKeptWithItsPointAndClampedToZeroToOne() {
        val b = StrokeBuilder(3)
        b.add(0f, 0f, 1.7f)
        b.add(5f, 0f, -0.2f)
        assertEquals(listOf(1f, 0f), b.points.map { it.pressure })
        assertEquals(3, b.page)
    }

    @Test fun aSingleTapBecomesADotOfTwoEqualPoints() {
        val dot = StrokeFinish.simplified(listOf(InkPoint(4f, 5f)))
        assertEquals(listOf(InkPoint(4f, 5f), InkPoint(4f, 5f)), dot)
        assertTrue(StrokeFinish.simplified(emptyList()).isEmpty())
    }

    @Test fun aStraightLineKeepsOnlyItsEndsAndACurveKeepsItsCorner() {
        val line = (0..100).map { InkPoint(it.toFloat(), 2f * it) }
        assertEquals(listOf(line.first(), line.last()), StrokeFinish.simplified(line))
        val corner = (0..50).map { InkPoint(it.toFloat(), 0f) } + (1..50).map { InkPoint(50f, it.toFloat()) }
        val kept = StrokeFinish.simplified(corner)
        assertEquals(listOf(InkPoint(0f, 0f), InkPoint(50f, 0f), InkPoint(50f, 50f)), kept)
    }

    @Test fun simplifyingStaysWithinTheToleranceOfTheDrawnLine() {
        // a wave, 600 points: every dropped point is within the tolerance of the kept line
        val wave = (0..600).map { InkPoint(it * 0.5f, kotlin.math.sin(it / 20.0).toFloat() * 10f) }
        val kept = StrokeFinish.simplified(wave)
        assertTrue("fewer points: ${kept.size}", kept.size < wave.size)
        for (p in wave) {
            val near = kept.zipWithNext().minOf { (a, b) -> StrokeFinish.distanceToSegment(p, a, b) }
            assertTrue("a point is ${near} from the saved line", near <= StrokeFinish.TOLERANCE_PT + 1e-4f)
        }
    }

    @Test fun aLongStrokeIsCappedAtTheMostPoints() {
        // a noisy line that cannot be simplified at the first tolerance: 20 000 points, the saved stroke fits the cap
        val noisy = (0 until 20_000).map { InkPoint(it * 0.3f, if (it % 2 == 0) 0f else 1f) }
        val kept = StrokeFinish.simplified(noisy)
        assertTrue("kept ${kept.size}", kept.size <= StrokeFinish.MAX_POINTS)
        assertEquals(noisy.first(), kept.first())
        assertEquals(noisy.last(), kept.last())
    }

    @Test fun pressureMakesTheWidthFollowItWithinTheChosenThickness() {
        val thickness = 6f
        fun width(pressure: Float?) = PressureWidth.widthPt(thickness, listOf(InkPoint(0f, 0f, pressure), InkPoint(1f, 0f, pressure)))
        assertEquals(thickness, width(1f), 1e-4f) // full pressure: the chosen thickness is the widest
        assertTrue(width(0.5f) < width(1f))
        assertTrue(width(0.1f) < width(0.5f))
        assertEquals(thickness * PressureWidth.MIN_FACTOR + thickness * (1f - PressureWidth.MIN_FACTOR) * 0.1f, width(0.1f), 1e-4f)
        assertEquals(thickness, width(null), 1e-4f) // no pressure reported: the thickness itself
        assertEquals(thickness, PressureWidth.widthPt(thickness, listOf(InkPoint(0f, 0f, 0.1f)), followsPressure = false), 1e-4f)
    }

    @Test fun theWidthIsTheAverageOfTheReportedPressuresAndNeverBelowTheFloor() {
        val points = listOf(InkPoint(0f, 0f, 0.2f), InkPoint(1f, 0f, null), InkPoint(2f, 0f, 0.8f))
        val mean = 0.5f
        assertEquals(4f * (PressureWidth.MIN_FACTOR + (1f - PressureWidth.MIN_FACTOR) * mean), PressureWidth.widthPt(4f, points), 1e-4f)
        assertEquals(PressureWidth.MIN_WIDTH_PT, PressureWidth.widthPt(0.5f, listOf(InkPoint(0f, 0f, 0f))), 1e-4f)
    }
}
