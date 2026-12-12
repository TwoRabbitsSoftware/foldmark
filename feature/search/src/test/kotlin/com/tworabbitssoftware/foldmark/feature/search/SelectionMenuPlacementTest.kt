// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The card of SH-07 never lies on a handle (the operator's intermittent handle report, APK 30). The window here is 2000 px high, the card 300 px, docked 40 px from the top and 200 px from the bottom. */
class SelectionMenuPlacementTest {
    private fun knob(y: Float) = HandleSpan(y, y)

    private fun place(preferBottom: Boolean, vararg knobs: Float) =
        chooseMenuPlacement(preferBottom, knobs.map { knob(it) }, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)

    /** The card's rows for [p], as it is drawn (the same [menuTopOf] the check uses). */
    private fun cardOf(p: MenuPlacement, paneTop: Int = 0, paneBottom: Int = 2000) = menuTopOf(p, paneTop, paneBottom, 300, 40, 200).let { it..(it + 300) }

    private fun assertClear(p: MenuPlacement, spans: List<HandleSpan>, clearance: Float = 100f, paneTop: Int = 0, paneBottom: Int = 2000) {
        val card = cardOf(p, paneTop, paneBottom)
        for (s in spans) assertTrue("the card $card is clear of the handle ${s.top}..${s.bottom}", s.bottom + clearance <= card.first || s.top - clearance >= card.last)
    }

    @Test fun `with no knob on the screen the card is on the preferred edge`() {
        assertEquals(MenuPlacement.Top, place(false))
        assertEquals(MenuPlacement.Bottom, place(true))
    }

    @Test fun `a knob far from the preferred edge leaves the card there`() {
        assertEquals(MenuPlacement.Top, place(false, 900f, 1200f))
        assertEquals(MenuPlacement.Bottom, place(true, 900f, 1200f))
    }

    @Test fun `a knob under the preferred edge sends the card to the other one`() {
        // the card at the top covers 40 to 340, and 100 px around it: a knob at 300 is under it
        assertEquals(MenuPlacement.Bottom, place(false, 300f, 900f))
        // the card at the bottom covers 1500 to 1800
        assertEquals(MenuPlacement.Top, place(true, 1600f, 900f))
    }

    @Test fun `a knob just outside the clearance does not move the card`() {
        assertEquals(MenuPlacement.Top, place(false, 441f))
        assertEquals(MenuPlacement.Bottom, place(false, 439f))
    }

    @Test fun `when both edges are taken the card goes between the knobs, where it touches none`() {
        val p = place(false, 200f, 1700f)
        assertTrue("$p", p is MenuPlacement.At)
        val top = (p as MenuPlacement.At).topPx
        for (k in listOf(200f, 1700f)) assertTrue("the card ($top to ${top + 300}) is clear of the knob at $k", k < top - 100f || k > top + 300 + 100f)
    }

    @Test fun `a window too short for the card and two knobs keeps the preferred edge`() {
        assertEquals(MenuPlacement.Top, chooseMenuPlacement(false, listOf(knob(100f), knob(400f)), paneTop = 0, paneBottom = 600, cardHeight = 300, topGap = 40, bottomGap = 40, clearance = 100f))
        assertEquals(MenuPlacement.Bottom, chooseMenuPlacement(true, listOf(knob(100f), knob(400f)), paneTop = 0, paneBottom = 600, cardHeight = 300, topGap = 40, bottomGap = 40, clearance = 100f))
    }

    @Test fun `no free place returns the preferred edge, away from the selection, even though the card then lies on a handle`() {
        // spec cycle 58: a page area too short for the card and both handles' clearances (a phone held sideways, a selection from top to bottom): the card stays on the edge away from the selection;
        // scrolling moves the handle out from under it (the card is fixed to the window). The same one placement function as the other cases.
        val spans = listOf(HandleSpan(60f, 160f), HandleSpan(400f, 500f))
        for (preferBottom in listOf(false, true)) {
            val preferred = if (preferBottom) MenuPlacement.Bottom else MenuPlacement.Top
            val p = chooseMenuPlacement(preferBottom, spans, paneTop = 0, paneBottom = 600, cardHeight = 300, topGap = 40, bottomGap = 40, clearance = 100f)
            assertEquals("prefer bottom $preferBottom: no place is free, so the preferred edge", preferred, p)
            val top = menuTopOf(p, 0, 600, 300, 40, 40)
            assertTrue("the card ($top to ${top + 300}) does lie on a handle: that is the decision", spans.any { it.bottom + 100f > top && it.top - 100f < top + 300 })
        }
    }

