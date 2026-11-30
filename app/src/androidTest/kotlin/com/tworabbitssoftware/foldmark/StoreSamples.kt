// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * **The sample documents of the Play store screenshots** (tk-afe634e6884c): made by us, with text of our own that names only PLACES (never a person: docs/release/play/listing.md), so that no third-party
 * file and no personal name is in a picture of the app. [report] looks like a real short document: a title, headings, paragraphs, a small table, four pages and a table of contents (so Contents has
 * something to show); [notes] and [book] are the other files of Home's list.
 *
 * The word [SEARCH_WORD] is in the report exactly [SEARCH_MATCHES] times, so that a search for it says "1 of 12" and the third match "3 of 12" (the listing's fifth picture); `StoreSamplesTest`-style
 * checking is done by [report] itself: it fails when the number is not that.
 */
internal object StoreSamples {
    const val SEARCH_WORD = "valley"
    const val SEARCH_MATCHES = 12

    /** One block of a page: a heading, a paragraph, or a table (rows of three cells). */
    private sealed class Block {
        class Heading(val text: String, val size: Int = 15) : Block()
        class Paragraph(val text: String) : Block()
        class Table(val rows: List<List<String>>) : Block()

        /** Empty space of [points] at the top of a page: the page pill floats over the foot of page 1's picture, and must not lie over a heading of page 2. */
        class Gap(val points: Int) : Block()

        /** The word "Signature:" and a rule beside it, at a fixed place: [StoreSamples.SIGNATURE_FIELD] is the box a signature is placed in. It takes no room in the flow of the page. */
        object SignatureLine : Block()
    }

    private val reportPages: List<List<Block>> = listOf(
        listOf(
            Block.Heading("The Morava Valley Route", size = 26),
            Block.Paragraph("Notes for a slow journey by train and on foot"),
            Block.Heading("1. Where the route begins"),
            Block.Paragraph(
                "The route starts in Čačak, where the river bends below the old bridge and the market opens early. From the station it is a short walk to the water. " +
                    "Travellers who follow the valley south will pass Kraljevo and Kruševac before the hills close in.",
            ),
            Block.Paragraph(
                "Most of the way the valley is wide and green. Farms sit back from the road, and in spring the orchards are white for kilometres. " +
                    "The railway keeps close to the river, so a window seat on the left side is worth asking for.",
            ),
            Block.Heading("2. Stops worth making"),
            Block.Paragraph(
                "Žabalj has a quiet main street and a small museum of local crafts. Šabac is known for its walk along the river. " +
                    "Zrenjanin has a long square with cafes under the trees. Each town is an easy day from the next, and none needs more than a morning to see.",
            ),
            Block.Heading("Getting there"),
            Block.Paragraph(
                "From Belgrade the train runs to Čačak in about three hours, with a change at Lapovo on some days. Buses are slower but leave from the main square. " +
                    "Tickets are cheap and seats are not numbered, so arrive early on market days and take the first carriage.",
            ),
        ),
        listOf(
            Block.Gap(55),
            Block.Heading("3. Distances and times"),
            Block.Table(
                listOf(
                    listOf("Place", "From Čačak", "By train"),
                    listOf("Kraljevo", "33 km", "40 min"),
                    listOf("Kruševac", "78 km", "1 h 15 min"),
                    listOf("Šabac", "130 km", "2 h 10 min"),
                    listOf("Niš", "150 km", "2 h 30 min"),
                ),
            ),
            Block.Paragraph(
                "The valley road is slower than the train but shows more. Cyclists should start early and keep to the shaded side of the valley in summer. " +
                    "Every village has a fountain, and most have a bench beside it.",
            ),
        ),
        listOf(
            Block.Heading("4. Seasons in the valley"),
            Block.Paragraph(
                "Spring brings blossom and full rivers. Summer is dry and warm, with long evenings. Autumn is the best season in the valley: the light is low and clear " +
                    "and the vineyards turn red. Winter is quiet, with mist lying over the town until noon.",
            ),
            Block.Heading("5. Practical notes"),
            Block.Paragraph(
                "Buy tickets at the station or on the train. Carry water and a paper map, because the signal in the valley is patchy. Most guesthouses are small and book out " +
                    "at weekends. Ask the owner about local food: every valley village has its own recipe for bread.",
            ),
        ),
        listOf(
            Block.Heading("6. Plans for the way back"),
            Block.Paragraph(
                "A longer plan continues from Niš towards the border, but this note ends where the valley ends. If you have a week, walk the valley from Čačak to Kruševac " +
                    "and take the train back. If you have a day, take the train both ways and sit by the window.",
            ),
            Block.Paragraph("Come back in another season: the valley looks different every time."),
        ),
    )

    /** The headings that are in the table of contents, with the page (from 0) they are on. */
    private val outline: List<Pair<String, Int>> = listOf(
        "The Morava Valley Route" to 0,
        "1. Where the route begins" to 0,
        "2. Stops worth making" to 0,
        "3. Distances and times" to 1,
        "4. Seasons in the valley" to 2,
        "5. Practical notes" to 2,
        "6. Plans for the way back" to 3,
    )

    private const val PAGE_W = 420
    private const val PAGE_H = 595
    private const val MARGIN = 40

    /** The report as a PDF: four pages of 420 x 595 points (A5), Helvetica, with a table of contents. */
    fun report(): ByteArray {
        val all = reportPages.flatten().joinToString(" ") { b ->
            when (b) {
                is Block.Heading -> b.text
                is Block.Paragraph -> b.text
                is Block.Table -> b.rows.flatten().joinToString(" ")
                is Block.Gap -> ""
                is Block.SignatureLine -> ""
            }
        }
        val found = Regex(SEARCH_WORD, RegexOption.IGNORE_CASE).findAll(all).count()
        check(found == SEARCH_MATCHES) { "the report has '$SEARCH_WORD' $found times, not $SEARCH_MATCHES" }
        return pdf(reportPages, outline)
    }

    /** A shorter document for Home's list: [title] on top, then [paragraphs] of our own text about places. */
    fun notes(title: String, vararg paragraphs: String): ByteArray =
        pdf(listOf(listOf<Block>(Block.Heading(title, size = 22)) + paragraphs.map { Block.Paragraph(it) }), listOf(title to 0))

    /** The short note of the open-fold picture and of Home's list: a title and four short paragraphs, the lower half of the page empty. */
    fun zrenjaninNotes(): ByteArray = notes(
        "Zrenjanin walking notes",
        "A long square, cafes under the trees, and a bridge over the canal. Start early and end at the market.",
        "The canal path runs for kilometres in both directions and is quiet on weekday mornings.",
        "Cafes on the square serve breakfast until noon. The market is busiest on Saturday.",
        "From the bridge you can see the whole town in one look.",
    )

    /** Where the signature of [booking] goes: in PDF points from the page's top-left corner (a signature field's rectangle). */
    val SIGNATURE_FIELD = com.tworabbitssoftware.foldmark.core.model.PageRect(120f, 285f, 380f, 345f)

    /** A one-page booking with a line to sign on, for the picture of a placed signature. */
    fun booking(): ByteArray = pdf(
        listOf(
            listOf(
                Block.Heading("Guesthouse booking", size = 22),
                Block.Paragraph("Two nights at the guesthouse by the river in Zrenjanin, arriving on a Friday and leaving on a Sunday."),
                Block.Paragraph("The room looks onto the long square. Breakfast is served from seven until ten, and the owner will keep a table by the window."),
                Block.Paragraph("Please sign below to confirm the booking. The deposit is paid on arrival."),
                Block.SignatureLine,
            ),
        ),
        listOf("Guesthouse booking" to 0),
    )

    /** A small book (EPUB) with three short chapters, for Home's list (the format badge). */
    fun book(title: String): ByteArray {
        val chapters = listOf(
            "The river road" to "In the morning the road follows the river from Čačak towards Kraljevo. The water is low and clear, and the fields on both sides are being cut.",
            "The market town" to "Kruševac keeps its market on the old square. Traders come from the villages at dawn and by nine the stalls are full of peppers, cheese and bread.",
            "The last bridge" to "Where the valley narrows there is one last bridge. Beyond it the road climbs, and the town is only a line of roofs below.",
        )
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            fun add(name: String, data: String, stored: Boolean = false) {
                val e = ZipEntry(name)
                e.time = 1_700_000_000_000L
                val b = data.toByteArray(Charsets.UTF_8)
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = b.size.toLong()
                    e.compressedSize = b.size.toLong()
                    val crc = CRC32()
                    crc.update(b)
                    e.crc = crc.value
                }
                z.putNextEntry(e)
                z.write(b)
                z.closeEntry()
            }
            add("mimetype", "application/epub+zip", stored = true)
            add("META-INF/container.xml", "<?xml version=\"1.0\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>\n")
            val manifest = chapters.indices.joinToString("\n") { "<item id=\"c${it + 1}\" href=\"ch${it + 1}.xhtml\" media-type=\"application/xhtml+xml\"/>" }
            val spine = chapters.indices.joinToString("") { "<itemref idref=\"c${it + 1}\"/>" }
            add(
                "OEBPS/content.opf",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">\n<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:foldmark:store-book</dc:identifier><dc:title>$title</dc:title><dc:language>en</dc:language><meta property=\"dcterms:modified\">2026-11-26T00:00:00Z</meta></metadata>\n<manifest>\n<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n$manifest\n</manifest>\n<spine>$spine</spine>\n</package>\n",
            )
            val toc = chapters.mapIndexed { i, c -> "<li><a href=\"ch${i + 1}.xhtml\">${c.first}</a></li>" }.joinToString("")
            add("OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body><nav epub:type=\"toc\"><ol>$toc</ol></nav></body></html>\n")
            chapters.forEachIndexed { i, c ->
                add("OEBPS/ch${i + 1}.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>${c.first}</title></head><body>\n<h1>${c.first}</h1>\n<p>${c.second}</p>\n</body></html>\n")
            }
        }
        return bytes.toByteArray()
    }

    // ---------------------------------------------------------------- the PDF writer

    /**
     * The letters of the place names (č ć š ž đ and their capitals) as the one byte each that the two fonts below read them from: š ž Š Ž are in WinAnsi, and the other five are put
     * into five places WinAnsi leaves empty (0x81, 0x8D, 0x8F, 0x90, 0x9D) by [FONT_ENCODING]. Any other letter is a mistake in a sample text.
     */
    private fun pdfLetters(s: String): String = buildString {
        for (ch in s) {
            append(
                when (ch) {
                    'Š' -> '\u008A'
                    'š' -> '\u009A'
                    'Ž' -> '\u008E'
                    'ž' -> '\u009E'
                    'Č' -> '\u0081'
                    'č' -> '\u008D'
                    'ć' -> '\u008F'
                    'đ' -> '\u0090'
                    'Ć' -> '\u009D'
                    else -> { check(ch.code < 0x80) { "a letter of a sample text that the fonts cannot show: '$ch'" }; ch }
                },
            )
        }
    }

    private fun escaped(s: String) = pdfLetters(s).replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")

    /** WinAnsi, with five of its empty places given the glyphs Helvetica has for the Serbian letters that WinAnsi lacks (Č č Ć ć đ). */
    private const val FONT_ENCODING = "<< /Type /Encoding /BaseEncoding /WinAnsiEncoding /Differences [129 /Ccaron 141 /ccaron 143 /cacute 144 /dcroat 157 /Cacute] >>"

    /** A PDF text string for an outline title: plain when it is ASCII, otherwise UTF-16 (a byte order mark and two bytes a letter, in hex). */
    private fun titleString(s: String): String =
        if (s.all { it.code < 0x80 }) "(${escaped(s)})"
        else "<FEFF" + s.map { "%04X".format(it.code) }.joinToString("") + ">"

    /** Helvetica's average letter is about half an em wide: a line is cut where it would pass the right margin. */
    private fun wrap(text: String, size: Int): List<String> {
        val perLine = ((PAGE_W - 2 * MARGIN) / (size * 0.5f)).toInt()
        val lines = ArrayList<String>()
        var line = ""
        for (word in text.split(' ')) {
            if (line.isNotEmpty() && line.length + 1 + word.length > perLine) {
                lines += line
                line = word
            } else {
                line = if (line.isEmpty()) word else "$line $word"
            }
        }
        if (line.isNotEmpty()) lines += line
        return lines
    }

    private fun pdf(pages: List<List<Block>>, outline: List<Pair<String, Int>>): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = HashMap<Int, Int>()
        fun write(text: String) = out.write(text.toByteArray(Charsets.ISO_8859_1))
        fun obj(number: Int, body: String) {
            offsets[number] = out.size()
            write("$number 0 obj\n$body\nendobj\n")
        }
        // numbers: 1 catalog, 2 pages, 3 regular font, 4 bold font, 5 outline root, then per page (page, contents), then the outline items
        val pageObj = { p: Int -> 6 + p * 2 }
        val contentObj = { p: Int -> 7 + p * 2 }
        val firstItem = 6 + pages.size * 2
        write("%PDF-1.7\n%âãÏÓ\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R /Outlines 5 0 R /PageMode /UseOutlines >>")
        obj(2, "<< /Type /Pages /Kids [${pages.indices.joinToString(" ") { "${pageObj(it)} 0 R" }}] /Count ${pages.size} >>")
        obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding $FONT_ENCODING >>")
        obj(4, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding $FONT_ENCODING >>")
        obj(5, "<< /Type /Outlines /First $firstItem 0 R /Last ${firstItem + outline.size - 1} 0 R /Count ${outline.size} >>")
        pages.forEachIndexed { p, blocks ->
            val c = StringBuilder()
            var y = PAGE_H - MARGIN.toFloat() - 6f
            for (b in blocks) {
                when (b) {
                    is Block.Gap -> y -= b.points
                    is Block.SignatureLine -> {
                        val ruleY = PAGE_H - SIGNATURE_FIELD.bottom + 4f
                        c.append("BT /F1 11 Tf $MARGIN ${ruleY.toInt() + 2} Td (Signature:) Tj ET\n")
                        c.append("0.5 G 0.8 w ${SIGNATURE_FIELD.left.toInt()} ${ruleY.toInt()} m ${SIGNATURE_FIELD.right.toInt()} ${ruleY.toInt()} l S 0 G\n")
                    }
                    is Block.Heading -> {
                        y -= b.size * 0.4f
                        c.append("BT /F2 ${b.size} Tf $MARGIN ${y.toInt()} Td (${escaped(b.text)}) Tj ET\n")
                        y -= b.size * 1.0f
                    }
                    is Block.Paragraph -> {
                        val size = 11
                        for (line in wrap(b.text, size)) {
                            c.append("BT /F1 $size Tf $MARGIN ${y.toInt()} Td (${escaped(line)}) Tj ET\n")
                            y -= size * 1.45f
                        }
                        y -= 8f
                    }
                    is Block.Table -> {
                        val rowH = 22f
                        val colW = (PAGE_W - 2 * MARGIN) / 3f
                        val top = y + 4f
                        b.rows.forEachIndexed { r, row ->
                            if (r == 0) c.append("0.9 0.92 0.96 rg $MARGIN ${(top - rowH).toInt()} ${(PAGE_W - 2 * MARGIN)} ${rowH.toInt()} re f 0 g\n")
                            row.forEachIndexed { col, cell ->
                                val font = if (r == 0) "F2" else "F1"
                                c.append("BT /$font 11 Tf ${(MARGIN + 6 + col * colW).toInt()} ${(top - (r + 1) * rowH + 7).toInt()} Td (${escaped(cell)}) Tj ET\n")
                            }
                        }
                        // the grid: the outer box, the rules between rows, the rules between columns
                        c.append("0.6 G 0.6 w $MARGIN ${(top - b.rows.size * rowH).toInt()} ${(PAGE_W - 2 * MARGIN)} ${(b.rows.size * rowH).toInt()} re S\n")
                        for (r in 1 until b.rows.size) c.append("$MARGIN ${(top - r * rowH).toInt()} m ${PAGE_W - MARGIN} ${(top - r * rowH).toInt()} l S\n")
                        for (col in 1..2) c.append("${(MARGIN + col * colW).toInt()} ${(top - b.rows.size * rowH).toInt()} m ${(MARGIN + col * colW).toInt()} ${top.toInt()} l S\n")
                        c.append("0 G\n")
                        y = top - b.rows.size * rowH - 18f
                    }
                }
            }
            // a page number, small and grey, at the foot
            c.append("0.5 g BT /F1 9 Tf ${PAGE_W / 2 - 4} 24 Td (${p + 1}) Tj ET 0 g\n")
            obj(pageObj(p), "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_W $PAGE_H] /Contents ${contentObj(p)} 0 R /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> >>")
            obj(contentObj(p), "<< /Length ${c.length} >>\nstream\n$c\nendstream")
        }
        outline.forEachIndexed { i, (title, page) ->
            val prev = if (i > 0) " /Prev ${firstItem + i - 1} 0 R" else ""
            val next = if (i < outline.size - 1) " /Next ${firstItem + i + 1} 0 R" else ""
            obj(firstItem + i, "<< /Title ${titleString(title)} /Parent 5 0 R$prev$next /Dest [${pageObj(page)} 0 R /Fit] >>")
        }
        val last = firstItem + outline.size - 1
        val xref = out.size()
        write("xref\n0 ${last + 1}\n0000000000 65535 f \n")
        for (n in 1..last) write(String.format(java.util.Locale.US, "%010d 00000 n \n", offsets[n]!!))
        write("trailer\n<< /Size ${last + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
