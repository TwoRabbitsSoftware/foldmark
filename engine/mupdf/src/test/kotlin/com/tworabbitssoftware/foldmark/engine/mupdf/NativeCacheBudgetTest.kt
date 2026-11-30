// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeCacheBudgetTest {
    @Test fun `the default cap is near 100 MB and shrinks to 40 percent`() {
        val b = NativeCacheBudget()
        assertEquals(100L * 1024 * 1024, b.capBytes)
        assertEquals(40, b.shrinkToPercent)
    }

    @Test fun `native memory at or below the cap does nothing`() {
        val b = NativeCacheBudget(capBytes = 1000)
        assertFalse(b.shouldShrink(0))
        assertFalse(b.shouldShrink(999))
        assertFalse(b.shouldShrink(1000))
    }

    @Test fun `native memory above the cap asks MuPDF to shrink`() {
        assertTrue(NativeCacheBudget(capBytes = 1000).shouldShrink(1001))
    }

    @Test fun `a nonsense budget is refused`() {
        assertThrows(IllegalArgumentException::class.java) { NativeCacheBudget(capBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { NativeCacheBudget(shrinkToPercent = 0) }
        assertThrows(IllegalArgumentException::class.java) { NativeCacheBudget(shrinkToPercent = 100) }
    }
}
