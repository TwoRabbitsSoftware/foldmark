// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.forms.FormNotice
import com.tworabbitssoftware.foldmark.feature.forms.FormTags
import com.tworabbitssoftware.foldmark.feature.forms.FormsController
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-21 phase B (F-50) **as a person does it**: real touches and real keys through the system's input, in the real app, on `form-fields.pdf` and the XFA files. A text field with the 5-character limit, a check box,
 * a choice in SH-10, Next and Previous, the keyboard that never covers the field, an entry undone and redone, an entry that survives the engine process being killed, and the three notices. The file a test
 * fills in is saved to `evidence/forms-ui/` for `check-pdf.ps1` (`qpdf --check` and a Poppler picture) and read back with MuPDF here. Place names only.
 */
@RunWith(AndroidJUnit4::class)
class FormsRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s (tk-f42c2aa7c944). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private lateinit var evidence: File

    @Before fun setUp() {
        resetApp(compose)
        com.artifex.mupdf.fitz.Context.init()
        evidence = File(app().getExternalFilesDir("evidence"), "forms-ui").also { it.mkdirs() }
    }

    @After fun tearDown() = resetApp(compose)

    companion object {
        private const val PAGE_WIDTH_PT = 595f

        @JvmStatic @BeforeClass fun clearEvidence() {
            File(app().getExternalFilesDir("evidence"), "forms-ui").deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun launch(name: String): ActivityScenario<MainActivity> = ActivityScenario.launch(openIntent(name))

    private fun waitFor(timeoutMillis: Long = 20_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString(3000) }.getOrDefault("(no tree)")
            tree.chunked(900).forEachIndexed { i, part -> android.util.Log.e("TREE", "$i: $part") }
            throw AssertionError("${e.message}; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} :: ${tree.take(400)}", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private val session get() = app().sessions.peek(MAIN_WINDOW)!!

    /** The window's forms, as the app holds them (taken on the main thread, where the app makes them). */
    private fun forms(): FormsController {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return app().formsOf(MAIN_WINDOW, session).controller
        var found: FormsController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().formsOf(MAIN_WINDOW, session).controller }
        return found!!
    }

    /** Opens [name], waits for its first page and for the forms to be read, and lets the first frames settle (the first document of a fresh emulator draws slowly). */
    private fun open(name: String, block: (ActivityScenario<MainActivity>) -> Unit) {
        launch(name).use { scenario ->
            waitFor { present(ViewerTags.page(0)) }
            waitFor { forms().loaded }
            Thread.sleep(1_000)
            compose.waitForIdle()
            block(scenario)
        }
    }

    private fun valueOf(id: String): String = field(id).value

    private fun field(id: String): FormField = (0 until ((session.state.value as SessionState.Open).pageCount)).flatMap { forms().fieldsOf(it) }.first { it.id.value == id }

    /** Where a point of a page is on the screen. */
    private fun screenOf(page: Int, xPt: Float, yPt: Float): Offset {
        val node = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()
        val scale = node.size.width / PAGE_WIDTH_PT
        return Offset(node.positionOnScreen.x + xPt * scale, node.positionOnScreen.y + yPt * scale)
    }

    /**
     * Brings [id] to the middle of the page area (the page list may show only a part of a long page, as on the unfolded phone), waits until it has stopped moving, and returns where its middle is on the
     * screen. The field must then be where a real touch can reach it: inside the window.
     */
    private fun showAndLocate(id: String): Offset {
        val f = field(id)
        awaiting { withContext(Dispatchers.Main) { forms().reveal(f.page, f.rect) } }
        var last: Offset? = null
        var since = android.os.SystemClock.uptimeMillis()
        var now = Offset.Zero
        waitFor {
            now = screenOf(f.page, (f.rect.left + f.rect.right) / 2f, (f.rect.top + f.rect.bottom) / 2f)
            val at = android.os.SystemClock.uptimeMillis()
            if (now != last) { last = now; since = at }
            at - since >= 500
        }
        return now
    }

    private fun tapField(id: String) {
        val p = showAndLocate(id)
        RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
    }

    /** Taps the node of [tag] with a real touch once it has stopped moving (the keyboard slides in and the page area gives way to it: a tap at the old place would miss). */
    /** Closes the window's document the way leaving it does: the next open makes a new session and a new set of forms (the app keeps a session across a rebuilt Activity, so an Activity that is only started again is not "opened again"). */
    private fun closeTheDocument() {
        awaiting { app().closeDocument(MAIN_WINDOW).join() }
    }

    private fun tapNode(tag: String) {
        waitFor { present(tag) }
        var place: List<Int>? = null
        var since = android.os.SystemClock.uptimeMillis()
        waitFor {
            val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val now = listOf(n.positionOnScreen.x.toInt(), n.positionOnScreen.y.toInt(), n.size.width, n.size.height)
            val at = android.os.SystemClock.uptimeMillis()
            if (now != place) { place = now; since = at }
            at - since >= 500
        }
        RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())
    }

    private fun keyboardTop(): Int? {
        KeyboardProbe.ask(null)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val window = runCatching { automation.windows }.getOrDefault(emptyList()).firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        val bounds = android.graphics.Rect()
        window.getBoundsInScreen(bounds)
        return bounds.top.takeIf { it > 0 }
    }

    /**
     * Runs [block] (a call that goes to the engine: a save, an undo, a redo) on a thread of its own and waits for it with [waitFor], never by blocking the test thread: the v2 Compose rule runs the viewer's
     * coroutines on a test dispatcher that only goes on while the test thread is in one of the rule's waits, and a viewer call that was handed the engine's one lock could then not go on, so the call waited behind it
     * for ever (found 2026-11-28: a save right after an entry hung in 4 of 6 tries, an undo hung on the unfolded phone; it was the test, not the app).
     */
    private fun <T> awaiting(block: suspend () -> T): T {
        var result: Result<T>? = null
        Thread({ result = runCatching { runBlocking { block() } } }, "forms-test-call").also { it.isDaemon = true; it.start() }
        waitFor(40_000) { result != null }
        return result!!.getOrThrow()
    }

    /**
     * Saves the document as `evidence/forms-ui/<name>.pdf`. **The write runs on a thread of its own and the test waits for it with [waitFor]**, never by blocking the test thread: the v2 Compose rule runs the viewer's
     * coroutines on a test dispatcher that only goes on while the test thread is in one of the rule's waits, and a viewer call that was handed the engine's one lock (the guard runs the engine's calls one at a time)
     * could then not go on, so the write waited behind it for ever (found 2026-11-28: a save right after an entry hung in 4 of 6 tries; it was the test, not the app).
     */
    private fun save(name: String): File {
        val out = File(evidence, "$name.pdf")
        val written = awaiting { session.writeNewVersion(out) }
        assertTrue("reopened and checked", written.write.reopenedOk)
        return out
    }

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

    private fun hintShows(text: String) = compose.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    // ---------------------------------------------------------------- a text field, the limit, a check box and a choice

    @Test fun aTextFieldTakesRealKeysAndKeepsFiveOfSevenCharactersAndSaysWhy() {
        open(Fixtures.FORM_FIELDS) {
            assertTrue("the hint counts what is filled (only the radio group that starts with a button chosen)", hintShows("This document has a form · 1 of 10 filled"))
            tapField("code")
            waitFor { present(FormTags.EDITOR) }
            waitFor { keyboardTop() != null }
            RealTouch.shell("input text Valjevo")
            waitFor { forms().draft == "Valje" }
            compose.onNodeWithText("This field is full: it holds up to 5 characters.").assertIsDisplayed()
            tapNode(FormTags.DONE)
            waitFor { valueOf("code") == "Valje" }
            waitFor { hintShows("This document has a form · 2 of 10 filled") }
            assertFalse("the editor is gone", present(FormTags.EDITOR))
            val saved = valuesIn(save("text-limit"))
            assertEquals("Valje", saved["code"])
        }
    }

    @Test fun aCheckBoxAndAChoiceAreFilledInWithRealTouchesAndTheSavedFileHoldsThem() {
        open(Fixtures.FORM_FIELDS) {
            tapField("agree")
            waitFor { valueOf("agree") == "Yes" }
            tapField("country")
            waitFor { present(FormTags.SHEET) }
            assertEquals("the list is for the Country field", "Country", forms().activeField?.label)
            tapNode(FormTags.row("DE"))
            waitFor { valueOf("country") == "DE" }
            waitFor { !present(FormTags.SHEET) }
            // a radio button of a group: a tap on the button itself
            val colour = field("colour")
            val green = colour.widgets[1].rect
            awaiting { withContext(Dispatchers.Main) { forms().reveal(colour.page, colour.rect) } }
            Thread.sleep(800)
            val p = screenOf(colour.page, (green.left + green.right) / 2f, (green.top + green.bottom) / 2f)
            RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
            waitFor { valueOf("colour") == "green" }
            val saved = valuesIn(save("touch-filled"))
            assertEquals("Yes", saved["agree"])
            assertEquals("DE", saved["country"])
            assertEquals("green", saved["colour"])
        }
    }

    // ---------------------------------------------------------------- the bar

    @Test fun nextAndPreviousStepThroughTheFieldsAndAChoiceOpensItsList() {
        open(Fixtures.FORM_FIELDS) {
            tapField("code")
            waitFor { present(FormTags.BAR) }
            // the keyboard of a text field slides in after the bar is there (late on api29: 1.5 s in one run), and the bar then moves up above it: a tap at the bar's first place hit the keyboard (found 2026-11-29 after the merge)
            waitFor { keyboardTop() != null }
            compose.onNodeWithText("Field 1 of 10").assertIsDisplayed()
            tapNode(FormTags.NEXT)
            waitFor { hintOrBar("Field 2 of 10") }
            assertEquals("the bar is on the Note field", "Note", forms().activeField?.label)
            tapNode(FormTags.PREVIOUS)
            waitFor { hintOrBar("Field 1 of 10") }
            // Next, Next: the check box (only active, the bar's own button switches it), then the radio group, which opens its list
            tapNode(FormTags.NEXT)
            tapNode(FormTags.NEXT)
            waitFor { hintOrBar("Field 3 of 10") }
            assertEquals("arriving on a check box does not switch it", FormFields.OFF, valueOf("agree"))
            tapNode(FormTags.CHECK)
            waitFor { valueOf("agree") == "Yes" }
            tapNode(FormTags.NEXT)
            waitFor { present(FormTags.SHEET) }
            tapNode(FormTags.row("blue"))
            waitFor { valueOf("colour") == "blue" }
        }
    }

    private fun hintOrBar(text: String) = compose.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    // ---------------------------------------------------------------- the keyboard

    @Test fun theKeyboardNeverCoversTheFieldBeingFilledIn() {
        open(Fixtures.FORM_FIELDS) { scenario ->
            var activity: MainActivity? = null
            scenario.onActivity { activity = it }
            // the top of the keyboard as the SYSTEM tells the app (the IME inset, which the page area follows): the keyboard's own window can be taller than its inset (an inline suggestion strip over the keys
            // is part of the window and not of the inset; found 2026-11-28: the bar was 90 to 120 px under the window's top in some runs and not in others)
            fun imeTop(): Int? {
                val v = activity!!.window.decorView
                val bottom = androidx.core.view.ViewCompat.getRootWindowInsets(v)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())?.bottom ?: 0
                return if (bottom > 0) v.height - bottom else null
            }
            tapField("last") // a field at the foot of the page: the keyboard would cover it
            waitFor { present(FormTags.EDITOR) }
            waitFor { imeTop() != null }
            // the viewer brings the field above the keyboard once the page area has given way to it: judged when **the keyboard, the editor and the bar** have all stopped moving (the keyboard can still change its height
            // a moment after it is up, and the page area follows it)
            var settledAt: List<Int>? = null
            var since = android.os.SystemClock.uptimeMillis()
            waitFor {
                val e = compose.onNodeWithTag(FormTags.EDITOR).fetchSemanticsNode()
                val b = compose.onNodeWithTag(FormTags.BAR).fetchSemanticsNode()
                val now = listOf(
                    e.positionOnScreen.x.toInt(), e.positionOnScreen.y.toInt(), e.size.width, e.size.height,
                    b.positionOnScreen.y.toInt(), b.size.height, imeTop() ?: -1,
                )
                val at = android.os.SystemClock.uptimeMillis()
                if (now != settledAt) { settledAt = now; since = at }
                at - since >= 1_500
            }
            val keyboard = imeTop()!!
            val window = keyboardTop()
            val editor = compose.onNodeWithTag(FormTags.EDITOR).fetchSemanticsNode()
            val bar = compose.onNodeWithTag(FormTags.BAR).fetchSemanticsNode()
            val editorBottom = editor.positionOnScreen.y + editor.size.height
            val barBottom = bar.positionOnScreen.y + bar.size.height
            assertTrue("the editor ($editorBottom) is above the keyboard (the inset starts at $keyboard; its window at $window)", editorBottom <= keyboard)
            assertTrue("the editor is on the screen, not above its top (${editor.positionOnScreen.y})", editor.positionOnScreen.y >= 0f)
            assertTrue("the bar ($barBottom) is above the keyboard (the inset starts at $keyboard; its window at $window)", barBottom <= keyboard)
            // and it takes keys: the text typed lands in the field
            RealTouch.shell("input text Nis")
            waitFor { forms().draft == "Nis" }
            tapNode(FormTags.DONE)
            waitFor { valueOf("last") == "Nis" }
        }
    }

    // ---------------------------------------------------------------- undo, redo, a kill

    @Test fun anEntryIsUndoneAndRedoneAndTheFramesAndCountsFollow() {
        open(Fixtures.FORM_FIELDS) {
            tapField("agree")
            waitFor { valueOf("agree") == "Yes" }
            waitFor { hintShows("This document has a form · 2 of 10 filled") }
            awaiting { session.undo() }
            waitFor { valueOf("agree") == FormFields.OFF }
            waitFor { hintShows("This document has a form · 1 of 10 filled") }
            awaiting { session.redo() }
            waitFor { valueOf("agree") == "Yes" }
            waitFor { hintShows("This document has a form · 2 of 10 filled") }
        }
    }

    @Test fun anEntrySurvivesTheEngineProcessBeingKilled() {
        open(Fixtures.FORM_FIELDS) {
            tapField("code")
            waitFor { present(FormTags.EDITOR) }
            RealTouch.shell("input text Nis")
            waitFor { forms().draft == "Nis" }
            tapNode(FormTags.DONE)
            waitFor { valueOf("code") == "Nis" }
            val reloads = session.reloads.value
            android.os.Process.killProcess(enginePid()!!)
            waitFor(60_000) { session.reloads.value > reloads && session.state.value is SessionState.Open }
            waitFor { valueOf("code") == "Nis" }
            // and the replayed entry is in the file that is saved
            assertEquals("Nis", valuesIn(save("after-kill"))["code"])
        }
    }

    /** An entry by a real touch and a save at once, six times on one open document: each save finishes (and holds the entry). */
    @Test fun anEntryIsSavedAtOnceAndEveryTimeAfterARealTouch() {
        open(Fixtures.FORM_FIELDS) {
            repeat(6) { i ->
                val expected = if (i % 2 == 0) "Yes" else FormFields.OFF
                tapField("agree")
                waitFor { valueOf("agree") == expected }
                val saved = valuesIn(save("cycle-$i"))
                assertEquals("cycle $i: the file holds the entry", expected, saved["agree"])
            }
        }
    }

    // ---------------------------------------------------------------- the notices

    @Test fun aHybridFormShowsTheAdobeNoticeOnceAndItsFieldsCanBeFilled() {
        open(Fixtures.XFA_HYBRID) { scenario ->
            waitFor { present(FormTags.notice(FormNotice.XfaHybrid)) }
            compose.onNodeWithText("This form was made for Adobe. Some parts of it may not work here.").assertIsDisplayed()
            assertFalse("never the can't-open dialog", present(OpeningTagsCannotOpen))
            tapNode(FormTags.NOTICE_OK)
            waitFor { !present(FormTags.notice(FormNotice.XfaHybrid)) }
            scenario.recreate() // a turn of the phone rebuilds the Activity: the notice does not come back
            waitFor { present(ViewerTags.page(0)) }
            Thread.sleep(1_000)
            assertFalse("the notice was closed and stays closed", present(FormTags.notice(FormNotice.XfaHybrid)))
            tapField("fullName")
            waitFor { present(FormTags.EDITOR) }
        }
    }

    @Test fun aPureXfaFormIsOpenedAndTellsItCannotBeFilledNotTheCannotOpenDialog() {
        open(Fixtures.XFA_PURE) {
            waitFor { present(FormTags.notice(FormNotice.XfaPure)) }
            compose.onNodeWithText("This form can't be filled in this app. You can read it, or open it in Adobe Acrobat Reader.").assertIsDisplayed()
            assertFalse("not D-04", present(OpeningTagsCannotOpen))
            assertTrue("the document is open and read", session.state.value is SessionState.Open)
            assertFalse("no hint: there is nothing to fill", hintShows("This document has a form"))
        }
    }

    @Test fun aFormWithScriptsSaysOnceThatTheyAreNotRun() {
        open(Fixtures.JS_FORM) {
            waitFor { present(FormTags.notice(FormNotice.ScriptsNotRun)) }
            compose.onNodeWithText("Scripts in forms are not run, so automatic totals and checks do not work.").assertIsDisplayed()
            tapNode(FormTags.NOTICE_OK)
            waitFor { !present(FormTags.notice(FormNotice.ScriptsNotRun)) }
        }
    }

    @Test fun aFormWithoutScriptsOrXfaHasTheHintAndNoNotice() {
        open(Fixtures.ACROFORM) {
            waitFor { hintShows("This document has a form") }
            assertFalse(present(FormTags.notice(FormNotice.ScriptsNotRun)) || present(FormTags.notice(FormNotice.XfaHybrid)) || present(FormTags.notice(FormNotice.XfaPure)))
            // "Show fields" shows the frames
            tapNode(FormTags.HINT_TOGGLE)
            waitFor { hintShows("Hide fields") }
            assertTrue(forms().fieldsShown)
        }
    }

    private val OpeningTagsCannotOpen = com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags.CANNOT_OPEN

    // ---------------------------------------------------------------- WO-21 fix round 1 (cycle 70)

    /**
     * MAJ-1, 08 Level 1: a way in without a touch on the page. Fill in on the hint (a control, reached by a screen reader, a switch or a keyboard) makes the first field the active one; the bar's Next then reaches every
     * field that can be filled. The clicks are semantic ones, as TalkBack's are (no `input tap`); a choice list that opens on arrival is closed with its own Close.
     */
    @Test fun fillInThenNextReachesEveryFieldThatCanBeFilledWithoutATouchOnThePage() {
        open(Fixtures.FORM_FIELDS) {
            waitFor { present(FormTags.HINT_FILL_IN) }
            compose.onNodeWithTag(FormTags.HINT_FILL_IN).performClick()
            waitFor { forms().active != null }
            val expected = forms().order.map { it.id.value }
            val reached = arrayListOf(forms().active!!.value)
            while (reached.size < expected.size) {
                waitFor { present(FormTags.NEXT) || present(FormTags.SHEET) }
                if (present(FormTags.SHEET)) compose.onNodeWithTag(FormTags.SHEET_CLOSE).performClick()
                waitFor { present(FormTags.NEXT) }
                val before = forms().active
                compose.onNodeWithTag(FormTags.NEXT).performClick()
                waitFor { forms().active != before }
                reached += forms().active!!.value
            }
            assertEquals("every fillable field, in the bar's order", expected, reached)
            assertTrue("and there are several", expected.size >= 8)
        }
    }

    /** MIN-2, F-04: a file whose author allows neither annotating nor filling forms: a tap on a field shows D-12 and nothing becomes active; so does Fill in. */
    @Test fun aFormTheAuthorLockedShowsD12OnATapAndOnFillInAndNothingIsFilled() {
        open(Fixtures.FORM_FIELDS_LOCKED) {
            tapField("code")
            waitFor { present(FormTags.RESTRICTED_DIALOG) }
            compose.onNodeWithText("The author of this document does not allow changes to it. You can still read and search it.").assertIsDisplayed()
            assertEquals("no field is active", null, forms().active)
            assertFalse("and no editor opened", present(FormTags.EDITOR))
            compose.onNodeWithTag(FormTags.RESTRICTED_OK).performClick()
            waitFor { !present(FormTags.RESTRICTED_DIALOG) }
            compose.onNodeWithTag(FormTags.HINT_FILL_IN).performClick()
            waitFor { present(FormTags.RESTRICTED_DIALOG) }
            assertEquals("Fill in obeys it too", null, forms().active)
        }
    }

    /** F-04, cycle 70: the rule is "annotating or filling forms": a file that allows either one can be filled. */
    @Test fun aFormThatAllowsFillingOrAnnotatingCanBeFilled() {
        for (name in listOf(Fixtures.FORM_FIELDS_FILL_ONLY, Fixtures.FORM_FIELDS_ANNOTATE_ONLY)) {
            open(name) {
                tapField("code")
                waitFor { present(FormTags.EDITOR) }
                assertFalse("$name: no D-12", present(FormTags.RESTRICTED_DIALOG))
            }
        }
    }

    /** SH-07 and F-50, cycle 70: a tap on a field while a text selection shows closes the selection and makes the field the active one. */
    @Test fun aTapOnAFieldWhileATextSelectionShowsClosesTheSelectionAndOpensTheField() {
        open(Fixtures.FORM_FIELDS) {
            lateinit var selection: com.tworabbitssoftware.foldmark.feature.search.SelectionController
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                selection = app().selectionOf(MAIN_WINDOW, session)
                selection.selectAllOnPage(0)
            }
            waitFor { selection.active }
            tapField("code")
            waitFor { present(FormTags.EDITOR) }
            assertFalse("the selection closed", selection.active)
            assertEquals("code", forms().active?.value)
        }
    }

    /** MIN-1: the Adobe notice is remembered for the document (not back when it is opened again), "Reset all settings" brings it back, and the pure XFA notice shows at every open. */
    @Test fun theAdobeNoticeIsRememberedPerDocumentThePureOneIsNotAndResetBringsThemBack() {
        open(Fixtures.XFA_HYBRID) {
            waitFor { present(FormTags.notice(FormNotice.XfaHybrid)) }
            tapNode(FormTags.NOTICE_OK)
            waitFor { !present(FormTags.notice(FormNotice.XfaHybrid)) }
        }
        closeTheDocument()
        open(Fixtures.XFA_HYBRID) {
            Thread.sleep(1_500)
            assertFalse("the file opened again: no notice", present(FormTags.notice(FormNotice.XfaHybrid)))
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().settings.resetAll() }
        }
        closeTheDocument()
        open(Fixtures.XFA_HYBRID) {
            waitFor { present(FormTags.notice(FormNotice.XfaHybrid)) } // "Reset all settings" forgot it
        }
        closeTheDocument()
        for (round in 1..2) {
            open(Fixtures.XFA_PURE) {
                waitFor { present(FormTags.notice(FormNotice.XfaPure)) } // at every open
                tapNode(FormTags.NOTICE_OK)
                waitFor { !present(FormTags.notice(FormNotice.XfaPure)) }
            }
            closeTheDocument()
        }
    }

    @Test fun theScriptsNoticeIsRememberedPerDocument() {
        open(Fixtures.JS_FORM) {
            waitFor { present(FormTags.notice(FormNotice.ScriptsNotRun)) }
            tapNode(FormTags.NOTICE_OK)
            waitFor { !present(FormTags.notice(FormNotice.ScriptsNotRun)) }
        }
        closeTheDocument()
        open(Fixtures.JS_FORM) {
            Thread.sleep(1_500)
            assertFalse("the file opened again: no notice", present(FormTags.notice(FormNotice.ScriptsNotRun)))
        }
    }
}
