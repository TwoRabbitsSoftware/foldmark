// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A flowing book long enough to fill many pages at any window size: [paragraphs] paragraphs of 20 words, **every word unique** ("w0001", "w0002" ...), so the first word of a page names the text at its start.
 * With [withLink], chapter 1 has a link to a heading of chapter 3 (`ch3.xhtml#target`).
 * Built like WO-29's sample.epub (a stored mimetype first, the container, the package, a table of contents, three chapters).
 */
internal fun longEpubFile(file: File, paragraphs: Int = 150, withLink: Boolean = false): File {
    fun zip(): ByteArrayOutputStream = ByteArrayOutputStream()
    val bytes = zip()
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
        add(
            "OEBPS/content.opf",
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">\n<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:foldmark:long-epub</dc:identifier><dc:title>Cacak Cuprija</dc:title><dc:language>sr</dc:language><meta property=\"dcterms:modified\">2026-11-26T00:00:00Z</meta></metadata>\n<manifest>\n<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>\n<item id=\"c3\" href=\"ch3.xhtml\" media-type=\"application/xhtml+xml\"/>\n</manifest>\n<spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/><itemref idref=\"c3\"/></spine>\n</package>\n",
        )
        add("OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body><nav epub:type=\"toc\"><ol><li><a href=\"ch1.xhtml\">Chapter 1</a></li><li><a href=\"ch2.xhtml\">Chapter 2</a></li><li><a href=\"ch3.xhtml\">Chapter 3</a></li></ol></nav></body></html>\n")
        var word = 0
        for (c in 1..3) {
            val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Chapter $c</title></head><body>\n<h1>Chapter $c</h1>\n")
            // a link on the first page of chapter 1 to a heading in chapter 3 (the page of that heading changes with every layout)
            if (withLink && c == 1) b.append("<p><a href=\"ch3.xhtml#target\">Cuprija</a></p>\n")
            if (withLink && c == 3) b.append("<h2 id=\"target\">Sabac</h2>\n")
            for (p in 0 until paragraphs / 3) {
                b.append("<p>")
                for (i in 0 until 20) b.append("w").append((++word).toString().padStart(4, '0')).append(' ')
                b.append("</p>\n")
            }
            b.append("</body></html>\n")
            add("OEBPS/ch$c.xhtml", b.toString())
        }
    }
    file.writeBytes(bytes.toByteArray())
    return file
}
