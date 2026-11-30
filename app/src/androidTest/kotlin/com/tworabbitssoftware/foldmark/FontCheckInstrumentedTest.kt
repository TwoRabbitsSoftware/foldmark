// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-29 (M9c), **the font check** (the evidence for WO-27's font result): flowing samples in Serbian Latin and Cyrillic, Greek, and in scripts the built-in fonts probably lack (Armenian,
 * Georgian, Hebrew, Arabic, Devanagari, Thai, Japanese, Korean, Chinese: all place names), laid out by MuPDF of the app and drawn. The pictures are what MuPDF's own fonts make of
 * them: which script shows and which shows as boxes is read from the pictures (`evidence/fontcheck-*.png`) and is written in `OTHER-FORMATS.md`. The test itself checks only that each
 * sample opens, has a page and draws; it cannot tell a box from a letter.
 */
@RunWith(AndroidJUnit4::class)
class FontCheckInstrumentedTest {
    /**
     * MuPDF runs in the worker's process ([MuPdfWorker]), not in the app's: the fonts it loads for twelve scripts are 120 MB of native memory that nothing gives back, and the memory budget test
     * measures the app's process (see [MuPdfWorkerService]).
     */
    @Test fun theFontCheckSamplesAreDrawnAndTheirPicturesKept() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nativeBefore = android.os.Debug.getNativeHeapAllocatedSize()
        val out = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        MuPdfWorker(context).use { worker ->
            for (name in listOf("fontcheck.html", "fontcheck.txt", "fontcheck.md", "fontcheck.docx")) {
                val file = Fixtures.copyOtherTo(context, name, File(context.cacheDir, "fontcheck"))
                val result = worker.render(file.path, layoutW = 420f, layoutH = 720f, em = 14f, scale = 2f, maxPages = 3, pngPrefix = File(out, "fontcheck-${name.substringAfterLast('.')}-").path)
                assertTrue("$name has a page", result.pages > 0)
                assertTrue("$name drew its pages", result.shown.isNotEmpty() && result.shown.all { it.png != null })
            }
        }
        val grew = (android.os.Debug.getNativeHeapAllocatedSize() - nativeBefore) / (1024 * 1024)
        assertTrue("the font check left no MuPDF in the app's process (its native heap grew by $grew MB; in the process of its own it is the worker's)", grew < 40)
    }

    // ---------------------------------------------------------------- the font check finds a missing glyph by itself (the review's NIT-2)

    /** One character on a page of its own, large: the digest of its picture (equal pictures, equal digests) and how many pixels are not white. */
    private class Picture(val sha: String, val ink: Int)

    /** Draws [character] alone, large, **in the MuPDF worker's process** (see [MuPdfWorker]: hundreds of letters would leave the phone's fonts in the process the memory budget test measures). */
    private fun pictureOf(worker: MuPdfWorker, character: String, folder: File): Picture {
        val html = "<html><body><p style=\"font-size:48px\">$character</p></body></html>"
        val file = File(folder, "one.html").also { it.writeText(html) }
        val page = worker.render(file.path, layoutW = 200f, layoutH = 200f, em = 12f, scale = 1f, maxPages = 1, inkBelow = 200).shown.first()
        return Picture(page.sha, page.ink)
    }

    /**
     * **A letter with no glyph is found by the test, not by eye.** MuPDF 1.28.5 draws a character that no font has as **nothing** (a blank, not a box: seen on `pdf-phone`), and a font could
     * draw its `.notdef` box instead; either way the picture of that letter is the picture of a letter that surely has no font (here U+E000 and U+17000, a private-use and a Tangut character) or has no ink.
     * Every distinct letter of the font check's lines (`fontcheck.txt`, the same lines as the other samples) is drawn alone, large, and must **differ from those two pictures and have ink**. The test says which
     * letters of which script are missing; it first proves the method (the two reference letters are blank or equal each other, a Latin letter and a Greek one are not).
     *
     * **Known limit (the review's NIT-1, round 2): a `.notdef` box is caught only when it is pixel-identical to the box of the two reference letters, or has too little ink.** Today that is enough: MuPDF 1.28.5 draws
     * a missing glyph as nothing (a blank: the ink count catches it, on `pdf-phone` and `pdf-phone-api29`). A box from another fallback font than the references' would count as a glyph. A rule by shape (the ink's
     * bounding box is a hollow rectangle) was weighed and **not** added: real letters are hollow rectangles too (the Hebrew final mem, the Chinese and Japanese kou), so it would flag letters of the check's own
     * lines. If MuPDF ever draws boxes, compare against that fallback font's box as well.
     */
    @Test fun everyLetterOfTheFontCheckHasAGlyphOfItsOwn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nativeBefore = android.os.Debug.getNativeHeapAllocatedSize()
        MuPdfWorker(context).use { worker -> checkEveryLetter(context, worker) }
        val grew = (android.os.Debug.getNativeHeapAllocatedSize() - nativeBefore) / (1024 * 1024)
        assertTrue("the letter check left no MuPDF in the app's process (its native heap grew by $grew MB)", grew < 40)
    }

    private fun checkEveryLetter(context: android.content.Context, worker: MuPdfWorker) {
        val folder = File(context.cacheDir, "fontcheck-letters").also { it.mkdirs() }
        val missingA = pictureOf(worker, "&#xE000;", folder)
        val missingB = pictureOf(worker, "&#x17000;", folder)
        fun missing(p: Picture) = p.ink < MIN_INK || p.sha == missingA.sha || p.sha == missingB.sha
        assertTrue("the method: a private-use letter has no glyph (ink ${missingA.ink})", missing(missingA))
        assertTrue("the method: a Tangut letter has no glyph (ink ${missingB.ink})", missing(missingB))
        assertTrue("the method: a Latin letter has one", !missing(pictureOf(worker, "A", folder)))
        assertTrue("the method: a Greek letter has one", !missing(pictureOf(worker, "&#x3A9;", folder)))
        val lines = Fixtures.copyOtherTo(context, "fontcheck.txt", folder).readLines(Charsets.UTF_8).filter { ": " in it }.map { it.substringBefore(": ") to it.substringAfter(": ") }
        val absent = ArrayList<String>()
        val report = ArrayList<String>()
        var checked = 0
        for ((script, text) in lines) {
            val gaps = LinkedHashSet<String>()
            val letters = text.codePoints().toArray().filter { !Character.isWhitespace(it) }.distinct()
            for (cp in letters) {
                val c = String(Character.toChars(cp))
                checked++
                if (missing(pictureOf(worker, "&#x${Integer.toHexString(cp)};", folder))) gaps += c
            }
            report += "$script: ${letters.size} letters, ${if (gaps.isEmpty()) "every one has a glyph" else "NO GLYPH for " + gaps.joinToString("")}"
            if (gaps.isNotEmpty()) absent += "$script: ${gaps.joinToString("")}"
        }
        android.util.Log.i("FONT-CHECK", report.joinToString("\n"))
        File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }.let { File(it, "fontcheck-letters.txt").writeText(report.joinToString("\n") + "\n") }
        assertTrue("$checked letters checked; letters with no glyph (a script that would show as blanks or boxes):\n" + absent.joinToString("\n"), absent.isEmpty())
    }

    private companion object {
        /** Fewer dark pixels than this on a 48 px letter is nothing drawn. */
        const val MIN_INK = 15
    }
}
