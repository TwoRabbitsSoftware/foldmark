// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private typealias NavMode = SystemBarsEnvironment.Nav

/**
 * WO-5 M2b: the page pill, the scrubber, Go to page (SH-09), the jump-back control, and the real top bar (F-12, 04 S-02, 07 "System Back and the jump-back control").
 * The touches are real (an input event through the system), the Back is the system's, and the bars are the system's too: the controls are checked in 3-button
 * navigation in portrait and in landscape (and the Activity is checked to really be turned, cycle 36).
 */
@RunWith(AndroidJUnit4::class)
class PageNavigationInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
    }

    @After fun tearDown() {
        try {
            env.end()
        } finally {
            resetApp(compose)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String = "the condition", timeoutMillis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).let { it.fetchSemanticsNode().let { _ -> "(tree not printed)" } } }.getOrDefault("(no tree)")
            throw AssertionError("Timed out waiting for $what; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} place=${app().sessions.peek(MAIN_WINDOW)?.place?.value} $tree", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun boundsOf(node: SemanticsNodeInteraction): Rect {
        val n = node.fetchSemanticsNode()
        return Rect(
            n.positionOnScreen.x.roundToInt(), n.positionOnScreen.y.roundToInt(),
            (n.positionOnScreen.x + n.size.width).roundToInt(), (n.positionOnScreen.y + n.size.height).roundToInt(),
        )
    }

    private fun shell(command: String): String = env.shell(command)

    /** The place of a control once it has stopped moving (the sheet rises with the keyboard): the same twice, 250 ms apart. */
    private fun settledBounds(tag: String): Rect {
        var last = boundsOf(compose.onNodeWithTag(tag))
        repeat(40) {
            Thread.sleep(250)
            compose.waitForIdle()
            val now = boundsOf(compose.onNodeWithTag(tag))
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun tap(tag: String) = env.tap(settledBounds(tag))

    /** Fails as "<what> isn't shown" when the control is squeezed out (no height, or not displayed): the real reason, not "page 30 never came" (rq-99bded273f0f). */
    private fun assertShownWithHeight(what: String, tag: String) {
        val b = boundsOf(compose.onNodeWithTag(tag))
        assertTrue("$what isn't shown: it has no height ($b)", b.height() > 0 && b.width() > 0)
        try {
            compose.onNodeWithTag(tag).assertIsDisplayed()
        } catch (e: AssertionError) {
            throw AssertionError("$what isn't shown ($b): ${e.message}", e)
        }
    }

    /**
     * Waits (up to 8 s) until the keyboard is up and **fails if it never comes** (the lead's NIT in WO-6: the test must assert it, not hope), then until the sheet has
     * stopped moving. [KeyboardProbe] asks in four ways, and the failure says what each answered.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun awaitKeyboard(scenario: ActivityScenario<MainActivity>) {
        val end = System.currentTimeMillis() + 8_000
        var answer: KeyboardProbe.Answer
        do {
            val view = compose.onNodeWithTag(NavigationTags.GO_FIELD).fetchSemanticsNode().root as? android.view.View
            answer = KeyboardProbe.ask(view)
            if (!answer.up) compose.waitForIdle().also { Thread.sleep(200) }
        } while (!answer.up && System.currentTimeMillis() < end)
        assertTrue("the keyboard came up for the page number field (${answer.diagnosis})", answer.up)
        settledBounds(NavigationTags.GO_FIELD)
    }

    /** Taps a control of the sheet with a real touch once it is shown with a real height. */
    private fun tapShown(what: String, tag: String) {
        settledBounds(tag)
        assertShownWithHeight(what, tag)
        tap(tag)
    }

    /** A document of [pages] pages opened in the real Activity, with the system in [nav] and landscape or portrait as asked; [block] runs with it. */
    private fun withDocument(pages: Int, nav: NavMode = NavMode.GESTURE, landscape: Boolean = false, mediaBox: Pair<Int, Int> = 595 to 842, block: (scenario: ActivityScenario<MainActivity>, session: DocumentSession) -> Unit) {
        env.setNav(nav)
        env.setLandscape(landscape)
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = pages, mediaBox = mediaBox))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the page size") { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            // the place is followed once the restore is done
            waitFor("the pill") { present(NavigationTags.PILL) }
            block(scenario, session)
        }
    }

    private fun openSheet() {
        tap(NavigationTags.PILL)
        waitFor("Go to page") { present(NavigationTags.GO_FIELD) }
    }

    /** Types [number] into the Go to page field and presses Go with a real touch. */
    private fun goTo(number: String) {
        assertShownWithHeight("the Go to page field", NavigationTags.GO_FIELD)
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput(number)
        tapShown("the Go button", NavigationTags.GO_BUTTON)
    }

    /** Types [number] into the field and waits for the keyboard (asserting that it came), without pressing Go. */
    private fun typeWithKeyboard(scenario: ActivityScenario<MainActivity>, number: String) {
        assertShownWithHeight("the Go to page field", NavigationTags.GO_FIELD)
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput(number)
        awaitKeyboard(scenario)
    }

    private fun exclusionRectsInWindow(view: android.view.View): List<Rect> {
        val out = mutableListOf<Rect>()
        fun walk(v: android.view.View) {
            val at = IntArray(2)
            v.getLocationInWindow(at)
            for (r in v.systemGestureExclusionRects) out += Rect(r).also { it.offset(at[0], at[1]) }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(view)
        return out
    }

    private fun screenshot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    // ---------------------------------------------------------------- SH-09 Go to page

    /** F-12: "Given 12 pages, when the user enters 15, then 'There's no page 15. This document has pages 1 to 12.' appears and the view does not move." */
    @Test fun anOutOfRangeNumberKeepsTheSheetOpenWithTheMessageAndTheViewDoesNotMove() {
        withDocument(12) { _, session ->
            val before = session.place.value
            screenshot("01-pill-and-scrubber")
            openSheet()
            goTo("15")
            waitFor("the out-of-range message") { present(NavigationTags.GO_ERROR) }
            val message = "There's no page 15. This document has pages 1 to 12."
            assertEquals("the field is marked as in error with the message", message, compose.onNodeWithTag(NavigationTags.GO_ERROR).fetchSemanticsNode().config[SemanticsProperties.Error])
            compose.onNodeWithText(message).assertIsDisplayed()
            screenshot("03-go-to-page-out-of-range")
            assertTrue("the sheet is still open", present(NavigationTags.GO_FIELD))
            Thread.sleep(500)
            assertEquals("the view did not move", before.page, session.place.value.page)
            // typing a new number takes the message away; the sheet is still open
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextClearance()
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("7")
            waitFor("the message to go") { !present(NavigationTags.GO_ERROR) }
            assertTrue(present(NavigationTags.GO_FIELD))
        }
    }

    @Test fun aPageOfTheDocumentGoesThereClosesTheSheetAndLeavesAJumpBackControl() {
        withDocument(12) { _, session ->
            openSheet()
            screenshot("02-go-to-page")
            goTo("5")
            waitFor("page 5") { session.place.value.page == 4 }
            waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
            waitFor("the jump-back control") { present(NavigationTags.JUMP_BACK) }
            assertEquals("the control names the page the reader left", "Back to page 1", compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first())
            screenshot("04-jump-back")
        }
    }

    @Test fun firstPageAndLastPageGoThere() {
        withDocument(12) { _, session ->
            openSheet()
            tap(NavigationTags.GO_LAST)
            waitFor("the last page") { session.place.value.page == 11 }
            openSheet()
            assertTrue("Back to page 1 is offered in the sheet after a jump", present(NavigationTags.GO_BACK))
            tap(NavigationTags.GO_FIRST)
            waitFor("the first page") { session.place.value.page == 0 }
        }
    }

    // ---------------------------------------------------------------- the jump-back control, and System Back

    /** F-12: "Given a jump from page 3 to page 50, when the user taps 'Back to page 3', then page 3 is shown at the same spot." */
    @Test fun aJumpFromPage3To50AndBackReturnsToTheSameSpot() {
        withDocument(60) { _, session ->
            openSheet()
            goTo("3")
            waitFor("page 3") { session.place.value.page == 2 }
            waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
            Thread.sleep(800)
            val spot = session.place.value
            openSheet()
            goTo("50")
            waitFor("page 50") { session.place.value.page == 49 }
            waitFor("the control") { present(NavigationTags.JUMP_BACK) }
            assertEquals("Back to page 3", compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first())
            tap(NavigationTags.JUMP_BACK)
            waitFor("page 3 again") { session.place.value.page == 2 }
            Thread.sleep(800)
            val now = session.place.value
            assertTrue("the same spot on the page: ${spot.centerY} before, ${now.centerY} after", abs(now.centerY - spot.centerY) < 0.03f)
        }
    }

    /** F-12: "Given that jump and no sheet open, when the user uses system Back, then the document closes. It does not return to page 3." */
    @Test fun systemBackAfterAJumpClosesTheDocumentAndDoesNotWalkTheHistory() {
        withDocument(60) { _, session ->
            openSheet()
            goTo("50")
            waitFor("page 50") { session.place.value.page == 49 }
            waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
            waitFor("the control") { present(NavigationTags.JUMP_BACK) }
            shell("input keyevent KEYCODE_BACK")
            waitFor("the document to close") { app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it == null || it is SessionState.Closed } }
            assertTrue("the reader was not taken back to page 1: the document is closed", present(ViewerTags.page(0)).not())
        }
    }

    /** 07: system Back first closes an open sheet. */
    @Test fun systemBackClosesTheOpenSheetFirstAndThenTheDocument() {
        withDocument(12) { _, session ->
            openSheet()
            shell("input keyevent KEYCODE_BACK")
            waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
            assertTrue("the document is still open", session.state.value is SessionState.Open)
            shell("input keyevent KEYCODE_BACK")
            waitFor("the document to close") { app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it == null || it is SessionState.Closed } }
        }
    }

    @Test fun altLeftDoesWhatTheJumpBackControlDoesAndCtrlGOpensGoToPage() {
        withDocument(60) { _, session ->
            compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.G) } }
            waitFor("Go to page (Ctrl+G)") { present(NavigationTags.GO_FIELD) }
            goTo("40")
            waitFor("page 40") { session.place.value.page == 39 }
            waitFor("the control") { present(NavigationTags.JUMP_BACK) }
            compose.onRoot().performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionLeft) } }
            waitFor("page 1 again (Alt+Left)") { session.place.value.page == 0 }
        }
    }

    // ---------------------------------------------------------------- the scrubber

    /** 08 and F-12: TalkBack sees the scrubber as an adjustable slider whose value is the page; its 48 x 64 dp area is excluded from the Back gesture. */
    @Test fun theScrubberIsAnAdjustableSliderWithThePageAsItsValue() {
        withDocument(60) { _, session ->
            val config = compose.onNodeWithTag(NavigationTags.SCRUBBER).fetchSemanticsNode().config
            val range = config[SemanticsProperties.ProgressBarRangeInfo]
            assertEquals("the value is the page", 1f, range.current, 0.01f)
            assertEquals(1f, range.range.start, 0.01f)
            assertEquals(60f, range.range.endInclusive, 0.01f)
            assertTrue("it can be adjusted", SemanticsActions.SetProgress in config)
            assertEquals("Page 1 of 60", config[SemanticsProperties.StateDescription])
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
            waitFor("page 30") { session.place.value.page == 29 }
            waitFor("the slider to say so") { compose.onNodeWithTag(NavigationTags.SCRUBBER).fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "Page 30 of 60" }
            compose.checkAccessibility()
        }
    }

    @Test fun theScrubbersAreaIsExcludedFromTheBackGesture() {
        withDocument(60) { scenario, _ ->
            val density = context.resources.displayMetrics.density
            val handle = boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER))
            var rects: List<Rect> = emptyList()
            // Compose sets the rectangles on its own view (the one that holds the screen), not on the decor view: they are collected from every view, in window coordinates
            scenario.onActivity { rects = exclusionRectsInWindow(it.window.decorView) }
            val inside = rects.firstOrNull { it.contains(handle.centerX(), handle.centerY()) }
            assertNotNull("no gesture exclusion rect covers the scrubber handle at $handle; the rects are $rects", inside)
            assertTrue("the excluded area is at least 48 dp wide (${inside!!.width()} px at $density)", inside.width() >= (48 * density).roundToInt() - 2)
            assertTrue("and at least 64 dp high (${inside.height()} px)", inside.height() >= (64 * density).roundToInt() - 2)
            // at another page the handle is somewhere else, and so is the rectangle (rq-99bded273f0f NIT-1)
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(30f) }
            val moved = settledBounds(NavigationTags.SCRUBBER)
            assertTrue("the handle moved down ($handle before, $moved after)", moved.centerY() > handle.centerY() + 100)
            scenario.onActivity { rects = exclusionRectsInWindow(it.window.decorView) }
            assertTrue("a rect covers the handle at its new place $moved; the rects are $rects", rects.any { it.contains(moved.centerX(), moved.centerY()) && it.height() >= (64 * density).roundToInt() - 2 })
            assertTrue("and none is left at the old place $handle", rects.none { it.contains(handle.centerX(), handle.centerY()) })
        }
    }

    /**
     * WO-6, the lead's large-text check: Go to page's one-row layout at a **200 % font size** in phone landscape, with a step to go back to, so "Back to page N" is
     * there. No button label may be cut off (a label that does not fit shows as visual overflow). The font size is a setting the whole emulator shares: it is put back
     * in a `finally`, and its value before is the one restored.
     */
    @Test fun atTwoHundredPercentTextTheLandscapeSheetShowsEveryButtonLabelWhole() {
        DeviceKind.assumeEmulator("sets the phone's font size to 200 % (put back only in a finally)")
        val before = shell("settings get system font_scale").trim()
        try {
            shell("settings put system font_scale 2.0")
            withDocument(60, nav = NavMode.THREE_BUTTON, landscape = true) { scenario, session ->
                // a jump first, so that "Back to page 1" is offered in the sheet
                openSheet()
                typeWithKeyboard(scenario, "40")
                tapShown("the Go button", NavigationTags.GO_BUTTON)
                waitFor("page 40") { session.place.value.page == 39 }
                waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
                openSheet()
                // the sheet before anything is typed (no keyboard): this is where the labels are judged; then the same with the keyboard up, for the picture
                Thread.sleep(1_000)
                settledBounds(NavigationTags.GO_FIELD)
                screenshot("08-go-to-page-landscape-200-percent")
                for ((what, label) in listOf("First page" to "First page", "Last page" to "Last page", "Back to page 1" to "Back to page 1", "Go" to "Go")) {
                    val text = compose.onNodeWithText(label, useUnmergedTree = true)
                    val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
                    text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    val layout = layouts.single()
                    // a label is cut off when it needs more lines than the button allows (it then ends in an ellipsis or is clipped); fitting in 1 or 2 lines is whole
                    assertTrue(
                        "$what is not cut off at 200 % text (lines ${layout.lineCount}, height overflow ${layout.didOverflowHeight}, width overflow ${layout.didOverflowWidth}, size ${layout.size})",
                        !layout.didOverflowHeight && layout.lineCount <= 2,
                    )
                }
                for ((what, tag) in listOf("the field" to NavigationTags.GO_FIELD, "Go" to NavigationTags.GO_BUTTON, "First page" to NavigationTags.GO_FIRST, "Last page" to NavigationTags.GO_LAST, "Back to page 1" to NavigationTags.GO_BACK)) {
                    assertShownWithHeight("at 200 % text, $what", tag)
                }
                typeWithKeyboard(scenario, "4")
                screenshot("08b-go-to-page-landscape-200-percent-keyboard-up")
            }
        } finally {
            if (before == "null" || before.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $before")
        }
    }

    /**
     * **WO-24 fix rounds 2 and 3 (the reviewer's MIN-1 and NIT-1): the same in PORTRAIT.** At 200% text on a phone held upright the three jump buttons are about 90 dp wide each, and "Back to page 21" was cut to
     * "Back to" after two lines: the button did not say where it goes. The labels wrap now and the three buttons grow together. **The longest label is checked:** the reader jumps to page 21 and then to page 40, so
     * that the sheet offers "Back to page 21" (a one-digit page gave a shorter label that did not show the cut).
     *
     * **Whole is judged from what is DRAWN, not from the text layout's own overflow flags** (the review rq-f0ddd2b19309: on the open fold the flag `didOverflowWidth` was true for labels that are drawn whole, because the
     * layout the semantics hand out can come from the intrinsic-size pass of the buttons' row): the label is the text the string says, it has no more lines than its button allows (First and Last page 2, Back to
     * page N as many as it needs, at most 4), no line ends in an ellipsis, and the text's own box lies inside its button's box.
     */
    @Test fun atTwoHundredPercentTextThePortraitSheetShowsEveryButtonLabelWhole() {
        DeviceKind.assumeEmulator("sets the phone's font size to 200 % (put back only in a finally)")
        val before = shell("settings get system font_scale").trim()
        try {
            shell("settings put system font_scale 2.0")
            withDocument(60, nav = NavMode.GESTURE, landscape = false) { scenario, session ->
                // two jumps, 1 -> 21 -> 40: the sheet then offers "Back to page 21", the longest label of the three
                for ((page, expectedPage) in listOf("21" to 20, "40" to 39)) {
                    openSheet()
                    typeWithKeyboard(scenario, page)
                    tapShown("the Go button", NavigationTags.GO_BUTTON)
                    waitFor("page $page") { session.place.value.page == expectedPage }
                    waitFor("the sheet to close") { !present(NavigationTags.GO_FIELD) }
                }
                openSheet()
                Thread.sleep(1_000)
                settledBounds(NavigationTags.GO_FIELD)
                screenshot("08-go-to-page-portrait-200-percent")
                // the three jump buttons ("Go" is one word that fits its round button; its text box is as wide as the text)
                for ((label, tag, limit) in listOf(Triple("First page", NavigationTags.GO_FIRST, 2), Triple("Last page", NavigationTags.GO_LAST, 2), Triple("Back to page 21", NavigationTags.GO_BACK, 4))) {
                    val text = compose.onNodeWithText(label, useUnmergedTree = true)
                    val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
                    text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    val layout = layouts.single()
                    val ellipsized = (0 until layout.lineCount).any { layout.isLineEllipsized(it) }
                    val drawn = text.fetchSemanticsNode().boundsInRoot
                    val button = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                    val inside = drawn.left >= button.left - 1f && drawn.right <= button.right + 1f && drawn.top >= button.top - 1f && drawn.bottom <= button.bottom + 1f
                    assertTrue(
                        "$label is whole at 200 % text in portrait (text '${layout.layoutInput.text.text}', ${layout.lineCount} lines of at most $limit, ellipsis $ellipsized, height overflow ${layout.didOverflowHeight}, drawn at $drawn in its button $button)",
                        // didOverflowHeight is in again for First and Last page, which have two lines (the review rq-ef77ea98a5f2, MIN-1): a label that needs a third line is cut by the height, not by the width
                        layout.layoutInput.text.text == label && layout.lineCount <= limit && !ellipsized && !(limit == 2 && layout.didOverflowHeight) && inside,
                    )
                }
            }
        } finally {
            if (before == "null" || before.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $before")
        }
    }

    /**
     * rq-99bded273f0f MAJ-1: a phone held sideways, 3-button navigation, keyboard up: the field and Go are shown with a real height (not squeezed to nothing), and an
     * out-of-range number shows its message where it can be read.
     */
    @Test fun inLandscapeWithTheKeyboardUpAnOutOfRangeNumberShowsItsMessage() {
        withDocument(12, nav = NavMode.THREE_BUTTON, landscape = true) { scenario, session ->
            openSheet()
            // typing brings the keyboard up; awaitKeyboard asserts that it came
            typeWithKeyboard(scenario, "15")
            for ((what, tag) in listOf("the field" to NavigationTags.GO_FIELD, "Go" to NavigationTags.GO_BUTTON, "First page" to NavigationTags.GO_FIRST, "Last page" to NavigationTags.GO_LAST)) {
                assertShownWithHeight("with the keyboard up, $what", tag)
            }
            tapShown("the Go button", NavigationTags.GO_BUTTON)
            waitFor("the out-of-range message") { present(NavigationTags.GO_ERROR) }
            val message = "There's no page 15. This document has pages 1 to 12."
            compose.onNodeWithText(message).assertIsDisplayed()
            assertShownWithHeight("the message", NavigationTags.GO_ERROR)
            assertTrue("the sheet is still open", present(NavigationTags.GO_FIELD))
            assertEquals("the view did not move", 0, session.place.value.page)
            screenshot("07-go-to-page-landscape-keyboard-up")
        }
    }

    /**
     * 07, P8: a drag that starts on the scrubber at the screen edge and drifts inward is not taken by the Back gesture. First a drag that starts 100 px inside the edge
     * (clear of the system's Back zone) shows that the handle can be dragged by a swipe at all; then the same drag from 3 px inside the edge, where the Back gesture
     * lives, must do the same and must not close the document.
     */
    @Test fun aDragOnTheScrubberThatDriftsInwardIsNotTakenByBack() {
        withDocument(60, nav = NavMode.GESTURE) { scenario, session ->
            assumeTrue("the gesture navigation is on", env.navMode() == NavMode.GESTURE.mode)
            val handle = boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER))
            var windowRight = 0
            scenario.onActivity { windowRight = IntArray(2).also { a -> it.window.decorView.getLocationOnScreen(a) }.let { a -> a[0] + it.window.decorView.width } }
            val y = handle.centerY()
            val diagnosis = { "handle $handle, window right $windowRight, exclusion: " + shell("dumpsys window").lines().filter { it.contains("xclusion") }.take(6).joinToString(" | ") { it.trim() } }
            // 1: clear of the Back zone: the handle moves the pages
            shell("input swipe ${windowRight - 100} $y ${windowRight - 100} ${y + 260} 500")
            // (waitFor moves the Compose clock; a plain sleep would leave the screen's own coroutines where they were)
            waitFor("the drag on the handle to move the pages (${diagnosis()})", 10_000) { session.place.value.page > 0 }
            // 2: back to the first page, then from the edge itself, 200 px inward while moving down: a Back gesture if the area were not excluded
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
            waitFor("the first page again") { session.place.value.page == 0 }
            Thread.sleep(500)
            val handle2 = boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER))
            shell("input swipe ${windowRight - 3} ${handle2.centerY()} ${windowRight - 203} ${handle2.centerY() + 260} 500")
            waitFor("the drag from the edge to move the pages (${diagnosis()})", 10_000) { session.place.value.page > 0 }
            assertTrue("the document is still open (Back did not take the drag; ${diagnosis()})", session.state.value is SessionState.Open && app().sessions.peek(MAIN_WINDOW) === session)
        }
    }

    /** A first touch on the handle at the top of the document (a short drag), and the reader back at the first page: what starts the handle's gesture before the reader scrolls. */
    private fun touchTheHandleOnce() {
        val h = settledBounds(NavigationTags.SCRUBBER)
        dragHandle(h.right - 100, h.centerY(), 40)
        Thread.sleep(500)
        compose.waitForIdle()
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.waitForIdle()
        Thread.sleep(500)
    }

    /** A drag made of single touch events (down, small moves, up): a press at ([x], [y]) that moves [dy] px down, step by step, so the handle sees a real drag whatever the swipe's own timing does. */
    private fun dragHandle(x: Int, y: Int, dy: Int) {
        shell("input motionevent DOWN $x $y")
        Thread.sleep(150)
        var moved = 0
        while (moved < dy) {
            moved = minOf(dy, moved + 10)
            shell("input motionevent MOVE $x ${y + moved}")
            Thread.sleep(40)
        }
        Thread.sleep(150)
        shell("input motionevent UP $x ${y + dy}")
    }

    /**
     * The operator's report on APK 11 ("the scroll bar slider jumps to the top of the screen when I try to press it"): the drag of the handle started from the progress of the moment the document opened (the
     * gesture coroutine is not restarted when the reader scrolls), so a press that passed the touch slop sent the handle, and the pages, to the first page. The earlier probe moved with Go to page, which
     * changed the bars and so restarted the coroutine: only an ordinary SCROLL leaves the stale value. Here the reader scrolls with real swipes on the page (nothing else changes), then drags the handle a little.
     */
    private fun scrollTheReaderToAboutPage(session: DocumentSession, target: Int) {
        val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
        val x = list.centerX() - 150 // away from the scrubber and the screen edge
        repeat(120) {
            if (session.place.value.page >= target) return
            // a slow drag up the page: the pages scroll with the finger and no fling carries them far
            shell("input swipe $x ${list.bottom - 150} $x ${list.top + 150} 700")
            Thread.sleep(300)
            compose.waitForIdle()
        }
        throw AssertionError("the reader could not be scrolled to page $target by swipes (page ${session.place.value.page + 1})")
    }

    @Test fun aShortDragOnTheHandleAfterAnOrdinaryScrollStaysNearThePageAndDoesNotJumpToTheTop() {
        // (on pdf-fold the device is run unfolded: the operator's Honor Magic V5 is a foldable)
        withDocument(60) { _, session ->
            touchTheHandleOnce() // the handle's gesture starts at the first touch and then lives on: the operator had used it before he scrolled
            scrollTheReaderToAboutPage(session, 28)
            Thread.sleep(1_500)
            compose.waitForIdle()
            val handle = settledBounds(NavigationTags.SCRUBBER)
            val before = session.place.value.page
            assertTrue("the reader is well into the document, not at its start (page ${before + 1})", before in 20..50)
            val x = handle.right - 100 // on the handle, and clear of the system's Back zone at the very edge (the drag of the handle itself is tested at the edge above)
            // a short real drag on the handle: a press, then a move that passes the touch slop (150 px of a travel of about 2400)
            dragHandle(x, handle.centerY(), 150) // past the touch slop, and about three pages of the 60
            Thread.sleep(800)
            compose.waitForIdle() // the Compose clock moves, so the drag has reached the pages (a waitFor whose condition holds at once does not move it)
            val after = session.place.value.page
            assertTrue("the drag took hold of the handle and moved the pages (page ${before + 1} before and after: the touch did not reach the handle at $handle)", after != before)
            assertTrue("the page stays near where it was: page ${before + 1} before, page ${after + 1} after a short drag (it must not go to page 1)", kotlin.math.abs(after - before) <= 6 && after > 10)
        }
    }

    @Test fun aPressOnTheHandleWithATinyMoveDoesNotJump() {
        withDocument(60) { _, session ->
            touchTheHandleOnce()
            scrollTheReaderToAboutPage(session, 28)
            Thread.sleep(1_500)
            compose.waitForIdle()
            val before = session.place.value.page
            val handle = settledBounds(NavigationTags.SCRUBBER)
            val x = handle.right - 100 // on the handle, and clear of the system's Back zone at the very edge (the drag of the handle itself is tested at the edge above)
            dragHandle(x, handle.centerY(), 3) // a press that hardly moves
            Thread.sleep(800)
            compose.waitForIdle()
            val after = session.place.value.page
            assertTrue("a press with a tiny move does not jump: page ${before + 1} before, page ${after + 1} after", kotlin.math.abs(after - before) <= 2 && after > 10)
        }
    }

    /**
     * Every text and description in what the accessibility services get from the window (the tree TalkBack reads), **that a service is to take**: UiAutomation also lists the nodes marked not important, which
     * TalkBack passes over, so those are left out here.
     */
    private fun accessibilityTexts(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?) {
            if (n == null) return
            if (n.isImportantForAccessibility) {
                n.text?.let { out += it.toString() }
                n.contentDescription?.let { out += it.toString() }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i))
        }
        walk(instrumentation.uiAutomation.rootInActiveWindow)
        return out
    }

    /**
     * The operator's request (2026-11-19): while the handle is held and dragged, a bubble beside it says the page the drag would go to ("12 / 60"), as the pill does, follows the handle, and is gone shortly after
     * the finger lifts. Real touch events on the real viewer. The bubble is not in what TalkBack reads (the handle already is a slider whose value is the page).
     */
    @Test fun whileTheHandleIsDraggedABubbleBesideItSaysThePageAndIsGoneAfterTheFingerLifts() {
        withDocument(60) { _, _ ->
            val handle = settledBounds(NavigationTags.SCRUBBER)
            assertTrue("no bubble before a drag", !present(NavigationTags.SCRUBBER_BUBBLE))
            val x = handle.right - 100 // on the handle, and clear of the system's Back zone at the very edge
            val y = handle.centerY()
            shell("input motionevent DOWN $x $y")
            try {
                Thread.sleep(150)
                var moved = 0
                while (moved < 200) {
                    moved += 10
                    shell("input motionevent MOVE $x ${y + moved}")
                    Thread.sleep(40)
                }
                waitFor("the bubble while the handle is held") { present(NavigationTags.SCRUBBER_BUBBLE) }
                Thread.sleep(400)
                compose.waitForIdle()
                val text = compose.onNodeWithTag(NavigationTags.SCRUBBER_BUBBLE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }
                val page = Regex("""^(\d+) / 60$""").find(text)?.groupValues?.get(1)?.toInt() ?: throw AssertionError("the bubble says \"$text\", not \"N / 60\"")
                assertTrue("a page further on than the first (page $page)", page > 1)
                val bubble = boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER_BUBBLE))
                val now = boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER))
                assertTrue("to the handle's start side, not over it: bubble $bubble handle $now", bubble.right <= now.left)
                assertTrue("centred on the handle: bubble $bubble handle $now", kotlin.math.abs(bubble.centerY() - now.centerY()) <= 4)
                assertTrue("whole inside the screen: $bubble", bubble.left >= 0 && bubble.top >= 0)
                waitFor("the pill says the same page as the bubble") {
                    val said = compose.onNodeWithTag(NavigationTags.PILL).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")
                    Regex("""Page (\d+) of 60""").find(said)?.groupValues?.get(1)?.toInt() == page
                }
                screenshot("scrubber-bubble-while-dragging")
                val seen = accessibilityTexts()
                assertTrue("the window's accessibility tree is read (it has the pill's description): $seen", seen.any { it.startsWith("Page ") && it.contains("Go to page") })
                assertTrue("the bubble's text is not in what TalkBack reads: $seen", seen.none { it == text })
            } finally {
                shell("input motionevent UP $x ${y + 200}")
            }
            waitFor("the bubble to be gone after the finger lifted") { !present(NavigationTags.SCRUBBER_BUBBLE) }
        }
    }

    // ---------------------------------------------------------------- the top bar, and the reading place

    /**
     * The reading-place rule (04, technical-approach 3): when the bar goes, the pages move by exactly its height, and come back when it returns. The reader stays at the
     * same text (the text at the top of the page area).
     */
    @Test fun theBarGoingAndComingBackMovesThePagesByExactlyItsHeight() {
        withDocument(12) { _, session ->
            // scroll away from the start so that the start of the document does not hold the pages back
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
            waitFor("page 6") { session.place.value.page == 5 }
            Thread.sleep(1_000)
            val barHeight = boundsOf(compose.onNodeWithTag(NavigationTags.TOP_BAR)).height()
            val page = ViewerTags.page(5)
            waitFor("page 6 on screen") { present(page) }
            val before = boundsOf(compose.onNodeWithTag(page)).top
            val placeBefore = session.place.value
            // a real tap on the page turns the bar off
            val pageBounds = boundsOf(compose.onNodeWithTag(page))
            val x = pageBounds.centerX()
            val y = (maxOf(pageBounds.top, boundsOf(compose.onNodeWithTag(ViewerTags.LIST)).top) + boundsOf(compose.onNodeWithTag(ViewerTags.LIST)).bottom) / 2
            shell("input tap $x $y")
            waitFor("the bar to go") { !present(NavigationTags.TOP_BAR) }
            Thread.sleep(800)
            screenshot("05-bars-hidden")
            val without = boundsOf(compose.onNodeWithTag(page)).top
            assertEquals("the pages moved up by the bar's height ($barHeight px)", barHeight.toFloat(), (before - without).toFloat(), 2f)
            shell("input tap $x $y")
            waitFor("the bar to come back") { present(NavigationTags.TOP_BAR) }
            Thread.sleep(800)
            val after = boundsOf(compose.onNodeWithTag(page)).top
            assertEquals("and back down by the same amount", before.toFloat(), after.toFloat(), 2f)
            // the stored place (the point at the window centre) went with the bar and came back with it: the reader is at the same spot
            val placeAfter = session.place.value
            assertEquals("the same page", placeBefore.page, placeAfter.page)
            assertEquals("the stored place is where it was before the bar went and came back", placeBefore.centerY, placeAfter.centerY, 0.01f)
            screenshot("06-bars-shown")
        }
    }

    @Test fun thePagePillStaysWhileTheBarsAreHidden() {
        withDocument(12) { _, _ ->
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
            shell("input tap ${page.centerX()} ${page.centerY()}")
            waitFor("the bar to go") { !present(NavigationTags.TOP_BAR) }
            assertTrue("the pill stays", present(NavigationTags.PILL))
            assertTrue("the menu is part of the bar and goes with it, but the scrubber stays", present(NavigationTags.SCRUBBER))
            assertTrue("the Document menu button is not drawn twice", compose.onAllNodesWithTag(MenuTags.BUTTON).fetchSemanticsNodes().size <= 1)
        }
    }

    /**
     * The reviewer's MIN-1 (rq-b39a12c659cd, an older bug): the pill was a fixed 32 dp high, so at 200% text size its text (16 sp becomes 32 sp) did not fit and was clipped. The system's text size is set to 2.0 and
     * put back in a `finally`; the pill must be at least as high as its text (a lower bound measured with Android's own text metrics at the Activity's real font scale), and a screenshot is kept.
     */
    @Test fun atTwoHundredPercentTextThePagePillGrowsToHoldItsText() {
        DeviceKind.assumeEmulator("sets the phone's font size to 200 % (put back only in a finally)")
        val old = shell("settings get system font_scale").trim()
        try {
            shell("settings put system font_scale 2.0")
            withDocument(12) { scenario, _ ->
                var scale = 1f
                scenario.onActivity { scale = it.resources.configuration.fontScale }
                assertEquals("the Activity runs at the text size that was set", 2.0f, scale, 0.01f)
                val density = context.resources.displayMetrics.density
                val paint = android.graphics.Paint().apply { textSize = 16f * density * scale }
                val need = paint.fontMetrics.let { it.descent - it.ascent }
                val pill = boundsOf(compose.onNodeWithTag(NavigationTags.PILL))
                screenshot("07-pill-at-200-percent-text")
                assertTrue("the pill is ${pill.height()} px high at 200% text, and its text needs ${need.roundToInt()} px (16 sp x $scale at density $density): the text must not be clipped", pill.height() >= need * 0.95f)
                assertTrue("the pill is wider than high (a pill), ${pill.width()} x ${pill.height()}", pill.width() >= pill.height())
            }
        } finally {
            if (old == "null" || old.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $old")
            // the next test must not start while the system still runs at 200%: wait until the text size is back (the system applies the setting a moment after it is written)
            val wanted = old.toFloatOrNull() ?: 1f
            val end = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < end && kotlin.math.abs(InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.fontScale - wanted) > 0.01f) Thread.sleep(200)
            Thread.sleep(500)
        }
    }

    /**
     * NIT-1 of rq-02459f75b933: the effects that read the first page's shape (`estimateNow`) had no test. The first page's real size arrives AFTER the list is shown (the list starts with an A4 guess); here the
     * pages are tall (300 x 900 pt, three times as high as wide, not A4's 1.41), so a fit page worked out from the guess would be about twice too tall for the window. "Fit page" must make the whole page fit
     * (its height is the visible height of the window, not more), and the place that is stored must be the point at the window's middle on the page's real height.
     */
    @Test fun whenTheFirstPagesRealSizeArrivesTheFitPageAndTheStoredPlaceUseItNotTheA4Guess() {
        withDocument(8, mediaBox = 300 to 900) { _, session ->
            waitFor("the first page's real size") { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            tap(MenuTags.BUTTON)
            waitFor("the Document menu") { present(MenuTags.MENU) }
            val before = session.place.value.zoom
            tap(MenuTags.ZOOM_FIT)
            waitFor("the zoom to change to Fit page") { kotlin.math.abs(session.place.value.zoom - before) > 0.05f }
            shell("input keyevent KEYCODE_BACK")
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            Thread.sleep(800)
            compose.waitForIdle()
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
            assertEquals("the page keeps its real shape (three times as high as wide)", 3f, page.height().toFloat() / page.width(), 0.05f)
            assertTrue("Fit page: the whole page is in the window (the page is ${page.height()} px high, the window ${list.height()} px): a fit worked out from the A4 guess would leave it about twice as high as the window", page.height() <= list.height())
            assertTrue("Fit page uses the window's height (the page is ${page.height()} px high, the window ${list.height()} px)", page.height() >= list.height() * 0.6f)
            // the stored place: the point at the middle of the window, as a fraction of the page's real height
            val middle = (list.top + list.bottom) / 2f
            val expected = (middle - page.top) / page.height()
            val stored = session.place.value
            assertEquals("the stored place is on the first page", 0, stored.page)
            assertEquals("the stored place is the window's middle on the page's real height", expected, stored.centerY, 0.04f)
        }
    }

    // ---------------------------------------------------------------- every control clear of the bars, with real touches (3-button navigation)

    private fun controlsClearOfTheBars(landscape: Boolean) {
        withDocument(60, nav = NavMode.THREE_BUTTON, landscape = landscape) { scenario, session ->
            var bars: SystemBarsEnvironment.Bars? = null
            scenario.onActivity { bars = env.bars(it) }
            val b = bars!!
            val where = "THREE_BUTTON, ${if (landscape) "landscape" else "portrait"}: "
            if (landscape) assertTrue("${where}the window is wider than high ($b)", b.window.width() > b.window.height())
            // the top bar: its Back button and the Document menu button are below the status bar and clear of a side bar
            RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars (and the scrubber) come with a tap on the page (WO-8)
            for ((what, tag) in listOf("the top bar's Back button" to NavigationTags.TOP_BAR_BACK, "the Document menu button" to MenuTags.BUTTON)) {
                env.assertClear("$where$what", boundsOf(compose.onNodeWithTag(tag)), b, top = true)
            }
            env.assertClear("${where}the page pill", boundsOf(compose.onNodeWithTag(NavigationTags.PILL)), b, top = true)
            env.assertClear("${where}the scrubber's handle", boundsOf(compose.onNodeWithTag(NavigationTags.SCRUBBER)), b, top = true)
            // a real touch on the pill opens Go to page; its controls are clear of the bars too; Go with a real touch goes
            tap(NavigationTags.PILL)
            waitFor("Go to page") { present(NavigationTags.GO_FIELD) }
            typeWithKeyboard(scenario, "30")
            // (with the keyboard up the sheet scrolls to the field, and the title row with Close may be scrolled out of sight: it is reached by scrolling, and Back closes the sheet)
            val shownWithKeyboard = listOf("the Go button" to NavigationTags.GO_BUTTON, "First page" to NavigationTags.GO_FIRST, "Last page" to NavigationTags.GO_LAST) +
                if (landscape) emptyList() else listOf("the sheet's Close" to NavigationTags.GO_CLOSE)
            for ((what, tag) in shownWithKeyboard) {
                assertShownWithHeight("$where$what", tag)
                env.assertClear("$where$what", boundsOf(compose.onNodeWithTag(tag)), b, top = true)
            }
            tapShown("the Go button", NavigationTags.GO_BUTTON)
            waitFor("page 30") { session.place.value.page == 29 }
            waitFor("the jump-back control") { present(NavigationTags.JUMP_BACK) }
            // the control (and its cross) are clear of the bars, and a real touch on the control goes back
            env.assertClear("${where}the jump-back control", boundsOf(compose.onNodeWithTag(NavigationTags.JUMP_BACK)), b, top = true)
            env.assertClear("${where}the jump-back control's cross", boundsOf(compose.onNodeWithTag(NavigationTags.JUMP_BACK_DISMISS)), b, top = true)
            tap(NavigationTags.JUMP_BACK)
            waitFor("page 1 again") { session.place.value.page == 0 }
            // a real touch on the menu button opens the menu, and the top bar's Back leaves the document
            tap(MenuTags.BUTTON)
            waitFor("the menu") { present(MenuTags.MENU) }
            shell("input keyevent KEYCODE_BACK")
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            tap(NavigationTags.TOP_BAR_BACK)
            waitFor("the document to close") { app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it == null || it is SessionState.Closed } }
        }
    }

    @Test fun withThreeButtonNavigationInPortraitEveryNewControlIsClearAndATouchReachesIt() = controlsClearOfTheBars(landscape = false)

    @Test fun withThreeButtonNavigationInLandscapeEveryNewControlIsClearAndATouchReachesIt() = controlsClearOfTheBars(landscape = true)
}
