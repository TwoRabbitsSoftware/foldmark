// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TileGridTest {
    @Test fun `a page that fits one tile is one cell`() {
        assertEquals(listOf(TileCell(0, 0, 0, 0, 300, 400)), TileGrid.cells(300, 400))
    }

    @Test fun `a phone wide page is cut into 512 pixel tiles with smaller last row and column`() {
        val cells = TileGrid.cells(1080, 1527)
        assertEquals(3 * 3, cells.size)
        assertEquals(TileCell(0, 0, 0, 0, 512, 512), cells.first())
        assertEquals(TileCell(2, 2, 1024, 1024, 56, 503), cells.last())
    }

    @Test fun `the cells cover the page exactly once`() {
        val w = 1234
        val h = 1777
        val covered = TileGrid.cells(w, h).sumOf { it.width.toLong() * it.height }
        assertEquals(w.toLong() * h, covered)
    }

    @Test fun `no tile is larger than the engine accepts`() {
        assertTrue(TileGrid.cells(5000, 7000).all { it.width <= 512 && it.height <= 512 })
    }

    @Test fun `an empty page is refused`() {
        assertThrows(IllegalArgumentException::class.java) { TileGrid.cells(0, 100) }
    }
}

class PageMathTest {
    private val a4 = PageSize(595.28f, 841.89f)

    @Test fun `fit width height keeps the page shape`() {
        assertEquals(1527, PageMath.heightPx(1080, a4))
    }

    @Test fun `scale is pixels per point`() {
        assertEquals(1080f / 595.28f, PageMath.scale(1080, a4), 0.0001f)
    }

    @Test fun `a very wide page still has at least one pixel of height`() {
        assertEquals(1, PageMath.heightPx(10, PageSize(10000f, 1f)))
    }

    @Test fun `placeAt turns a pixel offset into a fraction of the page`() {
        val p = PageMath.placeAt(page = 4, centerOffsetPx = 500f, pageHeightPx = 2000)
        assertEquals(Place(4, 0.5f, 0.25f, 1f), p)
    }

    @Test fun `placeAt brings an offset outside the page back into range`() {
        assertEquals(0f, PageMath.placeAt(0, -50f, 1000).centerY, 0f)
        assertEquals(1f, PageMath.placeAt(0, 5000f, 1000).centerY, 0f)
    }

    @Test fun `scrolling to a place and reading it back gives the same place`() {
        val windowHeight = 2000
        val pageHeight = 1527
        val place = Place(page = 36, centerX = 0.5f, centerY = 0.75f, zoom = 1f)
        val scrollOffset = PageMath.scrollOffsetPx(place, pageHeight, windowHeight)
        // the window centre is windowHeight / 2 below the window top; the page top is scrollOffset above the window top
        val centreInsidePage = scrollOffset + windowHeight / 2f
        val back = PageMath.placeAt(place.page, centreInsidePage, pageHeight)
        assertEquals(place.page, back.page)
        // the scroll offset is a whole number of pixels, so the fraction is right to within one pixel of the page height
        assertEquals(place.centerY, back.centerY, 1f / pageHeight)
    }
}

class BudgetedLruTest {
    private fun lru(max: Long, evicted: MutableList<String> = mutableListOf()) =
        BudgetedLru<String, Int>(max, { it.toLong() }, { key, _ -> evicted += key })

    @Test fun `entries are kept while under budget`() {
        val c = lru(100)
        c.put("a", 40)
        c.put("b", 40)
        assertEquals(80, c.bytes)
        assertTrue("a" in c && "b" in c)
    }

    @Test fun `the least recently used entry is evicted first`() {
        val evicted = mutableListOf<String>()
        val c = lru(100, evicted)
        c.put("a", 40)
        c.put("b", 40)
        c["a"] // a is used again, so b is older
        c.put("c", 40)
        assertEquals(listOf("b"), evicted)
        assertTrue("a" in c && "c" in c && "b" !in c)
        assertEquals(80, c.bytes)
    }

    @Test fun `an entry that is on screen is never evicted`() {
        val evicted = mutableListOf<String>()
        val c = lru(100, evicted)
        c.put("a", 60)
        c.put("b", 60, keep = setOf("a", "b"))
        assertTrue(evicted.isEmpty())
        assertEquals(120, c.bytes)
        assertEquals("over budget is counted, not hidden", 1, c.overBudgetCount)
    }

    @Test fun `once nothing is on screen the store comes back under budget`() {
        val c = lru(100)
        c.put("a", 60)
        c.put("b", 60, keep = setOf("a", "b"))
        c.trim(keep = setOf("b"))
        assertEquals(60, c.bytes)
        assertFalse("a" in c)
    }

    @Test fun `replacing an entry updates the size and releases the old value`() {
        val evicted = mutableListOf<String>()
        val c = lru(100, evicted)
        c.put("a", 30)
        c.put("a", 50)
        assertEquals(50, c.bytes)
        assertEquals(listOf("a"), evicted)
    }

    @Test fun `clear releases everything`() {
        val evicted = mutableListOf<String>()
        val c = lru(100, evicted)
        c.put("a", 10)
        c.put("b", 10)
        c.clear()
        assertEquals(0, c.bytes)
        assertEquals(0, c.size)
        assertEquals(setOf("a", "b"), evicted.toSet())
    }

    @Test fun `a zero budget is refused`() {
        assertThrows(IllegalArgumentException::class.java) { lru(0) }
        assertThrows(IllegalArgumentException::class.java) { lru(10).maxBytes = 0 }
    }
}

class PictureCacheBudgetTest {
    @Test fun `the budget is four screens of ARGB 8888`() {
        // 1080 x 2400 screen: 4 x 1080 x 2400 x 4 bytes = 41,472,000
        assertEquals(41_472_000L, PictureCache.budgetBytes(1080, 2400))
    }

    @Test fun `the budget never passes 128 MB`() {
        assertEquals(128L * 1024 * 1024, PictureCache.budgetBytes(4000, 6000))
    }

    @Test fun `a tiny window still has a positive budget`() {
        assertTrue(PictureCache.budgetBytes(1, 1) > 0)
    }
}

/** The cache never shows a picture of another document or revision. */
class TileKeyRevisionTest {
    @Test fun `the same tile of two revisions is two different keys`() {
        assertTrue(TileKey(1, 0, 1080, 0, 0) != TileKey(2, 0, 1080, 0, 0))
        assertEquals(TileKey(3, 4, TileKey.PREVIEW, 0, 0), TileKey(3, 4, TileKey.PREVIEW, 0, 0))
    }

    @Test fun `removing the tiles of other revisions keeps the current ones and counts the bytes right`() {
        val evicted = mutableListOf<TileKey>()
        val store = BudgetedLru<TileKey, Int>(1_000, { it.toLong() }, { key, _ -> evicted += key })
        store.put(TileKey(1, 0, 100, 0, 0), 100)
        store.put(TileKey(1, 1, 100, 0, 0), 100)
        store.put(TileKey(2, 0, 100, 0, 0), 100)
        store.removeWhere { it.revision != 2 }
        assertEquals(1, store.size)
        assertEquals(100L, store.bytes)
        assertEquals(2, evicted.size)
        assertTrue(TileKey(2, 0, 100, 0, 0) in store)
        assertFalse(TileKey(1, 0, 100, 0, 0) in store)
    }
}
