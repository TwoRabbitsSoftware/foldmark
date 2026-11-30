// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.testing.fakeprovider

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * The four-page test file of the P5 spike (spike M0-P2), written by hand, with place names as its sample text (R5-5):
 *  page 1: one column, three paragraphs;
 *  page 2: two columns; the file lists the LEFT column first, then the right (MuPDF's order is right);
 *  page 3: two columns; the file lists the text line by line ACROSS, left line 1, right line 1, left line 2... (MuPDF's order is wrong: the column step fixes it);
 *  page 4: a picture only, no text (a scanned page).
 */
object P5Pdf {
    val left = listOf(
        listOf("Cacak one begins the left column and", "continues on a second line of text."),
        listOf("Cacak two is the second paragraph of", "the left column with two lines."),
        listOf("Cacak three closes the left column and", "ends here."),
    )
    val right = listOf(
        listOf("Sabac one begins the right column and", "continues on a second line of text."),
        listOf("Sabac two is the second paragraph of", "the right column with two lines."),
        listOf("Sabac three closes the right column and", "ends here."),
    )
    val single = listOf(
        listOf("Zabalj one is the first paragraph of a one column", "page and it has two lines."),
        listOf("Zabalj two is the second paragraph and it also", "has two lines of text."),
        listOf("Zabalj three is the last paragraph on the page.", "The end."),
    )

    /** What a person should hear for each page, paragraph by paragraph (lines of a paragraph joined by a space). */
    fun paragraphs(page: Int): List<String> = when (page) {
        0 -> single.map { it.joinToString(" ") }
        1, 2 -> (left + right).map { it.joinToString(" ") }
        else -> emptyList()
    }

    private fun tm(x: Float, y: Float, s: String) = "BT /F1 10 Tf 1 0 0 1 $x $y Tm ($s) Tj ET\n"

    private fun page1(): String {
        val sb = StringBuilder()
        var y = 740f
        for (par in single) {
            for (l in par) {
                sb.append(tm(72f, y, l))
                y -= 14f
            }
            y -= 14f
        }
        return sb.toString()
    }

    private fun page2(): String {
        val sb = StringBuilder()
        for ((x, col) in listOf(50f to left, 330f to right)) {
            var y = 740f
            for (par in col) {
                for (l in par) {
                    sb.append(tm(x, y, l))
                    y -= 14f
                }
                y -= 14f
            }
        }
        return sb.toString()
    }

    private fun page3(): String {
        val sb = StringBuilder()
        val flatLeft = ArrayList<Pair<Float, String>>()
        val flatRight = ArrayList<Pair<Float, String>>()
        var y = 740f
        for (par in left) {
            for (l in par) {
                flatLeft.add(y to l)
                y -= 14f
            }
            y -= 14f
        }
        y = 740f
        for (par in right) {
            for (l in par) {
                flatRight.add(y to l)
                y -= 14f
            }
            y -= 14f
        }
        // line k of the left column, then line k of the right column, and so on
        for (k in flatLeft.indices) {
            sb.append(tm(50f, flatLeft[k].first, flatLeft[k].second))
            sb.append(tm(330f, flatRight[k].first, flatRight[k].second))
        }
        return sb.toString()
    }

    fun build(): ByteArray {
        val contents = listOf(page1(), page2(), page3(), "q 400 0 0 500 100 150 cm /Im0 Do Q\n")
        val n = contents.size
        val imgId = 4 + 2 * n
        val total = imgId + 1
        val out = ByteArrayOutputStream()
        val off = IntArray(total)
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(id: Int, body: () -> Unit) {
            off[id] = out.size()
            w("$id 0 obj\n")
            body()
            w("endobj\n")
        }
        w("%PDF-1.4\n%âãÏÓ\n")
        obj(1) { w("<< /Type /Catalog /Pages 2 0 R >>\n") }
        obj(2) {
            w("<< /Type /Pages /Count $n /Kids [")
            for (i in 0 until n) w("${4 + 2 * i} 0 R ")
            w("] >>\n")
        }
        obj(3) { w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\n") }
        for (i in 0 until n) {
            obj(4 + 2 * i) { w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> /XObject << /Im0 $imgId 0 R >> >> /Contents ${5 + 2 * i} 0 R >>\n") }
            obj(5 + 2 * i) { w("<< /Length ${contents[i].length} >>\nstream\n${contents[i]}endstream\n") }
        }
        obj(imgId) {
            val px = ByteArray(64) { (if ((it / 8 + it % 8) % 2 == 0) 40 else 200).toByte() }
            w("<< /Type /XObject /Subtype /Image /Width 8 /Height 8 /ColorSpace /DeviceGray /BitsPerComponent 8 /Length 64 >>\nstream\n")
            out.write(px)
            w("\nendstream\n")
        }
        val xref = out.size()
        w("xref\n0 $total\n0000000000 65535 f \n")
        for (id in 1 until total) w(String.format(java.util.Locale.US, "%010d 00000 n \n", off[id]))
        w("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}

/**
 * Big files for the memory tests, written **to disk a piece at a time** (a 330 MB file in memory would not fit in the heap of an Android 10 emulator).
 * Every page draws a picture of raw gray pixels over the whole page, so MuPDF has to decode a big image to draw it, which is what fills its own cache.
 */
object BigPdf {
    /**
     * Writes a file of [pages] pages to [file]. There are [images] pictures of [imageBytes] bytes each, shared by the pages in turn (page k draws picture k mod [images]),
     * so the file is about `images * imageBytes` big whatever the number of pages. Returns the size in bytes.
     */
    fun write(file: File, pages: Int, images: Int, imageBytes: Int): Long {
        require(pages >= 1 && images >= 1 && imageBytes >= 64)
        // the picture is a square of gray pixels, a little under imageBytes
        val side = Math.sqrt(imageBytes.toDouble()).toInt()
        val bytesPerImage = side.toLong() * side
        val imgFirst = 4 + 2 * pages
        val total = imgFirst + images
        val offsets = LongArray(total)
        FileOutputStream(file).buffered(1 shl 16).use { out ->
            var position = 0L
            fun w(s: String) {
                val b = s.toByteArray(Charsets.ISO_8859_1)
                out.write(b)
                position += b.size
            }
            fun obj(id: Int, body: () -> Unit) {
                offsets[id] = position
                w("$id 0 obj\n")
                body()
                w("endobj\n")
            }
            w("%PDF-1.4\n")
            obj(1) { w("<< /Type /Catalog /Pages 2 0 R >>\n") }
            obj(2) {
                w("<< /Type /Pages /Count $pages /Kids [")
                for (i in 0 until pages) w("${4 + 2 * i} 0 R ")
                w("] >>\n")
            }
            obj(3) { w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\n") }
            for (i in 0 until pages) {
                val image = imgFirst + i % images
                val content = "q 612 0 0 792 0 0 cm /Im0 Do Q\nBT /F1 18 Tf 60 760 Td (Page ${i + 1} Cacak Sabac Zabalj) Tj ET\n"
                obj(4 + 2 * i) { w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> /XObject << /Im0 $image 0 R >> >> /Contents ${5 + 2 * i} 0 R >>\n") }
                obj(5 + 2 * i) { w("<< /Length ${content.length} >>\nstream\n${content}endstream\n") }
            }
            val chunk = ByteArray(1 shl 16)
            var seed = 0x2545F491L
            for (k in 0 until images) {
                obj(imgFirst + k) {
                    w("<< /Type /XObject /Subtype /Image /Width $side /Height $side /ColorSpace /DeviceGray /BitsPerComponent 8 /Length $bytesPerImage >>\nstream\n")
                    var left = bytesPerImage
                    while (left > 0) {
                        val n = minOf(left, chunk.size.toLong()).toInt()
                        // pixels that do not repeat, so nothing is shared or squeezed
                        for (i in 0 until n) {
                            seed = seed xor (seed shl 13)
                            seed = seed xor (seed ushr 7)
                            seed = seed xor (seed shl 17)
                            chunk[i] = seed.toByte()
                        }
                        out.write(chunk, 0, n)
                        position += n
                        left -= n
                    }
                    w("\nendstream\n")
                }
            }
            val xref = position
            w("xref\n0 $total\n0000000000 65535 f \n")
            for (id in 1 until total) w(String.format(java.util.Locale.US, "%010d 00000 n \n", offsets[id]))
            w("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        }
        return file.length()
    }
}

/**
 * A file whose pages each hold a great deal of tiny text, for the byte budget of the page text reply: [words] words of [letters] letters, [perLine] to a line, at [fontPt]
 * points, on each of [pages] pages (one by default).
 */
object DensePdf {
    fun build(words: Int, letters: Int, fontPt: Float = 1f, perLine: Int = 40, pages: Int = 1): ByteArray {
        require(pages >= 1)
        val word = "a".repeat(letters)
        val content = StringBuilder()
        var y = 785.0
        var left = words
        while (left > 0) {
            val n = minOf(perLine, left)
            content.append("BT /F1 ").append(fontPt).append(" Tf 1 0 0 1 10 ").append(String.format(java.util.Locale.US, "%.2f", y)).append(" Tm (")
                .append(List(n) { word }.joinToString(" ")).append(") Tj ET\n")
            y -= fontPt * 1.1
            left -= n
        }
        val body = content.toString()
        val out = java.io.ByteArrayOutputStream()
        val total = 4 + 2 * pages
        val off = IntArray(total)
        fun w(t: String) = out.write(t.toByteArray(Charsets.ISO_8859_1))
        fun obj(id: Int, b: () -> Unit) {
            off[id] = out.size()
            w("$id 0 obj\n")
            b()
            w("endobj\n")
        }
        w("%PDF-1.4\n")
        obj(1) { w("<< /Type /Catalog /Pages 2 0 R >>\n") }
        obj(2) { w("<< /Type /Pages /Count $pages /Kids [" + (0 until pages).joinToString(" ") { "${4 + 2 * it} 0 R" } + "] >>\n") }
        obj(3) { w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\n") }
        for (i in 0 until pages) {
            obj(4 + 2 * i) { w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents ${5 + 2 * i} 0 R >>\n") }
            obj(5 + 2 * i) { w("<< /Length ${body.length} >>\nstream\n${body}endstream\n") }
        }
        val xref = out.size()
        w("xref\n0 $total\n0000000000 65535 f \n")
        for (id in 1 until total) w(String.format(java.util.Locale.US, "%010d 00000 n \n", off[id]))
        w("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
