// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import java.io.ByteArrayOutputStream

/**
 * Small, valid PDFs for the save tests, written by hand (classic cross-reference table), so the stand-in engine can append a real incremental update and
 * `qpdf --check` stays clean. Sample text uses place names only.
 */
/** One entry of a test PDF's outline: [page] counts from 0 (null: the entry goes nowhere). */
class TestOutline(val title: String, val page: Int?, val children: List<TestOutline> = emptyList())

/**
 * One link on a page of a test PDF, its [rect] as (left, top, right, bottom) in points from the page's top-left corner, the way the app reads it.
 * Give either [uri] (an address, written as the file says it) or [toPage] (an internal link, from 0).
 */
class TestLink(val page: Int, val rect: FloatArray, val uri: String? = null, val toPage: Int? = null) {
    init {
        require(rect.size == 4) { "a rectangle has four numbers" }
        require((uri == null) != (toPage == null)) { "a link has an address or a page, not both" }
    }
}

object TestPdf {
    /**
     * A PDF with [pages] pages. [label] is drawn on every page. [padBytes] adds that many bytes of comment lines before the cross-reference table,
     * so tests can make files of a chosen size. Different [label] or [pages] give different bytes. [mediaBox] is every page's width and height in points (A4 by default).
     */
    fun build(
        label: String = "Čačak Ćuprija Đurđevdan Šabac Žabalj",
        pages: Int = 3,
        padBytes: Int = 0,
        outline: List<TestOutline> = emptyList(),
        links: List<TestLink> = emptyList(),
        mediaBox: Pair<Int, Int> = 595 to 842,
    ): ByteArray {
        require(pages >= 1)
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun write(text: String) = out.write(text.toByteArray(Charsets.ISO_8859_1))
        fun obj(number: Int, body: String) {
            while (offsets.size < number) offsets.add(-1)
            offsets[number - 1] = out.size()
            write("$number 0 obj\n$body\nendobj\n")
        }
        write("%PDF-1.7\n%âãÏÓ\n")
        if (padBytes > 0) {
            val line = "% padding line for the size of this test file, Sabac Zabalj Cuprija\n"
            var left = padBytes
            while (left > 0) {
                val piece = if (left >= line.length) line else line.substring(0, left - 1) + "\n"
                write(piece)
                left -= piece.length
            }
        }
        val kids = (0 until pages).joinToString(" ") { "${4 + it * 2} 0 R" }
        // objects after the pages: the link annotations, then the outline
        var next = 4 + pages * 2
        val annotsOfPage = HashMap<Int, MutableList<Int>>()
        val linkObjects = ArrayList<Pair<Int, String>>()
        for (link in links) {
            require(link.page in 0 until pages) { "a link on page ${link.page} of $pages" }
            val (l, t, r, b) = link.rect.toList()
            val rect = "[$l ${842f - b} $r ${842f - t}]"
            val action = if (link.uri != null) "/A << /S /URI /URI (${escape(link.uri)}) >>" else "/Dest [${4 + link.toPage!! * 2} 0 R /Fit]"
            val number = next++
            annotsOfPage.getOrPut(link.page) { mutableListOf() } += number
            linkObjects += number to "<< /Type /Annot /Subtype /Link /Rect $rect /Border [0 0 0] $action >>"
        }
        val outlineObjects = ArrayList<Pair<Int, String>>()
        var outlineRoot = 0
        if (outline.isNotEmpty()) {
            outlineRoot = next++
            // numbers first, so each item can name its parent, siblings and children
            class Item(val entry: TestOutline, val number: Int, val parent: Int, val kids: List<Item>)
            fun make(entries: List<TestOutline>, parent: Int): List<Item> = entries.map { e ->
                val number = next++
                Item(e, number, parent, make(e.children, number))
            }
            val top = make(outline, outlineRoot)
            fun count(items: List<Item>): Int = items.sumOf { 1 + count(it.kids) }
            fun emit(items: List<Item>) {
                items.forEachIndexed { i, item ->
                    val dest = if (item.entry.page != null) " /Dest [${4 + item.entry.page * 2} 0 R /Fit]" else ""
                    val prev = if (i > 0) " /Prev ${items[i - 1].number} 0 R" else ""
                    val nxt = if (i < items.size - 1) " /Next ${items[i + 1].number} 0 R" else ""
                    val below = if (item.kids.isNotEmpty()) " /First ${item.kids.first().number} 0 R /Last ${item.kids.last().number} 0 R /Count ${count(item.kids)}" else ""
                    outlineObjects += item.number to "<< /Title (${escape(asciiOnly(item.entry.title))}) /Parent ${item.parent} 0 R$prev$nxt$below$dest >>"
                    emit(item.kids)
                }
            }
            emit(top)
            outlineObjects += outlineRoot to "<< /Type /Outlines /First ${top.first().number} 0 R /Last ${top.last().number} 0 R /Count ${count(top)} >>"
        }
        val outlinesKey = if (outlineRoot > 0) " /Outlines $outlineRoot 0 R" else ""
        obj(1, "<< /Type /Catalog /Pages 2 0 R$outlinesKey >>")
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $pages >>")
        obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        for (p in 0 until pages) {
            val pageNo = 4 + p * 2
            val contentNo = pageNo + 1
            val annots = annotsOfPage[p]?.joinToString(" ", prefix = " /Annots [", postfix = "]") { "$it 0 R" } ?: ""
            obj(pageNo, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${mediaBox.first} ${mediaBox.second}] /Contents $contentNo 0 R /Resources << /Font << /F1 3 0 R >> >>$annots >>")
            val stream = "BT /F1 18 Tf 60 780 Td (${escape(asciiOnly(label))} page ${p + 1}) Tj ET"
            obj(contentNo, "<< /Length ${stream.length} >>\nstream\n$stream\nendstream")
        }
        for ((number, body) in (linkObjects + outlineObjects).sortedBy { it.first }) obj(number, body)
        val size = offsets.size + 1
        val xrefAt = out.size()
        write("xref\n0 $size\n0000000000 65535 f \n")
        for (offset in offsets) write(String.format(java.util.Locale.US, "%010d 00000 n \n", offset))
        write("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xrefAt\n%%EOF\n")
        return out.toByteArray()
    }

