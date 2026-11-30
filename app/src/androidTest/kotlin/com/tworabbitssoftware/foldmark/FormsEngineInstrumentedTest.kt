// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.model.XfaKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.EngineReplay
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-21 (M5a, forms) against the real MuPDF engine in its own process (F-50, F-45, M9): what the engine lists for a page, what it does for every kind of field, what it refuses, what undo and redo do,
 * what a kill does, and what a saved file holds. Every saved file stays in `evidence/forms/` for `check-pdf.ps1` (`qpdf --check` and a Poppler render of each), and `report.txt` there records what
 * MuPDF said for each test file (the XFA kinds above all). Place names only.
 */
@RunWith(AndroidJUnit4::class)
class FormsEngineInstrumentedTest {
    private val engine get() = app().engine
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var work: File
    private lateinit var evidence: File
    private val sessions = mutableListOf<DocumentSession>()
    private val handles = mutableListOf<com.tworabbitssoftware.foldmark.engine.api.DocumentHandle>()

    @Before fun setUp() {
        resetApp()
        com.artifex.mupdf.fitz.Context.init()
        work = File(app().filesDir, "wo21-tests").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        evidence = File(app().getExternalFilesDir("evidence"), "forms").also { it.mkdirs() }
    }

    @After fun tearDown() {
        runBlocking {
            sessions.forEach { runCatching { it.close() } }
            handles.forEach { runCatching { engine.close(it) } }
        }
        scope.cancel()
        work.deleteRecursively()
        resetApp()
    }

