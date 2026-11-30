// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.Context
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-29 (M9c), **the first step**: every format F-98 promises is proven by a sample file that opens and **draws its first page** on the phone, with MuPDF 1.28.5 of the app. A format whose
 * sample does not open comes off F-98's table before it ships. This is the format list's proof (kept: WO-27 relies on it).
 *
 * Each sample is opened two ways, because the app will open a file in the second:
 * - **by its path with the right extension** (what MuPDF does with a file name), under **every extension of F-98's table** (a copy of the same bytes under `.htm`, `.jpeg`, `.prc` ...);
 * - **from bytes with the MIME type as the magic** (what a descriptor or a stream gets from the app: no file name, only the type the file provider says).
 *
 * "Draws" is: the first page has a size, and its picture has more than a few non-white pixels. A flowing document is laid out first at 360 by 640 points and 12 points per em (WO-27 tunes
 * these). A sample with a known word must find it by search (some page, searching at most the first 40 pages). Every sample's result is one line of `FORMAT-OPEN` in the log and in
 * `evidence/format-open.txt`; **all failures are collected and reported together**.
 */
@RunWith(AndroidJUnit4::class)
class OtherFormatsOpenInstrumentedTest {
    /** One format of F-98's table: the sample, the extensions it must open under, the MIME type, the pages it has (at least) and the word the tests search for (null: a picture, no text). */
    private class Sample(val asset: String, val extensions: List<String>, val mime: String, val kind: String, val pages: Int = 1, val word: String? = "Sabac")

