// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.artifex.mupdf.fitz.Outline
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-6 M2c: the outline and the links, from what MuPDF returns to what crosses the process boundary; above all, null-safe (A1). */
class ContentsMappingTest {
    private fun entry(title: String?, uri: String?, vararg below: Outline) = Outline(title, uri, if (below.isEmpty()) null else arrayOf(*below))

    // ---- the outline

    @Test fun `a null outline is no contents, not a crash`() {
        val flat = ContentsMapping.outline(null) { 0 }
        assertEquals(0, flat.titles.size)
        assertEquals(0, flat.depths.size)
        assertEquals(0, flat.pages.size)
    }

    @Test fun `an empty outline is no contents`() {
        assertEquals(0, ContentsMapping.outline(emptyArray()) { 0 }.titles.size)
    }

    @Test fun `a three-level outline is flattened in reading order with its depths`() {
        val roots = arrayOf(
            entry("1. Parties", "#page=0"),
            entry("4. Rent", "#page=3", entry("Deposit", "#page=3", entry("Amount", "#page=4"))),
            entry("Signatures", "#page=11"),
        )
        val flat = ContentsMapping.outline(roots) { it.uri!!.removePrefix("#page=").toInt() }
        assertArrayEquals(arrayOf("1. Parties", "4. Rent", "Deposit", "Amount", "Signatures"), flat.titles)
        assertArrayEquals(intArrayOf(0, 0, 1, 2, 0), flat.depths)
        assertArrayEquals(intArrayOf(0, 3, 3, 4, 11), flat.pages)
    }

    @Test fun `an entry with no title becomes an empty title and an entry MuPDF cannot place goes nowhere`() {
        val flat = ContentsMapping.outline(arrayOf(entry(null, "#page=1"), entry("Lost", "#nowhere"))) { if (it.title == null) 1 else null }
        assertArrayEquals(arrayOf("", "Lost"), flat.titles)
        assertArrayEquals(intArrayOf(1, -1), flat.pages)
    }

    @Test fun `an entry whose lookup throws goes nowhere and the rest is kept`() {
        val flat = ContentsMapping.outline(arrayOf(entry("Bad", "#page=1"), entry("Good", "#page=2"))) { if (it.title == "Bad") throw IllegalStateException("damaged") else 2 }
        assertArrayEquals(arrayOf("Bad", "Good"), flat.titles)
        assertArrayEquals(intArrayOf(-1, 2), flat.pages)
    }

    @Test fun `an entry that is an address goes nowhere inside the document`() {
        val flat = ContentsMapping.outline(arrayOf(entry("Site", "https://example.org/a"))) { 5 }
        assertArrayEquals(intArrayOf(-1), flat.pages)
    }

    @Test fun `a huge outline is cut at the cap so it fits through the binder`() {
        val roots = Array(ContentsMapping.MAX_ENTRIES + 500) { entry("Entry $it", "#page=0") }
        assertEquals(ContentsMapping.MAX_ENTRIES, ContentsMapping.outline(roots) { 0 }.titles.size)
    }

    @Test fun `a very deep outline is cut at the depth cap and a long title at the title cap`() {
        var deepest = entry("x".repeat(ContentsMapping.MAX_TITLE * 3), "#page=0")
        repeat(ContentsMapping.MAX_DEPTH + 10) { deepest = entry("level", "#page=0", deepest) }
        val flat = ContentsMapping.outline(arrayOf(deepest)) { 0 }
        assertEquals(ContentsMapping.MAX_DEPTH + 1, flat.depths.size)
        assertTrue(flat.titles.all { it.length <= ContentsMapping.MAX_TITLE })
    }

    // ---- the links

    private fun link(l: Float, t: Float, r: Float, b: Float, uri: String?, external: Boolean, page: Int? = null) = RawLink(l, t, r, b, uri, external) { page }

    @Test fun `null links, what MuPDF returns for a page with none, are no links`() {
        val flat = ContentsMapping.links(null)
        assertEquals(0, flat.bounds.size)
        assertEquals(0, flat.pages.size)
        assertEquals(0, flat.uris.size)
    }

