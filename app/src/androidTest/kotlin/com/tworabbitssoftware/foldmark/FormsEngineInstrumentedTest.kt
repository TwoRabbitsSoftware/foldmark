// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.PageRect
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

    // ---------------------------------------------------------------- a list's picks, as another PDF app reads them (known issue K3)

    /**
     * Several picks of a list are saved **as Acrobat saves them**: /V an array of the picked values, /I their places among the options, and an appearance whose picked rows are shaded. Checked in the saved file's
     * objects and by **another reader**: Android's own PdfRenderer (PDFium, as in Chrome and Google's viewers), which paints the stored appearance. Before, the field had no appearance at all after several picks,
     * and MuPDF's appearance for one pick listed every option and marked none.
     */
    @Test fun severalPicksOfAListAreShownByAnotherPdfReader() = picksAreShown(listOf("Valjevo", "Kragujevac"), listOf(0, 2), "list-two-picks")

    @Test fun onePickOfAListIsShownByAnotherPdfReader() = picksAreShown(listOf("Šabac"), listOf(1), "list-one-pick")

    /** Clearing every pick takes the places, the scroll and the shade with it, in the saved file too. */
    @Test fun aListWhosePicksAreClearedIsSavedWithNoPlacesAndNoShade() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking {
            s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(listOf("Valjevo", "Kragujevac")))
            s.setField(0, FormFieldId("towns"), "")
        }
        val out = save(s, "list-cleared")
        assertEquals("", value(open(out), 0, "towns"))
        val document = Document.openDocument(out.path)
        try {
            val page = document.loadPage(0) as PDFPage
            val field = page.widgets.orEmpty().first { it.name == "towns" }.getObject()
            for (key in listOf("I", "TI")) assertTrue("no /$key: ${field.get(key)}", field.get(key).let { it == null || it.isNull })
            val normal = field.get("AP").get("N")
            assertTrue("/AP has a normal appearance stream", normal != null && !normal.isNull && normal.isStream)
            val appearance = String(normal.readStream(), Charsets.ISO_8859_1)
            assertTrue("it still draws the list's text: $appearance", "BT" in appearance)
            assertFalse("no row is shaded: $appearance", "re\nf\n" in appearance)
            page.destroy()
        } finally {
            document.destroy()
        }
    }

    /** The fixture with its list "towns" given these towns to choose from (the box shows five or six of them). */
    private fun listOfTowns(towns: List<String>, name: String): File {
        val out = File(work, "$name.pdf")
        val source = Document.openDocument(copyOf(Fixtures.FORM_FIELDS).path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            val page = source.loadPage(0) as PDFPage
            val options = source.newArray()
            towns.forEachIndexed { i, town ->
                options.push(0)
                options.put(i, source.newString(town)) // put, not push: push(object) drops the object it is given
            }
            page.widgets.orEmpty().first { it.name == "towns" }.getObject().put("Opt", options)
            source.save(out.path, "")
            page.destroy()
        } finally {
            source.destroy()
        }
        return out
    }

    /** Opens a copy of [file], makes each of [steps] the list's picks in turn, saves, and returns the saved file and the drawing of the list. */
    private fun pickAndSave(file: File, name: String, vararg steps: List<String>): Pair<File, String> {
        val s = open(file.copyTo(File(work, "$name-from.pdf")))
        for (picks in steps) runBlocking { s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(picks)) }
        val out = save(s, name)
        val document = Document.openDocument(out.path)
        try {
            val page = document.loadPage(0) as PDFPage
            val stream = String(page.widgets.orEmpty().first { it.name == "towns" }.getObject().get("AP").get("N").readStream(), Charsets.ISO_8859_1)
            page.destroy()
            return out to stream
        } finally {
            document.destroy()
        }
    }

    private val manyTowns = listOf("Valjevo", "Šabac", "Kragujevac", "Niš", "Čačak", "Žabalj", "Pirot", "Vranje", "Bor", "Ruma", "Loznica", "Senta")

    /**
     * The drawing depends on what is picked, not on the way there: picks made one at a time are drawn as the same picks made at once. A long list too, which is drawn scrolled to its picks: a second pick must not
     * shade or scroll the first drawing again.
     */
    @Test fun picksMadeOneAtATimeAreDrawnAsPicksMadeAtOnce() {
        val long = listOfTowns(manyTowns, "long-list")
        fun drawing(name: String, vararg steps: List<String>) = pickAndSave(long, name, *steps).second
        val ninth = listOf(manyTowns[8])
        val both = listOf(manyTowns[8], manyTowns[9])
        assertEquals("one pick, then a second", drawing("list-long-at-once", both), drawing("list-long-one-by-one", ninth, both))
        assertEquals("two picks, then one taken back", drawing("list-long-one", ninth), drawing("list-long-taken-back", both, ninth))
        assertEquals("all taken back at once", drawing("list-long-none", ninth, emptyList()), drawing("list-long-all-back", both, emptyList()))
    }

    /**
     * A list with a letter that MuPDF's simple font lacks (č) is drawn another way by it (a composite font, the box turned upside down): the picked rows are shaded there too, **where their text is**, also in a
     * long list that is scrolled to them. Read from Android's own reader, which paints the stored drawing (from Android 15).
     */
    @Test fun picksAreShadedAtTheirRowsInAListWithEveryKindOfLetter() {
        val short = listOfTowns(listOf("Čačak", "Šabac", "Žabalj", "Niš"), "turned-list")
        val long = listOfTowns(manyTowns, "turned-long-list")
        for ((out, drawing) in listOf(
            pickAndSave(short, "list-turned", listOf("Čačak", "Žabalj")),
            pickAndSave(long, "list-turned-scrolled", listOf("Bor", "Loznica")),
        )) {
            assertEquals("two rows shaded: $drawing", 2, Regex("re\nf\n").findAll(drawing).count())
            assertEquals("no row's step is turned back: $drawing", 0, Regex("(?m)^0 [0-9.]+ Td$").findAll(drawing).count())
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM) continue
            val bitmap = renderedByAndroid(out)
            File(evidence, "${out.nameWithoutExtension}-other-reader.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // down the box (50..200 across, 400..470 up on an 842 high page), right of the towns' names: the shaded bands
            val bands = ArrayList<IntRange>()
            for (y in (842 - 470) * 2 + 2 until (842 - 400) * 2 - 2) {
                if (!isShade(bitmap.getPixel(190 * 2, y))) continue
                if (bands.isNotEmpty() && bands.last().last == y - 1) bands[bands.lastIndex] = bands.last().first..y else bands += y..y
            }
            assertEquals("two shaded bands in ${out.name}: $bands", 2, bands.size)
            for (band in bands) {
                val ink = (52 * 2 until 110 * 2).sumOf { x -> band.count { y -> android.graphics.Color.blue(bitmap.getPixel(x, y)) < 90 } }
                assertTrue("a town's name stands in the shaded band $band of ${out.name} ($ink dark pixels)", ink > 40)
            }
        }
    }

    // ---------------------------------------------------------------- what is written as text is a PDF text string (K18)

    /**
     * What a PDF text string says: plain ASCII, or UTF-16BE behind its mark FE FF. **The saved bytes are looked at**, not what a lenient reader makes of them (MuPDF takes raw UTF-8 too, which other apps and
     * form-data tools show as nonsense).
     */
    private fun textOf(what: String, value: com.artifex.mupdf.fitz.PDFObject): String {
        assertTrue("$what is a string", value.isString)
        val bytes = value.asByteString()
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        assertTrue("$what is a PDF text string (ASCII, or FE FF and UTF-16): ${bytes.joinToString(" ") { "%02x".format(it) }}", bytes.all { it in 0x20..0x7e || it == 0x0a.toByte() })
        return String(bytes, Charsets.US_ASCII)
    }

    /** The field objects of the saved file's first page, by name (a box without a name stands for its parent). */
    private fun <T> savedField(file: File, name: String, read: (com.artifex.mupdf.fitz.PDFObject) -> T): T {
        val document = Document.openDocument(file.path)
        try {
            val page = document.loadPage(0) as PDFPage
            var field = page.widgets.orEmpty().first { it.name == name }.getObject()
            if (field.get("T").let { it == null || it.isNull }) field = field.get("Parent").resolve()
            val result = read(field)
            page.destroy()
            return result
        } finally {
            document.destroy()
        }
    }

    @Test fun severalPicksWithEveryKindOfLetterAreSavedAsTextStrings() {
        val towns = listOf("Čačak", "Šabac", "Žabalj", "Бор", "Ruma")
        val s = open(listOfTowns(towns, "k18-list").copyTo(File(work, "k18-list-from.pdf")))
        val picks = listOf("Čačak", "Šabac", "Žabalj", "Бор", "Ruma")
        runBlocking { s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(picks)) }
        val out = save(s, "k18-several-picks")
        savedField(out, "towns") { field ->
            val value = field.get("V")
            val options = field.getInheritable("Opt")
            assertEquals(picks.size, value.size())
            for (i in picks.indices) {
                assertEquals("pick $i of /V says its town", picks[i], textOf("/V[$i]", value.get(i)))
                assertEquals("as its choice in /Opt does", textOf("/Opt[$i]", options.get(i)), textOf("/V[$i]", value.get(i)))
            }
        }
    }

    /** The other values a person writes into a form: a text field, an editable drop-down's own answer, one pick of a list. */
    @Test fun aTextValueATypedAnswerAndOnePickAreSavedAsTextStrings() {
        val s = open(listOfTowns(listOf("Бор", "Čačak"), "k18-others").copyTo(File(work, "k18-others-from.pdf")))
        val note = "Čačak Ćuprija Đurđevdan Šabac Žabalj Бор"
        runBlocking {
            s.setField(0, FormFieldId("note"), note)
            s.setField(0, FormFieldId("city"), "Ћуприја")
            s.setField(0, FormFieldId("towns"), "Бор")
        }
        val out = save(s, "k18-other-values")
        assertEquals(note, savedField(out, "note") { textOf("the text field's /V", it.get("V")) })
        assertEquals("Ћуприја", savedField(out, "city") { textOf("the typed answer's /V", it.get("V")) })
        assertEquals("Бор", savedField(out, "towns") { textOf("one pick's /V", it.get("V")) })
    }

    /** The words of a mark: the author's name (written, and written again by Undo of a delete) and a typed signature's text. */
    @Test fun theAuthorsNameAndASignaturesTextAreSavedAsTextStrings() {
        val author = "Šabac Ћуприја"
        runBlocking { engine.setAuthorName(author) }
        try {
            val s = open(copyOf(Fixtures.PLAIN_TEXT))
            val ink = com.tworabbitssoftware.foldmark.core.model.AnnotationId("fm-k18-ink")
            val signature = com.tworabbitssoftware.foldmark.core.model.AnnotationId("fm-k18-sign")
            val navy = 0xFF1A237E.toInt()
            runBlocking {
                s.perform(com.tworabbitssoftware.foldmark.core.model.EditOp.AddInk(0, listOf(listOf(com.tworabbitssoftware.foldmark.core.model.InkPoint(100f, 300f), com.tworabbitssoftware.foldmark.core.model.InkPoint(200f, 320f))), navy, 3f, 1f, ink))
                s.perform(com.tworabbitssoftware.foldmark.core.model.EditOp.AddTypedSignature(0, PageRect(100f, 500f, 300f, 560f), "Čačak Ćuprija", com.tworabbitssoftware.foldmark.core.model.TypeStyle.Caveat, navy, signature))
                s.deleteAnnotation(ink)
                s.undo()
            }
            val out = save(s, "k18-marks")
            val document = Document.openDocument(out.path)
            try {
                val page = document.loadPage(0) as PDFPage
                val marks = page.annotations.orEmpty().map { it.getObject() }.associateBy { it.get("NM")?.takeIf { n -> !n.isNull }?.asString() }
                assertEquals("the ink's author, put back by Undo", author, textOf("/T", marks.getValue(ink.value).get("T")))
                assertEquals(author, textOf("/T", marks.getValue(signature.value).get("T")))
                assertEquals("Čačak Ćuprija", textOf("/Contents", marks.getValue(signature.value).get("Contents")))
                page.destroy()
            } finally {
                document.destroy()
            }
        } finally {
            runBlocking { engine.setAuthorName("") }
        }
    }

    // ---------------------------------------------------------------- choices on the parent field (K19), and lending them to MuPDF to draw

    /** The dark pixels inside each of the two boxes of a page as Foldmark draws it: text is there where this is not 0. */
    private fun inkInTheBoxes(session: DocumentSession, page: Int = 0): List<Int> =
        pixelsInTheBoxes(session, page) { c -> android.graphics.Color.red(c) < 90 && android.graphics.Color.green(c) < 90 && android.graphics.Color.blue(c) < 90 }

    /** The pixels of the picked rows' shade inside each of the two boxes. */
    private fun shadeInTheBoxes(session: DocumentSession, page: Int = 0): List<Int> = pixelsInTheBoxes(session, page) { isShade(it) }

    private fun pixelsInTheBoxes(session: DocumentSession, page: Int, counts: (Int) -> Boolean): List<Int> {
        // a piece of the page at 1.25 px a point, from 320 points below its top: both boxes (400..470 up on an 842 high page; 50..200 and 250..400 across)
        val bitmap = runBlocking { session.renderTile(TileRequest(page, 1.25f, 0, 400, 512, 200)) }
        return listOf(54 to 196, 254 to 396).map { (left, right) ->
            var found = 0
            for (x in left * 5 / 4 until right * 5 / 4) {
                for (y in (842 - 466) * 5 / 4 - 400 until (842 - 404) * 5 / 4 - 400) {
                    if (counts(bitmap.getPixel(x, y))) found++
                }
            }
            found
        }
    }

    @Test fun aListWhoseChoicesSitOnItsParentFieldShowsItsRowsInEveryBox() {
        // the choices are on the field, the two boxes (50..200 and 250..400 across) are its kids, and neither has a drawing yet
        val towns = listOf("Valjevo", "Šabac", "Kragujevac", "Niš")
        val file = copyOf(Fixtures.FORM_LIST_ON_PARENT)
        val before = file.readBytes()
        val s = open(file)
        val atOpen = inkInTheBoxes(s)
        note("K19: dark pixels in the two boxes before any pick: $atOpen")
        assertEquals(towns, field(s, 0, "towns").options.map { it.value })
        runBlocking { s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(listOf("Šabac", "Niš"))) }
        for ((box, dark) in inkInTheBoxes(s).withIndex()) assertTrue("box $box shows its rows on Foldmark's page ($dark dark pixels)", dark > 200)
        val out = save(s, "k19-parent-picked")
        val document = Document.openDocument(out.path)
        try {
            val page = document.loadPage(0) as PDFPage
            val boxes = page.widgets.orEmpty().filter { it.name == "towns" }.map { it.getObject() }
            assertEquals(2, boxes.size)
            for (kid in boxes) {
                assertTrue("no /Opt is left on a box", kid.get("Opt").let { it == null || it.isNull })
                val stream = String(kid.get("AP").get("N").readStream(), Charsets.ISO_8859_1)
                assertEquals("every town is written in the box: $stream", towns.size, Regex("(?m)(Tj|TJ)$").findAll(stream).count())
                assertEquals("two rows shaded: $stream", 2, Regex("re\nf\n").findAll(stream).count())
            }
            val options = boxes.first().get("Parent").resolve().get("Opt")
            assertEquals("the parent keeps its choices", towns, (0 until options.size()).map { textOf("/Opt[$it]", options.get(it)) })
            page.destroy()
        } finally {
            document.destroy()
        }
        assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
        assertTrue("the box draws rows before any pick as well: $atOpen", atOpen.all { it > 200 })
    }

    private val fourTowns = listOf("Valjevo", "Šabac", "Kragujevac", "Niš")

    private fun pickTwoTowns(session: DocumentSession) = runBlocking { session.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(listOf("Šabac", "Niš"))) }

    /** Every box of the saved file's list, wherever it stands ([pages], one for each box): all the rows, the two picked ones shaded, no choices of its own; and the parent keeps its choices. */
    private fun assertEveryBoxIsDrawn(saved: File, pages: List<Int>) {
        val document = Document.openDocument(saved.path)
        try {
            val seen = mutableListOf<Int>()
            var choices: List<String>? = null
            for (index in 0 until document.countPages()) {
                val page = document.loadPage(index) as PDFPage
                // the boxes as the file holds them: read from the page's /Annots, so that nothing is drawn anew by looking
                val annots = (document as com.artifex.mupdf.fitz.PDFDocument).findPage(index).get("Annots")
                for (i in 0 until annots.size()) {
                    val box = annots.get(i)
                    val parent = box.get("Parent").takeIf { !it.isNull } ?: continue
                    if (parent.get("T").let { it.isNull || it.asString() != "towns" }) continue
                    seen += index
                    assertTrue("no /Opt is left on a box", box.get("Opt").isNull)
                    val stream = String(box.get("AP").get("N").readStream(), Charsets.ISO_8859_1)
                    assertEquals("page ${index + 1}: every town is written in the box: $stream", fourTowns.size, Regex("(?m)(Tj|TJ)$").findAll(stream).count())
                    assertEquals("page ${index + 1}: two rows shaded: $stream", 2, Regex("re\nf\n").findAll(stream).count())
                    val options = parent.get("Opt")
                    choices = (0 until options.size()).map { textOf("/Opt[$it]", options.get(it)) }
                }
                page.destroy()
            }
            assertEquals("the pages of the boxes", pages, seen)
            assertEquals("the parent keeps its choices", fourTowns, choices)
        } finally {
            document.destroy()
        }
    }

    /**
     * A list whose boxes are on two pages, its choices on the parent (K21): a pick on page 1 draws page 2's box too, with the rows and the shade, in the saved file and on screen. Both when page 2 has not been
     * shown (the file is saved without its ever being drawn) and when it has.
     */
    @Test fun aPickDrawsTheListsBoxOnAnotherPageToo() {
        for (seen in listOf(false, true)) {
            val file = copyOf(Fixtures.FORM_LIST_TWO_PAGES).copyTo(File(work, "two-pages-$seen.pdf"))
            val before = file.readBytes()
            val s = open(file)
            if (seen) assertTrue("page 2's box shows its rows before any pick", inkInTheBoxes(s, 1)[1] > 200)
            pickTwoTowns(s)
            if (seen) {
                assertTrue("page 2's box shows the picks", shadeInTheBoxes(s, 1)[1] > 500)
                inkInTheBoxes(s, 0) // and back to page 1
            }
            val out = save(s, if (seen) "k21-two-pages-seen" else "k21-two-pages")
            assertEveryBoxIsDrawn(out, listOf(0, 1))
            assertTrue("page 2 on screen: rows and picks", inkInTheBoxes(s, 1)[1] > 200 && shadeInTheBoxes(s, 1)[1] > 500)
            runBlocking { s.close() }
            assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
        }
    }

    /** A form that asks viewers to draw all fields themselves (/NeedAppearances, K22): MuPDF draws every box as its page loads, without the parent's choices; Foldmark gives such a box its rows. */
    @Test fun aListInAFormThatAsksForAllDrawingsAnewStillShowsItsRows() {
        val file = copyOf(Fixtures.FORM_LIST_NEED_APPEARANCES)
        val before = file.readBytes()
        val s = open(file)
        val atOpen = inkInTheBoxes(s)
        assertTrue("both boxes show the rows on opening: $atOpen", atOpen.all { it > 200 })
        // another page and back: MuPDF draws page 1's boxes anew as it loads it again (a viewer does this as the person scrolls, and while it draws the pages ahead)
        tile(s, 1)
        val back = inkInTheBoxes(s)
        assertTrue("and again after another page: $back", back.all { it > 200 })
        pickTwoTowns(s)
        assertTrue("both show the picks: ${shadeInTheBoxes(s)}", shadeInTheBoxes(s).all { it > 500 })
        val out = save(s, "k22-need-appearances")
        assertEveryBoxIsDrawn(out, listOf(0, 0))
        val document = Document.openDocument(out.path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            assertTrue("/NeedAppearances stays as it was", document.trailer.get("Root").get("AcroForm").get("NeedAppearances").asBoolean())
        } finally {
            document.destroy()
        }
        tile(s, 1)
        assertTrue("the picks show after another page too", inkInTheBoxes(s).all { it > 200 } && shadeInTheBoxes(s).all { it > 500 })
        // the saved file opened again: rows and picks, before anything is touched
        val again = open(out)
        val reopened = inkInTheBoxes(again) to shadeInTheBoxes(again)
        assertTrue("the saved file shows rows and picks when opened: $reopened", reopened.first.all { it > 200 } && reopened.second.all { it > 500 })
        runBlocking { s.close() }
        assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
        // the boxes are drawn anew at every load of their page; going to and fro many times must not pile drawings up in the file that is saved
        val many = open(copyOf(Fixtures.FORM_LIST_NEED_APPEARANCES))
        pickTwoTowns(many)
        repeat(30) {
            tile(many, 1)
            tile(many, 0)
        }
        val after = save(many, "k22-after-many-loads")
        assertTrue("no pile of drawings: ${after.length()} bytes after 30 loads, ${out.length()} without them", after.length() < out.length() + 2_000)
    }

    /** The shaded drawing stays when another page is shown, and this one again, before the save (MuPDF draws a page's changed fields anew as it loads it). */
    @Test fun theShadedDrawingStaysWhenAnotherPageIsShownBeforeTheSave() {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking { s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(listOf("Valjevo", "Kragujevac"))) }
        tile(s, 1)
        tile(s, 0)
        val out = save(s, "list-after-another-page")
        val stream = savedField(out, "towns") { String(it.get("AP").get("N").readStream(), Charsets.ISO_8859_1) }
        assertEquals("two rows shaded: $stream", 2, Regex("re\nf\n").findAll(stream).count())
    }

    // ---------------------------------------------------------------- a check box or button group with boxes on two pages (K24)

    /** What the saved file holds for the button field [name]: its /V, and the /AS of its box on each page, read from the objects (nothing is drawn by looking). */
    private fun savedButtons(file: File, name: String): Pair<String, List<String>> {
        val document = Document.openDocument(file.path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            var value = "none"
            val states = mutableListOf<String>()
            for (index in 0 until document.countPages()) {
                val annots = document.findPage(index).get("Annots")
                for (i in 0 until annots.size()) {
                    val box = annots.get(i)
                    val parent = box.get("Parent").takeIf { !it.isNull } ?: continue
                    if (parent.get("T").asString() != name) continue
                    states += box.get("AS").asName()
                    value = parent.get("V").asName()
                }
            }
            return value to states
        } finally {
            document.destroy()
        }
    }

    /** The dark pixels inside a button's box (30 x 30 points at 100 across, its foot [foot] points up an 842 high page), away from its border, as Foldmark draws the page. */
    private fun inkInTheButton(session: DocumentSession, page: Int, foot: Float): Int {
        val bitmap = runBlocking { session.renderTile(TileRequest(page, 2f, 0, 0, 512, 512)) }
        var dark = 0
        for (x in 208 until 252) {
            for (y in ((842f - foot - 26f) * 2).toInt() until ((842f - foot - 4f) * 2).toInt()) {
                val c = bitmap.getPixel(x, y)
                if (android.graphics.Color.red(c) < 90 && android.graphics.Color.green(c) < 90 && android.graphics.Color.blue(c) < 90) dark++
            }
        }
        return dark
    }

    private fun setOn(session: DocumentSession, page: Int, name: String, value: String) = runBlocking { session.setField(page, FormFieldId(name), value) }

    @Test fun aCheckBoxWithABoxOnEachOfTwoPagesIsTickedAndUntickedOnBoth() {
        val file = copyOf(Fixtures.FORM_TWO_PAGES)
        val before = file.readBytes()
        val s = open(file)
        setOn(s, 0, "copy", "Yes")
        assertTrue("page 2's box shows the tick", inkInTheButton(s, 1, 700f) > 300)
        assertEquals("Yes", value(s, 1, "copy"))
        assertEquals("Yes" to listOf("Yes", "Yes"), savedButtons(save(s, "k24-box-ticked"), "copy"))
        // unticked from page 2, after page 1 has been shown again
        inkInTheButton(s, 0, 700f)
        setOn(s, 1, "copy", "Off")
        assertEquals("page 1's box shows no tick", 0, inkInTheButton(s, 0, 700f))
        assertEquals("Off", value(s, 0, "copy"))
        assertEquals("Off" to listOf("Off", "Off"), savedButtons(save(s, "k24-box-unticked"), "copy"))
        runBlocking { s.close() }
        assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
    }

    @Test fun aButtonGroupOverTwoPagesHasOneButtonOnWhicheverPageChooses() {
        val s = open(copyOf(Fixtures.FORM_TWO_PAGES))
        setOn(s, 1, "size", "large")
        inkInTheButton(s, 0, 640f)
        setOn(s, 0, "size", "small")
        assertEquals("page 2's button is let go", 0, inkInTheButton(s, 1, 640f))
        assertTrue("page 1's button is on", inkInTheButton(s, 0, 640f) > 300)
        assertEquals("small" to listOf("small", "Off"), savedButtons(save(s, "k24-small"), "size"))
        // the same button once more: nothing changes
        setOn(s, 0, "size", "small")
        assertEquals("small" to listOf("small", "Off"), savedButtons(save(s, "k24-small-again"), "size"))
        // and the other page's button, asked for on this page
        inkInTheButton(s, 1, 640f)
        setOn(s, 0, "size", "large")
        assertEquals("page 1's button is let go", 0, inkInTheButton(s, 0, 640f))
        assertTrue("page 2's button is on", inkInTheButton(s, 1, 640f) > 300)
        assertEquals("each page lists its own button", "Off" to "large", value(s, 0, "size") to value(s, 1, "size"))
        assertEquals("large" to listOf("Off", "large"), savedButtons(save(s, "k24-large"), "size"))
    }

    /** Whether a box's drawing shows the text [shown] in a simple font ("(Tisa) Tj") and not the saved [value]. */
    private fun showsName(drawing: String?, shown: String, value: String) = drawing != null && drawing.contains("($shown) Tj") && !drawing.contains("($value) Tj")

    /** Whether a box's drawing shows a text with letters the simple font lacks (a composite font, hex in an array) and not the saved [value]. */
    private fun showsOtherLetters(drawing: String?, value: String) = drawing != null && Regex("<[0-9a-f]{4,}>\\]TJ").containsMatchIn(drawing) && !drawing.contains("($value) Tj")

    /**
     * A drop-down whose choices have a saved value and another name to show ([value name] in /Opt) is drawn with the NAME of the choice, on every page where it has a box, and keeps the value as its /V (K26). MuPDF
     * draws the /V it finds, so a pick showed "DE" where the person chose "Germany". Names with letters that the simple font lacks are drawn too.
     */
    @Test fun aDropDownIsDrawnWithTheNameOfItsChoiceAndKeepsTheSavedValue() {
        val file = copyOf(Fixtures.FORM_CHOICE_NAMES)
        val before = file.readBytes()
        val s = open(file)
        val wrong = mutableListOf<String>()
        fun look(step: String, out: File, field: String, value: String, shown: String?) {
            val saved = valuesIn(out)[field]
            if (saved != value) wrong += "$step: $field is saved as '$saved', not '$value'"
            savedDrawings(out, field, false).forEachIndexed { page, drawing ->
                if (drawing == "no box") return@forEachIndexed
                val right = when {
                    shown == null -> drawing != null && !drawing.contains("Tj") && !drawing.contains("TJ")
                    shown.all { it.code < 128 } -> showsName(drawing, shown, value)
                    else -> showsOtherLetters(drawing, value)
                }
                if (!right) wrong += "$step: $field page ${page + 1} draws $drawing, for '$value' shown as '${shown ?: "nothing"}'"
            }
        }
        setOn(s, 0, "country", "DE")
        setOn(s, 0, "river", "3")
        val first = save(s, "k26-picked")
        look("a pick", first, "country", "DE", "Germany")
        look("a pick", first, "river", "3", "Tisa")
        // another choice, and another again, with the other page shown between
        setOn(s, 0, "river", "2")
        tile(s, 1)
        setOn(s, 0, "river", "1")
        look("a changed pick", save(s, "k26-changed"), "river", "1", "Morava")
        // names with letters the simple font lacks (č ć đ š ž; Cyrillic)
        setOn(s, 0, "river", "4")
        look("a name with đ", save(s, "k26-latin"), "river", "4", "Đerdap")
        setOn(s, 0, "river", "5")
        val cyrillic = save(s, "k26-cyrillic")
        look("a Cyrillic name", cyrillic, "river", "5", "Ђердап")
        setOn(s, 0, "river", "")
        look("a cleared pick", save(s, "k26-cleared"), "river", "", null)
        // a saved copy opened again, its pages shown, and saved: the drawing it brought stays
        setOn(s, 0, "river", "3")
        val saved = save(s, "k26-again-from")
        runBlocking { s.close() }
        val again = open(saved)
        tile(again, 0)
        tile(again, 1)
        look("a saved copy opened again", save(again, "k26-again"), "river", "3", "Tisa")
        runBlocking { again.close() }
        assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
        wrong.forEach { note("K26 $it") }
        assertEquals("what is drawn instead of the name of a choice", "", wrong.joinToString("\n"))
    }

    /**
     * A form that comes with a choice made in a drop-down and no drawing of it (as form tools write them), with or without /NeedAppearances: its box shows the name of the choice as its page is shown, and the file is
     * not written by opening it (K26).
     */
    @Test fun aDropDownThatComesWithAChoiceShowsItsNameWhenItsPageIsShown() {
        for (name in listOf(Fixtures.FORM_CHOICE_NAMES_NEED_APPEARANCES, Fixtures.FORM_CHOICE_NAMES_PRESET)) {
            val file = copyOf(name)
            val before = file.readBytes()
            val s = open(file)
            tile(s, 0)
            tile(s, 1)
            val out = save(s, "k26-open-" + name.removeSuffix(".pdf"))
            runBlocking { s.close() }
            assertTrue("$name: the file that was opened is not written", before.contentEquals(file.readBytes()))
            val country = savedDrawings(out, "country", false)
            assertTrue("$name: country draws ${country[0]}", showsName(country[0], "Germany", "DE"))
            savedDrawings(out, "river", false).forEachIndexed { page, drawing -> assertTrue("$name: river page ${page + 1} draws $drawing", showsName(drawing, "Tisa", "3")) }
            assertEquals("DE" to "3", valuesIn(out)["country"] to valuesIn(out)["river"])
        }
    }

    /**
     * A drop-down whose author's tool drew the box (the name of the choice, in red). Without /NeedAppearances the author's drawing is kept. With it, MuPDF draws every box again as its page is loaded, so Foldmark's
     * own drawing (black) takes its place, again with the name and never the code. Either way the file that is saved shows the name and keeps the code as /V, and opening writes nothing (K26).
     */
    @Test fun aDropDownThatTheAuthorDrewKeepsOrGetsTheNameAndTheSavedValueStaysTheCode() {
        for ((name, asksForDrawings) in listOf(Fixtures.FORM_CHOICE_NAMES_AUTHORED to false, Fixtures.FORM_CHOICE_NAMES_AUTHORED_NEED_APPEARANCES to true)) {
            val file = copyOf(name)
            val before = file.readBytes()
            val s = open(file)
            tile(s, 0)
            tile(s, 1)
            val out = save(s, "k26-" + name.removeSuffix(".pdf"))
            runBlocking { s.close() }
            assertTrue("$name: the file that was opened is not written", before.contentEquals(file.readBytes()))
            val country = savedDrawings(out, "country", false)[0]
            val river = savedDrawings(out, "river", false)
            assertTrue("$name: country draws $country", showsName(country, "Germany", "DE"))
            river.forEachIndexed { page, drawing -> assertTrue("$name: river page ${page + 1} draws $drawing", showsName(drawing, "Tisa", "3")) }
            assertEquals("$name: the author's red drawing is ${if (asksForDrawings) "replaced by Foldmark's" else "kept"}", !asksForDrawings, country!!.contains("1 0 0 rg"))
            assertEquals("DE" to "3", valuesIn(out)["country"] to valuesIn(out)["river"])
            note("K26 $name: country draws $country")
        }
    }

    /**
     * An **editable** drop-down: the person types "3", which is the saved code of "Kragujevac". What is saved is what was typed (/V 3, as a pick of the choice would save it), and the box is drawn with the NAME that the
     * code stands for, as for a pick. Typed text that is no code is drawn and saved as it is. This pins what Foldmark does; whether it is a limit is for the lead (K26).
     */
    @Test fun anEditableDropDownTypedWithASavedCodeIsDrawnAsItsNameAndSavesWhatWasTyped() {
        val s = open(copyOf(Fixtures.FORM_CHOICE_NAMES))
        setOn(s, 0, "place", "3")
        val code = save(s, "k26-typed-code")
        assertEquals("3", valuesIn(code)["place"])
        val drawn = savedDrawings(code, "place", false)[0]
        note("K26 typed 3: saved /V ${valuesIn(code)["place"]}, drawing $drawn")
        assertTrue("typed 3 is drawn as its name: $drawn", showsName(drawn, "Kragujevac", "3"))
        setOn(s, 0, "place", "Kragujevac")
        val name = save(s, "k26-typed-name")
        assertEquals("Kragujevac", valuesIn(name)["place"])
        assertTrue("typed Kragujevac is drawn as typed: ${savedDrawings(name, "place", false)[0]}", showsName(savedDrawings(name, "place", false)[0], "Kragujevac", "3"))
        setOn(s, 0, "place", "Leskovac")
        val other = save(s, "k26-typed-other")
        assertEquals("Leskovac", valuesIn(other)["place"])
        assertTrue("typed Leskovac is drawn as typed: ${savedDrawings(other, "place", false)[0]}", showsName(savedDrawings(other, "place", false)[0], "Leskovac", "3"))
        runBlocking { s.close() }
    }

    /** The drawing of the box of [name] on each page of a saved file, as its bytes (null: the box has none). */
    private fun savedDrawings(file: File, name: String, everyPage: Boolean = true): List<String?> {
        val document = Document.openDocument(file.path) as com.artifex.mupdf.fitz.PDFDocument
        try {
            return (0 until document.countPages()).map { index ->
                val annots = document.findPage(index).get("Annots")
                val box = (0 until annots.size()).map { annots.get(it) }.firstOrNull { a -> a.get("Parent").let { !it.isNull && it.get("T").asString() == name } }
                if (box == null && !everyPage) return@map "no box"
                val drawing = box!!.get("AP").takeIf { !it.isNull }?.get("N")?.takeIf { !it.isNull }
                drawing?.let { String(it.readStream(), Charsets.ISO_8859_1).replace("\n", " | ") }
            }
        } finally {
            document.destroy()
        }
    }

    /** A value typed or picked on page 1 is drawn in the field's box on page 2 as well, whether page 2 was never shown or showed an earlier value (K25). Both boxes are of one size, so the drawings match. */
    @Test fun aValueSetOnOnePageIsDrawnInTheFieldsBoxOnAnotherPageToo() {
        val cases = listOf(
            Triple("town", "Kragujevac", "Valjevo"),
            Triple("town", "Valjevo", "Čačak Ćuprija Šabac Žabalj"),
            Triple("town", "Valjevo", "Ћуприја на Морави"),
            Triple("town", "Valjevo", ""),
            Triple("address", "Valjevo", "Čačak\nĆuprija\nŽabalj Ђурђевдан"),
            Triple("river", "1", "3"),
            Triple("river", "1", ""),
        )
        val wrong = mutableListOf<String>()
        for ((number, case) in cases.withIndex()) {
            val (name, earlier, value) = case
            for (shown in listOf(false, true)) {
                val file = copyOf(Fixtures.FORM_TWO_PAGES)
                val before = file.readBytes()
                val s = open(file)
                if (shown) {
                    setOn(s, 0, name, earlier)
                    tile(s, 1)
                }
                setOn(s, 0, name, value)
                val drawings = savedDrawings(save(s, "k25-$number-${if (shown) "shown" else "unshown"}"), name)
                runBlocking { s.close() }
                assertTrue("the file that was opened is not written", before.contentEquals(file.readBytes()))
                assertTrue("page 1's box of $name '$value' is drawn", value.isEmpty() || drawings[0] != null)
                if (drawings[1] != drawings[0]) wrong += "$name '$value', page 2 shown before=$shown: page 2 draws ${drawings[1]}, page 1 ${drawings[0]}"
            }
        }
        // opened, looked at on both pages and closed, with no entry: the file stays as it was
        val untouched = copyOf(Fixtures.FORM_TWO_PAGES)
        val bytes = untouched.readBytes()
        val looked = open(untouched)
        tile(looked, 0)
        tile(looked, 1)
        runBlocking { looked.close() }
        assertTrue("a file opened and closed without an entry is not written", bytes.contentEquals(untouched.readBytes()))
        wrong.forEach { note("K25 $it") }
        assertEquals("boxes on page 2 that do not match page 1", 0, wrong.size)
    }

    /**
     * A list scrolled to its picks is drawn from a shorter list of its choices, lent to the box for the drawing. Done many times over, the field's own choices must come through unharmed (a reference dropped once
     * too often frees a choice that is still in use; values typed in between take the freed room, and it shows).
     */
    @Test fun aListScrolledToItsPicksManyTimesKeepsItsChoices() {
        val s = open(listOfTowns(manyTowns, "many-draws").copyTo(File(work, "many-draws-from.pdf")))
        repeat(40) { round ->
            val picks = listOf(manyTowns[7 + round % 4], manyTowns[11])
            runBlocking {
                s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(picks))
                repeat(6) { i -> s.setField(0, FormFieldId("city"), "Ћ" + manyTowns[(round + i) % manyTowns.size]) }
            }
            assertEquals("round $round: the choices are as they were", manyTowns, field(s, 0, "towns").options.map { it.value })
        }
        val out = save(s, "many-draws")
        assertEquals(manyTowns, savedField(out, "towns") { f -> f.getInheritable("Opt").let { o -> (0 until o.size()).map { textOf("/Opt[$it]", o.get(it)) } } })
    }

    private fun renderedByAndroid(file: File): Bitmap {
        val renderer = android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY))
        val bitmap = renderer.openPage(0).use { page ->
            Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(android.graphics.Color.WHITE)
                page.render(it, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
        renderer.close()
        return bitmap
    }

    /** The highlight Acrobat uses, a light blue: not white, not the text's black. */
    private fun isShade(c: Int) = android.graphics.Color.blue(c) > 190 && android.graphics.Color.red(c) in 120..190

    private fun picksAreShown(picks: List<String>, places: List<Int>, name: String) {
        val s = open(copyOf(Fixtures.FORM_FIELDS))
        runBlocking { s.setField(0, FormFieldId("towns"), com.tworabbitssoftware.foldmark.core.model.FormFields.join(picks)) }
        val out = save(s, name)
        // the saved file opened again by Foldmark's own engine says the same picks
        assertEquals(com.tworabbitssoftware.foldmark.core.model.FormFields.join(picks), value(open(out), 0, "towns"))
        val list = listOf("Valjevo", "Šabac", "Kragujevac", "Niš")
        val document = Document.openDocument(out.path)
        val appearance: String
        try {
            val page = document.loadPage(0) as PDFPage
            val widget = page.widgets.orEmpty().first { it.name == "towns" }
            val field = widget.getObject()
            val v = field.get("V")
            val values = if (v.isArray) (0 until v.size()).map { v.get(it).asString() } else listOf(v.asString())
            assertEquals("/V holds the picks", picks, values)
            val i = field.get("I")
            assertEquals("/I holds their places", places, (0 until i.size()).map { i.get(it).asInteger() })
            val normal = field.get("AP").get("N")
            assertTrue("/AP has a normal appearance stream", normal != null && !normal.isNull && normal.isStream)
            appearance = String(normal.readStream(), Charsets.ISO_8859_1)
            page.destroy()
        } finally {
            document.destroy()
        }
        assertEquals("one shaded row for each pick: $appearance", picks.size, Regex("""re
f
""").findAll(appearance).count())
        // another reader: the picked rows are shaded, the others are not. Android's own reader paints form fields only from Android 15 (on Android 10 even the read-only text is missing); older phones are covered by
        // the checks of the file above and by the PC's reader on the same file (the run's PDF checks)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val bitmap = renderedByAndroid(out)
        File(evidence, "$name-other-reader.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // the field is 50..200 across and 400..470 up on an 842 high page (form-fields.pdf); each row is a line of the 11 pt text, from the top
        val rowHeight = 11f * 1.116f
        for ((index, town) in list.withIndex()) {
            val middle = 842f - 470f + 1f + rowHeight * index + rowHeight / 2f
            var shaded = 0
            for (x in 120 until 195) {
                if (isShade(bitmap.getPixel(x * 2, (middle * 2).toInt()))) shaded++
            }
            if (town in picks) assertTrue("$town is shaded in the other reader ($shaded of 75)", shaded > 60) else assertEquals("$town is not shaded", 0, shaded)
        }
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