    @Test fun `an area or a card that is not measured yet keeps the preferred edge`() {
        assertEquals(MenuPlacement.Top, chooseMenuPlacement(false, listOf(knob(100f)), paneTop = 0, paneBottom = 0, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f))
        assertEquals(MenuPlacement.Bottom, chooseMenuPlacement(true, listOf(knob(100f)), paneTop = 0, paneBottom = 2000, cardHeight = 0, topGap = 40, bottomGap = 200, clearance = 100f))
    }

    // MIN-1: the bottom is the same place in the check and in the drawing

    @Test fun `the top is preferred, a knob sits at the top, another in the band above the real bottom place, so the card is not docked to the bottom`() {
        // The bottom place is 1500 to 1800 (2000 - 200 gap - 300 card). The old check put it 64 dp (here 130 px) lower, so a knob at 1430 (clear of 1564 - 100) passed and ended up under the card (1430 > 1500 - 100).
        val spans = listOf(knob(300f), knob(1430f))
        val p = chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        assertNotEquals(MenuPlacement.Bottom, p)
        assertClear(p, spans)
        // the mismatch itself: tested 64 dp (130 px here) lower than drawn, the same knobs let the card dock to the bottom, where it covers the knob at 1430
        assertEquals(MenuPlacement.Bottom, chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 70, clearance = 100f))
    }

    @Test fun `whatever is chosen, the card as it is drawn is clear of every handle`() {
        for (preferBottom in listOf(false, true)) {
            for (a in listOf(100f, 300f, 700f, 1000f, 1430f, 1700f)) {
                for (b in listOf(150f, 500f, 1200f, 1550f, 1900f)) {
                    val spans = listOf(knob(a), knob(b))
                    val p = chooseMenuPlacement(preferBottom, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
                    val card = cardOf(p)
                    // a window that has room: when the card cannot be clear of both (nothing fits) the preferred edge is kept
                    val fits = (0..1700).any { y -> spans.none { it.bottom + 100f > y && it.top - 100f < y + 300 } && y >= 40 && y <= 1500 }
                    if (fits) for (s in spans) assertTrue("prefer bottom $preferBottom, handles $a and $b: the card $card lies on the handle at ${s.top}", s.bottom + 100f <= card.first || s.top - 100f >= card.last)
                }
            }
        }
    }

    @Test fun `the top gap holds the status bar where the area reaches under it, so a knob just under the real top card sends the card away`() {
        // a window whose bars are off while reading: the area reaches under a 100 px status bar, so the card docked at the top starts at 100 + 40, not 40, and covers 140 to 440
        val spans = listOf(knob(500f))
        val old = chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        val real = chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 140, bottomGap = 200, clearance = 100f)
        assertEquals("with the status bar left out the check thinks the top is free", MenuPlacement.Top, old)
        assertNotEquals("with the status bar in the gap the knob at 500 is under the card's clearance (140 to 440 + 100)", MenuPlacement.Top, real)
        assertClear(real, spans)
    }

    // MIN-2: the whole handle (the stem of a tall line) is kept clear of, not only the knob

    @Test fun `a tall line keeps the card clear of the stem above the knob`() {
        // a title: the line's top is at 350, the knob at 900 (a 550 px stem); the card at the top (40 to 340) is far from the knob alone, but the stem begins 10 px under the card: a touch there is the handle's
        val title = HandleSpan(top = 350f, bottom = 900f)
        val p = chooseMenuPlacement(false, listOf(title), paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        assertEquals("the knob alone leaves the card at the top", MenuPlacement.Top, chooseMenuPlacement(false, listOf(knob(900f)), paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f))
        assertNotEquals(MenuPlacement.Top, p)
        assertClear(p, listOf(title))
    }

    @Test fun `a stem that reaches into the preferred place sends the card to the other edge`() {
        // the knob is at 600 (far from the top card, 40 to 340 + 100), the stem starts at 300: a touch on the stem at 320 is the handle's
        val zoomed = HandleSpan(top = 300f, bottom = 600f)
        val p = chooseMenuPlacement(false, listOf(zoomed), paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        assertEquals(MenuPlacement.Bottom, p)
    }

    @Test fun `a card between two tall handles is clear of both whole handles`() {
        val spans = listOf(HandleSpan(100f, 400f), HandleSpan(1500f, 1800f))
        val p = chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        assertTrue("$p", p is MenuPlacement.At)
        assertClear(p, spans)
    }

    // MIN-3: the card stays in the page pane of a half-open fold

    @Test fun `tabletop, the page pane is the top half, so the card stays inside it and never docks to the bottom of the screen`() {
        // a 2000 px window with the hinge from 1000 to 1100: the page pane is 0 to 1000 (the larger side is the start when they are equal)
        val spans = listOf(knob(150f), knob(800f))
        val p = chooseMenuPlacement(false, spans, paneTop = 0, paneBottom = 1000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        val card = cardOf(p, 0, 1000)
        assertTrue("the card $card lies in the pane 0 to 1000 ($p)", card.first >= 0 && card.last <= 1000)
        assertClear(p, spans, paneTop = 0, paneBottom = 1000)
    }

    @Test fun `tabletop with the page pane at the bottom, so the card stays below the hinge and the middle of the window is never offered`() {
        // the hinge is 600 to 700 of 2000: the page pane is 700 to 2000; both of its edges are taken by a handle: a place between them, inside the pane
        val spans = listOf(knob(800f), knob(1750f))
        val p = chooseMenuPlacement(false, spans, paneTop = 700, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        val card = cardOf(p, 700, 2000)
        assertTrue("the card $card lies below the hinge (700) and above the end of the window ($p)", card.first >= 700 && card.last <= 2000)
        assertClear(p, spans, paneTop = 700, paneBottom = 2000)
    }

    @Test fun `tabletop, a pane too short for the card and both handles keeps the preferred edge of the pane, never the hinge`() {
        val p = chooseMenuPlacement(false, listOf(knob(100f), knob(450f)), paneTop = 0, paneBottom = 600, cardHeight = 300, topGap = 40, bottomGap = 40, clearance = 100f)
        assertEquals(MenuPlacement.Top, p)
    }

    @Test fun `book posture, the card does not depend on the width, so the vertical places are those of the whole height`() {
        // a vertical hinge splits the width only: the pane is the whole height (the caller keeps the card inside the pane's width)
        val p = chooseMenuPlacement(true, listOf(knob(1600f), knob(900f)), paneTop = 0, paneBottom = 2000, cardHeight = 300, topGap = 40, bottomGap = 200, clearance = 100f)
        assertEquals(MenuPlacement.Top, p)
    }

    // ---------------------------------------------------------------- a short page strip: the search bar above, the results bar and the keyboard below (the Galaxy S9, 2026-12-07)

    /** The strip of a 360 x 760 dp phone with the search open and the keyboard up, in its pixels: 1090 high; the card 576; 420 kept under it when docked at the bottom (the page pill and the results bar), 228 of them really taken. */
    private fun strip(handle: HandleSpan, preferBottom: Boolean = true, compactHeight: Int = 192) = chooseMenuPlacement(
        preferBottom, listOf(handle, handle), paneTop = 0, paneBottom = 1090, cardHeight = 576, topGap = 24, bottomGap = 420, clearance = 132f, lastBottomGap = 228, compactHeight = compactHeight,
    )

    @Test fun `a word near the top of the short strip - the card goes under it, into the room kept for the page pill`() {
        // the word's handle is 45 to 107: both docked places lie on it (24 to 600, 94 to 670), and a place between them does too; the first free one, 240, is under the docked bottom (94)
        val p = strip(HandleSpan(45f, 107f))
        assertEquals(MenuPlacement.At(240), p)
        // it stays above the results bar (1090 - 228)
        assertTrue(240 + 576 <= 1090 - 228)
        // without that room (as before) the card was docked on the handle
        assertEquals(MenuPlacement.Bottom, chooseMenuPlacement(true, listOf(HandleSpan(45f, 107f)), paneTop = 0, paneBottom = 1090, cardHeight = 576, topGap = 24, bottomGap = 420, clearance = 132f))
    }

    @Test fun `a word in the middle of the short strip - the whole card fits nowhere, so it is cut to the room under the word and clear of it`() {
        val word = HandleSpan(300f, 362f)
        val p = strip(word)
        // above: 300 - 132 - 1 - 24 = 143; below: 862 - (362 + 132 + 1) = 367
        assertEquals(MenuPlacement.Compact(495, 367), p)
        assertTrue("clear of the handle", 495 >= word.bottom + 132f && 495 + 367 <= 1090 - 228)
    }

    @Test fun `a word low in the short strip - the cut card goes above it`() {
        val p = strip(HandleSpan(560f, 622f))
        assertEquals(MenuPlacement.Compact(24, 403), p) // above: 560 - 132 - 1 - 24 = 403; below: 862 - 755 = 107, less than a row
    }

    @Test fun `where not even one row fits above or below, the card stays on the preferred edge as the spec says, and a card that may not be cut stays there too`() {
        // a selection from near the top to near the bottom: no room either side
        val long = listOf(HandleSpan(60f, 122f), HandleSpan(780f, 842f))
        assertEquals(MenuPlacement.Bottom, chooseMenuPlacement(true, long, paneTop = 0, paneBottom = 900, cardHeight = 576, topGap = 24, bottomGap = 192, clearance = 132f, lastBottomGap = 24, compactHeight = 192))
        assertEquals(MenuPlacement.Bottom, strip(HandleSpan(300f, 362f), compactHeight = 0))
    }}