    companion object {
        /** The files of an earlier run are removed once, before the first test; every test leaves its own files. */
        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "forms").deleteRecursively()
        }

        private val report = StringBuilder()
    }

    // ---------------------------------------------------------------- helpers

    private fun copyOf(name: String): File = Fixtures.copyTo(app(), name, File(work, "docs"))

    private var ledgers = 0

    private fun session(): DocumentSession =
        DocumentSession(DocumentId("doc"), engine, scope, null, edits = FileEditLedger(DocumentId("doc"), File(work, "ledger-${ledgers++}"))).also {
            it.reloadHook = EngineReplay(engine)
            sessions += it
        }

    private fun open(file: File): DocumentSession = session().also { s -> assertTrue(runBlocking { s.open(fileSource(file), null) } is OpenResult.Opened) }

    private fun openHandle(name: String) = (runBlocking { engine.open(fixtureSource(name), null) } as OpenResult.Opened).also { handles += it.handle }

    private fun waitUntil(what: String, timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun save(session: DocumentSession, name: String): File {
        val out = File(evidence, "$name.pdf")
        val written = runBlocking { session.writeNewVersion(out) }
        assertTrue("reopened and checked", written.write.reopenedOk)
        return out
    }

    private fun note(line: String) {
        synchronized(report) {
            report.appendLine(line)
            File(evidence, "report.txt").writeText(report.toString())
        }
    }

    private fun field(session: DocumentSession, page: Int, name: String): FormField = runBlocking { session.formFields(page) }.first { it.id.value == name }

    private fun value(session: DocumentSession, page: Int, name: String) = field(session, page, name).value

    /** What a saved file holds, read with MuPDF in this process: field name to value, per the widget API. */
    private fun valuesIn(file: File): Map<String, String> {
        val document = Document.openDocument(file.path)
        try {
            val out = linkedMapOf<String, String>()
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (w in page.widgets.orEmpty()) out[w.name.orEmpty()] = w.value.orEmpty()
                } finally {
                    page.destroy()
                }
            }
            return out
        } finally {
            document.destroy()
        }
    }

    /** A check box or radio group's /V as the file holds it: a PDF **name** (`/Yes`), which is what Poppler and Acrobat read as "on"; MuPDF's own call wrote a text string for a check box. */
    private fun buttonValueObjects(file: File): Map<String, String> {
        val document = Document.openDocument(file.path)
        try {
            val out = linkedMapOf<String, String>()
            val page = document.loadPage(0) as PDFPage
            try {
                for (w in page.widgets.orEmpty()) {
                    if (w.fieldType != com.artifex.mupdf.fitz.PDFWidget.TYPE_CHECKBOX && w.fieldType != com.artifex.mupdf.fitz.PDFWidget.TYPE_RADIOBUTTON) continue
                    val own = w.getObject().get("V")
                    val v = if (own != null && !own.isNull) own else w.getObject().get("Parent")?.resolve()?.get("V")
                    out[w.name] = if (v == null || v.isNull) "none" else if (v.isName) "name:${v.asName()}" else "other:$v"
                }
            } finally {
                page.destroy()
            }
            return out
        } finally {
            document.destroy()
        }
    }

    private fun tile(session: DocumentSession, page: Int): IntArray {
        val bitmap = runBlocking { session.renderTile(TileRequest(page, 1.5f, 0, 0, 512, 512)) }
        return IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
    }

    private fun changedPixels(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }

    // ---------------------------------------------------------------- what the document is

    @Test fun theKindOfFormIsToldForEachTestFile() = runBlocking {
        val seen = linkedMapOf<String, String>()
        for (name in listOf(Fixtures.PLAIN_TEXT, Fixtures.ACROFORM, Fixtures.SIGNATURE_FIELD, Fixtures.JS_FORM, Fixtures.FORM_FIELDS, Fixtures.XFA_HYBRID, Fixtures.XFA_PURE)) {
            val opened = openHandle(name)
            val info = engine.formInfo(opened.handle)
            val fields = (0 until opened.pageCount).sumOf { engine.formFields(opened.handle, it).size }
            seen[name] = "$info, ${opened.pageCount} page(s), $fields fillable field(s)"
            note("formInfo $name: ${seen[name]}")
        }
        assertEquals("no form in a plain file", false, engine.formInfo(openHandle(Fixtures.PLAIN_TEXT).handle).hasAcroForm)
        assertEquals(XfaKind.None, engine.formInfo(openHandle(Fixtures.ACROFORM).handle).xfa)
        assertTrue(engine.formInfo(openHandle(Fixtures.ACROFORM).handle).hasAcroForm)
        assertEquals("hybrid: ${seen[Fixtures.XFA_HYBRID]}", XfaKind.Hybrid, engine.formInfo(openHandle(Fixtures.XFA_HYBRID).handle).xfa)
        assertEquals("pure: ${seen[Fixtures.XFA_PURE]}", XfaKind.Pure, engine.formInfo(openHandle(Fixtures.XFA_PURE).handle).xfa)
        // the hybrid form has fields to fill, the pure one has none
        assertEquals(2, engine.formFields(openHandle(Fixtures.XFA_HYBRID).handle, 0).size)
        assertEquals(0, engine.formFields(openHandle(Fixtures.XFA_PURE).handle, 0).size)
    }

    @Test fun everyFieldOfAPageIsListedInPageOrderWithItsDetails() = runBlocking {
        val opened = openHandle(Fixtures.FORM_FIELDS)
        val fields = engine.formFields(opened.handle, 0)
        for (f in fields) note("form-fields p1: ${f.id} ${f.kind} label='${f.label}' value='${f.value}' max=${f.maxLength} multi=${f.multiline} ro=${f.readOnly} ms=${f.multiSelect} ed=${f.editable} widgets=${f.widgets.map { it.value }} options=${f.options}")
        assertEquals(listOf("code", "note", "agree", "colour", "size", "country", "city", "towns", "ref", "last"), fields.map { it.id.value })
        val byId = fields.associateBy { it.id.value }
        assertEquals(FormFieldKind.Text, byId.getValue("code").kind)
        assertEquals(5, byId.getValue("code").maxLength)
        assertTrue(byId.getValue("note").multiline)
        assertEquals(FormFieldKind.CheckBox, byId.getValue("agree").kind)
        assertEquals(FormFields.OFF, byId.getValue("agree").value)
        assertEquals(listOf("Yes"), byId.getValue("agree").widgets.map { it.value })
        assertEquals(listOf("red", "green", "blue"), byId.getValue("colour").widgets.map { it.value })
        assertEquals(FormFields.OFF, byId.getValue("colour").value)
        assertEquals("small", byId.getValue("size").value)
        assertEquals(listOf("RS", "DE", "JP"), byId.getValue("country").options.map { it.value })
        assertEquals(listOf("Serbia", "Germany", "Japan"), byId.getValue("country").options.map { it.label })
        assertTrue(byId.getValue("city").editable)
        assertEquals(listOf("Čačak", "Šabac", "Žabalj"), byId.getValue("city").options.map { it.value })
        assertTrue(byId.getValue("towns").multiSelect)
        assertEquals(FormFieldKind.List, byId.getValue("towns").kind)
        assertEquals(4, byId.getValue("towns").options.size)
        assertTrue(byId.getValue("ref").readOnly)
        assertEquals("REF-001", byId.getValue("ref").value)
        assertEquals("a tooltip is the label", "Code, at most 5 characters", byId.getValue("code").label)
        // every widget has a place on the page
        assertTrue(fields.all { f -> f.widgets.all { it.rect.right > it.rect.left && it.rect.bottom > it.rect.top } })
        // page 2: the qualified name
        assertEquals(listOf("section.p2name"), engine.formFields(opened.handle, 1).map { it.id.value })
    }

    // ---------------------------------------------------------------- every kind, set, saved, read back

    @Test fun everyKindOfFieldTakesAValueAndTheSavedFileHoldsIt() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        val before = tile(s, 0)
        runBlocking {
            s.setField(0, FormFieldId("code"), "Valje")
            s.setField(0, FormFieldId("note"), "Prvi red\nDrugi red")
            s.setField(0, FormFieldId("agree"), "Yes")
            s.setField(0, FormFieldId("colour"), "green")
            s.setField(0, FormFieldId("size"), "large")
            s.setField(0, FormFieldId("country"), "DE")
            s.setField(0, FormFieldId("city"), "Šabac")
            s.setField(0, FormFieldId("towns"), "Kragujevac")
            s.setField(1, FormFieldId("section.p2name"), "Čačak Ćuprija Đurđevdan Šabac Žabalj")
        }
        assertEquals("Valje", value(s, 0, "code"))
        assertEquals("Yes", value(s, 0, "agree"))
        assertEquals("green", value(s, 0, "colour"))
        assertEquals("large", value(s, 0, "size"))
        assertEquals("DE", value(s, 0, "country"))
        assertEquals("Kragujevac", value(s, 0, "towns"))
        assertTrue("the picture of the page shows the entries", changedPixels(before, tile(s, 0)) > 200)
        val out = save(s, "every-kind")
        val saved = valuesIn(out)
        note("saved values: $saved")
        assertEquals("Valje", saved["code"])
        assertTrue("both lines of the note are in the file: ${saved["note"]}", saved["note"].orEmpty().let { "Prvi red" in it && "Drugi red" in it })
        assertEquals("Yes", saved["agree"])
        assertEquals("DE", saved["country"])
        assertEquals("the buttons' values are names", mapOf("agree" to "name:Yes", "colour" to "name:green", "size" to "name:large"), buttonValueObjects(out).filterKeys { it in setOf("agree", "colour", "size") })
        // the saved file read again by the engine says the same
        val again = open(out)
        for (name in listOf("code", "agree", "colour", "size", "country", "city", "towns")) assertEquals(name, value(s, 0, name), value(again, 0, name))
        assertEquals("Čačak Ćuprija Đurđevdan Šabac Žabalj", value(again, 1, "section.p2name"))
        assertEquals("the saved file draws what the live one drew", 0, changedPixels(tile(s, 0), tile(again, 0)))
    }

    @Test fun anEntryThatDoesNotFitIsRefusedAndChangesNothing() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        val picture = tile(s, 0)
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("code"), "Valjevo") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("ref"), "changed") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("country"), "Atlantis") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("colour"), "purple") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("agree"), "Maybe") } }
        assertThrows(IOException::class.java) { runBlocking { s.setField(0, FormFieldId("nobody"), "x") } }
        assertEquals("", value(s, 0, "code"))
        assertEquals("REF-001", value(s, 0, "ref"))
        assertFalse(s.canUndo.value)
        assertEquals(0, changedPixels(picture, tile(s, 0)))
    }

    // ---------------------------------------------------------------- undo, redo, a kill

    @Test fun undoAndRedoMoveEveryKindBackAndForth() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        val steps = listOf(
            Triple("code", "Nis", ""),
            Triple("agree", "Yes", FormFields.OFF),
            Triple("colour", "red", FormFields.OFF),
            Triple("colour", "blue", "red"),
            Triple("size", "large", "small"),
            Triple("country", "JP", ""),
            Triple("towns", "Niš", ""),
        )
        runBlocking { steps.forEach { (n, v, _) -> s.setField(0, FormFieldId(n), v) } }
        for ((n, v, was) in steps.reversed()) {
            runBlocking { s.undo() }
            val expected = if (n == "colour" && v == "red") FormFields.OFF else was
            assertEquals("undo of $n", expected, value(s, 0, n))
        }
        assertFalse(s.canUndo.value)
        for ((n, v, _) in steps) {
            runBlocking { s.redo() }
            assertEquals("redo of $n", v, value(s, 0, n))
        }
        val out = save(s, "after-undo-redo")
        assertEquals("Nis", valuesIn(out)["code"])
    }

    @Test fun anUndoneEntryIsNotInTheSavedFile() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking {
            s.setField(0, FormFieldId("code"), "Nis")
            s.setField(0, FormFieldId("agree"), "Yes")
            s.undo()
            s.undo()
        }
        val out = save(s, "all-undone")
        val saved = valuesIn(out)
        assertEquals("", saved["code"].orEmpty())
        assertNotEquals("Yes", saved["agree"])
    }

    @Test fun entriesComeBackWhenTheEngineProcessIsKilled() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking {
            s.setField(0, FormFieldId("code"), "Nis")
            s.setField(0, FormFieldId("colour"), "blue")
            s.setField(0, FormFieldId("country"), "RS")
        }
        val before = s.reloads.value
        android.os.Process.killProcess(enginePid()!!)
        waitUntil("the session reloaded") { s.reloads.value > before && s.state.value is SessionState.Open }
        assertEquals("Nis", value(s, 0, "code"))
        assertEquals("blue", value(s, 0, "colour"))
        assertEquals("RS", value(s, 0, "country"))
        runBlocking { s.undo() }
        assertEquals("", value(s, 0, "country"))
    }

    @Test fun anEntryReplayedAfterTheEngineWasKilledCanBeSaved() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking { s.setField(0, FormFieldId("code"), "Nis") }
        val before = s.reloads.value
        android.os.Process.killProcess(enginePid()!!)
        // the next call notices the death and the session reloads and replays
        assertEquals("Nis", runBlocking { s.formFields(0) }.first { it.id.value == "code" }.value)
        waitUntil("the session reloaded") { s.reloads.value > before && s.state.value is SessionState.Open }
        val out = runBlocking { kotlinx.coroutines.withTimeoutOrNull(40_000) { save(s, "replayed-then-saved") } } ?: throw AssertionError("the save after the replay did not finish in 40 s")
        assertEquals("Nis", valuesIn(out)["code"])
    }

    // ---------------------------------------------------------------- M9: scripts never run

    @Test fun settingFieldsOfAFormWithScriptsRunsNoScript() {
        val s = open(copyOf(Fixtures.JS_FORM))
        val fields = runBlocking { s.formFields(0) }
        note("js-form fields: ${fields.map { "${it.id}/${it.kind}='${it.value}'" }}")
        val text = fields.first { it.kind == FormFieldKind.Text && !it.readOnly }
        runBlocking { s.setField(0, text.id, "Cacak") }
        val after = runBlocking { s.formFields(0) }
        val markers = listOf("OPEN-JS-RAN", "PAGE-JS-RAN", "CALC-RAN", "FORMAT-RAN", "BUTTON-JS-RAN")
        for (m in markers) assertFalse("no script wrote $m: $after", after.any { m in it.value })
        assertEquals("Cacak", after.first { it.id == text.id }.value)
        val out = save(s, "js-form-filled")
        for (m in markers) assertFalse("no script wrote $m into the file", valuesIn(out).values.any { m in it })
    }

    // ---------------------------------------------------------------- WO-21 fix round 1: the author's restriction (F-04) and the scripts of a page or a field (F-50)

    @Test fun theAuthorsRestrictionOnFillingIsAllowedWhenTheFileAllowsAnnotatingOrFillingForms() = runBlocking {
        assertTrue("no restriction: allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS).handle))
        assertFalse("neither annotating nor forms: not allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_LOCKED).handle))
        assertTrue("forms allowed, annotating not: allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_FILL_ONLY).handle))
        assertTrue("annotating allowed, forms not: allowed (the rule is or)", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_ANNOTATE_ONLY).handle))
        // the older security handlers (the reviewer's MAJ-1 in rq-bf7e0427c004): revision 2 has no form bit, and its /P has bit 9 set as filler
        assertFalse("revision 2, annotating not allowed (bit 9 set as filler): not allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_R2_LOCKED).handle))
        assertTrue("revision 3, forms allowed, annotating not: allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_R3_FILL_ONLY).handle))
        assertFalse("revision 3, neither: not allowed", engine.fillFormsAllowed(openHandle(Fixtures.FORM_FIELDS_R3_LOCKED).handle))
        // MuPDF itself would fill the locked file: the app is what blocks it (F-04)
        val locked = openHandle(Fixtures.FORM_FIELDS_LOCKED)
        assertTrue("the locked file still lists its fields", engine.formFields(locked.handle, 0).isNotEmpty())
    }

    /** A copy of form-fields.pdf with a JavaScript action put on the page ([onPage]) or on the first field of the form, saved by MuPDF; the document's own scripts stay none. */
    private fun withScript(name: String, onPage: Boolean): File {
        val out = File(work, "docs/$name")
        val doc = com.artifex.mupdf.fitz.PDFDocument.openDocument(copyOf(Fixtures.FORM_FIELDS).path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            val js = doc.newDictionary().also {
                it.put("S", doc.newName("JavaScript"))
                it.put("JS", doc.newString("app.alert('Čačak')"))
            }
            val aa = doc.newDictionary().also { it.put("O", js) }
            val target = if (onPage) doc.findPage(0) else doc.trailer.get("Root").resolve().get("AcroForm").resolve().get("Fields").resolve().get(0).resolve()
            target.put("AA", aa)
            doc.save(out.path, "")
        } finally {
            doc.destroy()
        }
        return out
    }

    @Test fun aScriptOnAPageOrOnAFieldAloneIsFoundForTheScriptsNotice() = runBlocking {
        assertFalse("the plain form has no script", engine.formInfo(openHandle(Fixtures.FORM_FIELDS).handle).hasScripts)
        val page = (engine.open(fileSource(withScript("page-script.pdf", onPage = true)), null) as OpenResult.Opened).also { handles += it.handle }
        assertTrue("a script on a page", engine.formInfo(page.handle).hasScripts)
        val field = (engine.open(fileSource(withScript("field-script.pdf", onPage = false)), null) as OpenResult.Opened).also { handles += it.handle }
        assertTrue("a script on a field", engine.formInfo(field.handle).hasScripts)
        assertTrue("still a form that can be filled", engine.formInfo(field.handle).hasAcroForm)
    }
}
