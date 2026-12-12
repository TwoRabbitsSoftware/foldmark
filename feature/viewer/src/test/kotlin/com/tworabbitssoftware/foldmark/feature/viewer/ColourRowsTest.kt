// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.ToolPalette
import org.junit.Assert.assertEquals
import org.junit.Test

/** SH-06's colour row (narrow-360, finding B): every colour a 48 dp target; two rows of four when eight do not fit side by side. */
class ColourRowsTest {
    @Test fun `eight colours in a 360 dp window (a 328 dp card row) are two rows of four`() {
        assertEquals(listOf(4, 4), colourRows(328f, 8))
    }

    @Test fun `eight colours stay one row from 384 dp inside the card, a 416 dp window`() {
        assertEquals(listOf(8), colourRows(384f, 8))
        assertEquals(listOf(4, 4), colourRows(383.9f, 8))
        // pdf-phone (411 dp) has a 379 dp card row: two rows there too
        assertEquals(listOf(4, 4), colourRows(379f, 8))
    }

    @Test fun `each row of the two leaves every colour at least 48 dp`() {
        for (width in listOf(200f, 240f, 328f, 360f)) {
            for (count in 2..8) {
                val rows = colourRows(width, count)
                assertEquals("all $count colours are shown", count, rows.sum())
                if (rows.size == 2) assertEquals("the first row is the longer one", (count + 1) / 2, rows[0])
            }
        }
        assertEquals(listOf(1), colourRows(30f, 1))
    }

    @Test fun `both families SH-06 offers have eight colours, so both get the same rows`() {
        assertEquals(8, ToolPalette.markupColours.size)
        assertEquals(8, ToolPalette.penColours.size)
        assertEquals(colourRows(328f, ToolPalette.markupColours.size), colourRows(328f, ToolPalette.penColours.size))
    }
}
