// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentKind
import com.tworabbitssoftware.foldmark.core.model.EditJournalEntry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.FlowPlace
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.LayoutSpec
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * WO-27 (F-98), the session's side: a file that is not a PDF is **read only for good** (every edit and every save refused, nothing journaled), a flowing one is laid out for the window and again on
 * request with the reader's place kept by the chapter place and the first words, and its place note keeps the layout, the chapter place and the words. Sample places are place names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionOtherTypesTest {
    private lateinit var dir: File

    @Before fun setUp() {
        dir = java.nio.file.Files.createTempDirectory("other-types").toFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private val epub = FormatHint("application/epub+zip", "Cacak.epub")
    private val png = FormatHint("image/png", "Cuprija.png")
    private val phone = LayoutSpec(360f, 640f, 12f) // 44 words to a page by default
    private val unfolded = LayoutSpec(560f, 760f, 16f) // 39 words to a page by default

    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger = FakeLedger(), notes: PlaceNoteStore? = null) =
        DocumentSession(DocumentId("doc-flow"), engine, this, notes, retryDelayMillis = 10, edits = ledger).also { it.reloadHook = EngineReplay(engine) }

    private val ink = EditOp.AddInk(0, listOf(listOf(InkPoint(5f, 5f), InkPoint(15f, 25f))), 0xFF1E88E5.toInt(), 2f, 1f, AnnotationId("fm-ink"))

    @Test fun `a PDF opens as before, editable, kind and format PDF`() = runTest {
        val s = session(FakeEngine())
        s.open(noFile, null)
        assertEquals(DocumentKind.Pdf, s.kind.value)
        assertEquals(DocumentFormat.Pdf, s.format.value)
        assertFalse(s.readOnly.value)
        assertEquals(ReadOnlyReason.None, s.readOnlyReason.value)
        assertNull(s.currentLayout.value)
        s.close()
    }

    @Test fun `an open with a hint reports the kind and the format, and a flowing file gets the layout it was asked for`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone)
        assertEquals(DocumentKind.Flowing, s.kind.value)
        assertEquals(DocumentFormat.Epub, s.format.value)
        assertEquals(phone, s.currentLayout.value)
        assertEquals("the engine was told the hint and the layout", epub to phone, engine.lastHint to engine.lastLayout)
        assertEquals("the pages follow the layout (1,000 words, 44 to a page)", SessionState.Open(23), s.state.value)
        s.close()
    }

    @Test fun `a flowing file without a layout is laid out at the default, and a picture is fixed and has none`() = runTest {
        val s = session(FakeEngine())
        s.open(noFile, null, hint = epub)
        assertEquals(LayoutSpec.DEFAULT, s.currentLayout.value)
        s.open(noFile, null, hint = png)
        assertEquals(DocumentKind.Fixed, s.kind.value)
        assertEquals(DocumentFormat.Image, s.format.value)
        assertNull(s.currentLayout.value)
        s.close()
    }

    // ---------------------------------------------------------------- read-only: for good, and why

    @Test fun `a file that is not a PDF is read-only, every edit is refused, nothing is journaled, and nothing is held back`() = runTest {
        val ledger = FakeLedger(initialEntries = 2) // earlier entries of this document id: a PDF would hold or replay them, this file must not touch them
        val engine = FakeEngine()
        val s = session(engine, ledger)
        s.open(noFile, null, hint = epub, layout = phone)
        assertTrue(s.readOnly.value)
        assertEquals("the journal's own question is not asked", 0, s.unreplayedCount.value)
        assertFalse(s.awaitingAnswer.value)
        val before = ledger.calls.toList()
        for (what in listOf<suspend () -> Unit>({ s.perform(ink) }, { s.applyEdit(ink) { } }, { s.deleteAnnotation(AnnotationId("fm-ink")) }, { s.undo() }, { s.redo() })) {
            try {
                what()
                fail("an edit of a file that is not a PDF must be refused")
            } catch (e: FormatReadOnlyException) {
                assertEquals(DocumentFormat.Epub, e.format)
            }
        }
        assertEquals("no journal entry, no mark", before, ledger.calls)
        assertEquals("the engine was never asked to edit", 0, engine.writeCalls)
        s.close()
    }

    @Test fun `a file that is not a PDF is never saved, the write, the save wrapper (an automatic save too) and the swap are refused`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = png)
        val refused = mutableListOf<String>()
        try { s.writeNewVersion(File(dir, "new.pdf")) } catch (_: FormatReadOnlyException) { refused += "write" }
        try { s.runSave { } } catch (_: FormatReadOnlyException) { refused += "save" }
        try { s.runSave(locksEditing = false) { } } catch (_: FormatReadOnlyException) { refused += "automatic save" }
        try { s.swapBase(noFile) } catch (_: FormatReadOnlyException) { refused += "swap" }
        assertEquals(listOf("write", "save", "automatic save", "swap"), refused)
        assertEquals(0, engine.writeCalls)
        s.close()
    }

    @Test fun `the refusal is a read-only exception, so every caller that handles the journal's read-only state handles it`() = runTest {
        val s = session(FakeEngine())
        s.open(noFile, null, hint = epub)
        try {
            s.perform(ink)
            fail("refused")
        } catch (e: DocumentReadOnlyException) {
            assertTrue(e is FormatReadOnlyException)
        }
        s.close()
    }

    @Test fun `opening a PDF after an EPUB in the same session makes it editable again`() = runTest {
        val s = session(FakeEngine())
        s.open(noFile, null, hint = epub)
        assertTrue(s.readOnly.value)
        s.open(noFile, null)
        assertFalse(s.readOnly.value)
        assertEquals(DocumentKind.Pdf, s.kind.value)
        assertEquals(ReadOnlyReason.None, s.readOnlyReason.value)
        s.close()
    }

    @Test fun `the read-only reason is none for a PDF, held back for a journal that could not be put in, and format for an EPUB, and readOnly is true for both reasons`() = runTest {
        val pdf = session(FakeEngine())
        pdf.open(noFile, null)
        assertEquals(ReadOnlyReason.None, pdf.readOnlyReason.value)
        assertFalse(pdf.readOnly.value)
        pdf.close()
        // a PDF opened without its journal (its working copy is gone): read-only because earlier changes are held back
        val held = session(FakeEngine(), FakeLedger(initialEntries = 1))
        held.open(noFile, null, replayJournal = false)
        assertEquals(ReadOnlyReason.HeldBack, held.readOnlyReason.value)
        assertTrue("no edit and no save, as before", held.readOnly.value)
        held.close()
        val book = session(FakeEngine(), FakeLedger(initialEntries = 1))
        book.open(noFile, null, hint = epub)
        assertEquals("the held-back note's condition is false: the reason is the format", ReadOnlyReason.Format, book.readOnlyReason.value)
        assertTrue(book.readOnly.value)
        assertEquals(0, book.unreplayedCount.value)
        book.close()
    }

    @Test fun `readOnly and readOnlyReason are the same flows at every read, so a screen that collects them does not resubscribe`() = runTest {
        val s = session(FakeEngine())
        assertSame(s.readOnly, s.readOnly)
        assertSame(s.readOnlyReason, s.readOnlyReason)
        s.close()
    }

    @Test fun `a reload of a file that is not a PDF puts none of the journal entries of its id into it`() = runTest {
        val engine = FakeEngine()
        val s = session(engine, FakeLedger(initialEntries = 2))
        var given: List<EditJournalEntry>? = null
        s.reloadHook = object : ReloadHook {
            override suspend fun onReloaded(handle: DocumentHandle, entries: List<EditJournalEntry>) {
                given = entries
            }
        }
        s.open(noFile, null, hint = epub, layout = phone)
        engine.dieOnNextRender = true
        s.renderTile(com.tworabbitssoftware.foldmark.engine.api.TileRequest(0, 1f, 0, 0, 10, 10)) // the engine dies, the session reloads and draws again
        assertEquals("the reload happened and the hook was asked", emptyList<EditJournalEntry>(), given)
        s.close()
    }

    // ---------------------------------------------------------------- the layout and the place

    @Test fun `laying out again keeps the reader's place, drops the pictures and the page sizes, and says the new page count`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone) // 44 words a page: page 10 starts at word 440
        s.updatePlace(Place(page = 10, centerX = 0.5f, centerY = 0.25f, zoom = 1.5f))
        val revision = s.revision.value
        s.pageSize(3)
        val pages = s.layOut(unfolded) // 39 words a page: word 440 is on page 11
        assertEquals((1_000 + 38) / 39, pages)
        assertEquals(SessionState.Open(pages), s.state.value)
        assertEquals("the page that holds the same text", 11, s.place.value.page)
        assertEquals("zoom stays, the top of the page is the place", Place(11, 0.5f, 0f, 1.5f), s.place.value)
        assertEquals(unfolded, s.currentLayout.value)
        assertEquals("every picture is dropped", revision + 1, s.revision.value)
        assertNull("the page sizes of the old layout are forgotten", s.knownPageSize(3))
        s.close()
    }

    /** WO-28 step 5 (F-98, cycle 59): the pages of the jump-back steps are asked about before the layout and found after it by the same restore rule as the reader's own place. */
    @Test fun `a re-layout finds the pages the jump-back steps stood on, by the restore rule, and answers in the order asked`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone) // 44 words a page
        s.updatePlace(Place(page = 20, centerX = 0.5f, centerY = 0f, zoom = 1f))
        val done = s.layOutRemapping(unfolded, listOf(10, 4, 10)) // 39 words a page: word 440 (page 10 before) is on page 11, word 176 (page 4 before) is on page 4
        assertEquals((1_000 + 38) / 39, done.pageCount)
        assertEquals("each page asked about, where its text is now, in the order asked (a page twice gives the same answer)", listOf(11, 4, 11), done.pages)
        assertEquals("the reader's own place is moved as before: word 880 is on page 22", 22, s.place.value.page)
        assertEquals("and the answer says so, for the viewer to scroll there", 22, done.readerPage)
        s.close()
    }

    @Test fun `the pages asked about come back as they were for the same layout and for a file that does not flow`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone)
        assertEquals(listOf(3, 9), s.layOutRemapping(phone, listOf(3, 9)).pages)
        assertEquals("the reader's page is the place's", s.place.value.page, s.layOutRemapping(phone, emptyList()).readerPage)
        s.open(noFile, null, hint = png)
        assertEquals(listOf(1), s.layOutRemapping(unfolded, listOf(1)).pages)
        s.close()
    }

    @Test fun `the same layout again is no work, and a PDF or a fixed file is not laid out`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone)
        s.layOut(phone)
        assertEquals(0, engine.layoutCalls)
        s.open(noFile, null, hint = png)
        assertEquals(3, s.layOut(unfolded))
        s.open(noFile, null)
        assertEquals(3, s.layOut(unfolded))
        assertEquals(0, engine.layoutCalls)
        s.close()
    }

    @Test fun `a reload after the engine died opens at the layout the reader has now, with the same hint`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone)
        s.layOut(unfolded)
        engine.dieOnNextRender = true
        s.renderTile(com.tworabbitssoftware.foldmark.engine.api.TileRequest(0, 1f, 0, 0, 10, 10)) // the engine dies, the session reloads and draws again
        assertEquals(unfolded, engine.lastLayout)
        assertEquals(epub, engine.lastHint)
        assertEquals(DocumentKind.Flowing, s.kind.value)
        assertTrue("still read-only after the reload", s.readOnly.value)
        s.close()
    }

    @Test fun `the engine dies in the middle of a re-layout and the place is still found in the new layout`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null, hint = epub, layout = phone)
        s.updatePlace(Place(page = 10, centerX = 0.5f, centerY = 0f, zoom = 1f)) // word 440
        engine.dieOnNextLayout = true
        s.layOut(unfolded)
        assertEquals("the reload opened at the new layout", unfolded, engine.lastLayout)
        assertEquals("the place is where word 440 is now (page 11), not page 10 of the old layout", 11, s.place.value.page)
        s.close()
    }

    // ---------------------------------------------------------------- the place note

    @Test fun `the place note of a flowing file keeps the layout, the page count, the chapter place and the first words, and another layout finds the page`() = runTest {
        val notes = PlaceNoteStore(dir)
        val first = session(FakeEngine(), notes = notes)
        first.open(noFile, null, hint = epub, layout = phone)
        first.updatePlace(Place(page = 20, centerX = 0.5f, centerY = 0.5f, zoom = 1f)) // word 880
        first.saveNoteNow()
        first.close()
        val flow = notes.loadFlow(DocumentId("doc-flow"))
        assertEquals(FlowPlace(phone, 23, 0, 20, 23, "c0l0880 c0l0881 c0l0882 c0l0883 c0l0884 c0l0885 c0l0886 c0l0887"), flow)

        // the same layout: the page number is used
        val same = session(FakeEngine(), notes = notes)
        same.open(noFile, null, hint = epub, layout = phone)
        assertEquals(20, same.place.value.page)
        same.close()

        // another layout (the window changed, the process died in between): the chapter's proportion, sharpened by the words. 880 / 39 = page 22
        val other = session(FakeEngine(), notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals(22, other.place.value.page)
        other.close()
    }

    @Test fun `a flowing file opened without a layout takes the layout its note was taken in`() = runTest {
        val notes = PlaceNoteStore(dir)
        val first = session(FakeEngine(), notes = notes)
        first.open(noFile, null, hint = epub, layout = unfolded)
        first.updatePlace(Place(page = 5, centerX = 0.5f, centerY = 0f, zoom = 1f))
        first.saveNoteNow()
        first.close()
        val engine = FakeEngine()
        val again = session(engine, notes = notes)
        again.open(noFile, null, hint = epub)
        assertEquals(unfolded, engine.lastLayout)
        assertEquals(5, again.place.value.page)
        again.close()
    }

    @Test fun `a page with no words still keeps its layout and chapter place in the note, and another layout finds it by proportion`() = runTest {
        val notes = PlaceNoteStore(dir)
        val engine = FakeEngine().also { it.book = FlowBook(listOf(1_000), wordOf = { _, _ -> "" }) } // a book of pictures: no page has a word
        val first = session(engine, notes = notes)
        first.open(noFile, null, hint = epub, layout = phone)
        first.updatePlace(Place(page = 11, centerX = 0.5f, centerY = 0f, zoom = 1f))
        first.saveNoteNow()
        first.close()
        val flow = notes.loadFlow(DocumentId("doc-flow"))
        assertEquals("the layout and the chapter place are there, the words are not", FlowPlace(phone, 23, 0, 11, 23, null), flow)
        val other = session(FakeEngine().also { it.book = FlowBook(listOf(1_000), wordOf = { _, _ -> "" }) }, notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals("11 of 23 pages is 12 of 26", 12, other.place.value.page)
        other.close()
    }

    @Test fun `a note written before the chapter place was read still holds the layout, and is found by the proportion of the whole document`() = runTest {
        val notes = PlaceNoteStore(dir)
        val first = session(FakeEngine(), notes = notes)
        first.open(noFile, null, hint = epub, layout = phone)
        first.updatePlace(Place(page = 11, centerX = 0.5f, centerY = 0f, zoom = 1f))
        first.saveNote() // at once: nothing was read yet (the reader moved on before the engine answered)
        first.close()
        val flow = notes.loadFlow(DocumentId("doc-flow"))
        assertEquals(FlowPlace(phone, 23, -1, 11, 23, null), flow)
        val other = session(FakeEngine(), notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals(12, other.place.value.page)
        other.close()
    }

    @Test fun `an EPUB of several chapters lands in the right chapter in another layout, through the note, whatever the words say`() = runTest {
        val notes = PlaceNoteStore(dir)
        val chapters = listOf(300, 300, 300)
        val engine = FakeEngine().also { it.book = FlowBook(chapters) }
        val first = session(engine, notes = notes)
        first.open(noFile, null, hint = epub, layout = phone) // 44 words a page: 7 pages a chapter
        val pagesPhone = (first.state.value as SessionState.Open).pageCount
        assertEquals(21, pagesPhone)
        first.updatePlace(Place(page = 10, centerX = 0.5f, centerY = 0f, zoom = 1f)) // chapter 1, page 3 of 7
        first.saveNoteNow()
        first.close()
        val flow = notes.loadFlow(DocumentId("doc-flow"))
        assertEquals(1, flow?.chapter)
        assertEquals(3, flow?.pageInChapter)
        assertEquals(7, flow?.chapterPages)
        val other = session(FakeEngine().also { it.book = FlowBook(chapters) }, notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded) // 39 words a page: 8 pages a chapter, so chapter 1 starts at page 8
        val shown = other.place.value.page
        assertTrue("page $shown is in chapter 1 (pages 8 to 15)", shown in 8..15)
        assertEquals("the chapter's first page plus 3/7 of its 8 pages, sharpened by the words (word 132 of chapter 1: page 3)", 8 + 3, shown)
        other.close()
    }

    /** Chapter 0 grows from 2 pages (phone) to 8 (unfolded: pictures that take a page each), chapter 1 stays at 2: **the proportion of the whole document is no longer the proportion of the chapter**. No page has a word. */
    private fun unevenChapters() = FlowBook(
        listOf(100, 100), wordOf = { _, _ -> "" },
        pageStarts = { spec, chapter, words -> if (spec == unfolded && chapter == 0) (0 until 100 step 13).toList() else (0 until words step 50).toList() },
    )

    @Test fun `with no words to help, the chapter place keeps the reader in the right chapter through a re-layout and through the note`() = runTest {
        val notes = PlaceNoteStore(dir)
        val first = session(FakeEngine().also { it.book = unevenChapters() }, notes = notes)
        first.open(noFile, null, hint = epub, layout = phone) // 4 pages: chapter 0 is pages 0 and 1, chapter 1 is pages 2 and 3
        first.updatePlace(Place(page = 3, centerX = 0.5f, centerY = 0f, zoom = 1f)) // chapter 1, its page 1 of 2
        first.saveNoteNow()
        assertEquals(FlowPlace(phone, 4, 1, 1, 2, null), notes.loadFlow(DocumentId("doc-flow")))
        val pages = first.layOut(unfolded) // 10 pages: chapter 0 is pages 0 to 7, chapter 1 is pages 8 and 9. By the whole document's proportion page 3 would be page 7: in the wrong chapter
        assertEquals(10, pages)
        assertEquals("chapter 1's first page plus its same share: page 9", 9, first.place.value.page)
        first.close()
        val other = session(FakeEngine().also { it.book = unevenChapters() }, notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals("the same through the note after a restart", 9, other.place.value.page)
        other.close()
    }

    // ---------------------------------------------------------------- the words search is what finds the page (the reviewer's MIN-2)

    /** A chapter of 1,000 words whose pages fall one way in the phone's layout (44 a page) and another in the unfolded one: **short lines first** (100 words a page, five pages), **long paragraphs after** (20 a page). */
    private fun unevenBook() = FlowBook(listOf(1_000), pageStarts = { spec, _, words ->
        if (spec == unfolded) (0 until 500 step 100).toList() + (500 until words step 20).toList() else FlowBook.uniformStarts(spec, words)
    })

    @Test fun `when the proportion and the words disagree by pages, the words' page is the place`() = runTest {
        val notes = PlaceNoteStore(dir)
        val first = session(FakeEngine().also { it.book = unevenBook() }, notes = notes)
        first.open(noFile, null, hint = epub, layout = phone)
        first.updatePlace(Place(page = 20, centerX = 0.5f, centerY = 0f, zoom = 1f)) // word 880
        first.saveNoteNow()
        first.close()
        val engine = FakeEngine().also { it.book = unevenBook() }
        val other = session(engine, notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        val pages = (other.state.value as SessionState.Open).pageCount
        assertEquals("5 pages of 100 words and 25 of 20", 30, pages)
        // word 880 is on page 5 + (880 - 500) / 20 = 24 of the unfolded layout; page 20 of 23 is, by proportion, page 26
        assertEquals("the words' page, not the proportion's (26)", 24, other.place.value.page)
        other.close()
    }

    @Test fun `the words are looked for in the chapter of the place only, nearest the estimate first`() = runTest {
        val notes = PlaceNoteStore(dir)
        // Two chapters of 300 words. The phone has 50 words a page (6 pages a chapter: chapter 1 is pages 6 to 11). The LAST page of chapter 0 holds the very words that chapter 1's page 2 starts with (a phrase of common
        // words: c1l0100 ...). In the unfolded layout chapter 0 is as it was (pages 0 to 5) and chapter 1 is five pages whose last one is long: the words are on its page 4, the proportion says its page 1, and the decoy page
        // (page 5) is nearer the estimate (page 7) than the true page (10). A search that ignores the chapter's bounds finds the decoy.
        fun book() = FlowBook(
            listOf(300, 300),
            wordOf = { chapter, index -> if (chapter == 0 && index >= 280) "c1l${(index - 280 + 100).toString().padStart(4, '0')}" else "c${chapter}l${index.toString().padStart(4, '0')}" },
            pageStarts = { spec, chapter, words -> if (spec != unfolded || chapter == 0) (0 until words step 50).toList() else listOf(0, 10, 20, 30, 40) },
        )
        val first = session(FakeEngine().also { it.book = book() }, notes = notes)
        first.open(noFile, null, hint = epub, layout = phone)
        first.updatePlace(Place(page = 8, centerX = 0.5f, centerY = 0f, zoom = 1f)) // chapter 1, its page 2: words 100 to 149
        first.saveNoteNow()
        first.close()
        assertEquals(FlowPlace(phone, 12, 1, 2, 6, "c1l0100 c1l0101 c1l0102 c1l0103 c1l0104 c1l0105 c1l0106 c1l0107"), notes.loadFlow(DocumentId("doc-flow")))
        val other = session(FakeEngine().also { it.book = book() }, notes = notes)
        other.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals("the page of chapter 1 that holds the words (its page 4 is page 10), not the decoy page of chapter 0 (5) and not the estimate (7)", 10, other.place.value.page)
        other.close()
    }

    @Test fun `with no words found the estimate stands, and so it does for an engine that cannot search`() = runTest {
        val notes = PlaceNoteStore(dir)
        notes.save(DocumentId("doc-flow"), Place(page = 11, centerX = 0.5f, centerY = 0f, zoom = 1f), FlowPlace(phone, 23, 0, 11, 23, "Cacak Cuprija Durdevdan")) // words that are on no page
        val missing = session(FakeEngine(), notes = notes)
        missing.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals("11 of 23 pages is 12 of 26", 12, missing.place.value.page)
        missing.close()
        notes.save(DocumentId("doc-flow"), Place(page = 11, centerX = 0.5f, centerY = 0f, zoom = 1f), FlowPlace(phone, 23, 0, 11, 23, "c0l0484 c0l0485"))
        val blind = FakeEngine().also { it.canSearch = false }
        val noSearch = session(blind, notes = notes)
        noSearch.open(noFile, null, hint = epub, layout = unfolded)
        assertEquals(12, noSearch.place.value.page)
        noSearch.close()
    }

    @Test fun `the first words of the page are kept as they are, letters with marks and all`() {
        val notes = PlaceNoteStore(dir)
        val id = DocumentId("doc-flow")
        val words = "Čačak Ćuprija Đurđevdan Šabac Žabalj + 100% a/b?"
        notes.save(id, Place(page = 3, centerX = 0.5f, centerY = 0f, zoom = 1f), FlowPlace(phone, 23, 0, 3, 23, words))
        assertEquals(FlowPlace(phone, 23, 0, 3, 23, words), notes.loadFlow(id))
        assertEquals(3, notes.load(id)?.page)
    }

    @Test fun `a PDF's note has no flow line, and a damaged flow line is no flow`() = runTest {
        val notes = PlaceNoteStore(dir)
        val s = session(FakeEngine(), notes = notes)
        s.open(noFile, null)
        s.updatePlace(Place(page = 2, centerX = 0.5f, centerY = 0.5f, zoom = 1f))
        s.saveNoteNow()
        s.close()
        val id = DocumentId("doc-flow")
        assertEquals(2, notes.load(id)?.page)
        assertNull(notes.loadFlow(id))
        notes.fileFor(id).appendText("flow 360 640 twelve 23 0 3 23 -\n")
        assertNull("a damaged third line is no flow, and the place still reads", notes.loadFlow(id))
        assertEquals(2, notes.load(id)?.page)
        notes.fileFor(id).writeText("foldmark-place 1\n2 0.5 0.5 1.0\nflow 1 1 1 23 0 3 23 -\n")
        assertNull("a layout out of range is no flow", notes.loadFlow(id))
        notes.fileFor(id).writeText("foldmark-place 1\n2 0.5 0.5 1.0\nflow 360 640 12 23 0 30 23 -\n")
        assertNull("a place outside its chapter is no flow", notes.loadFlow(id))
    }

    // ---------------------------------------------------------------- a picture is drawn once as it opens (F-98, cycle 66)

    private suspend fun TestScope.openedAs(engine: FakeEngine, hint: FormatHint, pages: Int): DocumentSession {
        val s = session(engine)
        s.open(FakeFile(pages), null, hint = hint)
        return s
    }

    @Test fun `a picture is drawn once as it opens, at the page list's preview size, and the viewer takes that picture once`() = runTest {
        val engine = FakeEngine()
        val s = openedAs(engine, png, 1)
        assertEquals(SessionState.Open(1), s.state.value)
        assertEquals("drawn once", 1, engine.renderCalls)
        val picture = s.takeOpeningPicture()!!
        assertEquals(0, picture.request.page)
        assertEquals(OPENING_PICTURE_WIDTH_PX, picture.request.width)
        assertEquals("595 x 842 pt at 160 px wide", 226, picture.request.height)
        assertEquals(160f / 595f, picture.request.scale, 0.0001f)
        assertNull("and only once", s.takeOpeningPicture())
        s.close()
    }

    @Test fun `a picture that cannot be drawn is a picture that cannot be opened, D-04 with the picture, and the viewer never shows`() = runTest {
        val engine = FakeEngine().also { it.renderFailure = java.io.IOException("page 1 could not be drawn") }
        val s = openedAs(engine, png, 1)
        assertEquals(SessionState.Failed(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.NotSupported, "Image"), s.state.value)
        assertNull(s.takeOpeningPicture())
        assertTrue("no document is left open in the engine", engine.openDocuments.isEmpty())
        s.close()
    }

    @Test fun `the engine dying while a picture is drawn at opening is the same failure, not a reload loop`() = runTest {
        val engine = FakeEngine().also { it.renderFailure = com.tworabbitssoftware.foldmark.engine.api.EngineDiedException(1L) }
        val s = openedAs(engine, png, 1)
        assertEquals(SessionState.Failed(com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason.NotSupported, "Image"), s.state.value)
        assertEquals("one try, no second", 1, engine.renderCalls)
        s.close()
    }

    @Test fun `a picture of several pages is checked by its first page, and the others are not drawn at opening`() = runTest {
        val engine = FakeEngine()
        val s = openedAs(engine, FormatHint("image/tiff", "Sabac.tif"), 3)
        assertEquals(SessionState.Open(3), s.state.value)
        assertEquals(1, engine.renderCalls)
        s.close()
    }

    @Test fun `a PDF, a book and an XPS are not drawn at opening`() = runTest {
        for ((hint, pages) in listOf(FormatHint("application/pdf", "Cacak.pdf") to 1, epub to 1, FormatHint("application/vnd.ms-xpsdocument", "Cuprija.xps") to 1)) {
            val engine = FakeEngine()
            val s = openedAs(engine, hint, pages)
            assertTrue("$hint is open: ${s.state.value}", s.state.value is SessionState.Open)
            assertEquals("$hint: nothing drawn", 0, engine.renderCalls)
            assertNull(s.takeOpeningPicture())
            s.close()
        }
    }

    @Test fun `a picture drawn at opening and never taken is let go when the document closes`() = runTest {
        val s = openedAs(FakeEngine(), png, 1)
        s.close()
        assertNull(s.takeOpeningPicture())
    }
}