    @Test fun `an internal link keeps its page and an address keeps its text`() {
        val flat = ContentsMapping.links(listOf(link(10f, 20f, 110f, 40f, "#page=39", false, 39), link(0f, 100f, 50f, 120f, "https://www.example.com/terms", true)))
        assertArrayEquals(floatArrayOf(10f, 20f, 110f, 40f, 0f, 100f, 50f, 120f), flat.bounds, 0.001f)
        assertArrayEquals(intArrayOf(39, -1), flat.pages)
        assertArrayEquals("an internal link keeps its own destination, so a re-layout can find it again", arrayOf("#page=39", "https://www.example.com/terms"), flat.uris)
    }

    @Test fun `an internal link with no destination or one too long keeps the page and no destination`() {
        val flat = ContentsMapping.links(listOf(link(0f, 0f, 1f, 1f, null, false, 3), link(0f, 0f, 1f, 1f, "  ", false, 4), link(0f, 0f, 1f, 1f, "#" + "x".repeat(ContentsMapping.MAX_URI), false, 5), link(0f, 0f, 1f, 1f, "ch3.xhtml#target", false, 6)))
        assertArrayEquals(intArrayOf(3, 4, 5, 6), flat.pages)
        assertArrayEquals(arrayOf(null, null, null, "ch3.xhtml#target"), flat.uris)
    }

    @Test fun `an internal link MuPDF cannot place and an address that is blank are dropped`() {
        val flat = ContentsMapping.links(listOf(link(0f, 0f, 1f, 1f, "#nowhere", false, null), link(0f, 0f, 1f, 1f, "  ", true), link(0f, 0f, 1f, 1f, null, true), link(5f, 5f, 6f, 6f, "tel:+381", true)))
        assertEquals(1, flat.pages.size)
        assertEquals("tel:+381", flat.uris[0])
    }

    @Test fun `a link whose page lookup throws is dropped, the others stay`() {
        val throwing = RawLink(0f, 0f, 1f, 1f, "#page=1", false) { throw IllegalStateException("damaged") }
        val flat = ContentsMapping.links(listOf(throwing, link(0f, 0f, 1f, 1f, "mailto:a@b.example", true)))
        assertArrayEquals(arrayOf("mailto:a@b.example"), flat.uris)
    }

    @Test fun `a link's page is asked once and the second pass keeps the first pass's answer`() {
        var asked = 0
        // answers 4 the first time and would answer 9 the second time: the page that was counted is the page that is kept
        val changing = RawLink(0f, 0f, 1f, 1f, "#page=5", false) { if (++asked == 1) 4 else 9 }
        var askedLost = 0
        // answers nothing the first time and a page the second: dropped in both passes, never kept with a page the first pass did not see
        val lost = RawLink(0f, 0f, 1f, 1f, "#nowhere", false) { if (++askedLost == 1) null else 2 }
        val flat = ContentsMapping.links(listOf(changing, lost, link(5f, 5f, 6f, 6f, "tel:+381", true)))
        assertEquals(1, asked)
        assertEquals(1, askedLost)
        assertArrayEquals(intArrayOf(4, -1), flat.pages)
    }

    @Test fun `a rectangle that is not a number is dropped and the corners are put in order`() {
        val flat = ContentsMapping.links(listOf(link(Float.NaN, 0f, 1f, 1f, "tel:1", true), link(50f, 60f, 10f, 20f, "tel:2", true)))
        assertEquals(1, flat.pages.size)
        assertArrayEquals(floatArrayOf(10f, 20f, 50f, 60f), flat.bounds, 0.001f)
    }

    @Test fun `a page with thousands of links is cut at the cap`() {
        val many = List(ContentsMapping.MAX_LINKS + 100) { link(0f, 0f, 1f, 1f, "tel:$it", true) }
        assertEquals(ContentsMapping.MAX_LINKS, ContentsMapping.links(many).pages.size)
    }

    // ---- what counts as an address

    @Test fun `MuPDF's own internal addresses start with a hash, everything with a scheme is outside`() {
        assertFalse(ContentsMapping.isExternal("#page=3&zoom=100,0,0"))
        assertFalse(ContentsMapping.isExternal("#chapter"))
        assertTrue(ContentsMapping.isExternal("https://example.org"))
        assertTrue(ContentsMapping.isExternal("mailto:a@b.example"))
        assertTrue(ContentsMapping.isExternal("file:///sdcard/x.pdf"))
        assertFalse(ContentsMapping.isExternal("page3"))
    }

    // ---- bytes, not only counts (WO-6 round 2, rq-7b6b812bd8a4 MAJ-1): the reviewer's three cases

