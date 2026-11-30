// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.engine.mupdf

import com.artifex.mupdf.fitz.Outline

/** One link as the engine read it, with no MuPDF object in it, so the mapping below is tested without the native library. */
internal class RawLink(val left: Float, val top: Float, val right: Float, val bottom: Float, val uri: String?, val external: Boolean, val pageOf: () -> Int?)

/** The outline flattened for the engine boundary: three arrays of the same length. */
internal class FlatOutline(val depths: IntArray, val titles: Array<String>, val pages: IntArray, val truncated: Boolean = false)

/** The links of a page flattened for the engine boundary: [bounds] has four floats per link; [pages] and [uris] one entry per link. */
internal class FlatLinks(val bounds: FloatArray, val pages: IntArray, val uris: Array<String?>)

/**
 * The outline and the links, from what MuPDF returned to what crosses the process boundary. **Every list is null-safe** (technical-approach section 2, A1:
 * `getLinks()` returns null, not an empty list, and the outline can be null as well), and **bounded**: a damaged or hostile file with a huge outline must not
 * overflow the binder's transaction limit (about 1 MB) and take the call down. **The caps are in bytes as well as counts**: 5,000 entries of 300 letters are 3 MB in a
 * parcel (letters are 2 bytes each), and a link address had no cap at all; a reply over the limit fails and the caller sees what looks like a dead engine
 * (WO-6 round 2, rq-7b6b812bd8a4). So the titles of an outline stop at [MAX_OUTLINE_BYTES] (the list then says it was cut short), an address is cut to
 * [MAX_URI] letters (a longer one is not an address anyone could use: it is reported as one the app does not open), and the addresses of a page stop at
 * [MAX_LINK_BYTES] together (**an internal link's destination counts toward it too**: see [links]).
 *
 * **The budgets are 128 KB each, not 256 KB** (WO-28 follow-up F-1): a reply of the old size, with the arrays that go with the titles, was about 300 KB, and the shared binder buffer (about 1 MB for every call in
 * flight in the app) did not always have room for a second one while the first was not yet given back: `BinderBudgetInstrumentedTest` saw the second call of a worst-case outline fail one time in four
 * (`FAILED BINDER TRANSACTION`, the guard answering with an empty list). A reply of about 170 KB leaves the room, for the outline and for the links alike (a page's links have the same arrays beside their addresses).
 */
internal object ContentsMapping {
    const val MAX_ENTRIES = 5_000
    const val MAX_DEPTH = 32
    const val MAX_TITLE = 300
    const val MAX_LINKS = 2_000

    /** The titles of one outline together, in bytes of a parcel (2 per letter). 1,000 titles of 60 letters (120 KB) fit; 5,000 of 300 do not (about 220 of them are kept, and the list says it was cut short). */
    const val MAX_OUTLINE_BYTES = 128 * 1024

    /** The longest link address kept (the practical limit of a URL); a longer one becomes [ADDRESS_TOO_LONG]. */
    const val MAX_URI = 2_048

    /**
     * The addresses of the links of one page together, in bytes of a parcel (2 per letter). **It is shared by the addresses of the links that go outside the document and the destinations of the links that go inside it**
     * (WO-28 follow-up F-3): the addresses come first (a link that does not get its address is lost), and the destinations share what is left. A link that loses its destination still works: it lands at its page, by its
     * share, when a re-layout has moved the pages (F-98, cycle 66).
     */
    const val MAX_LINK_BYTES = 128 * 1024

    /** What a link with a too long address says it is: a scheme nobody opens, so a tap on it shows "This link type is not supported for your safety". */
    const val ADDRESS_TOO_LONG = "x-foldmark-address-too-long:"

    /**
     * True for an address outside the document: it starts with a scheme (`https:`, `mailto:`, `tel:`, `file:`...). MuPDF's own internal addresses start with `#`
     * (`#page=12`). Written here, and not taken from `Link.isExternal`, so this file needs no native library to be tested.
     */
    fun isExternal(uri: String): Boolean {
        val text = uri.trim()
        if (text.startsWith("#")) return false
        val colon = text.indexOf(':')
        return colon > 0 && text[0].isLetter() && text.substring(0, colon).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
    }

