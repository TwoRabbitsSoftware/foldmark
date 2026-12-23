// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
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

    /** The most frequent colour and the lightest colour inside the screen box of the node of [tag], [inset] pixels in from its edges (its border left out), on [shot]. */
    private fun coloursIn(shot: android.graphics.Bitmap, left: Int, top: Int, right: Int, bottom: Int): Pair<Int, Int> {
        val counts = HashMap<Int, Int>()
        var lightest = 0
        var lightestSum = -1
        for (y in top until bottom) for (x in left until right) {
            val c = shot.getPixel(x.coerceIn(0, shot.width - 1), y.coerceIn(0, shot.height - 1))
            counts.merge(c, 1, Int::plus)
            val sum = android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)
            if (sum > lightestSum) { lightestSum = sum; lightest = c }
        }
        return counts.maxByOrNull { it.value }!!.key to lightest
    }

    /**
     * [coloursIn] of the screen once it shows what [expected] asks for, or what it showed last after 20 s, for the assertion to say. **The app's state is ahead of the screen:** the text the app already holds is drawn a
     * frame or more later, so a single picture can be of the screen before it (an empty dark box on the unfolded phone, tk-16f5907a2763).
     */
    private fun coloursOnceDrawn(left: Int, top: Int, right: Int, bottom: Int, expected: (Pair<Int, Int>) -> Boolean): Pair<Int, Int> {
        var seen = 0 to 0
        runCatching {
            compose.waitUntil(20_000) {
                seen = coloursIn(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot(), left, top, right, bottom)
                expected(seen)
            }
        }
        return seen
    }

    /**
     * F-20 (MIN-2 of rq-a32a5c14b85f): given Night, when a text field is typed in, the editor shows light text on dark, and the value looks the same after Done: the box is the Night paper and its text a light grey while
     * typing, and after Done the value MuPDF draws into the page (with the page colours) is light text on the same dark paper.
     */
    @Test fun inNightTheFieldBeingTypedInIsLightOnDarkAndTheValueLooksTheSameAfterDone() {
        open(Fixtures.FORM_FIELDS) {
            app().settings.setPageColors(com.tworabbitssoftware.foldmark.core.model.PageColors.Night)
            waitFor { app().viewerStates.peek(MAIN_WINDOW)!!.pageColors == com.tworabbitssoftware.foldmark.core.model.PageColors.Night }
            tapField("code")
            waitFor { present(FormTags.EDITOR) }
            waitFor { keyboardTop() != null }
            RealTouch.shell("input text Sabac")
            waitFor { forms().draft == "Sabac" }
            Thread.sleep(600)
            compose.waitForIdle()
            val editor = compose.onNodeWithTag(FormTags.EDITOR).fetchSemanticsNode()
            val inset = (6 * editor.layoutInfo.density.density).toInt()
            val l = editor.positionOnScreen.x.toInt() + inset
            val t = editor.positionOnScreen.y.toInt() + inset
            val r = (editor.positionOnScreen.x + editor.size.width).toInt() - inset
            val b = (editor.positionOnScreen.y + editor.size.height).toInt() - inset
            fun ch(c: Int) = listOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
            val typing = coloursOnceDrawn(l, t, r, b) { (paper, text) -> ch(paper).all { kotlin.math.abs(it - 30) <= 10 } && android.graphics.Color.red(text) > 170 }
            assertTrue("while typing the editor's box is the Night paper, about #1E1E1E (${ch(typing.first)})", ch(typing.first).all { kotlin.math.abs(it - 30) <= 10 })
            assertTrue("while typing its text is a light grey (${ch(typing.second)})", android.graphics.Color.red(typing.second) > 170)
            tapNode(FormTags.DONE)
            waitFor { valueOf("code") == "Sabac" }
            waitFor { !present(FormTags.EDITOR) }
            Thread.sleep(1_500)
            compose.waitForIdle()
            // the field again where it is now: the "1 change" line above the pages moved them down after the entry
            val centre = showAndLocate("code")
            val halfW = (r - l) / 2
            val halfH = (b - t) / 2
            val after = coloursOnceDrawn(centre.x.toInt() - halfW, centre.y.toInt() - halfH, centre.x.toInt() + halfW, centre.y.toInt() + halfH) { (paper, text) -> ch(paper).all { kotlin.math.abs(it - 30) <= 12 } && android.graphics.Color.red(text) > 170 }
            assertTrue("after Done the field is light text on the same dark paper: paper ${ch(after.first)}, text ${ch(after.second)}", ch(after.first).all { kotlin.math.abs(it - 30) <= 12 } && android.graphics.Color.red(after.second) > 170)
        }
    }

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

    /**
     * F-24 "Volume keys turn pages" (rq-cc202c3baade MINOR-2): with the setting on, a form field being typed in, the keyboard up, keeps the volume keys for Android. The Activity is offered the keys and takes none
     * (`typing()` reads the focused editor and the keyboard's insets on the real Android), and the page does not move.
     */
    @Test fun volumeKeysAreLeftToAndroidWhileATextFieldIsBeingTypedIn() {
        DeviceKind.assumeEmulator("turns \"Volume keys turn pages\" on and sends volume keys, which a phone would act on")
        open(Fixtures.FORM_FIELDS) { scenario ->
            val log = java.util.concurrent.CopyOnWriteArrayList<String>()
            app().settings.setVolumeKeys(true)
            try {
                waitFor { app().settings.state.value.volumeKeys }
                scenario.onActivity { activity ->
                    val original = activity.window.callback
                    activity.window.callback = object : android.view.Window.Callback by original {
                        override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                            val handled = original.dispatchKeyEvent(event)
                            if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) log += "${event.action}:$handled"
                            return handled
                        }
                    }
                }
                tapField("code")
                waitFor { present(FormTags.EDITOR) }
                waitFor { keyboardTop() != null }
                Thread.sleep(1_000)
                compose.waitForIdle()
                val before = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionInRoot.y
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                val t = android.os.SystemClock.uptimeMillis()
                automation.injectInputEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, 0), true)
                Thread.sleep(40)
                automation.injectInputEvent(android.view.KeyEvent(t, android.os.SystemClock.uptimeMillis(), android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, 0), true)
                Thread.sleep(800)
                compose.waitForIdle()
                assertEquals("the Activity was offered the key's down and up and took neither ($log)", listOf("0:false", "1:false"), log.toList())
                val after = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionInRoot.y
                assertEquals("the page did not move", before, after, 1f)
                assertTrue("the editor is still open", present(FormTags.EDITOR))
                tapNode(FormTags.DONE)
            } finally {
                app().settings.setVolumeKeys(false)
            }
        }
    }

    /**
     * F-24, "Bars and flings" (NIT-4 of rq-a9525966841f): in fill mode, between fields, with no field having the keyboard (a check box was just filled in: its field is the active one, the form bar is up, the
     * keyboard is down), the volume keys still turn pages. The Activity takes the key's down and its up, and the viewer makes its step.
     */
    @Test fun volumeKeysStillTurnPagesInFillModeWithTheKeyboardDown() {
        DeviceKind.assumeEmulator("turns \"Volume keys turn pages\" on and sends volume keys, which a phone would act on")
        open(Fixtures.FORM_FIELDS) { scenario ->
            val log = java.util.concurrent.CopyOnWriteArrayList<String>()
            app().settings.setVolumeKeys(true)
            try {
                waitFor { app().settings.state.value.volumeKeys }
                InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)!!.diagnostics = true }
                scenario.onActivity { activity ->
                    val original = activity.window.callback
                    activity.window.callback = object : android.view.Window.Callback by original {
                        override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                            val handled = original.dispatchKeyEvent(event)
                            if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) log += "${event.action}:$handled"
                            return handled
                        }
                    }
                }
                tapField("agree")
                waitFor { valueOf("agree") == "Yes" }
                waitFor { present(FormTags.BAR) }
                assertTrue("fill mode: a field is the active one", forms().active != null)
                assertFalse("and no editor is open", forms().editing)
                assertTrue("and no keyboard is up", keyboardTop() == null)
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                val t = android.os.SystemClock.uptimeMillis()
                automation.injectInputEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, 0), true)
                Thread.sleep(40)
                automation.injectInputEvent(android.view.KeyEvent(t, android.os.SystemClock.uptimeMillis(), android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN, 0), true)
                Thread.sleep(800)
                compose.waitForIdle()
                assertEquals("the Activity took the key's down and up ($log)", listOf("0:true", "1:true"), log.toList())
                val steps = Regex("volume key (?:down|up):").findAll(app().viewerStates.peek(MAIN_WINDOW)!!.settleLog).count()
                assertEquals("the viewer made its step", 1, steps)
            } finally {
                app().settings.setVolumeKeys(false)
            }
        }
    }

    /** F-11 (free panning): a check box is still filled in with a real tap on a page wider than the window (a tap does not move past the touch slop, so the free pan does not take it). */
    @Test fun aCheckBoxIsStillFilledInWithARealTouchOnAZoomedPage() {
        open(Fixtures.FORM_FIELDS) {
            val menu = com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
            compose.onNodeWithTag(menu.BUTTON).performClick()
            waitFor { present(menu.MENU) }
            repeat(2) { compose.onNodeWithTag(menu.ZOOM_IN).performClick() }
            RealTouch.shell("input keyevent KEYCODE_BACK")
            waitFor { !present(menu.MENU) }
            waitFor { session.place.value.zoom > 1.5f }
            Thread.sleep(1_000)
            tapField("agree")
            waitFor { valueOf("agree") == "Yes" }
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

    // ---------------------------------------------------------------- K27: the page that holds the field's other box is drawn again

    private fun fieldOn(page: Int, id: String): FormField = forms().fieldsOf(page).first { it.id.value == id }

    /** Brings the box of [id] on [page] to the middle of the page area (so that page's picture is on the screen) and waits until it has stopped moving; returns where its middle is on the screen. */
    private fun showBox(page: Int, id: String): Offset {
        val f = fieldOn(page, id)
        awaiting { withContext(Dispatchers.Main) { forms().reveal(page, f.rect) } }
        waitFor { present(ViewerTags.page(page)) }
        var last: Offset? = null
        var since = android.os.SystemClock.uptimeMillis()
        var now = Offset.Zero
        waitFor {
            now = screenOf(page, (f.rect.left + f.rect.right) / 2f, (f.rect.top + f.rect.bottom) / 2f)
            val at = android.os.SystemClock.uptimeMillis()
            if (now != last) { last = now; since = at }
            at - since >= 500
        }
        return now
    }

    private fun tapBox(page: Int, id: String) {
        val p = showBox(page, id)
        RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
    }

    /** What the screen shows inside the box of [id] on [page], [insetPt] points in from its edges (the frame the app draws round a field is left out). The page must be on the screen: [showBox] first. */
    private class Picture(val width: Int, val height: Int, val pixels: IntArray) {
        fun sameSizeAs(other: Picture) = width == other.width && height == other.height
    }

    private fun pictureOf(page: Int, id: String, insetPt: Float = 5f): Picture {
        val f = fieldOn(page, id)
        val node = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()
        val scale = node.size.width / PAGE_WIDTH_PT
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val left = (node.positionOnScreen.x + (f.rect.left + insetPt) * scale).toInt().coerceIn(0, shot.width - 1)
        val right = (node.positionOnScreen.x + (f.rect.right - insetPt) * scale).toInt().coerceIn(left + 1, shot.width)
        val top = (node.positionOnScreen.y + (f.rect.top + insetPt) * scale).toInt().coerceIn(0, shot.height - 1)
        val bottom = (node.positionOnScreen.y + (f.rect.bottom - insetPt) * scale).toInt().coerceIn(top + 1, shot.height)
        val out = IntArray((right - left) * (bottom - top))
        shot.getPixels(out, 0, right - left, left, top, right - left, bottom - top)
        return Picture(right - left, bottom - top, out)
    }

    /**
     * How many pixels of the two pictures are not the same colour (a difference of more than 60 in the sum of the three colours). **Pictures of two sizes cannot be compared: that fails the test** (with both
     * sizes), for a check that "they differ" and a check that "they are the same" alike. Take both pictures with the same crop.
     */
    private fun differences(a: Picture, b: Picture): Int {
        if (!a.sameSizeAs(b)) throw AssertionError("the pictures differ in size (${a.width}x${a.height} vs ${b.width}x${b.height})")
        var n = 0
        for (i in a.pixels.indices) {
            val x = a.pixels[i]
            val y = b.pixels[i]
            val d = Math.abs(android.graphics.Color.red(x) - android.graphics.Color.red(y)) + Math.abs(android.graphics.Color.green(x) - android.graphics.Color.green(y)) + Math.abs(android.graphics.Color.blue(x) - android.graphics.Color.blue(y))
            if (d > 60) n++
        }
        return n
    }

    /**
     * Waits (up to 20 s: the app's state is a frame or more ahead of the screen) until the picture of the box of [id] on [page] is not the picture [than] ([same] false: at least 40 pixels differ) or is it
     * ([same] true: fewer than 40 differ), and fails with the count if it never is. [insetPt] is the one [than] was taken with.
     */
    private fun assertPicture(what: String, page: Int, id: String, than: Picture, same: Boolean, insetPt: Float = 5f) {
        var seen = pictureOf(page, id, insetPt)
        runCatching {
            compose.waitUntil(20_000) {
                seen = pictureOf(page, id, insetPt)
                // a picture of another size (a box cut by the screen's edge while the page moves) is not yet the one to judge: look again; if it stays so, the check below fails with both sizes
                seen.sameSizeAs(than) && (if (same) differences(seen, than) < 40 else differences(seen, than) >= 40)
            }
        }
        val n = try {
            differences(seen, than)
        } catch (e: AssertionError) {
            throw AssertionError("$what: ${e.message}")
        }
        assertTrue("$what: $n pixels differ from the picture ${if (same) "it should be the same as" else "it should differ from"}", if (same) n < 40 else n >= 40)
    }

    /** What a person did: tick on page 1, look at page 2 (it shows the tick), undo and redo with page 2 on the screen, then tap its box the way the picture says: the field ends unticked, both pictures empty. */
    @Test fun aCheckBoxTickedOnPageOneIsShownTickedOnPageTwoAndTheTapThereUntickesIt() {
        open(Fixtures.FORM_TWO_PAGES) {
            val emptyOnTwo = run { showBox(1, "copy"); pictureOf(1, "copy") }
            val emptyOnOne = run { showBox(0, "copy"); pictureOf(0, "copy") }
            tapBox(0, "copy")
            waitFor { valueOf("copy") == "Yes" }
            tapNode(FormTags.DONE)
            showBox(1, "copy")
            assertPicture("page 2's box shows the tick", 1, "copy", emptyOnTwo, same = false)
            // page 2 is on the screen: an undo and a redo of the entry are drawn there at once
            awaiting { session.undo() }
            waitFor { valueOf("copy") == FormFields.OFF }
            assertPicture("undo: page 2's box is empty again", 1, "copy", emptyOnTwo, same = true)
            awaiting { session.redo() }
            waitFor { valueOf("copy") == "Yes" }
            assertPicture("redo: page 2's box shows the tick again", 1, "copy", emptyOnTwo, same = false)
            // the person sees the tick on page 2 and taps it to untick it
            tapBox(1, "copy")
            waitFor { valueOf("copy") == FormFields.OFF }
            tapNode(FormTags.DONE)
            assertEquals("both pages hold the field unticked", listOf(FormFields.OFF, FormFields.OFF), listOf(fieldOn(0, "copy").value, fieldOn(1, "copy").value))
            showBox(1, "copy")
            assertPicture("page 2's box is empty after the tap", 1, "copy", emptyOnTwo, same = true)
            showBox(0, "copy")
            assertPicture("page 1's box is empty too", 0, "copy", emptyOnOne, same = true)
            assertEquals("the saved file holds it unticked", FormFields.OFF, valuesIn(save("k27-unticked"))["copy"])
        }
    }

    @Test fun aTextTypedOnPageTwoIsShownOnPageOneAndItsUndoAndRedoAreDrawnThere() {
        open(Fixtures.FORM_TWO_PAGES) {
            val emptyOnOne = run { showBox(0, "town"); pictureOf(0, "town", 3f) }
            tapBox(1, "town")
            waitFor { present(FormTags.EDITOR) }
            waitFor { keyboardTop() != null }
            RealTouch.shell("input text Valjevo")
            waitFor { forms().draft == "Valjevo" }
            tapNode(FormTags.DONE)
            waitFor { valueOf("town") == "Valjevo" }
            showBox(0, "town")
            assertPicture("page 1's box shows the text", 0, "town", emptyOnOne, same = false, insetPt = 3f)
            awaiting { session.undo() }
            waitFor { valueOf("town") == "" }
            assertPicture("undo: page 1's box is empty again", 0, "town", emptyOnOne, same = true, insetPt = 3f)
            awaiting { session.redo() }
            waitFor { valueOf("town") == "Valjevo" }
            assertPicture("redo: page 1's box shows the text again", 0, "town", emptyOnOne, same = false, insetPt = 3f)
        }
    }

    @Test fun aListPickedOnPageOneIsShadedOnPageTwoAndItsUndoAndRedoAreDrawnThere() {
        open(Fixtures.FORM_LIST_TWO_PAGES) {
            val plainOnTwo = run { showBox(1, "towns"); pictureOf(1, "towns", 3f) }
            tapBox(0, "towns")
            waitFor { present(FormTags.SHEET) }
            tapNode(FormTags.row("Valjevo"))
            waitFor { valueOf("towns").contains("Valjevo") }
            if (present(FormTags.SHEET)) RealTouch.shell("input keyevent KEYCODE_BACK")
            waitFor { !present(FormTags.SHEET) }
            showBox(1, "towns")
            assertPicture("page 2's list shows the pick", 1, "towns", plainOnTwo, same = false, insetPt = 3f)
            awaiting { session.undo() }
            waitFor { !valueOf("towns").contains("Valjevo") }
            assertPicture("undo: page 2's list is plain again", 1, "towns", plainOnTwo, same = true, insetPt = 3f)
            awaiting { session.redo() }
            waitFor { valueOf("towns").contains("Valjevo") }
            assertPicture("redo: page 2's list shows the pick again", 1, "towns", plainOnTwo, same = false, insetPt = 3f)
        }
    }

    // ---------------------------------------------------------------- K29: after Restore the form bar and the editors say what the restored document holds

    /** The app stops with unsaved changes (what the journal holds stays), the way a kill leaves it: the scenario ends, the session closes, the window forgets its viewer. */
    private fun stopKeepingTheJournal(scenario: ActivityScenario<MainActivity>) {
        scenario.close()
        awaiting {
            app().sessions.peek(MAIN_WINDOW)?.let {
                it.close()
                app().sessions.release(MAIN_WINDOW)
            }
        }
        // the viewer's picture cache is Compose state: it is dropped on the main thread
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.release(MAIN_WINDOW) }
    }

    /** The file is opened again from Home and D-03 asks ("Recover changes"); the forms of the new session have read the document as it is now: without the held changes. */
    private fun reopenToTheQuestion(name: String): ActivityScenario<MainActivity> {
        val scenario = launch(name)
        waitFor { present(ViewerTags.page(0)) }
        waitFor { forms().loaded }
        waitFor { session.awaitingAnswer.value }
        return scenario
    }

    private fun restore() {
        app().recoveryOf(MAIN_WINDOW)!!.onRestoreChanges()
        waitFor { !session.awaitingAnswer.value && !session.readOnly.value && session.state.value is SessionState.Open }
    }

    /**
     * What the reviewer saw (rq-86b91d7749ad F-1): Town and River filled in and a box ticked, the app stopped, the file opened again, Restore. The pages draw the entries; **the bar must say "3 of 5 filled"**, the
     * editor of Town must start from "Pirot", the list of River must have "Tisa" chosen, and a tap on the ticked box must untick it (a bar that still held the old values ticked it again).
     */
    @Test fun afterRestoringUnsavedChangesTheFormBarAndTheEditorsHoldTheRestoredValues() {
        val first = launch(Fixtures.FORM_TWO_PAGES)
        waitFor { present(ViewerTags.page(0)) }
        waitFor { forms().loaded }
        val tisa = field("river").options.first { it.label == "Tisa" }.value
        awaiting {
            session.setField(field("town").page, field("town").id, "Pirot")
            session.setField(field("river").page, field("river").id, tisa)
            session.setField(field("copy").page, field("copy").id, "Yes")
        }
        waitFor { hintShows("3 of 5 filled") }
        stopKeepingTheJournal(first)

        reopenToTheQuestion(Fixtures.FORM_TWO_PAGES).use {
            assertTrue("held back until the answer: the bar says what the opened file holds", hintShows("0 of 5 filled"))
            restore()
            waitFor { hintShows("3 of 5 filled") }
            assertEquals(listOf("Pirot", tisa, "Yes"), listOf(valueOf("town"), valueOf("river"), valueOf("copy")))
            // the editor starts from the restored text
            tapField("town")
            waitFor { present(FormTags.EDITOR) }
            assertEquals("Pirot", forms().draft)
            tapNode(FormTags.DONE)
            waitFor { !present(FormTags.EDITOR) }
            // the list has the restored choice
            tapField("river")
            waitFor { present(FormTags.SHEET) }
            assertEquals(tisa, forms().sheetField()!!.value)
            RealTouch.shell("input keyevent KEYCODE_BACK")
            waitFor { !present(FormTags.SHEET) }
            // a tap on the ticked box unticks it
            tapField("copy")
            waitFor { valueOf("copy") == FormFields.OFF }
            tapNode(FormTags.DONE)
            waitFor { hintShows("2 of 5 filled") }
            val saved = valuesIn(save("k29-restored"))
            assertEquals(listOf("Pirot", tisa, FormFields.OFF), listOf(saved["town"], saved["river"], saved["copy"]))
        }
    }

    /** The same on the other kinds of field (a radio group, a drop-down and a text field of `form-fields.pdf`), and an entry made after the restore, with its undo and redo, moves the bar too. */
    @Test fun afterRestoringTheBarFollowsLaterEntriesWithTheirUndoAndRedo() {
        val first = launch(Fixtures.FORM_FIELDS)
        waitFor { present(ViewerTags.page(0)) }
        waitFor { forms().loaded }
        val before = forms().filled
        awaiting {
            session.setField(field("country").page, field("country").id, "DE")
            session.setField(field("colour").page, field("colour").id, "green")
            session.setField(field("last").page, field("last").id, "Šabac")
        }
        waitFor { forms().filled == before + 3 }
        stopKeepingTheJournal(first)

        reopenToTheQuestion(Fixtures.FORM_FIELDS).use {
            assertEquals("held back until the answer", before, forms().filled)
            restore()
            waitFor { forms().filled == before + 3 }
            assertEquals(listOf("DE", "green", "Šabac"), listOf(valueOf("country"), valueOf("colour"), valueOf("last")))
            // an entry made after the restore, and its undo and redo (the session's undo history starts empty at an open: the restored entries are not in it)
            awaiting { session.setField(field("code").page, field("code").id, "Valje") }
            waitFor { forms().filled == before + 4 && valueOf("code") == "Valje" }
            awaiting { session.undo() }
            waitFor { forms().filled == before + 3 && valueOf("code") == "" }
            awaiting { session.redo() }
            waitFor { forms().filled == before + 4 && valueOf("code") == "Valje" }
            assertEquals(listOf("DE", "green", "Šabac"), listOf(valueOf("country"), valueOf("colour"), valueOf("last")))
        }
    }

    /** SH-04's Document menu opened with a real touch on its button. */
    private fun openMenu() {
        waitFor { present(MenuTags.BUTTON) }
        compose.waitForIdle()
        for (attempt in 1..3) {
            RealTouch.tap(compose.onNodeWithTag(MenuTags.BUTTON).fetchSemanticsNode())
            val end = System.currentTimeMillis() + 5_000
            while (!present(MenuTags.MENU) && System.currentTimeMillis() < end) Thread.sleep(100)
            if (present(MenuTags.MENU)) break
        }
        waitFor { present(MenuTags.MENU) }
        compose.waitForIdle()
    }

    private val discardRow = MenuTags.row(DocumentMenuRowId.DiscardChanges)

    /** A real touch on the Discard changes row: the row is the last of the menu, so the menu is scrolled to it first (a touch on a row below the window's edge would land elsewhere). */
    private fun tapDiscardRow() {
        waitFor { present(discardRow) }
        compose.onNodeWithTag(discardRow).performScrollTo()
        compose.waitForIdle()
        RealTouch.tap(compose.onNodeWithTag(discardRow).fetchSemanticsNode())
    }

    /** Town is empty on the page; false while the document is being read again (a discard reads it again), when the form cannot be read. */
    private fun townIsEmpty() = runCatching { valueOf("town") == "" }.getOrDefault(false)

    /** K30 (spec 04 SH-04, the MVP): with nothing unsaved the Discard changes row is there, unavailable, with its reason under it, and a touch on it opens nothing. */
    @Test fun theDiscardChangesRowIsUnavailableWithItsReasonWhileNothingIsUnsaved() {
        open(Fixtures.FORM_TWO_PAGES) {
            openMenu()
            waitFor { present(discardRow) }
            compose.onNodeWithTag(discardRow).assertIsNotEnabled()
            compose.onNodeWithText("There are no unsaved changes").assertIsDisplayed()
            tapDiscardRow()
            Thread.sleep(1_000)
            assertFalse("no question", hintShows("Discard all unsaved changes?"))
            assertTrue("the menu stays", present(MenuTags.MENU))
        }
    }

    /** K30: with an unsaved change the row is available; a real touch on it asks (D-11) and Discard drops the change: the text is gone, nothing is unsaved. */
    @Test fun theDiscardChangesRowAsksAndDiscardDropsTheUnsavedChange() {
        open(Fixtures.FORM_TWO_PAGES) {
            awaiting { session.setField(field("town").page, field("town").id, "Valjevo") }
            waitFor { session.edits.unsavedCount.value == 1 }
            openMenu()
            waitFor { present(discardRow) }
            compose.onNodeWithTag(discardRow).assertIsEnabled()
            tapDiscardRow()
            waitFor { hintShows("Discard all unsaved changes?") }
            tapNode(RecoveryTags.button("discard"))
            waitFor { townIsEmpty() }
            waitFor { session.edits.unsavedCount.value == 0 }
            waitFor { !hintShows("Discard all unsaved changes?") }
            openMenu()
            waitFor { present(discardRow) }
            compose.onNodeWithTag(discardRow).assertIsNotEnabled()
        }
    }

    /** K30: Cancel in D-11 keeps the change (and the row stays available). */
    @Test fun cancelInTheDiscardQuestionKeepsTheUnsavedChange() {
        open(Fixtures.FORM_TWO_PAGES) {
            awaiting { session.setField(field("town").page, field("town").id, "Valjevo") }
            waitFor { session.edits.unsavedCount.value == 1 }
            openMenu()
            tapDiscardRow()
            waitFor { hintShows("Discard all unsaved changes?") }
            tapNode(RecoveryTags.button("cancel"))
            waitFor { !hintShows("Discard all unsaved changes?") }
            Thread.sleep(1_000)
            assertEquals("Valjevo", valueOf("town"))
            assertEquals(1, session.edits.unsavedCount.value)
        }
    }

    /**
     * The reviewer's MAJOR-1 (rq-87dd909eb78a): Town's editor is open with "Pirot" (an unsaved entry) and the changes are discarded. The text is gone from the page, so **the editor must be gone too**; before the fix
     * it stayed open with "Pirot" and Done made the discarded text an entry again ("1 change, not saved yet"). The toolbar's arrow now ends the filling first, so the way in with an editor open is the document menu's
     * "Discard changes" row (K30), which this test reaches with real touches: the menu's button, the row, then the dialog's Discard.
     */
    @Test fun anEditorOpenWhenUnsavedChangesAreDiscardedIsClosedAndNothingComesBack() {
        open(Fixtures.FORM_TWO_PAGES) {
            awaiting { session.setField(field("town").page, field("town").id, "Pirot") }
            waitFor { hintShows("1 of 5 filled") }
            tapField("town")
            waitFor { present(FormTags.EDITOR) }
            assertEquals("Pirot", forms().draft)
            openMenu()
            tapDiscardRow()
            waitFor { hintShows("Discard all unsaved changes?") }
            assertTrue("the editor is still open when the changes are discarded", forms().editing)
            tapNode(RecoveryTags.button("discard"))
            waitFor { townIsEmpty() }
            waitFor { !present(FormTags.EDITOR) }
            assertEquals("nobody is being filled in", null, forms().active)
            assertEquals("the bar counts the document as it is", 0, forms().filled)
            Thread.sleep(1_000)
            assertEquals("nothing is unsaved: no entry came back", 0, session.edits.unsavedCount.value)
        }
    }

    /**
     * MINOR-2 (rq-87dd909eb78a): the toolbar's arrow ("Back to files") ends the filling in of a field first, as the Back key does: the text typed is made an entry, the editor closes, and the document stays open.
     * Only the next press leaves: "Unsaved changes", Discard, "Discard all unsaved changes?" (waited for, not slept past), Discard. Before the change the arrow left the document with the text typed lost.
     */
    @Test fun theToolbarArrowEndsTheFillingBeforeItLeavesTheDocument() {
        open(Fixtures.FORM_TWO_PAGES) {
            tapField("town")
            waitFor { present(FormTags.EDITOR) }
            waitFor { keyboardTop() != null }
            RealTouch.shell("input text Valjevo")
            waitFor { forms().draft == "Valjevo" }
            compose.onNodeWithContentDescription("Back to files").performClick()
            waitFor { valueOf("town") == "Valjevo" }
            waitFor { !present(FormTags.EDITOR) }
            assertEquals("nobody is being filled in", null, forms().active)
            assertTrue("the document is still open", session.state.value is SessionState.Open)
            assertFalse("no question yet: the first press only ended the filling", present(RecoveryTags.button("discard")))
            // the next press leaves: the entry is unsaved, so D-02 asks
            compose.onNodeWithContentDescription("Back to files").performClick()
            waitFor { hintShows("Unsaved changes") && present(RecoveryTags.button("discard")) }
            tapNode(RecoveryTags.button("discard"))
            waitFor { hintShows("Discard all unsaved changes?") }
            tapNode(RecoveryTags.button("discard"))
            waitFor { townIsEmpty() }
            assertEquals(0, session.edits.unsavedCount.value)
        }
    }

    // ---------------------------------------------------------------- undo, redo, a kill

    @Test fun anEntryIsUndoneAndRedoneAndTheFramesAndCountsFollow() {
        open(Fixtures.FORM_FIELDS) {
            tapField("agree")
            waitFor { valueOf("agree") == "Yes" }
            // the tap leaves the check box's field open, and its field bar ("Field 3 of 10", Done) takes the hint's place: closed first, as a reader does (it never closed by itself, on pdf-phone
            // and on a real Pixel 9 alike: tk-468cb7458c18)
            tapNode(FormTags.DONE)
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
     * field that can be filled. The clicks are semantic ones, as TalkBack's are (no `input tap`, and no `performClick`, which aims a touch at where the button stands: the bar rides up with the keyboard, which comes
     * some time after the field, and a touch aimed just before it went where the button had been, tk-16f5907a2763); a choice list that opens on arrival is closed with its own Close.
     */
    @Test fun fillInThenNextReachesEveryFieldThatCanBeFilledWithoutATouchOnThePage() {
        open(Fixtures.FORM_FIELDS) {
            waitFor { present(FormTags.HINT_FILL_IN) }
            compose.onNodeWithTag(FormTags.HINT_FILL_IN).performSemanticsAction(SemanticsActions.OnClick)
            waitFor { forms().active != null }
            val expected = forms().order.map { it.id.value }
            val reached = arrayListOf(forms().active!!.value)
            while (reached.size < expected.size) {
                waitFor { present(FormTags.NEXT) || present(FormTags.SHEET) }
                if (present(FormTags.SHEET)) compose.onNodeWithTag(FormTags.SHEET_CLOSE).performSemanticsAction(SemanticsActions.OnClick)
                waitFor { present(FormTags.NEXT) }
                val before = forms().active
                compose.onNodeWithTag(FormTags.NEXT).performSemanticsAction(SemanticsActions.OnClick)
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

    // ---------------------------------------------------------------- a list on its parent field, on the screen (K22)

    /**
     * A form that asks viewers to draw all fields themselves (/NeedAppearances), with a list whose choices sit on the parent field: **both of its boxes show their rows on the screen** as the file is opened.
     */
    @Test fun aListInAFormThatAsksForAllDrawingsShowsItsRowsOnTheScreen() {
        open(Fixtures.FORM_LIST_NEED_APPEARANCES) {
            // dark pixels inside the box whose left edge is at [left] points (150 x 70, its foot 400 points up an 842 high page), away from its border
            fun ink(left: Float): Int {
                val from = screenOf(0, left + 4f, 842f - 466f)
                val to = screenOf(0, left + 146f, 842f - 404f)
                val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                var dark = 0
                for (x in from.x.toInt() until minOf(to.x.toInt(), screen.width)) {
                    for (y in from.y.toInt() until minOf(to.y.toInt(), screen.height)) {
                        val c = screen.getPixel(x, y)
                        if (android.graphics.Color.red(c) < 90 && android.graphics.Color.green(c) < 90 && android.graphics.Color.blue(c) < 90) dark++
                    }
                }
                return dark
            }
            var seen = 0 to 0
            try {
                waitFor { seen = ink(50f) to ink(250f); seen.first > 200 && seen.second > 200 }
            } catch (e: AssertionError) {
                throw AssertionError("rows in both boxes on the screen: $seen dark pixels", e)
            }
        }
    }

    // ---------------------------------------------------------------- a drop-down whose choices have names, on the screen (K26)

    /** How wide, in page points, the dark pixels inside the field's first box are on the screen (a name of 7 letters is about 45 points, its two-letter code about 16; "Tisa" 21, "3" 6). */
    private fun inkAcross(id: String): Float {
        val f = field(id)
        val r = f.widgets.first().rect
        val from = screenOf(f.page, r.left + 4f, r.top + 3f)
        val to = screenOf(f.page, r.right - 4f, r.bottom - 3f)
        val pixelsPerPoint = (screenOf(f.page, r.left + 104f, r.top + 3f).x - from.x) / 100f
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        var least = Int.MAX_VALUE
        var most = -1
        for (x in from.x.toInt() until minOf(to.x.toInt(), screen.width)) {
            for (y in from.y.toInt() until minOf(to.y.toInt(), screen.height)) {
                val c = screen.getPixel(x, y)
                // black text, or red as an author's tool draws it: the green and blue parts are low
                if (android.graphics.Color.green(c) < 90 && android.graphics.Color.blue(c) < 90) {
                    least = minOf(least, x)
                    most = maxOf(most, x)
                }
            }
        }
        return if (most < 0) 0f else (most - least + 1) / pixelsPerPoint
    }

    /** What is on the screen now, kept as `evidence/forms-ui/<name>.png` for the report. */
    private fun shot(name: String) {
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(evidence, "$name.png").outputStream().use { screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** After a pick in a drop-down whose choices are saved as codes, the box on the page shows the NAME that the list offered, not the code. */
    @Test fun aDropDownShowsTheNameOfItsChoiceOnThePageAfterAPick() {
        open(Fixtures.FORM_CHOICE_NAMES) {
            showAndLocate("country")
            tapField("country")
            waitFor { present(FormTags.SHEET) }
            compose.onNodeWithText("Germany").assertIsDisplayed()
            tapNode(FormTags.row("DE"))
            waitFor { valueOf("country") == "DE" }
            waitFor { !present(FormTags.SHEET) }
            var across = 0f
            try {
                waitFor { across = inkAcross("country"); across > 30f }
            } catch (e: AssertionError) {
                throw AssertionError("the box shows a text $across points wide: the code DE is about 16, the name Germany about 45", e)
            }
            shot("k26-screen-after-pick")
            assertEquals("DE", save("k26-touch").let { valuesIn(it)["country"] })
        }
    }

    /** A form that comes with a choice made and no drawing of it shows the name of the choice as it is opened. */
    @Test fun aDropDownThatComesWithAChoiceShowsItsNameOnTheScreen() {
        open(Fixtures.FORM_CHOICE_NAMES_NEED_APPEARANCES) {
            showAndLocate("country")
            var across = 0f
            try {
                waitFor { across = inkAcross("country"); across > 30f }
            } catch (e: AssertionError) {
                throw AssertionError("the box shows a text $across points wide: the code DE is about 16, the name Germany about 45", e)
            }
            shot("k26-screen-opened")
        }
    }

    /** A drop-down that the author's tool drew (with or without /NeedAppearances) shows the name of its choice on the screen as it is opened, as the saved file does. */
    @Test fun aDropDownThatTheAuthorDrewShowsItsNameOnTheScreen() {
        for (name in listOf(Fixtures.FORM_CHOICE_NAMES_AUTHORED, Fixtures.FORM_CHOICE_NAMES_AUTHORED_NEED_APPEARANCES)) {
            open(name) {
                showAndLocate("country")
                var across = 0f
                try {
                    waitFor { across = inkAcross("country"); across > 30f }
                } catch (e: AssertionError) {
                    throw AssertionError("$name: the box shows a text $across points wide: the code DE is about 16, the name Germany about 45", e)
                }
            }
            closeTheDocument()
        }
    }

    // ---------------------------------------------------------------- the pick list, a keyboard and a screen reader (known issue K4)

    /** A hardware keyboard's key press, as the window gets it: down and up, with Shift held when [shift]. */
    private fun key(code: Int, shift: Boolean = false) {
        val now = android.os.SystemClock.uptimeMillis()
        val meta = if (shift) android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON else 0
        for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
            InstrumentationRegistry.getInstrumentation().sendKeySync(
                android.view.KeyEvent(now, now, action, code, 0, meta, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD),
            )
        }
        compose.waitForIdle()
    }

    /** The test tags of the focused node and of what holds it, nearest first. */
    private fun focusedTags(): List<String> {
        val focused = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().lastOrNull() ?: return emptyList()
        return generateSequence(focused) { it.parent }.mapNotNull { node ->
            if (node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.TestTag)) node.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] else null
        }.toList()
    }

    /** A pick made and the list closed, so that Save is on the screen; then the list is opened again. */
    private fun openThePickListWithSomethingToSave() {
        tapField("towns")
        waitFor { present(FormTags.SHEET) }
        tapNode(FormTags.row("Valjevo"))
        waitFor { valueOf("towns") == "Valjevo" }
        tapNode(FormTags.SHEET_CLOSE)
        waitFor { !present(FormTags.SHEET) && present(RecoveryTags.SAVE_BUTTON) }
        tapField("towns")
        waitFor { present(FormTags.SHEET) }
        compose.waitForIdle()
    }

    /**
     * With a keyboard, Tab and Shift+Tab stay among the pick list's own controls (past the last choice and Done they come round to Close, never to the top bar or Save behind it); Escape closes the list only: the field
     * stays the one being filled, the form bar comes back with the focus on it, and the document stays open.
     */
    @Test fun withAKeyboardTabStaysInThePickListAndEscapeClosesItBackToTheFieldsBar() {
        open(Fixtures.FORM_FIELDS) {
            openThePickListWithSomethingToSave()
            val reached = LinkedHashSet<String>()
            for (shift in listOf(false, true)) {
                repeat(14) { step ->
                    key(android.view.KeyEvent.KEYCODE_TAB, shift)
                    val tags = focusedTags()
                    assertTrue("${if (shift) "Shift+Tab" else "Tab"} ${step + 1}: the focus is in the pick list, not at $tags", FormTags.SHEET in tags)
                    reached += tags.first()
                }
            }
            assertTrue(
                "every control of the list is reached: $reached",
                reached.containsAll(listOf(FormTags.SHEET_CLOSE, FormTags.row("Valjevo"), FormTags.row("Niš"), FormTags.SHEET_DONE)),
            )
            key(android.view.KeyEvent.KEYCODE_ESCAPE)
            waitFor { !present(FormTags.SHEET) && present(FormTags.BAR) }
            waitFor { FormTags.BAR in focusedTags() }
            assertEquals("the field is still the one being filled", "towns", forms().active?.value)
            assertTrue("the document is still open", session.state.value is SessionState.Open)
        }
    }

    /** A screen reader's swipe goes through everything on the screen: while the pick list is open there is only the list; closed, the rest is back. */
    @Test fun whileThePickListIsOpenAScreenReaderCanReachNothingBehindIt() {
        open(Fixtures.FORM_FIELDS) {
            openThePickListWithSomethingToSave()
            assertFalse("no page behind the list", present(ViewerTags.page(0)))
            assertFalse("no Save", present(RecoveryTags.SAVE_BUTTON))
            assertFalse("no top bar", present(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR))
            assertFalse("no Back to files", compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Back to files")).fetchSemanticsNodes().isNotEmpty())
            assertTrue("the list itself is there", present(FormTags.row("Valjevo")))
            tapNode(FormTags.SHEET_CLOSE)
            waitFor { present(ViewerTags.page(0)) && present(RecoveryTags.SAVE_BUTTON) && present(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR) }
        }
    }
}