    private val samples = listOf(
        Sample("sample.epub", listOf("epub"), "application/epub+zip", "e-book"),
        Sample("sample.fb2", listOf("fb2"), "application/x-fictionbook", "e-book"),
        Sample("sample.mobi", listOf("mobi", "prc", "pdb"), "application/x-mobipocket-ebook", "e-book"),
        Sample("sample.txt", listOf("txt", "text", "log"), "text/plain", "text"),
        Sample("sample.md", listOf("md"), "text/markdown", "text"),
        Sample("sample.html", listOf("html", "htm"), "text/html", "text"),
        Sample("sample.xhtml", listOf("xhtml"), "application/xhtml+xml", "text"),
        Sample("sample.docx", listOf("docx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "office"),
        Sample("sample.xlsx", listOf("xlsx"), "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "office"),
        Sample("sample.pptx", listOf("pptx"), "application/vnd.openxmlformats-officedocument.presentationml.presentation", "office"), // the slides flow into one laid-out page
        Sample("sample.hwpx", listOf("hwpx"), "application/vnd.hancom.hwpx", "office"),
        Sample("sample.xps", listOf("xps", "oxps"), "application/vnd.ms-xpsdocument", "fixed"),
        Sample("sample.cbz", listOf("cbz"), "application/vnd.comicbook+zip", "fixed", pages = 2, word = null),
        Sample("sample.cbt", listOf("cbt"), "application/x-cbt", "fixed", pages = 2, word = null),
        Sample("sample.png", listOf("png"), "image/png", "image", word = null),
        Sample("sample.jpg", listOf("jpg", "jpeg", "jfif"), "image/jpeg", "image", word = null),
        Sample("sample.tiff", listOf("tiff", "tif"), "image/tiff", "image", pages = 2, word = null),
        Sample("sample.bmp", listOf("bmp"), "image/bmp", "image", word = null),
        Sample("sample.gif", listOf("gif"), "image/gif", "image", word = null),
        Sample("sample.jp2", listOf("jp2", "jpx"), "image/jp2", "image", word = null),
        Sample("sample.j2k", listOf("j2k"), "image/jp2", "image", word = null),
        Sample("sample.psd", listOf("psd"), "image/vnd.adobe.photoshop", "image", word = null),
        Sample("sample.pbm", listOf("pbm"), "image/x-portable-bitmap", "image", word = null),
        Sample("sample.pgm", listOf("pgm"), "image/x-portable-graymap", "image", word = null),
        Sample("sample.ppm", listOf("ppm"), "image/x-portable-pixmap", "image", word = null),
        Sample("sample.pnm", listOf("pnm"), "image/x-portable-anymap", "image", word = null),
        Sample("sample.pam", listOf("pam"), "image/x-portable-arbitrarymap", "image", word = null),
        Sample("sample.pfm", listOf("pfm"), "image/x-portable-floatmap", "image", word = null),
        Sample("sample.pkm", listOf("pkm"), "image/x-pkm", "image", word = null),
        Sample("sample.jb2", listOf("jb2", "jbig2"), "image/x-jbig2", "image", word = null),
        Sample("sample.svg", listOf("svg"), "image/svg+xml", "fixed"),
    )

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder get() = File(context.cacheDir, "other-formats")

    /** What one open found, as a line: "ok" or why not. */
    private fun check(sample: Sample, how: String, open: () -> Document): String? {
        var document: Document? = null
        try {
            document = open()
            if (document.needsPassword()) return "asks for a password"
            if (document.isReflowable) document.layout(360f, 640f, 12f)
            val pages = document.countPages()
            if (pages < sample.pages) return "has $pages page(s), expected at least ${sample.pages}"
            val page = document.loadPage(0)
            try {
                val bounds = page.bounds
                if (bounds.x1 - bounds.x0 < 1f || bounds.y1 - bounds.y0 < 1f) return "the first page has no size"
                val pixmap = page.toPixmap(Matrix(1f), ColorSpace.DeviceRGB, false)
                val samples = pixmap.samples
                val n = pixmap.numberOfComponents
                var dark = 0
                var i = 0
                while (i + 2 < samples.size) {
                    if ((samples[i].toInt() and 0xFF) < 245 || (samples[i + 1].toInt() and 0xFF) < 245 || (samples[i + 2].toInt() and 0xFF) < 245) dark++
                    i += n
                }
                pixmap.destroy()
                if (dark < 100) return "the first page draws blank ($dark non-white pixels)"
            } finally {
                page.destroy()
            }
            sample.word?.let { word ->
                var found = false
                for (p in 0 until minOf(pages, 40)) {
                    val pg = document.loadPage(p)
                    try {
                        if (pg.search(word).isNotEmpty()) {
                            found = true
                            break
                        }
                    } finally {
                        pg.destroy()
                    }
                }
                if (!found) return "the word \"$word\" is not found by search"
            }
            return null
        } catch (e: Throwable) {
            return "does not open: ${e.javaClass.simpleName}: ${e.message?.take(120)}"
        } finally {
            document?.destroy()
        }
    }

    @Test fun everyFormatOfF98HasASampleThatOpensAndDrawsItsFirstPage() {
        Context.init()
        val available = Fixtures.otherNames(context).toSet()
        val lines = ArrayList<String>()
        val failures = ArrayList<String>()
        for (s in samples) {
            if (s.asset !in available) {
                failures += "${s.asset}: there is no sample file (kind ${s.kind}, ${s.mime})"
                lines += "${s.asset}\tNO SAMPLE"
                continue
            }
            val bytes = context.assets.open("fixtures/other/${s.asset}").use { it.readBytes() }
            for (ext in s.extensions) {
                val file = Fixtures.copyOtherTo(context, s.asset, folder, "${s.asset.substringBeforeLast('.')}-as.$ext")
                val byPath = check(s, "path") { Document.openDocument(file.path) }
                val byMime = check(s, "mime") { Document.openDocument(bytes, s.mime) }
                // the way the engine opens a PDF today: a descriptor of this process, no file name at all (WO-28 needs to know what MuPDF makes of that; recorded, not asserted)
                val bare = Fixtures.copyOtherTo(context, s.asset, folder, "bare-${s.asset.replace('.', '_')}")
                val byFd = android.os.ParcelFileDescriptor.open(bare, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> check(s, "fd") { Document.openDocument("/proc/self/fd/${fd.fd}") } }
                bare.delete()
                lines += "${s.asset}\t.$ext\tpath: ${byPath ?: "ok"}\tmime ${s.mime}: ${byMime ?: "ok"}\tdescriptor, no name: ${byFd ?: "ok"}"
                if (byPath != null) failures += "${s.asset} as .$ext, by path: $byPath"
                if (byMime != null && ext == s.extensions.first()) failures += "${s.asset}, from bytes with ${s.mime}: $byMime"
                file.delete()
            }
        }
        lines.forEach { Log.i("FORMAT-OPEN", it) }
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        File(dir, "format-open.txt").writeText(lines.joinToString("\n") + "\n")
        assertTrue("formats that do not open and draw (${failures.size}):\n" + failures.joinToString("\n"), failures.isEmpty())
        assertEquals(emptyList<String>(), failures)
    }
}