    /**
     * Appends an incremental update that adds [marks] small objects to [base] (a file made by [build] or by an earlier [appendUpdate]). The result starts
     * with all the bytes of [base]. Returns null when [base] is not in the shape this writer understands.
     */
    fun appendUpdate(base: ByteArray, marks: Int, tag: String = "mark"): ByteArray? {
        val text = String(base, Charsets.ISO_8859_1)
        val startAt = text.lastIndexOf("startxref")
        if (startAt < 0) return null
        val previous = text.substring(startAt + "startxref".length).trim().lineSequence().firstOrNull()?.trim()?.toLongOrNull() ?: return null
        val size = Regex("""/Size\s+(\d+)""").findAll(text.substring(0, startAt)).lastOrNull()?.groupValues?.get(1)?.toInt() ?: return null
        val root = Regex("""/Root\s+(\d+)\s+(\d+)\s+R""").findAll(text.substring(0, startAt)).lastOrNull()?.value ?: return null
        val out = ByteArrayOutputStream()
        out.write(base)
        fun write(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        val offsets = ArrayList<Int>()
        for (k in 0 until marks) {
            offsets.add(out.size())
            write("${size + k} 0 obj\n<< /FoldmarkTag (${escape(tag)} ${size + k}) >>\nendobj\n")
        }
        val xrefAt = out.size()
        write("xref\n$size $marks\n")
        for (offset in offsets) write(String.format(java.util.Locale.US, "%010d 00000 n \n", offset))
        write("trailer\n<< /Size ${size + marks} $root /Prev $previous >>\nstartxref\n$xrefAt\n%%EOF\n")
        return out.toByteArray()
    }

    /** True if [bytes] look like a complete file of this writer: a header and a final `%%EOF` after a `startxref`. A cheap stand-in for a reopen. */
    fun looksComplete(bytes: ByteArray): Boolean {
        if (bytes.size < 20) return false
        val head = String(bytes, 0, 8, Charsets.ISO_8859_1)
        val tail = String(bytes, maxOf(0, bytes.size - 64), minOf(64, bytes.size), Charsets.ISO_8859_1)
        return head.startsWith("%PDF-") && tail.contains("startxref") && tail.trimEnd().endsWith("%%EOF")
    }

    private fun escape(text: String) = text.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")

    /** The built-in PDF font draws no accented letters; the sample text keeps its place names, minus the marks. */
    private fun asciiOnly(text: String): String {
        val map = mapOf('Č' to 'C', 'č' to 'c', 'Ć' to 'C', 'ć' to 'c', 'Đ' to 'D', 'đ' to 'd', 'Š' to 'S', 'š' to 's', 'Ž' to 'Z', 'ž' to 'z')
        return text.map { map[it] ?: it }.joinToString("")
    }
}
