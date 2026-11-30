// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * F-43 (the setting "Author name for annotations") against the real MuPDF engine in its own process. A mark the app makes (a text markup, a pen stroke, a typed signature) is written with an author
 * (`/T`) only when the person has typed a name in Settings; left blank, **no author is written, and never any other name**. Every saved file is left in `evidence/author-name/` for
 * `scripts\pdf-checks\check-pdf.ps1` (qpdf and Poppler), and the files with a name are also read back with qpdf from the computer side.
 *
 * What a saved file holds is read by opening it with MuPDF in this process: per annotation, whether it has an author and what it says. The sample name is a place name with a letter outside ASCII.
 */
@RunWith(AndroidJUnit4::class)
class AuthorNameInstrumentedTest {
    private val engine get() = app().engine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var work: File
    private lateinit var evidence: File
    private val sessions = mutableListOf<DocumentSession>()
    private var ledgers = 0
    private var ids = 0

    private val yellow = 0xFFFFEB3B.toInt()
    private val navy = 0xFF14213D.toInt()

    @Before fun setUp() {
        resetApp()
        com.artifex.mupdf.fitz.Context.init()
        work = File(app().filesDir, "f43-tests").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        evidence = File(app().getExternalFilesDir("evidence"), "author-name").also { it.mkdirs() }
        setNameAndWait("")
    }

    @After fun tearDown() {
        runBlocking { sessions.forEach { runCatching { it.close() } } }
        scope.cancel()
        work.deleteRecursively()
        resetApp()
    }

