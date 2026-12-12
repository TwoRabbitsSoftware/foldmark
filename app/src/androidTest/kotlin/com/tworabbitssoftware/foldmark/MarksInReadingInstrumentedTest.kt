// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability
import com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController
import com.tworabbitssoftware.foldmark.feature.annotate.TextMarkup
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.LinkTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **F-43, cycle marks-in-reading: a mark is changed or removed from reading mode (S-02)**, one test per acceptance line. A tap that is about touch goes through the system (`input tap`, or injected motion
 * events for a double-tap), with the page as it is on the screen. The marks are made through the session (the same operations the tools make); sample text uses place names.
 */
@RunWith(AndroidJUnit4::class)
class MarksInReadingInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val typeLookupBefore = app().typeLookup
    private val nameLookupBefore = app().nameLookup

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        app().typeLookup = typeLookupBefore
        app().nameLookup = nameLookupBefore
        resetApp(compose)
    }

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    /** An A4 document, a line of words at the top of each page (14 points, a body of text). */
    private fun doc(pages: Int = 2) = SearchSelectSupport.small(pages, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    private fun quadOf(r: PtRect) = Quad(r.left, r.top, r.right, r.top, r.left, r.bottom, r.right, r.bottom)

    private fun rect(session: DocumentSession, word: String) = compose.wordRect(session, word)

    /** A text markup of [kind] over [word] on page 1, made as SH-07's rows make it. */
    private fun mark(session: DocumentSession, word: String, kind: MarkupKind = MarkupKind.Highlight): AnnotationId =
        compose.blockingWithClock { TextMarkup.add(session, app().toolStyles, kind, listOf(0 to listOf(quadOf(rect(session, word))))) }.single()

    /** A markup over the rectangle ([left], [top], [right], [bottom]) of page 1 (a place with no text). */
    private fun markAt(session: DocumentSession, left: Float, top: Float, right: Float, bottom: Float): AnnotationId =
        compose.blockingWithClock { TextMarkup.add(session, app().toolStyles, MarkupKind.Highlight, listOf(0 to listOf(Quad(left, top, right, top, left, bottom, right, bottom)))) }.single()

    /** An ink stroke across page 1 at the height [y] (points), from x 100 to 300. */
    private fun ink(session: DocumentSession, y: Float): AnnotationId {
        val id = AnnotationId.newId()
        val points = (0..10).map { InkPoint(100f + it * 20f, y) }
        compose.blockingWithClock { session.perform(EditOp.AddInk(0, listOf(points), 0xFF000000.toInt(), 2f, 1f, id)) }
        return id
    }

    private fun annotate(session: DocumentSession): AnnotateController {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return app().annotateOf(MAIN_WINDOW, session) // a wait's condition runs on the main thread
        var found: AnnotateController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().annotateOf(MAIN_WINDOW, session) }
        return found!!
    }

    private fun selectedId(session: DocumentSession) = annotate(session).selected.value?.id

    private fun marksAt(session: DocumentSession, at: Offset): List<AnnotationInfo> = compose.blockingWithClock { session.annotationsAt(0, at.x, at.y) }

    private fun barsShown() = compose.present(NavigationTags.TOP_BAR)

    private fun settle(millis: Long = 800) {
        val end = System.currentTimeMillis() + millis
        compose.waitFor("a moment") { System.currentTimeMillis() >= end }
    }

    /** A real tap (the system's `input tap`) at ([x], [y]) points of page [page]. */
    private fun realTap(session: DocumentSession, x: Float, y: Float, page: Int = 0) {
        val p = compose.screenPointOf(session, page, x, y)
        RealTouch.shell("input tap ${p.x.toInt()} ${p.y.toInt()}")
    }

    private fun realTap(session: DocumentSession, at: Offset) = realTap(session, at.x, at.y)

    /** A real long press (the finger rests 1.5 s) at ([x], [y]) points of page 1. */
    private fun realLongPress(session: DocumentSession, at: Offset) {
        val p = compose.screenPointOf(session, 0, at.x, at.y)
        val end = System.currentTimeMillis() + 1_900
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up") { System.currentTimeMillis() >= end }
    }

    /** Opens a fresh copy of the word document and waits until Foldmark has read what the file allows. */
    private fun withDoc(bytes: ByteArray = doc(), block: (DocumentSession) -> Unit) = compose.withOpenDocument(context, bytes) { session ->
        compose.waitFor("what the file allows") { annotate(session).annotateAllowed.value != null }
        settle()
        block(session)
    }

    private fun pageSelectAction(page: Int, label: String = "Marks on this page") {
        val node = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].first { it.label == label }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { action.action() }
    }

    // ---------------------------------------------------------------- a tap selects

    @Test fun aTapOnAHighlightInReadingModeSelectsItShowsSh06AndTheBarsDoNotShowOrHide() = withDoc { session ->
        val id = mark(session, "Cuprija")
        val bars = barsShown()
        realTap(session, rect(session, "Cuprija").centre)
        compose.waitFor("SH-06 in reading mode") { compose.present(AnnotateTags.SHEET) }
        assertEquals("the highlight is selected", id, selectedId(session))
        assertFalse("still reading mode", annotate(session).active.value)
        assertEquals("the bars did not show or hide", bars, barsShown())
    }

    @Test fun deleteInReadingModeRemovesTheMarkShowsMarkDeletedWithUndoAndUndoBringsItBack() = withDoc { session ->
        val id = mark(session, "Cuprija")
        val at = rect(session, "Cuprija").centre
        realTap(session, at)
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
        compose.waitFor("the mark to go") { marksAt(session, at).isEmpty() }
        compose.waitFor("Mark deleted, with Undo, in reading mode") { compose.present(AnnotateTags.NOTICE) && compose.present(AnnotateTags.NOTICE_UNDO) }
        assertFalse("reading mode", annotate(session).active.value)
        compose.onNodeWithTag(AnnotateTags.NOTICE_UNDO).performClick()
        compose.waitFor("Undo to bring it back") { marksAt(session, at).any { it.id == id } }
        assertFalse("still reading mode", annotate(session).active.value)
    }

    @Test fun aColourChangedInReadingModeIsInTheSavedFileAndSh06ShowsIt() = withDoc { session ->
        val id = mark(session, "Cuprija")
        realTap(session, rect(session, "Cuprija").centre)
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        compose.onNodeWithTag(AnnotateTags.SHEET_COLOUR).performClick()
        compose.waitFor("the colours") { compose.present(AnnotateTags.colour("blue")) }
        compose.onNodeWithTag(AnnotateTags.colour("blue")).performClick()
        val blue = com.tworabbitssoftware.foldmark.core.model.ToolPalette.markupColours.first { it.key == "blue" }.argb
        compose.waitFor("the new colour") { compose.blockingWithClock { session.annotation(id) }?.colorArgb == blue }
        compose.waitFor("SH-06 to name it") { compose.onNodeWithTag(AnnotateTags.SHEET_TYPE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }.contains("Blue") }
        compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
        compose.waitFor("the save") { session.edits.unsavedCount.value == 0 }
        assertEquals("the saved file holds the new colour (the document is now the saved file)", blue, compose.blockingWithClock { session.annotation(id) }?.colorArgb)
    }

    @Test fun aTapElsewhereLetsGoOfTheMarkAndTheBarsStayAFurtherTapShowsOrHidesThem() = withDoc { session ->
        mark(session, "Cuprija")
        realTap(session, rect(session, "Cuprija").centre)
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        val bars = barsShown()
        // a place of the page with nothing on it, high enough that SH-06's card at the bottom never covers it (on the open fold a lower one was under the card)
        realTap(session, 300f, 200f)
        compose.waitFor("the mark to be let go") { selectedId(session) == null && !compose.present(AnnotateTags.SHEET) }
        settle()
        assertEquals("the bars stayed as they were", bars, barsShown())
        realTap(session, 300f, 200f)
        compose.waitFor("a further tap to show or hide the bars") { barsShown() != bars }
    }

    @Test fun aLinkInsideAHighlightOpensTheLinkAndALongPressOnItsWordOffersChangeMark() {
        // a web link over the first word of the line ("Cacak", at the top left of page 1), and a highlight over the same word
        val linked = com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf.build(
            label = "Cacak Cuprija Djurdjevdan Sabac Zabalj", pages = 2,
            links = listOf(com.tworabbitssoftware.foldmark.testing.fakeprovider.TestLink(0, floatArrayOf(50f, 38f, 120f, 72f), uri = "https://example.org/Cacak")),
        )
        compose.withOpenDocument(context, linked) { session ->
            app().viewerStates.peek(MAIN_WINDOW)!!.linkOpener = { _, _ -> true } // nothing is opened in another app by a test
            compose.waitFor("what the file allows") { annotate(session).annotateAllowed.value != null }
            val word = rect(session, "Cacak")
            val id = mark(session, "Cacak")
            val other = mark(session, "Sabac")
            settle()
            // round 2, NIT-3: with a mark selected, a tap on the link lets go of it, then follows the link
            realTap(session, rect(session, "Sabac").centre)
            compose.waitFor("the other mark selected") { selectedId(session) == other && compose.present(AnnotateTags.SHEET) }
            realTap(session, word.centre)
            compose.waitFor("the link's question (D-06)") { compose.present(LinkTags.DIALOG) }
            compose.waitFor("the mark let go") { selectedId(session) == null }
            assertFalse(compose.present(AnnotateTags.SHEET))
            compose.onNodeWithTag(LinkTags.CANCEL).performClick()
            compose.waitFor("the question to go") { !compose.present(LinkTags.DIALOG) }
            settle()
            realLongPress(session, word.centre)
            compose.waitFor("SH-07 with Change mark") { compose.present(SelectionTags.action(SelectionActionId.ChangeMark)) }
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.ChangeMark)).performClick()
            compose.waitFor("SH-06 for the highlight") { compose.present(AnnotateTags.SHEET) }
            assertEquals(id, selectedId(session))
            assertNull("the text selection is cleared", selectionOf(session).selection)
        }
    }

    @Test fun aOneFingerDragThatStartsOnAHighlightOfAZoomedPagePansAndSelectsNothing() = withDoc { session ->
        mark(session, "Cuprija")
        val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(list.size.width * 0.5f, list.size.height * 0.6f)) }
        compose.waitFor("the page to be zoomed in") { session.place.value.zoom > 2f }
        settle(1_200)
        val r = rect(session, "Cuprija")
        compose.goToPage(session, 0)
        settle()
        val from = compose.screenPointOf(session, 0, r.centre.x, r.centre.y)
        val pageBefore = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionInRoot
        // A finger's events: the free pan takes touch only, and `input swipe` makes events of an unknown tool type on Android 10, which it does not take (RealTouch.fingerSwipe, which also says why the swipe is 200 ms
        // and not 400). It runs on a thread of its own while the Compose clock ticks.
        val to = Offset(from.x - 200, from.y + 250)
        val swipe = Thread { RealTouch.fingerSwipe(from, to, 200) }
        swipe.start()
        compose.waitFor("the finger to be up") { !swipe.isAlive }
        settle(1_500)
        val pageAfter = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionInRoot
        assertTrue("the page panned ($pageBefore -> $pageAfter; the swipe went from $from to $to, SDK ${android.os.Build.VERSION.SDK_INT})", (pageAfter - pageBefore).getDistance() > 50f)
        assertNull("nothing is selected", selectedId(session))
        assertFalse(compose.present(AnnotateTags.SHEET))
    }

    @Test fun twoMarksOnOneSpotTheSecondTapSelectsTheMarkUnderneath() = withDoc { session ->
        val below = mark(session, "Cuprija", MarkupKind.Highlight)
        val above = mark(session, "Cuprija", MarkupKind.Underline)
        val at = rect(session, "Cuprija").centre
        realTap(session, at)
        compose.waitFor("the top mark") { selectedId(session) == above }
        settle()
        realTap(session, at)
        compose.waitFor("the mark underneath") { selectedId(session) == below }
    }

    @Test fun editInAnnotateModeOnAnInkStrokeOpensS03WithItSelectedAndDoneGoesBack() = withDoc { session ->
        val id = ink(session, 400f)
        settle()
        realTap(session, 200f, 400f)
        compose.waitFor("SH-06 with Edit in annotate mode") { compose.present(AnnotateTags.SHEET_EDIT) }
        assertFalse(annotate(session).active.value)
        compose.onNodeWithTag(AnnotateTags.SHEET_EDIT).performClick()
        compose.waitFor("S-03 with the stroke selected") { annotate(session).active.value && selectedId(session) == id }
        assertTrue("annotate mode's tools", compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL) || compose.present(AnnotateTags.COMPACT_START))
        assertEquals("the Select tool, so the handles can be used", com.tworabbitssoftware.foldmark.core.model.ToolKind.Select, app().activeTool.tool)
        compose.onNodeWithTag(AnnotateTags.DONE).performClick()
        compose.waitFor("back in reading mode") { !annotate(session).active.value && compose.readingBarShown() }
    }

    @Test fun aFileWhoseAuthorDoesNotAllowChangesShowsSh06WithColourAndDeleteUnavailableAndTheReason() {
        compose.withOpenDocument(context, context.assets.open("fixtures/${Fixtures.ANNOTATED_RESTRICTED}").use { it.readBytes() }) { session ->
            compose.waitFor("the author's answer") { annotate(session).availability() == AnnotateAvailability.Restricted }
            val highlight = compose.blockingWithClock { session.annotationsOn(0) }.first { it.kind == AnnotationKind.Highlight }
            settle()
            realTap(session, (highlight.bounds.left + highlight.bounds.right) / 2f, (highlight.bounds.top + highlight.bounds.bottom) / 2f)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            val reason = "The author of this document does not allow changes to it"
            for (tag in listOf(AnnotateTags.SHEET_COLOUR, AnnotateTags.SHEET_DELETE)) {
                assertEquals("$tag is unavailable, with the author's reason", reason, compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            }
            compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
            compose.waitFor("the reason to be shown") { compose.present(AnnotateTags.SHEET_REASON) }
            assertTrue("the mark is still there", compose.blockingWithClock { session.annotation(highlight.id) } != null)
        }
    }

    @Test fun onAnEpubATapShowsOrHidesTheBarsAsToday() {
        val bytes = Fixtures.copyOtherTo(context, "sample.epub", File(context.cacheDir, "marks-in-reading"), asName = "blob").readBytes()
        val provider = DeviceProvider(context, "normal", bytes, displayName = "Sabac stories.epub")
        app().typeLookup = { "application/epub+zip" }
        app().nameLookup = { "Sabac stories.epub" }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("the e-book to be open") { session.state.value is SessionState.Open }
            settle(1_500)
            val bars = barsShown()
            realTap(session, 100f, 200f)
            compose.waitFor("the bars to show or hide") { barsShown() != bars }
            assertNull("nothing is selected", selectedId(session))
        }
    }

    // ---------------------------------------------------------------- "Marks on this page"

    @Test fun marksOnThisPageWithTheAccessibilityActionAndWithTheMenuKeySelectsTheChosenMark() = withDoc { session ->
        val id = mark(session, "Cuprija")
        pageSelectAction(0)
        compose.waitFor("the list") { compose.present(AnnotateTags.MARKS_LIST) }
        compose.onNodeWithTag(AnnotateTags.markRow(0)).performClick()
        compose.waitFor("SH-06 for the chosen mark") { compose.present(AnnotateTags.SHEET) && selectedId(session) == id }
        // the keyboard's context-menu key, when no text field has focus
        InstrumentationRegistry.getInstrumentation().runOnMainSync { annotate(session).deselect() }
        compose.waitFor("the mark let go") { !compose.present(AnnotateTags.SHEET) }
        compose.onRoot().performKeyInput { pressKey(Key.Menu) }
        compose.waitFor("the list from the Menu key") { compose.present(AnnotateTags.MARKS_LIST) }
        compose.onNodeWithTag(AnnotateTags.markRow(0)).performClick()
        compose.waitFor("SH-06 again") { compose.present(AnnotateTags.SHEET) && selectedId(session) == id }
        InstrumentationRegistry.getInstrumentation().runOnMainSync { annotate(session).deselect() }
        compose.onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F10) } }
        compose.waitFor("the list from Shift+F10") { compose.present(AnnotateTags.MARKS_LIST) }
    }

    @Test fun aPageWithNoMarksAnswersNoMarksOnThisPage() = withDoc { _ ->
        pageSelectAction(0)
        compose.waitFor("the answer") { compose.present(AnnotateTags.MARKS_NONE) }
    }

    @Test fun ofTwoMarksOneAboveTheOtherTheTopOneIsListedFirst() = withDoc { session ->
        ink(session, 500f) // made first, lower on the page
        mark(session, "Cuprija") // made second, at the top
        pageSelectAction(0)
        compose.waitFor("the list") { compose.present(AnnotateTags.markRow(1)) }
        val first = compose.onNodeWithTag(AnnotateTags.markRow(0), useUnmergedTree = true).fetchSemanticsNode()
        val texts = (first.children.flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } } + first.config.getOrElse(SemanticsProperties.Text) { emptyList() }).joinToString { it.text }
        assertTrue("the top one (the highlight) is first: '$texts'", texts.startsWith("Highlight"))
    }

    // ---------------------------------------------------------------- round 2: the order of a tap, the keys, the held-back file

    @Test fun aDoubleTapOnAHighlightZoomsAndSelectsNothing() = withDoc { session ->
        mark(session, "Cuprija")
        val zoomBefore = session.place.value.zoom
        val p = compose.screenPointOf(session, 0, rect(session, "Cuprija").centre.x, rect(session, "Cuprija").centre.y)
        // a real double-tap: two touches through the system's input, 90 ms apart
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun touch(action: Int, down: Long) {
            val props = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coords = arrayOf(MotionEvent.PointerCoords().also { it.x = p.x; it.y = p.y; it.pressure = 1f; it.size = 0.1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { assertTrue(automation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        var down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, down); Thread.sleep(40); touch(MotionEvent.ACTION_UP, down)
        Thread.sleep(90)
        down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, down); Thread.sleep(40); touch(MotionEvent.ACTION_UP, down)
        compose.waitFor("the zoom to change") { kotlin.math.abs(session.place.value.zoom - zoomBefore) > 0.2f }
        settle(1_000)
        assertNull("nothing is selected", selectedId(session))
        assertFalse("SH-06 is not shown", compose.present(AnnotateTags.SHEET))
    }

    @Test fun withAWordSelectedATapOnAHighlightOnlyClearsTheSelectionAndASecondTapSelectsIt() = withDoc { session ->
        val id = mark(session, "Cuprija")
        val selection = selectionOf(session)
        realLongPress(session, rect(session, "Sabac").centre)
        compose.waitFor("the word selected") { selection.selection != null }
        realTap(session, rect(session, "Cuprija").centre)
        compose.waitFor("the text selection cleared") { selection.selection == null }
        settle()
        assertNull("nothing is selected", selectedId(session))
        assertFalse(compose.present(AnnotateTags.SHEET))
        realTap(session, rect(session, "Cuprija").centre)
        compose.waitFor("the second tap selects it") { selectedId(session) == id && compose.present(AnnotateTags.SHEET) }
    }

    @Test fun withAFormFieldActiveATapOnAHighlightEndsTheFillingAndSelectsNothing() {
        compose.withOpenDocument(context, context.assets.open("fixtures/${Fixtures.FORM_FIELDS}").use { it.readBytes() }) { session ->
            val forms = run { var f: com.tworabbitssoftware.foldmark.feature.forms.FormsController? = null; InstrumentationRegistry.getInstrumentation().runOnMainSync { f = app().formsOf(MAIN_WINDOW, session).controller }; f!! }
            compose.waitFor("the forms") { forms.loaded }
            compose.waitFor("what the file allows") { annotate(session).annotateAllowed.value != null }
            val field = forms.fieldsOf(0).first { it.kind == com.tworabbitssoftware.foldmark.core.model.FormFieldKind.Text }
            markAt(session, 400f, 12f, 560f, 30f) // a highlight in the top margin, away from the fields
            settle()
            realTap(session, (field.rect.left + field.rect.right) / 2f, (field.rect.top + field.rect.bottom) / 2f)
            compose.waitFor("the field to be active") { forms.active != null }
            settle(1_500) // the keyboard comes and the page area gives way; the highlight in the top margin stays above it
            assertNotNull("the field is still being filled in when the mark is tapped", forms.active)
            realTap(session, 480f, 21f)
            compose.waitFor("the filling to end") { forms.active == null }
            settle()
            assertNull("nothing is selected", selectedId(session))
            assertFalse(compose.present(AnnotateTags.SHEET))
        }
    }

    /**
     * Round 2, the reviewer's MIN-1: given a mark selected in S-02, when a form field is tapped, then the mark is let go (SH-06 goes; the form bar has the bottom), and a Delete typed in the field (the system's
     * own key, `input keyevent KEYCODE_FORWARD_DEL`) deletes a character of the field, not the mark.
     */
    @Test fun aMarkSelectedThenAFormFieldTappedLetsGoOfTheMarkAndDeleteInTheFieldDeletesACharacter() {
        compose.withOpenDocument(context, context.assets.open("fixtures/${Fixtures.FORM_FIELDS}").use { it.readBytes() }) { session ->
            val forms = run { var f: com.tworabbitssoftware.foldmark.feature.forms.FormsController? = null; InstrumentationRegistry.getInstrumentation().runOnMainSync { f = app().formsOf(MAIN_WINDOW, session).controller }; f!! }
            compose.waitFor("the forms") { forms.loaded }
            compose.waitFor("what the file allows") { annotate(session).annotateAllowed.value != null }
            val fields = forms.fieldsOf(0).filter { it.kind == com.tworabbitssoftware.foldmark.core.model.FormFieldKind.Text }
            val field = fields.firstOrNull { it.id.value == "note" } ?: fields.first() // the multi-line field takes any length
            val id = markAt(session, 400f, 12f, 560f, 30f) // a highlight in the top margin, away from the fields
            settle()
            realTap(session, 480f, 21f)
            compose.waitFor("the mark selected, SH-06") { selectedId(session) == id && compose.present(AnnotateTags.SHEET) }
            realTap(session, (field.rect.left + field.rect.right) / 2f, (field.rect.top + field.rect.bottom) / 2f)
            compose.waitFor("the field active") { forms.active != null }
            compose.waitFor("the mark let go, SH-06 gone") { selectedId(session) == null && !compose.present(AnnotateTags.SHEET) }
            settle(1_500) // the keyboard and the editor
            RealTouch.shell("input text Sabac")
            compose.waitFor("the letters typed into the field") { forms.draft.endsWith("Sabac") }
            settle(800) // the typed letters settle in the field before the next keys (a key sent at once was lost)
            val typed = forms.draft
            RealTouch.shell("input keyevent KEYCODE_DPAD_LEFT") // the cursor before the last letter
            settle(800)
            RealTouch.shell("input keyevent KEYCODE_FORWARD_DEL")
            settle(800)
            compose.waitFor("Delete deleted a character of the field (was '$typed', is '${forms.draft}')") { forms.draft.length == typed.length - 1 }
            assertTrue("the mark is still in the document", compose.blockingWithClock { session.annotation(id) } != null)
            assertTrue("the field is still being filled in", forms.active != null)
        }
    }

    @Test fun ctrlZBringsBackAMarkDeletedInReadingMode() = withDoc { session ->
        val id = mark(session, "Cuprija")
        val at = rect(session, "Cuprija").centre
        realTap(session, at)
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        compose.onNodeWithTag(AnnotateTags.SHEET_DELETE).performClick()
        compose.waitFor("the mark to go") { marksAt(session, at).isEmpty() }
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) } }
        compose.waitFor("Ctrl+Z to bring it back") { marksAt(session, at).any { it.id == id } }
    }

    @Test fun markDeletedGoesAfterSixSecondsAndTheDeleteKeyDeletesAMarkSelectedInReadingMode() = withDoc { session ->
        mark(session, "Cuprija")
        val at = rect(session, "Cuprija").centre
        realTap(session, at)
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        // The message's 6 s are counted on the screen's own clock (in a test, the rule's clock). It is driven by hand from before the Delete key (tk-10dd64cd4026: a waitFor that polls moves the clock
        // itself and came back about 0.5 s late on the fold): one frame at a time until the message is drawn, so its timer has run at most one frame; then 5 s (still shown) and 1.5 s more (gone).
        compose.mainClock.autoAdvance = false
        try {
            compose.onRoot().performKeyInput { pressKey(Key.Delete) }
            val end = System.currentTimeMillis() + 20_000
            while (!compose.present(AnnotateTags.NOTICE) && System.currentTimeMillis() < end) {
                compose.mainClock.advanceTimeByFrame()
                Thread.sleep(16) // the delete asks the engine (another process): real time for its answer, one frame of the screen's clock per step
            }
            assertTrue("Mark deleted is shown", compose.present(AnnotateTags.NOTICE))
            compose.mainClock.advanceTimeBy(5_000)
            assertTrue("still shown after 5 s of the screen's clock", compose.present(AnnotateTags.NOTICE))
            compose.mainClock.advanceTimeBy(1_500)
            assertFalse("gone after 6.5 s of the screen's clock", compose.present(AnnotateTags.NOTICE))
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitFor("the Delete key deleted the mark") { marksAt(session, at).isEmpty() }
    }

    /**
     * Round 2, MIN-2: a file whose earlier changes are held back (the recipe of `ControlsClearOfSystemBarsTest`: a saved highlight and a saved ink stroke, then the working copy lost, so the file opens
     * with its journal held back, read-only). A tap on the highlight opens SH-06 with Colour and Delete unavailable and the held-back words; on the stroke "Edit in annotate mode" is unavailable too.
     */
    @Test fun aFileWhoseEarlierChangesAreHeldBackShowsSh06WithTheChangesUnavailableAndTheHeldBackWords() {
        val provider = DeviceProvider(context, "normal", doc())
        val id = com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.idOf(com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.of(provider.address))
        val ledger = app().editLedgers.forDocument(id)
        var highlightId: AnnotationId? = null
        var inkId: AnnotationId? = null
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("the document to be open") { session.state.value is SessionState.Open }
            highlightId = mark(session, "Cuprija")
            inkId = ink(session, 400f)
            compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            compose.waitFor("the save") { session.edits.unsavedCount.value == 0 }
        }
        compose.blockingWithClock {
            app().sessions.peek(MAIN_WINDOW)?.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
        assertTrue("the working copy is lost", ledger.workingCopy()?.delete() == true)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("held back") { session.readOnlyReason.value == ReadOnlyReason.HeldBack }
            settle(1_500)
            val heldBack = "Earlier unsaved changes can't be shown on this file"
            val h = compose.blockingWithClock { session.annotation(highlightId!!) }!!
            realTap(session, (h.bounds.left + h.bounds.right) / 2f, (h.bounds.top + h.bounds.bottom) / 2f)
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            for (tag in listOf(AnnotateTags.SHEET_COLOUR, AnnotateTags.SHEET_DELETE)) {
                assertEquals("$tag is unavailable, with the held-back words", heldBack, compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { annotate(session).deselect() }
            settle()
            realTap(session, 200f, 400f)
            compose.waitFor("SH-06 for the stroke") { compose.present(AnnotateTags.SHEET_EDIT) && selectedId(session) == inkId }
            assertEquals("Edit in annotate mode is unavailable too", heldBack, compose.onNodeWithTag(AnnotateTags.SHEET_EDIT).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
            compose.onNodeWithTag(AnnotateTags.SHEET_EDIT).performClick()
            settle()
            assertFalse("annotate mode did not open", annotate(session).active.value)
        }
    }
}
