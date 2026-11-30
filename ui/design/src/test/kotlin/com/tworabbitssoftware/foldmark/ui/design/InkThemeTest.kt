// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val l1 = maxOf(a.luminance(), b.luminance())
        val l2 = minOf(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    @Test fun `the dark outline is the round 3 value`() {
        assertEquals(Color(0xFF7E8592), InkTheme.dark.outline)
    }

    @Test fun `outlines are seen at 3 to 1 on the bar in both modes`() {
        assertTrue(contrast(InkTheme.light.outline, InkTheme.light.bar) >= 3f)
        assertTrue(contrast(InkTheme.dark.outline, InkTheme.dark.bar) >= 3f)
    }

    @Test fun `text is read at 4 point 5 to 1 on the bar and on the window background`() {
        for (c in listOf(InkTheme.light, InkTheme.dark)) {
            assertTrue(contrast(c.text, c.bar) >= 4.5f)
            assertTrue(contrast(c.text, c.bg) >= 4.5f)
            assertTrue(contrast(c.muted, c.bar) >= 4.5f)
        }
    }

    @Test fun `text on the accent is read at 4 point 5 to 1`() {
        assertTrue(contrast(InkTheme.light.onAccent, InkTheme.light.accent) >= 4.5f)
        assertTrue(contrast(InkTheme.dark.onAccent, InkTheme.dark.accent) >= 4.5f)
    }
}
