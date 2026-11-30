// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.PlaceNoteStore
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * WO-27, the place note across a **real process death**, driven by the host like `InkKillInstrumentedTest` (`scripts/android/kill-scenarios.ps1 -Only e2e-flow-place`):
 *
 *   am instrument -e class ...FlowPlaceKillInstrumentedTest -e scenario e2e-flow-place -e phase start     (opens a long book at the phone's layout, goes to a page, writes the place note, waits to be killed)
 *   kill -9 <the app's process>
 *   am instrument -e class ...FlowPlaceKillInstrumentedTest -e scenario e2e-flow-place -e phase verify    (opens the same book again at ANOTHER layout: the place is where the bookmark finds the same text)
 *
 * No Compose rule and no screen: the session and the engine are the app's own, as in the other kill scenarios. Without the arguments the test is skipped.
 */
class FlowPlaceKillInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir get() = File(context.filesDir, "kill-scenarios/$SCENARIO")
    private val phone = LayoutSpec(360f, 640f, 12f)
    private val unfolded = LayoutSpec(560f, 760f, 18f)
    private val hint = FormatHint("application/epub+zip", "Cacak.epub")
    private val wordPattern = Regex("w\\d{4}")

    private fun provider(file: File) = FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }

    private fun session(notes: PlaceNoteStore) =
        DocumentSession(DocumentId("kill-flow-place"), app().engine, CoroutineScope(SupervisorJob() + Dispatchers.Default), notes)

    private suspend fun DocumentSession.wordsOf(page: Int): List<String> =
        pageText(page).blocks.flatMap { b -> b.lines.flatMap { l -> l.words.map { it.text } } }.filter { wordPattern.matches(it) }

    @Test fun scenario() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("the real-kill place-note test is started by the host script", args.getString("scenario") == SCENARIO && args.getString("phase") != null)
        if (args.getString("phase") == "start") start() else verify()
    }

    private fun start() = runBlocking {
        dir.deleteRecursively()
        dir.mkdirs()
        resetApp()
        val book = longEpub(File(dir, "book.epub"))
        val notes = PlaceNoteStore(File(dir, "notes"))
        val s = session(notes)
        val r = s.open(provider(book), null, hint = hint, layout = phone)
        assertTrue(r is OpenResult.Opened)
        val page = (s.state.value as SessionState.Open).pageCount * 2 / 3
        val word = s.wordsOf(page).first()
        s.updatePlace(Place(page, 0.5f, 0f, 1f))
        s.saveNoteNow() // what the app does when it goes to the background
        File(dir, "expected.txt").writeText("$word\n$page\n")
        // the process is killed from here on: nothing more is written
        File(dir, "REACHED").writeText(SCENARIO)
        Thread.sleep(10 * 60_000L)
    }

    private fun verify() = runBlocking {
        val expected = File(dir, "expected.txt").readLines()
        val word = expected[0]
        val notes = PlaceNoteStore(File(dir, "notes"))
        val s = session(notes)
        val r = s.open(provider(File(dir, "book.epub")), null, hint = hint, layout = unfolded) // another window than the one the note was taken in
        assertTrue(r is OpenResult.Opened)
        val shown = s.place.value.page
        val words = s.wordsOf(shown)
        android.util.Log.i("FOLDMARK-E2E", "flow place after the kill: the note was at page ${expected[1]} of the phone's layout (top word $word); the unfolded layout shows page $shown with ${words.take(3)}...")
        assertTrue("the place after the kill is where the bookmark finds the text: page $shown holds $word? ${words.take(12)}", word in words)
        assertTrue("it is not just the old page number kept (the layouts have different page counts)", shown != expected[1].toInt() || (s.state.value as SessionState.Open).pageCount == expected[1].toInt())
        assertEquals(unfolded, s.currentLayout.value)
        s.close()
    }

    private fun longEpub(file: File, paragraphs: Int = 150): File {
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
            add(
                "OEBPS/content.opf",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">\n<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:foldmark:long-epub</dc:identifier><dc:title>Cacak Cuprija</dc:title><dc:language>sr</dc:language><meta property=\"dcterms:modified\">2026-11-26T00:00:00Z</meta></metadata>\n<manifest>\n<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>\n<item id=\"c3\" href=\"ch3.xhtml\" media-type=\"application/xhtml+xml\"/>\n</manifest>\n<spine><itemref idref=\"c1\"/><itemref idref=\"c2\"/><itemref idref=\"c3\"/></spine>\n</package>\n",
            )
            add("OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body><nav epub:type=\"toc\"><ol><li><a href=\"ch1.xhtml\">Chapter 1</a></li><li><a href=\"ch2.xhtml\">Chapter 2</a></li><li><a href=\"ch3.xhtml\">Chapter 3</a></li></ol></nav></body></html>\n")
            var word = 0
            for (c in 1..3) {
                val b = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Chapter $c</title></head><body>\n<h1>Chapter $c</h1>\n")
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

    companion object {
        const val SCENARIO = "e2e-flow-place"
    }
}