    /** What the reply costs in a parcel: two bytes a letter, the titles and the addresses (the other arrays are small). */
    private fun parcelBytes(flat: FlatOutline) = flat.titles.sumOf { it.length * 2L }

    @Test fun `an outline of 5000 titles of 300 letters is cut at the byte budget, says so, and keeps the first entries whole`() {
        val roots = Array(5_000) { entry("T$it " + "x".repeat(295), "#page=0") }
        val flat = ContentsMapping.outline(roots) { 0 }
        assertTrue("cut short", flat.truncated)
        assertTrue("within the byte budget (${parcelBytes(flat)})", parcelBytes(flat) <= ContentsMapping.MAX_OUTLINE_BYTES)
        assertTrue("and a good part of it is kept (${flat.titles.size} entries: about 128 KB of 600-byte titles)", flat.titles.size in 200..240)
        assertEquals("T0 " + "x".repeat(295), flat.titles[0])
    }

    @Test fun `an outline of 1000 titles of 60 letters fits whole`() {
        val roots = Array(1_000) { entry("T$it " + "x".repeat(55), "#page=0") }
        val flat = ContentsMapping.outline(roots) { 0 }
        assertEquals(1_000, flat.titles.size)
        assertEquals(false, flat.truncated)
    }

    @Test fun `an outline within the counts is not marked cut`() {
        assertEquals(false, ContentsMapping.outline(arrayOf(entry("Part A", "#page=0"))) { 0 }.truncated)
    }

    @Test fun `a link of 600000 letters is kept as a link that is not supported, and its address is not passed on`() {
        val flat = ContentsMapping.links(listOf(link(10f, 10f, 100f, 30f, "https://example.org/" + "a".repeat(600_000), true)))
        assertEquals(1, flat.pages.size)
        assertEquals(ContentsMapping.ADDRESS_TOO_LONG, flat.uris[0])
        assertArrayEquals(floatArrayOf(10f, 10f, 100f, 30f), flat.bounds, 0.001f)
    }

    @Test fun `an address of exactly the longest length is kept and one letter more is not`() {
        val ok = "https://example.org/" + "a".repeat(ContentsMapping.MAX_URI - "https://example.org/".length)
        assertEquals(ok, ContentsMapping.links(listOf(link(0f, 0f, 1f, 1f, ok, true))).uris[0])
        assertEquals(ContentsMapping.ADDRESS_TOO_LONG, ContentsMapping.links(listOf(link(0f, 0f, 1f, 1f, ok + "a", true))).uris[0])
    }

    @Test fun `the addresses of a page together stay within their byte budget`() {
        val many = List(1_000) { link(0f, 0f, 1f, 1f, "https://example.org/" + "a".repeat(2_000), true) }
        val flat = ContentsMapping.links(many)
        assertTrue("within the budget (${flat.uris.sumOf { (it ?: "").length * 2L }})", flat.uris.sumOf { (it ?: "").length * 2L } <= ContentsMapping.MAX_LINK_BYTES)
        assertTrue("and some of them are kept (${flat.uris.size})", flat.uris.size in 25..100)
    }

    @Test fun `the destinations of internal links never cost an address its link`() {
        // 40 internal links with a 2,010-letter destination (4,020 bytes each): 32 of them fill the budget to 2,432 bytes short of its end, which is less than the 4,000 bytes of the address that comes after them
        val inside = List(40) { link(0f, 0f, 1f, 1f, "ch3.xhtml#" + "d".repeat(2_000), false, 3) }
        val outside = link(0f, 0f, 1f, 1f, "https://example.org/" + "a".repeat(1_980), true)
        val flat = ContentsMapping.links(inside + outside)
        assertEquals("the address is kept, as a link, with its address (it was lost when the destinations took the room first)", "https://example.org/" + "a".repeat(1_980), flat.uris.last())
        assertEquals(-1, flat.pages.last())
        assertEquals("nothing is lost: every link is there", 41, flat.pages.size)
        assertTrue("and the whole stays within the budget (${flat.uris.sumOf { (it ?: "").length * 2L }})", flat.uris.sumOf { (it ?: "").length * 2L } <= ContentsMapping.MAX_LINK_BYTES)
        assertTrue("the destinations that did not fit are left out: ${flat.uris.count { it != null }} are kept of 41", flat.uris.count { it != null } in 2..40)
        assertEquals("the first destinations are kept whole", "ch3.xhtml#" + "d".repeat(2_000), flat.uris.first())
    }
}
