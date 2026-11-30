// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ModelTest {
    @Test fun `a blank document id is refused`() {
        assertThrows(IllegalArgumentException::class.java) { DocumentId(" ") }
    }

    @Test fun `page size rejects zero, negative and not-a-number sides`() {
        assertThrows(IllegalArgumentException::class.java) { PageSize(0f, 10f) }
        assertThrows(IllegalArgumentException::class.java) { PageSize(10f, -1f) }
        assertThrows(IllegalArgumentException::class.java) { PageSize(Float.NaN, 10f) }
        assertThrows(IllegalArgumentException::class.java) { PageSize(10f, Float.POSITIVE_INFINITY) }
    }

    @Test fun `aspect is height over width`() {
        assertEquals(1.4142f, PageSize(595.28f, 841.89f).aspect, 0.0005f)
    }

    @Test fun `place keeps the values it is given`() {
        val p = Place(page = 36, centerX = 0.25f, centerY = 0.75f, zoom = 2.5f)
        assertEquals(36, p.page)
        assertEquals(0.25f, p.centerX, 0f)
        assertEquals(0.75f, p.centerY, 0f)
        assertEquals(2.5f, p.zoom, 0f)
    }

    @Test fun `place refuses out of range values`() {
        assertThrows(IllegalArgumentException::class.java) { Place(-1, 0.5f, 0.5f, 1f) }
        assertThrows(IllegalArgumentException::class.java) { Place(0, 1.5f, 0.5f, 1f) }
        assertThrows(IllegalArgumentException::class.java) { Place(0, 0.5f, -0.1f, 1f) }
        assertThrows(IllegalArgumentException::class.java) { Place(0, 0.5f, 0.5f, 0f) }
    }

    @Test fun `clamped never throws and repairs bad numbers from disk`() {
        val p = Place.clamped(page = -5, centerX = 7f, centerY = Float.NaN, zoom = Float.NaN)
        assertEquals(Place(0, 1f, 0f, 1f), p)
    }

    @Test fun `start is the top of page one at fit width`() {
        assertEquals(Place(0, 0.5f, 0f, 1f), Place.START)
    }
}