    /** [roots] flattened in reading order. [pageOf] gives the page (from 0) of one entry, or null when it goes nowhere inside the document; it may throw, which counts as null. */
    fun outline(roots: Array<Outline>?, pageOf: (Outline) -> Int?): FlatOutline {
        val depths = ArrayList<Int>()
        val titles = ArrayList<String>()
        val pages = ArrayList<Int>()
        var titleBytes = 0L
        var truncated = false
        fun walk(level: Array<Outline>?, depth: Int) {
            if (level == null || depth > MAX_DEPTH) return
            for (entry in level) {
                if (truncated) return
                val title = (entry.title ?: "").take(MAX_TITLE)
                if (depths.size >= MAX_ENTRIES || titleBytes + title.length * 2L > MAX_OUTLINE_BYTES) {
                    truncated = true
                    return
                }
                titleBytes += title.length * 2L
                depths += depth
                titles += title
                val address = entry.uri
                pages += if (address != null && isExternal(address)) -1 else runCatching { pageOf(entry) }.getOrNull() ?: -1
                walk(entry.down, depth + 1)
            }
        }
        walk(roots, 0)
        return FlatOutline(depths.toIntArray(), titles.toTypedArray(), pages.toIntArray(), truncated)
    }

    /**
     * [links] flattened; null (what MuPDF returns for a page with no links) gives no links. A link to an address is kept when the address is not blank; an internal
     * link is kept when its page can be found. A rectangle that is not a finite number is dropped, and the corners are put in order. **The addresses and the destinations share [MAX_LINK_BYTES]**: the addresses of the
     * links that go outside the document are counted first, exactly as when no link kept its destination, so a page full of internal links never costs an address its link; the destinations of the internal links take what is left.
     */
    fun links(links: List<RawLink>?): FlatLinks {
        // **A link's page is asked of MuPDF once**: the first pass (what the addresses cost) and the second (what is kept) read the same answer, so a link that answers differently the second time (a damaged file, a
        // document that is laid out again between the two) cannot be counted in one pass and dropped, or kept with another page, in the other (the reviewer's NIT-1, rq-7b369b62176e)
        val answers = java.util.IdentityHashMap<RawLink, Int?>()
        fun pageOf(link: RawLink): Int? = if (answers.containsKey(link)) answers[link] else runCatching { link.pageOf() }.getOrNull().also { answers[link] = it }
        val kept = ArrayList<RawLink>()
        val pages = ArrayList<Int>()
        val addresses = ArrayList<String?>()
        // the addresses first: what they will cost is worked out before the destinations are given anything
        var addressTotal = 0L
        run {
            var seen = 0
            for (link in links ?: emptyList()) {
                if (seen >= MAX_LINKS) break
                if (!(link.left.isFinite() && link.top.isFinite() && link.right.isFinite() && link.bottom.isFinite())) continue
                if (link.external) {
                    if (link.uri.isNullOrBlank()) continue
                    val cost = (if (link.uri.length > MAX_URI) ADDRESS_TOO_LONG else link.uri).length * 2L
                    if (addressTotal + cost > MAX_LINK_BYTES) break
                    addressTotal += cost
                    seen++
                } else if (pageOf(link) != null) {
                    seen++
                }
            }
        }
        var uriBytes = 0L
        var destinationBytes = 0L
        val destinationRoom = MAX_LINK_BYTES - addressTotal
        for (link in links ?: emptyList()) {
            if (kept.size >= MAX_LINKS) break
            if (!(link.left.isFinite() && link.top.isFinite() && link.right.isFinite() && link.bottom.isFinite())) continue
            if (link.external) {
                if (link.uri.isNullOrBlank()) continue
                // an address longer than any URL in use is not passed on: the link stays (a tap says it is not supported), the address does not
                val address = if (link.uri.length > MAX_URI) ADDRESS_TOO_LONG else link.uri
                if (uriBytes + address.length * 2L > MAX_LINK_BYTES) break
                uriBytes += address.length * 2L
                kept += link
                pages += -1
                addresses += address
            } else {
                val page = pageOf(link) ?: continue
                kept += link
                pages += page
                // the link's own destination ("ch3.xhtml#target") is kept so a re-layout can find its page again; one that is too long, or over the budget, is not kept (the link then lands by its share)
                val destination = link.uri?.takeIf { it.isNotBlank() && it.length <= MAX_URI && destinationBytes + it.length * 2L <= destinationRoom }
                if (destination != null) destinationBytes += destination.length * 2L
                addresses += destination
            }
        }
        val bounds = FloatArray(kept.size * 4)
        kept.forEachIndexed { i, l ->
            bounds[i * 4] = minOf(l.left, l.right)
            bounds[i * 4 + 1] = minOf(l.top, l.bottom)
            bounds[i * 4 + 2] = maxOf(l.left, l.right)
            bounds[i * 4 + 3] = maxOf(l.top, l.bottom)
        }
        return FlatLinks(bounds, pages.toIntArray(), addresses.toTypedArray())
    }
}
