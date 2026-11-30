// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WO-8 M2e: the window class of each size in 06's tables (computed in dp, never guessed: lesson process/window-class-examples-compute-dp), and what the rules make of it.
 * The sizes are the team's emulators and the operator's Honor Magic V5 (ESTIMATE until P13).
 */
class WindowClassesTest {
    private fun of(w: Float, h: Float) = WindowClasses.of(w, h)

    private fun assertClass(label: String, w: Float, h: Float, width: WidthClass, height: HeightClass) {
        val c = of(w, h)
        assertEquals("$label width ($c)", width, c.width)
        assertEquals("$label height ($c)", height, c.height)
    }

    // ---- the lines

    @Test fun `the width lines are 600 and 840 dp, and 1200 dp and up stay Expanded`() {
        assertEquals(WidthClass.Compact, of(599.9f, 800f).width)
        assertEquals(WidthClass.Medium, of(600f, 800f).width)
        assertEquals(WidthClass.Medium, of(839.9f, 800f).width)
        assertEquals(WidthClass.Expanded, of(840f, 800f).width)
        assertEquals("Large is Expanded (OD-10)", WidthClass.Expanded, of(1200f, 800f).width)
        assertEquals("Extra-large is Expanded", WidthClass.Expanded, of(1600f, 800f).width)
    }

    @Test fun `the height lines are 480 and 900 dp`() {
        assertEquals(HeightClass.Compact, of(800f, 479.9f).height)
        assertEquals(HeightClass.Medium, of(800f, 480f).height)
        assertEquals(HeightClass.Medium, of(800f, 899.9f).height)
        assertEquals(HeightClass.Expanded, of(800f, 900f).height)
    }

    // ---- the examples of 06's table, with the team's phones

    @Test fun `pdf-phone is Compact in portrait and Expanded wide with Compact height in landscape`() {
        assertClass("pdf-phone portrait", 411f, 929f, WidthClass.Compact, HeightClass.Expanded)
        assertClass("pdf-phone landscape", 923f, 411f, WidthClass.Expanded, HeightClass.Compact)
    }

    @Test fun `pdf-flip is Compact in portrait and Expanded wide with Compact height in landscape`() {
        assertClass("pdf-flip portrait", 360f, 879f, WidthClass.Compact, HeightClass.Medium)
        assertClass("pdf-flip landscape", 879f, 360f, WidthClass.Expanded, HeightClass.Compact)
    }

    @Test fun `pdf-fold is Compact closed and Expanded wide with Medium height open, just over and just under the lines`() {
        assertClass("pdf-fold closed", 443f, 883f, WidthClass.Compact, HeightClass.Medium)
        assertClass("pdf-fold open", 852f, 883f, WidthClass.Expanded, HeightClass.Medium)
    }

    @Test fun `a 50 50 split screen of the open fold is Compact`() {
        assertClass("split screen", 420f, 883f, WidthClass.Compact, HeightClass.Medium)
    }

    // ---- the Honor Magic V5 (about 863 x 934 dp inner, about 419 x 940 dp outer; the window is a little shorter than the screen)

    @Test fun `the Honor Magic V5 folded is Compact in portrait and Expanded wide with Compact height in landscape`() {
        assertClass("V5 folded portrait", 419f, 940f, WidthClass.Compact, HeightClass.Expanded)
        assertClass("V5 folded portrait, bars taken off", 419f, 890f, WidthClass.Compact, HeightClass.Medium)
        assertClass("V5 folded landscape", 940f, 419f, WidthClass.Expanded, HeightClass.Compact)
    }

    @Test fun `the Honor Magic V5 unfolded is Expanded wide, and Medium wide at a higher logical density, with no cliff between them`() {
        assertClass("V5 unfolded portrait", 863f, 934f, WidthClass.Expanded, HeightClass.Expanded)
        assertClass("V5 unfolded portrait, bars taken off", 863f, 890f, WidthClass.Expanded, HeightClass.Medium)
        assertClass("V5 unfolded landscape", 934f, 863f, WidthClass.Expanded, HeightClass.Medium)
        assertClass("V5 unfolded at 420 dpi", 827f, 890f, WidthClass.Medium, HeightClass.Medium)
        // the layouts do not change behaviour because of a few dp: both ends have the side panel
        assertTrue(of(863f, 890f).sidePanel)
        assertTrue(of(827f, 890f).sidePanel)
        assertTrue(of(839.9f, 883f).sidePanel && of(840f, 883f).sidePanel)
    }

    // ---- the rules

    @Test fun `Contents is a side panel on a Medium or Expanded window that is not of compact height, and a sheet over the page otherwise`() {
        assertTrue(of(852f, 883f).sidePanel)
        assertTrue(of(700f, 900f).sidePanel)
        assertTrue(of(600f, 480f).sidePanel)
        assertFalse("Compact width", of(411f, 900f).sidePanel)
        assertFalse("599 dp", of(599f, 900f).sidePanel)
        assertFalse("compact height, Expanded width: phone landscape", of(923f, 411f).sidePanel)
        assertFalse("479 dp tall", of(900f, 479f).sidePanel)
    }

    @Test fun `the bars are off by default only in a window of compact height`() {
        assertTrue(of(923f, 411f).barsHiddenWhileReading)
        assertTrue(of(300f, 300f).barsHiddenWhileReading)
        assertTrue(of(940f, 419f).barsHiddenWhileReading)
        assertFalse(of(411f, 929f).barsHiddenWhileReading)
        assertFalse(of(852f, 883f).barsHiddenWhileReading)
        assertFalse("480 dp tall is not compact", of(900f, 480f).barsHiddenWhileReading)
    }

    @Test fun `a task that cannot reflow pauses below 280 dp in either direction, and reading works down to 220`() {
        assertTrue("279 wide", of(279f, 800f).pausesTasksThatCannotReflow)
        assertFalse("280 wide", of(280f, 800f).pausesTasksThatCannotReflow)
        assertTrue("279 tall", of(800f, 279f).pausesTasksThatCannotReflow)
        assertFalse("280 tall", of(800f, 280f).pausesTasksThatCannotReflow)
        assertTrue("220 wide, Android's smallest split screen", of(220f, 800f).pausesTasksThatCannotReflow)
        assertTrue("a window of about 300 x 300 dp does not pause", !of(300f, 300f).pausesTasksThatCannotReflow)
        assertEquals(220f, WindowClasses.SMALLEST_READING_DP, 0f)
        assertFalse(of(411f, 929f).pausesTasksThatCannotReflow)
    }
}