    companion object {
        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "author-name").deleteRecursively()
        }

        private const val NAME = "Šabac Studio"
    }

    // ---------------------------------------------------------------- helpers

    private fun open(file: File): DocumentSession =
        DocumentSession(DocumentId("doc"), engine, scope, null, edits = FileEditLedger(DocumentId("doc"), File(work, "ledger-${ledgers++}"))).also {
            it.reloadHook = com.tworabbitssoftware.foldmark.feature.annotate.JournalReplay(engine)
            sessions += it
            assertTrue(runBlocking { it.open(fileSource(file), null) } is OpenResult.Opened)
        }

    private fun copyOf(name: String): File = Fixtures.copyTo(app(), name, File(work, "docs"))

    private fun waitUntil(what: String, timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun newId() = AnnotationId("fm-author-${ids++}")

    private fun ink(session: DocumentSession, y: Float = 300f): AnnotationId = newId().also {
        runBlocking { session.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(100f, y), InkPoint(160f, y + 30f), InkPoint(240f, y + 10f))), navy, 3f, 1f, it)) }
    }

    private fun markup(session: DocumentSession): AnnotationId = newId().also {
        val quads = listOf(Quad(100f, 100f, 220f, 100f, 100f, 118f, 220f, 118f))
        runBlocking { session.perform(EditOp.AddMarkup(0, MarkupKind.Highlight, quads, yellow, 0.4f, it)) }
    }

    private fun signature(session: DocumentSession): AnnotationId = newId().also {
        runBlocking { session.perform(EditOp.AddTypedSignature(0, PageRect(100f, 500f, 300f, 560f), "Čačak Ćuprija", TypeStyle.Caveat, navy, it)) }
    }

    private fun authorOf(session: DocumentSession, id: AnnotationId): String? = runBlocking { session.annotation(id) }!!.author

    /** Sets the name the way Settings does and waits until the engine has it: a probe mark is made until it carries what is expected (the push to the engine is a moment behind). */
    private fun setNameAndWait(name: String, reset: Boolean = false) {
        if (reset) app().settings.resetAll() else app().settings.setAuthorName(name)
        waitForEngineName(name)
    }

    /** Waits until the engine writes [name] (none for a blank one): a probe mark is made until it carries what is expected. */
    private fun waitForEngineName(name: String) {
        val expected = com.tworabbitssoftware.foldmark.core.model.AuthorName.toWrite(name)
        val probeFile = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().filesDir, "f43-probe").also { it.mkdirs() })
        val probe = DocumentSession(DocumentId("probe"), engine, scope, null, edits = FileEditLedger(DocumentId("probe"), File(app().filesDir, "f43-probe/ledger-${ledgers++}")))
        try {
            assertTrue(runBlocking { probe.open(fileSource(probeFile), null) } is OpenResult.Opened)
            waitUntil("the engine writes ${expected ?: "no author"}") { authorOf(probe, ink(probe)) == expected }
        } finally {
            runBlocking { runCatching { probe.close() } }
            File(app().filesDir, "f43-probe").deleteRecursively()
        }
    }

    private fun save(session: DocumentSession, name: String): File {
        val out = File(evidence, "$name.pdf")
        val written = runBlocking { session.writeNewVersion(out) }
        assertTrue("reopened and checked", written.write.reopenedOk)
        return out
    }

    /** What a saved file holds for every mark of ours (not links, pop-ups or fields): its name, whether it has an author, and the author. */
    private data class Mark(val type: Int, val name: String?, val hasAuthor: Boolean, val author: String?)

    private fun marksIn(file: File): List<Mark> {
        val document = Document.openDocument(file.path)
        try {
            val out = mutableListOf<Mark>()
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.type == PDFAnnotation.TYPE_LINK || a.type == PDFAnnotation.TYPE_POPUP || a.type == PDFAnnotation.TYPE_WIDGET) continue
                        // a mark's /T read from its own dictionary, so an empty string that was written shows too (hasAuthor alone could hide it)
                        val t = a.getObject().get("T")
                        val present = t != null && !t.isNull
                        android.util.Log.i("FOLDMARK-AUTHOR", "${a.name}: hasAuthor=${a.hasAuthor()} T=$t present=$present")
                        out += Mark(a.type, a.name, present, if (present) t!!.asString() else null)
                    }
                } finally {
                    page.destroy()
                }
            }
            return out
        } finally {
            document.destroy()
        }
    }

    // ---------------------------------------------------------------- blank: nothing is written

    /** F-43, first acceptance line: with the setting blank, the saved file has no author on a markup, a pen stroke or a typed signature. */
    @Test fun withTheNameBlankASavedMarkupPenStrokeAndTypedSignatureHaveNoAuthorAtAll() {
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val hl = markup(s)
        val pen = ink(s)
        val sig = signature(s)
        val marks = marksIn(save(s, "blank-all-kinds")).associateBy { it.name }
        assertEquals("three marks of ours", setOf(hl.value, pen.value, sig.value), marks.keys)
        for ((id, mark) in marks) {
            assertFalse("$id has no /T", mark.hasAuthor)
            assertNull("$id has no author text", mark.author)
        }
        for (id in listOf(hl, pen, sig)) assertNull("the engine reports no author for $id (SH-06 shows no author line)", authorOf(s, id))
    }

    /** Spaces and line breaks only are blank too: nothing is written, not an empty author. */
    @Test fun aNameOfOnlySpacesIsBlankAndWritesNothing() {
        setNameAndWait("   ")
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val pen = ink(s)
        val marks = marksIn(save(s, "spaces-only"))
        assertFalse(marks.single { it.name == pen.value }.hasAuthor)
    }

    // ---------------------------------------------------------------- a name: written and read back

    /** F-43, second acceptance line: "Šabac Studio" is written as the author of each kind of mark, and read back (by MuPDF here, by qpdf on the computer). */
    @Test fun aNameIsWrittenOnAMarkupPenStrokeAndTypedSignatureAndReadBack() {
        setNameAndWait(NAME)
        val original = copyOf(Fixtures.PLAIN_TEXT)
        val s = open(original)
        val hl = markup(s)
        val pen = ink(s)
        val sig = signature(s)
        for (id in listOf(hl, pen, sig)) assertEquals("the engine reports the author of $id (SH-06 shows it)", NAME, authorOf(s, id))
        val out = save(s, "name-all-kinds")
        val marks = marksIn(out).associateBy { it.name }
        for (id in listOf(hl, pen, sig)) {
            assertTrue("${id.value} has /T", marks.getValue(id.value).hasAuthor)
            assertEquals("${id.value}'s /T reads back", NAME, marks.getValue(id.value).author)
        }
        // the saved file read again by a new session shows the same
        val again = open(out)
        for (id in listOf(hl, pen, sig)) assertEquals(NAME, authorOf(again, id))
    }

    /** The name is the engine's from the moment it is typed, not the document's: a mark made before the change keeps its author, a mark made after carries the new one, and a blank stops it. */
    @Test fun changingTheNameAffectsOnlyTheMarksMadeAfterwardsAndBlankStopsIt() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val none = ink(s, 100f)
        setNameAndWait("Čačak")
        val first = ink(s, 200f)
        setNameAndWait(NAME)
        val second = ink(s, 300f)
        setNameAndWait("")
        val blank = ink(s, 400f)
        val marks = marksIn(save(s, "changed-name")).associateBy { it.name }
        assertFalse(marks.getValue(none.value).hasAuthor)
        assertEquals("Čačak", marks.getValue(first.value).author)
        assertEquals(NAME, marks.getValue(second.value).author)
        assertFalse("a blank name writes nothing again", marks.getValue(blank.value).hasAuthor)
    }

    /** A name with a line break or a tab, or a very long one, is cleaned the way the setting keeps it (one line, at most 100 letters). */
    @Test fun aNameIsWrittenAsTheSettingKeepsItOnOneLineAndCut() {
        setNameAndWait("  Šabac\nStudio\t ")
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val pen = ink(s)
        assertEquals("Šabac Studio", marksIn(save(s, "cleaned-name")).single { it.name == pen.value }.author)
        setNameAndWait("Ž".repeat(150))
        val long = ink(s, 400f)
        assertEquals("Ž".repeat(100), marksIn(save(s, "long-name")).single { it.name == long.value }.author)
    }

    // ---------------------------------------------------------------- the engine process dies

    /** The name is the person's, not the engine process's: a new engine process (after a kill) is told it before the first mark, and a replayed mark carries it. */
    @Test fun aNewEngineProcessAfterAKillStillWritesTheName() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val before = ink(s, 100f)
        val killedPid = enginePid()!!
        val reloads = s.reloads.value
        Process.killProcess(killedPid)
        waitUntil("the session reloaded") { s.reloads.value > reloads && s.state.value is SessionState.Open }
        assertTrue("a different process now", enginePid() != killedPid)
        val after = ink(s, 300f)
        val marks = marksIn(save(s, "after-kill")).associateBy { it.name }
        assertEquals("the replayed mark", NAME, marks.getValue(before.value).author)
        assertEquals("the new mark", NAME, marks.getValue(after.value).author)
    }

    // ---------------------------------------------------------------- Reset all settings

    /**
     * The pushes to the engine keep their order (the reviewer's NIT-1, rq-ea1228d47cd5): a name kept and "Reset all settings" at once, many times over, always leaves the engine on **blank** (the last thing the person did).
     * (A race: with the pushes unordered a run can pass by luck; with the lock in SettingsData it cannot fail.)
     */
    @Test fun aNameKeptAndThenResetAtOnceLeavesTheEngineOnBlankEveryTime() {
        repeat(40) { i ->
            app().settings.setAuthorName("Šabac " + i)
            app().settings.resetAll()
        }
        waitForEngineName("")
        Thread.sleep(2_000) // the last pushes are still on their way when the first probe passes: look again after they are done
        waitForEngineName("")
        assertEquals("", app().home.prefs.authorName)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val pen = ink(s)
        assertFalse("the mark made after carries no author", marksIn(save(s, "keep-then-reset")).single { it.name == pen.value }.hasAuthor)
    }

    /** "Reset all settings" makes the name blank: the marks made after it carry none, and the stored setting is blank (kept after a restart as blank). */
    @Test fun resetAllSettingsMakesTheNameBlankAndLaterMarksCarryNone() {
        setNameAndWait(NAME)
        assertEquals(NAME, app().home.prefs.authorName)
        setNameAndWait("", reset = true)
        assertEquals("", app().home.prefs.authorName)
        assertEquals("the setting's state is blank too", "", app().settings.state.value.authorName)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val pen = ink(s)
        assertFalse(marksIn(save(s, "after-reset")).single { it.name == pen.value }.hasAuthor)
    }

    /** The stored name is the one Settings shows after the app asks the file again (what a restart does). */
    @Test fun theStoredNameIsWhatSettingsShowsAfterTheFileIsReadAgain() {
        setNameAndWait(NAME)
        val fresh = com.tworabbitssoftware.foldmark.data.store.RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv"))
        assertEquals(NAME, fresh.authorName)
    }

    // ---------------------------------------------------------------- a replayed mark takes the name set now (the lead's decision; the journal holds no copy of the name)

    private fun killEngineAndWaitForReload(session: DocumentSession) {
        val before = session.reloads.value
        Process.killProcess(enginePid()!!)
        waitUntil("the session reloaded") { session.reloads.value > before && session.state.value is SessionState.Open }
    }

    /** How many marks of a saved file have a /T that is a text string, counted in the file's own bytes (an object nobody lists any more counts too). */
    private fun authorsInTheBytesOf(file: File): Int = Regex("/T\\s*<feff", RegexOption.IGNORE_CASE).findAll(String(file.readBytes(), Charsets.ISO_8859_1)).count()

    /**
     * The name is a choice the person can change, and the journal holds no copy of it: **a mark that is made again from the journal (the engine was killed) takes the name set at that moment**. If the name was taken away
     * before, the marks come back without it. A mark made after has the name too.
     */
    @Test fun aReplayedMarkTakesTheNameSetAtTheReplayAndNoneIfTheNameWasTakenAway() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val made = ink(s, 100f)
        setNameAndWait("")
        killEngineAndWaitForReload(s)
        val after = ink(s, 300f)
        val marks = marksIn(save(s, "name-taken-away-before-replay")).associateBy { it.name }
        assertFalse("the name was taken away before the replay: the mark comes back without it", marks.getValue(made.value).hasAuthor)
        assertFalse("a mark made after has none either", marks.getValue(after.value).hasAuthor)
        assertEquals("and the journal file holds no copy of the name", false, journalFilesHold(NAME))
    }

    /** A name set after the kill goes on the replayed older marks: their own name, by their own choice (rare and harmless). */
    @Test fun aNameSetBeforeTheReplayGoesOnTheReplayedMarksAndOnLaterOnes() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val first = ink(s, 100f)
        setNameAndWait(NAME)
        killEngineAndWaitForReload(s)
        val third = ink(s, 300f)
        val marks = marksIn(save(s, "name-set-before-replay")).associateBy { it.name }
        assertEquals(NAME, marks.getValue(first.value).author)
        assertEquals(NAME, marks.getValue(third.value).author)
    }

    /** True when any file under the test's ledgers holds [text] (as UTF-8 or as the hex the journal uses for free text). */
    private fun journalFilesHold(text: String): Boolean {
        val hex = text.toByteArray(Charsets.UTF_8).joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it) }
        return work.walkTopDown().filter { it.isFile && "ledger" in it.path }.any { f -> val t = f.readText(Charsets.ISO_8859_1); text in t || hex in t }
    }

    // ---------------------------------------------------------------- a deleted mark must not keep the name in the saved file (OD-33)

    @Test fun aDeletedMarkHasNoAuthorInTheSavedFileAndUndoPutsItBack() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val deleted = markup(s)
        val kept = ink(s, 300f)
        runBlocking { s.deleteAnnotation(deleted) }
        val out = save(s, "deleted-mark")
        assertEquals("only the mark that stays has the name in the file's bytes, the deleted one has none", 1, authorsInTheBytesOf(out))
        runBlocking { s.undo() }
        val back = save(s, "deleted-mark-undone")
        assertEquals("Undo puts the name back on the mark", 2, authorsInTheBytesOf(back))
        val marks = marksIn(back).associateBy { it.name }
        assertEquals(NAME, marks.getValue(deleted.value).author)
        assertEquals(NAME, marks.getValue(kept.value).author)
    }

    /** The same after a kill: the journal replays the add and the delete (which takes the name off again), and Undo still puts it back. */
    @Test fun aDeletedMarkStaysWithoutAuthorAfterAKillAndUndoStillPutsItBack() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val deleted = markup(s)
        runBlocking { s.deleteAnnotation(deleted) }
        killEngineAndWaitForReload(s)
        assertEquals("after the replay the deleted mark has no name in the bytes", 0, authorsInTheBytesOf(save(s, "deleted-mark-after-kill")))
        runBlocking { s.undo() }
        assertEquals("and Undo puts it back", 1, authorsInTheBytesOf(save(s, "deleted-mark-after-kill-undone")))
        assertEquals(NAME, marksIn(File(evidence, "deleted-mark-after-kill-undone.pdf")).single { it.name == deleted.value }.author)
    }

    /** A mark made blank and deleted has nothing to take off and nothing to put back. */
    @Test fun aBlankMarkThatIsDeletedAndRestoredStaysBlank() {
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = ink(s)
        runBlocking { s.deleteAnnotation(mark) }
        runBlocking { s.undo() }
        assertFalse(marksIn(save(s, "blank-deleted-restored")).single { it.name == mark.value }.hasAuthor)
    }

    // ---------------------------------------------------------------- the name an Undo puts back is in the engine's memory only (the lead's decision, item 3)

    /**
     * Name set, mark made, deleted, **the name cleared in Settings**, the engine killed, the journal replayed, then Undo: the mark comes back with **no** `/T`. The `/T` that Undo puts back lives in the engine process only
     * (never in the journal or any file), so a kill loses it; the replay makes the mark again with the name set now (none) and the delete takes off what is there (nothing). So clearing the name in Settings means no later
     * replay puts the old name back. (The engine's memory is not something a JVM test can reach; this is the test that can see it.)
     */
    @Test fun aMarkDeletedThenTheNameClearedThenAKillAndAReplayComesBackWithoutAnyNameOnUndo() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = markup(s)
        runBlocking { s.deleteAnnotation(mark) }
        setNameAndWait("")
        killEngineAndWaitForReload(s)
        runBlocking { s.undo() }
        val out = save(s, "deleted-name-cleared-kill-undo")
        assertEquals("no name anywhere in the file's bytes", 0, authorsInTheBytesOf(out))
        assertFalse("the mark is back and has no author", marksIn(out).single { it.name == mark.value }.hasAuthor)
        assertEquals("and the journal files hold no copy of the old name", false, journalFilesHold(NAME))
    }

    /** The same, but the name was changed instead of cleared: the mark comes back with the name set now, not the one it was made with. */
    @Test fun aMarkDeletedThenTheNameChangedThenAKillAndAReplayComesBackWithTheNameSetNowOnUndo() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = markup(s)
        runBlocking { s.deleteAnnotation(mark) }
        setNameAndWait("Čačak")
        killEngineAndWaitForReload(s)
        runBlocking { s.undo() }
        val out = save(s, "deleted-name-changed-kill-undo")
        assertEquals("Čačak", marksIn(out).single { it.name == mark.value }.author)
        assertEquals("the first name is nowhere in the file's bytes", 1, authorsInTheBytesOf(out))
        assertEquals(false, journalFilesHold(NAME))
    }

    // ---------------------------------------------------------------- another app's mark never gets the person's name (the lead's correction to item 3)

    /** The note of annotated.pdf (another app's /Text mark): its object number and its own /T. */
    private fun noteIn(file: File): Pair<Int, String?> {
        val document = Document.openDocument(file.path)
        try {
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.type != PDFAnnotation.TYPE_TEXT) continue
                        val t = a.getObject().get("T")
                        return a.getObject().asIndirect() to (if (t != null && !t.isNull) t.asString() else null)
                    }
                } finally {
                    page.destroy()
                }
            }
        } finally {
            document.destroy()
        }
        throw AssertionError("annotated.pdf has no note")
    }

    /**
     * Another app's note, deleted, the engine killed, the journal replayed, Undo: **the person's name is never written on it**, whatever the setting says. The note comes back with what the file itself says (the replayed
     * delete reads the note's own /T again from the file and Undo puts that back), and a note with no author of its own comes back with none. The same in one process, without a kill.
     */
    @Test fun anotherAppsNoteDeletedThenAKillAndAReplayComesBackWithItsOwnAuthorNeverThePersonsName() {
        setNameAndWait(NAME)
        val file = copyOf(Fixtures.ANNOTATED)
        val (obj, ownAuthor) = noteIn(file)
        val id = AnnotationId.ofObject(obj)
        val s = open(file)
        runBlocking { s.deleteAnnotation(id) }
        killEngineAndWaitForReload(s)
        runBlocking { s.undo() }
        val after = noteIn(save(s, "other-note-deleted-kill-undo"))
        assertEquals("the same note is back", obj, after.first)
        assertNotEquals("never the person's name on another app's note", NAME, after.second)
        assertEquals("it has its own author, read from the file again", ownAuthor, after.second)
        // and in one process, without a kill
        val s2 = open(Fixtures.copyTo(app(), Fixtures.ANNOTATED, File(work, "docs2")))
        runBlocking { s2.deleteAnnotation(id) }
        runBlocking { s2.undo() }
        assertEquals(ownAuthor, noteIn(save(s2, "other-note-deleted-undo")).second)
    }

    // ---------------------------------------------------------------- Undo after a REAL Save (the reviewer's FIX-1, rq-4c9b2a5712c7): the save ends in a swap of the base, which opens the saved file as a new handle and closes the old one

    /** What data/save does: write a new version, Match, swap (as `AnnotationCoreInstrumentedTest.saveAndSwap` does). Every save, manual or automatic, ends in this swap. */
    private fun realSaveAndSwap(s: DocumentSession, name: String): File {
        val saved = File(evidence, "$name.pdf")
        val written = runBlocking { s.writeNewVersion(saved) }
        runBlocking { s.edits.markSavedNotSwapped(written.coveredSeq, com.tworabbitssoftware.foldmark.core.model.OpenRecord(saved.length(), saved.lastModified(), written.write.sha256)) }
        assertTrue("the swap opened the saved file", runBlocking { s.swapBase(fileSource(saved), saved, written.coveredSeq) } is OpenResult.Opened)
        return saved
    }

    /** A mark of Foldmark's, deleted, a real Save, Undo: the mark comes back with the name it was made with (the reviewer's probe). Before the fix the old handle's memory was dropped and it came back with none. */
    @Test fun aDeletedMarkComesBackWithItsAuthorAfterARealSaveAndSwapBetweenTheDeleteAndTheUndo() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = markup(s)
        runBlocking { s.deleteAnnotation(mark) }
        val saved = realSaveAndSwap(s, "delete-save-swap")
        assertEquals("the saved file has no name on the deleted mark", 0, authorsInTheBytesOf(saved))
        runBlocking { s.undo() }
        assertEquals(NAME, marksIn(save(s, "delete-save-swap-undo")).single { it.name == mark.value }.author)
    }

    /** Two saves between the Delete and the Undo: the author is carried over each swap. */
    @Test fun aDeletedMarkComesBackWithItsAuthorAfterTwoRealSaves() {
        setNameAndWait(NAME)
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = markup(s)
        runBlocking { s.deleteAnnotation(mark) }
        realSaveAndSwap(s, "delete-save-1")
        ink(s, 500f) // an edit between the saves, so the second one has something to write
        realSaveAndSwap(s, "delete-save-2")
        runBlocking { s.undo() } // takes the pen stroke off again (the last edit)
        runBlocking { s.undo() } // and then the Delete
        assertEquals(NAME, marksIn(save(s, "delete-two-saves-undo")).single { it.name == mark.value }.author)
    }

    /** Another app's note: the same, and it comes back with ITS OWN author from the file, never the person's name. */
    @Test fun anotherAppsNoteDeletedThenARealSaveAndUndoComesBackWithItsOwnAuthorNeverThePersonsName() {
        setNameAndWait(NAME)
        val file = copyOf(Fixtures.ANNOTATED)
        val (obj, ownAuthor) = noteIn(file)
        assertNotEquals("the fixture's note has an author of its own", null, ownAuthor)
        val id = AnnotationId.ofObject(obj)
        val s = open(file)
        runBlocking { s.deleteAnnotation(id) }
        realSaveAndSwap(s, "other-note-delete-save-swap")
        runBlocking { s.undo() }
        val after = noteIn(save(s, "other-note-delete-save-swap-undo"))
        assertEquals("the same note is back", obj, after.first)
        assertNotEquals("never the person's name on another app's note", NAME, after.second)
        assertEquals("its own author", ownAuthor, after.second)
    }

    /** A blank name: the mark has none, a real Save and the Undo leave it with none (nothing is invented). */
    @Test fun aMarkMadeWithNoNameStaysWithoutOneAfterARealSaveAndUndo() {
        setNameAndWait("")
        val s = open(copyOf(Fixtures.PLAIN_TEXT))
        val mark = markup(s)
        runBlocking { s.deleteAnnotation(mark) }
        realSaveAndSwap(s, "blank-delete-save-swap")
        runBlocking { s.undo() }
        assertFalse(marksIn(save(s, "blank-delete-save-swap-undo")).single { it.name == mark.value }.hasAuthor)
    }
}
