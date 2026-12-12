// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.graphics.Bitmap
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.SearchUpdate
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.search.SearchView
import com.tworabbitssoftware.foldmark.feature.search.showsResultsBeside
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * WO-16 (m3b-search-select), S-04 Search on the real screen: each of F-30's acceptance lines (41 matches show "1 of 41" and the first match is centred; no matches say "No results" and the view does not
 * move; the first results of a long document appear before the search finishes), the states of 04 (before typing with "Recent in this file", results arriving, no results with its way out, no searchable
 * text, a search that is cut short), next and previous, the list of results, the options, the marks (the current match is told by shape, not only by colour), the jump-back control, Back, and the
 * recent searches that go with Clear recent files and Remove from list.
 */
@RunWith(AndroidJUnit4::class)
class SearchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun fixture(name: String): ByteArray {
        val copy = Fixtures.copyTo(context, name, File(context.cacheDir, "search-ui-test"))
        return try {
            copy.readBytes()
        } finally {
            copy.delete()
        }
    }

    private fun openSearch() {
        compose.onNodeWithTag(SearchTags.BUTTON).performClick()
        compose.waitFor("S-04's box") { compose.present(SearchTags.FIELD) }
    }

    private fun type(words: String) {
        compose.onNodeWithTag(SearchTags.FIELD).performTextInput(words)
    }

    private fun statusText(): String =
        compose.onNodeWithTag(SearchTags.STATUS).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ") { it.text }

    // ---------------------------------------------------------------- F-30's acceptance lines

    @Test fun fortyOneMatchesShowOneOfFortyOneAndTheFirstMatchIsCentred() {
        compose.withOpenDocument(context, TestPdf.build(pages = 41)) { session ->
            // the reader is on page 5 when the search starts, so "the first match is centred" means the view goes to the first match, on page 1
            val search = searchOf(session)
            compose.goToPage(session, 4)
            openSearch()
            type("cacak") // accents do not matter: the page says "Čačak"
            compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
            Thread.sleep(800)
            saveScreenshot("s04-results-1-of-41")
            assertEquals(41, search.model.state.hits.size)
            assertEquals(0, search.model.state.current)
            compose.waitFor("the view to go to the first match") { session.place.value.page == search.model.state.hits[0].page }
        }
    }

    /**
     * At 200 % text the bar's count is whole: on a 360 dp phone the words "All results" took the room and the count read "1 of" with the number cut off (seen in the review of the selection fix,
     * 2026-12-07).
     */
    @Test fun atTwoHundredPercentTextTheCountOfTheResultsIsWhole() {
        DeviceKind.assumeEmulator("changes the phone's font size")
        val old = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            compose.withOpenDocument(context, TestPdf.build(pages = 41)) { _ ->
                openSearch()
                type("cacak")
                compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
                Thread.sleep(800)
                saveScreenshot("s04-count-at-200-percent")
                val layouts = ArrayList<TextLayoutResult>()
                compose.onNode(hasText("1 of 41") and hasAnyAncestor(hasTestTag(SearchTags.STATUS)), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val count = layouts.single()
                assertTrue("the count is whole on one line: its box is ${count.size}, the text wants ${count.multiParagraph.intrinsics.maxIntrinsicWidth} px", !count.hasVisualOverflow && count.lineCount == 1)
            }
        } finally {
            if (old == "null" || old.isEmpty()) RealTouch.shell("settings delete system font_scale") else RealTouch.shell("settings put system font_scale $old")
        }
    }

    /** "Back to page N" is whole and clear of the results bar, whose top is its progress line (it lay 3 dp under the bar). A wide window has no bar: its list of results stands beside the page. */
    private fun assertTheJumpBackChipIsAboveTheResultsBar() {
        compose.waitForIdle()
        saveScreenshot("s04-jump-back-chip")
        if (showsResultsBeside(context.resources.configuration.screenWidthDp)) return
        // the touch bounds, not the node's own: the tagged part is 40 dp inside the chip that is drawn 48 dp tall
        val chip = compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().touchBoundsInRoot
        val bar = compose.onNodeWithTag(SearchTags.PROGRESS).fetchSemanticsNode().boundsInRoot
        assertTrue("the jump-back chip (ends at ${chip.bottom}) is above the results bar (begins at ${bar.top})", chip.bottom <= bar.top)
    }

    /** The keyboard's top edge on the screen, in pixels, or null while none is up. */
    private fun keyboardTop(): Int? {
        KeyboardProbe.ask(null) // asks the system for the list of windows
        val window = InstrumentationRegistry.getInstrumentation().uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        val bounds = android.graphics.Rect()
        window.getBoundsInScreen(bounds)
        return bounds.top.takeIf { it > 0 }
    }

    /**
     * At 200 % text on a narrow phone (seen 2026-12-08): both switches read whole ("Whole words" read "Whole"), and each button of "No results" is reached, whole, above the keyboard and with the keyboard
     * closed (the page did not scroll, and "Turn off Whole words" lay under the keyboard). A real finger's tap on it brings the matches.
     */
    @Test fun atTwoHundredPercentTextTheSwitchesReadWholeAndTheButtonsOfNoResultsAreReached() {
        DeviceKind.assumeEmulator("changes the phone's font size")
        val old = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            compose.withOpenDocument(context, SearchSelectSupport.small(3) { "alpha beta page ${it + 1}" }) { _ ->
                openSearch()
                compose.onNodeWithTag(SearchTags.OPTIONS).performClick()
                compose.waitFor("the options") { compose.present(SearchTags.WHOLE_WORDS) }
                compose.onNodeWithTag(SearchTags.WHOLE_WORDS).performClick()
                type("alph")
                compose.waitFor("No results") { compose.present(SearchTags.NO_RESULTS) }
                compose.waitFor("the keyboard") { keyboardTop() != null }
                Thread.sleep(1_000)
                compose.waitForIdle()
                saveScreenshot("s04-no-results-at-200-percent")
                for ((tag, words) in listOf(SearchTags.MATCH_CASE to "Match case", SearchTags.WHOLE_WORDS to "Whole words")) {
                    val layouts = ArrayList<TextLayoutResult>()
                    compose.onNode(hasText(words) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    // every line of the label is inside its box, and a label on one line is not wider than the box (hasVisualOverflow is true for any box that shrinks to its words)
                    val text = layouts.single()
                    val wide = text.multiParagraph.intrinsics.maxIntrinsicWidth
                    val whole = text.getLineBottom(text.lineCount - 1) <= text.size.height + 1 && (text.lineCount > 1 || wide <= text.size.width + 1)
                    assertTrue("the switch \"$words\" reads whole: ${text.lineCount} line(s) ending at ${text.getLineBottom(text.lineCount - 1)} px in a box of ${text.size}, $wide px wide on one line", whole)
                }
                val keyboard = keyboardTop()!!
                for (tag in listOf(SearchTags.TURN_OFF, SearchTags.EDIT)) {
                    val button = compose.onNodeWithTag(tag).performScrollTo().fetchSemanticsNode()
                    val bottom = button.positionOnScreen.y + button.size.height
                    assertTrue("$tag is whole: ${button.size.height} px of it, ${button.boundsInRoot.height} px in view", button.boundsInRoot.height >= button.size.height - 1)
                    assertTrue("$tag (ends at $bottom) is above the keyboard (begins at $keyboard)", bottom <= keyboard + 1)
                }
                saveScreenshot("s04-no-results-at-200-percent-scrolled")
                RealTouch.back() // the first Back closes the keyboard and nothing else
                compose.waitFor("the keyboard to close") { keyboardTop() == null }
                Thread.sleep(1_000)
                compose.waitForIdle()
                saveScreenshot("s04-no-results-at-200-percent-keyboard-closed")
                val turnOff = compose.onNodeWithTag(SearchTags.TURN_OFF).performScrollTo().fetchSemanticsNode()
                assertTrue("with the keyboard closed the button is whole", turnOff.boundsInRoot.height >= turnOff.size.height - 1)
                RealTouch.tap(turnOff)
                compose.waitFor("matches once whole words is off") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 3") }
            }
        } finally {
            if (old == "null" || old.isEmpty()) RealTouch.shell("settings delete system font_scale") else RealTouch.shell("settings put system font_scale $old")
        }
    }

    /** Every name and text TalkBack could land on now: the platform's own accessibility tree, which is what a screen reader reads (not Compose's semantics tree). */
    private fun spokenNames(): List<String> {
        val names = ArrayList<String>()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo) {
            if (node.isVisibleToUser) {
                node.contentDescription?.let { names += it.toString() }
                node.text?.let { names += it.toString() }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
        }
        InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow?.let(::walk)
        return names
    }

    /** The viewer's floating controls that TalkBack finds now, by what they are called. */
    private fun floatingControls(): List<String> = spokenNames().filter { it.endsWith(". Go to page") || it.startsWith("Back to page") || it.startsWith("Page scrubber") }

    private val savedNotice = "Saved to Downloads as Valjevo.pdf"

    /** What TalkBack finds of the pages themselves: their own nodes ("Page 3 of 41"), and with [words] the words on them (not asked under the list of results, whose rows quote them). */
    private fun pagesFound(words: Boolean = true): List<String> = spokenNames().filter { Regex("""Page \d+ of \d+""").matches(it) || (words && "Zabalj page" in it) }

    private fun assertNothingUnderThePanel(what: String, words: Boolean = true) {
        compose.waitForIdle()
        Thread.sleep(800) // the platform's tree follows the screen a moment later
        val found = floatingControls() + pagesFound(words) + spokenNames().filter { it == savedNotice }
        assertTrue("under $what TalkBack finds nothing of the viewer, but: $found", found.isEmpty())
    }

    /**
     * Under every panel of S-04 and under its list of results nothing of the viewer is there for a screen reader: not the page pill, the "Back to page" chip, the scrubber or a notice (rq-acc3094f0bc9's
     * NIT-1: the pill, which nobody can see there, could be landed on and opened Go to page from under the panel), and not the pages' own text (rq-5acc16e42e0e's NIT-2). They are back when the search is
     * closed. On a wide window the list stands beside the page, and while it shows the matches all of them are there.
     */
    @Test fun underTheSearchPanelsAScreenReaderFindsNoControlOfTheViewer() {
        compose.withOpenDocument(context, TestPdf.build(pages = 41)) { session ->
            compose.goToPage(session, 10)
            // the walk sees them when nothing is over them: the empty answers below mean something
            compose.waitFor("TalkBack's tree to hold the page pill") { floatingControls().any { it.endsWith(". Go to page") } }
            compose.waitFor("TalkBack's tree to hold a page and its words") { pagesFound(words = false).isNotEmpty() && pagesFound().any { "Zabalj page" in it } }
            openSearch()
            // a notice of the viewer's stack that comes while a panel is up (the message after a copy was saved)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)!!.savedMessage = savedNotice }
            assertNothingUnderThePanel("the search box before typing")
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)!!.savedMessage = null }
            type("zzzz")
            compose.waitFor("No results") { compose.present(SearchTags.NO_RESULTS) }
            assertNothingUnderThePanel("No results")
            compose.onNodeWithTag(SearchTags.CLEAR).performClick()
            type("cacak")
            compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
            compose.onNodeWithTag(SearchTags.NEXT).performClick()
            compose.waitFor("the jump-back chip") { floatingControls().any { it.startsWith("Back to page") } }
            if (showsResultsBeside(context.resources.configuration.screenWidthDp)) {
                // the list stands beside the page and covers nothing: the three controls and the page are there
                compose.waitFor("the list of results beside the page") { compose.present(SearchTags.LIST) }
                compose.waitFor("all three controls beside the list: ${floatingControls()}") {
                    val found = floatingControls()
                    found.any { it.endsWith(". Go to page") } && found.any { it.startsWith("Back to page") } && found.any { it.startsWith("Page scrubber") }
                }
                compose.waitFor("a page beside the list") { pagesFound(words = false).isNotEmpty() }
            } else {
                compose.onNodeWithTag(SearchTags.ALL_RESULTS).performClick()
                compose.waitFor("the list of results") { compose.present(SearchTags.LIST) }
                assertNothingUnderThePanel("the list of results", words = false)
                compose.onNodeWithTag(SearchTags.CLOSE_LIST).performClick()
            }
            var backs = 0
            while (compose.present(SearchTags.FIELD) && backs < 3) {
                RealTouch.back()
                backs++
                Thread.sleep(700)
                compose.waitForIdle()
            }
            compose.waitFor("the page pill again after the search") { floatingControls().any { it.endsWith(". Go to page") } }
            compose.waitFor("the pages again after the search") { pagesFound(words = false).isNotEmpty() }
        }
    }

    @Test fun theFirstMatchIsBroughtToTheCentreOfTheWindow() {
        // the words are only on the pages from the 8th on, so the first match is far enough from the top of the document to stand in the middle of the window
        compose.withOpenDocument(context, SearchSelectSupport.small(30) { if (it >= 7) "rent page ${it + 1}" else "other page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            type("rent")
            compose.waitFor("the matches") { search.model.state.hits.size == 23 && !search.model.state.searching }
            val hit = search.model.state.hits[0]
            assertEquals(7, hit.page)
            try {
                compose.waitFor("the first match to be at the centre") {
                    val place = session.place.value
                    place.page == 7 && abs(place.centerY - hit.rect.centre.y / 150f) < 0.1f
                }
            } catch (e: AssertionError) {
                saveScreenshot("fail-first-match-centre")
                throw AssertionError("${e.message}: the match is at ${hit.rect.centre.y / 150f} of page 8, the view is at ${session.place.value}, current ${search.model.state.current}", e)
            }
        }
    }

    @Test fun noMatchesSayNoResultsAndTheViewDoesNotMove() {
        compose.withOpenDocument(context, TestPdf.build(pages = 6)) { session ->
            compose.goToPage(session, 3)
            val before = session.place.value
            openSearch()
            type("zzzzqq")
            compose.waitFor("No results") { compose.present(SearchTags.NO_RESULTS) }
            compose.onNodeWithText("No results for “zzzzqq”", substring = true).assertExists()
            saveScreenshot("s04-no-results")
            Thread.sleep(700)
            assertEquals("the view does not move", before.page, session.place.value.page)
            assertTrue("the place did not move", abs(before.centerY - session.place.value.centerY) < 0.02f)
        }
    }

    @Test fun theFirstResultsOfALongDocumentAppearBeforeTheSearchFinishes() {
        compose.withOpenDocument(context, TestPdf.build(pages = 400)) { session ->
            val search = searchOf(session)
            openSearch()
            type("cacak")
            var sawResultsWhileSearching = false
            compose.waitFor("the search to finish") {
                val s = search.model.state
                if (s.searching && s.hits.isNotEmpty()) sawResultsWhileSearching = true
                !s.searching && s.hits.isNotEmpty()
            }
            assertTrue("results were usable while the search still ran", sawResultsWhileSearching)
            assertEquals(400, search.model.state.hits.size)
        }
    }

    // ---------------------------------------------------------------- the states of S-04

    @Test fun beforeTypingTheBoxIsEmptyAndAFinishedSearchIsRemembered() {
        compose.withOpenDocument(context, SearchSelectSupport.small(3) { "alpha beta page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            compose.waitFor("the hint panel") { compose.present(SearchTags.BEFORE) }
            assertEquals(SearchView.BeforeTyping, search.model.state.view)
            type("alpha")
            compose.waitFor("three matches") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 3") }
            compose.waitFor("the search to be remembered") { compose.blockingWithClock { app().home.recentSearches.recent(session.id) }.any { it.query == "alpha" } }
            // closing S-04 and opening it again: "Recent in this file" lists it, and a tap on it searches again
            compose.onNodeWithTag(SearchTags.STOP).performClick()
            compose.waitFor("S-04 to close") { !compose.present(SearchTags.FIELD) }
            android.util.Log.i("FOLDMARK-RECENT", "after STOP: open ${search.open}, view ${search.model.state.view}, query '${search.model.state.query}', recent ${search.recent.map { it.query }}")
            openSearch()
            android.util.Log.i("FOLDMARK-RECENT", "after reopen: open ${search.open}, view ${search.model.state.view}, query '${search.model.state.query}', recent ${search.recent.map { it.query }}")
            try {
                compose.waitFor("the recent search", 15_000) { compose.present(SearchTags.recent(0)) }
            } catch (e: AssertionError) {
                saveScreenshot("fail-recent-search")
                android.util.Log.i("FOLDMARK-RECENT", "recent in the store: ${compose.blockingWithClock { app().home.recentSearches.recent(session.id) }.map { it.query }}; in S-04: ${search.recent.map { it.query }}; view ${search.model.state.view}; open ${search.open}")
                throw e
            }
            saveScreenshot("s04-before-typing-recent")
            compose.onNodeWithTag(SearchTags.recent(0)).assertTextContains("alpha", substring = true)
            compose.onNodeWithTag(SearchTags.recent(0)).performClick()
            compose.waitFor("the same search again") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 3") }
        }
    }

    @Test fun aScannedDocumentSaysItHasNoSearchableTextAndOkClosesTheSearch() {
        compose.withOpenDocument(context, fixture(Fixtures.SCANNED_IMAGE)) { _ ->
            openSearch()
            type("total")
            compose.waitFor("the no-text panel") { compose.present(SearchTags.NO_TEXT) }
            compose.onNodeWithText("This document has no searchable text", substring = true).assertExists()
            saveScreenshot("s04-no-searchable-text")
            compose.onNodeWithTag(SearchTags.OK).performClick()
            compose.waitFor("S-04 to close") { !compose.present(SearchTags.FIELD) }
        }
    }

    @Test fun noResultsWithWholeWordsOffersToTurnItOff() {
        compose.withOpenDocument(context, SearchSelectSupport.small(3) { "alpha beta page ${it + 1}" }) { _ ->
            openSearch()
            compose.onNodeWithTag(SearchTags.OPTIONS).performClick()
            compose.waitFor("the options") { compose.present(SearchTags.WHOLE_WORDS) }
            compose.onNodeWithTag(SearchTags.WHOLE_WORDS).performClick()
            type("alph") // a part of a word: no match with whole words on
            compose.waitFor("No results") { compose.present(SearchTags.NO_RESULTS) }
            compose.onNodeWithText("Whole words on", substring = true).assertExists()
            compose.onNodeWithTag(SearchTags.TURN_OFF).performScrollTo().performClick()
            try {
                compose.waitFor("matches once whole words is off", 8_000) { compose.present(SearchTags.STATUS) && statusText().contains("1 of 3") }
            } catch (e: AssertionError) {
                saveScreenshot("fail-turn-off")
                throw e
            }
        }
    }

    @Test fun matchCaseTellsCapitalsFromSmallLetters() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "Alpha alpha page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            type("ALPHA")
            compose.waitFor("both spellings found") { search.model.state.hits.size == 4 && !search.model.state.searching }
            compose.onNodeWithTag(SearchTags.OPTIONS).performClick()
            compose.onNodeWithTag(SearchTags.MATCH_CASE).performClick()
            compose.waitFor("none with the capitals matched") { search.model.state.view == SearchView.NoResults }
            compose.onNodeWithTag(SearchTags.EDIT).performScrollTo().performClick()
            compose.waitFor("the box to be empty again") { search.model.state.view == SearchView.BeforeTyping }
        }
    }

    @Test fun aSearchThatIsCutShortSaysThereMayBeMoreResults() {
        // a stand-in search that reports it could not read every page in full (WO-15: "S-04 must say so"), put in through the app's test seam
        val quad = com.tworabbitssoftware.foldmark.core.model.Quad(20f, 40f, 60f, 40f, 20f, 60f, 60f, 60f)
        app().searchOverride = { _, _ ->
            flow { emit(SearchUpdate(listOf(com.tworabbitssoftware.foldmark.core.model.SearchHit(0, 0, listOf(quad), "", "alpha", "")), 2, 2, finished = true, anyText = true, cutShort = true)) }
        }
        try {
            compose.withOpenDocument(context, SearchSelectSupport.small(2) { "alpha page ${it + 1}" }) { _ ->
                openSearch()
                type("alpha")
                compose.waitFor("the cut-short note") { compose.present(SearchTags.STATUS) && statusText().contains("there may be more results") }
            }
        } finally {
            app().searchOverride = null
        }
    }

    // ---------------------------------------------------------------- next, previous, the list of results, the marks

    @Test fun nextAndPreviousGoRoundAndTheListOfResultsOpensTheOneTapped() {
        compose.withOpenDocument(context, TestPdf.build(pages = 41)) { session ->
            val search = searchOf(session)
            openSearch()
            type("cacak")
            compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
            compose.onNodeWithTag(SearchTags.NEXT).performClick()
            compose.waitFor("two of 41") { statusText().contains("2 of 41") }
            compose.waitFor("the second match's page") { session.place.value.page == 1 }
            compose.onNodeWithTag(SearchTags.PREVIOUS).performClick()
            compose.onNodeWithTag(SearchTags.PREVIOUS).performClick()
            compose.waitFor("the last match after going back from the first") { statusText().contains("41 of 41") }
            // on a phone "All results" opens the list over the page; in a wide window it stands beside the page already
            if (compose.present(SearchTags.ALL_RESULTS)) compose.onNodeWithTag(SearchTags.ALL_RESULTS).performClick()
            // the list shows the current match (the last, after the wrap): a row two above it is on the screen
            compose.waitFor("the list") { compose.present(SearchTags.LIST) && compose.present(SearchTags.result(38)) }
            saveScreenshot("s04-results-list")
            compose.onNodeWithTag(SearchTags.result(38)).performClick()
            compose.waitFor("39 of 41, and on a phone the list closed") { (!compose.present(SearchTags.ALL_RESULTS) || !compose.present(SearchTags.LIST)) && statusText().contains("39 of 41") }
            compose.waitFor("the 39th match's page") { session.place.value.page == 38 }
            assertEquals(38, search.model.state.current)
        }
    }

    @Test fun theCurrentMatchIsToldByShapeNotOnlyByColour() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "rent rent rent page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            type("rent")
            compose.waitFor("six matches") { search.model.state.hits.size == 6 && !search.model.state.searching }
            compose.waitFor("the first match drawn") { search.model.state.current == 0 }
            Thread.sleep(800) // the marks are drawn on the page
            val page = compose.onNodeWithTag(ViewerTags.page(0)).captureToImage().asAndroidBitmap()
            val size = compose.blockingWithClock { session.pageSize(0) }
            val scale = page.width / size.widthPt
            // the current match has a dark orange outline (and a bigger block); the others are plain yellow blocks with no outline
            fun outlinePixels(index: Int): Int {
                val r = search.model.state.hits[index].rect
                val left = (r.left * scale).toInt() - 6
                val top = (r.top * scale).toInt() - 6
                val right = (r.right * scale).toInt() + 6
                val bottom = (r.bottom * scale).toInt() + 6
                var count = 0
                for (x in left.coerceAtLeast(0) until right.coerceAtMost(page.width)) for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(page.height)) {
                    val p = page.getPixel(x, y)
                    val red = android.graphics.Color.red(p)
                    val green = android.graphics.Color.green(p)
                    val blue = android.graphics.Color.blue(p)
                    // the outline's own colour (a dark orange, 8A3B00): the anti-aliased edges of black text on a yellow mark never come near it
                    if (red in 120..155 && green in 45..75 && blue < 15) count++
                }
                return count
            }
            val current = outlinePixels(0)
            val others = (1..2).map { outlinePixels(it) }
            assertTrue("the current match has an outline (dark orange pixels: $current)", current >= 20)
            assertTrue("the other matches of the page have none: $others", others.all { it == 0 })
            // and the marks are the page's: the bitmap is of the page node
            assertFalse(page.config == Bitmap.Config.ALPHA_8)
        }
    }

    @Test fun aTapOnAMarkMakesItTheCurrentMatch() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "rent rent rent page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            type("rent")
            compose.waitFor("six matches") { search.model.state.hits.size == 6 && !search.model.state.searching }
            Thread.sleep(800)
            val second = search.model.state.hits[1].rect.centre
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { click(compose.pointInPageBox(session, 0, second.x, second.y)) }
            try {
                compose.waitFor("the second match to be current", 8_000) { search.model.state.current == 1 }
            } catch (e: AssertionError) {
                saveScreenshot("fail-tap-mark")
                compose.onRoot().printToLog("failtapmark")
                throw e
            }
            assertTrue(statusText().contains("2 of 6"))
        }
    }

    // ---------------------------------------------------------------- the way out: Back and the jump-back control

    @Test fun theJumpBackControlOffersTheStartOfTheSearchAndBackClosesTheSearchWhereTheMatchIs() {
        compose.withOpenDocument(context, TestPdf.build(pages = 41)) { session ->
            val search = searchOf(session)
            compose.goToPage(session, 10)
            openSearch()
            type("cacak")
            compose.waitFor("one of 41") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 41") }
            compose.onNodeWithTag(SearchTags.NEXT).performClick()
            compose.onNodeWithTag(SearchTags.NEXT).performClick()
            compose.waitFor("three of 41 on page 3") { statusText().contains("3 of 41") && session.place.value.page == 2 }
            // one step back, to where the search started (page 11), not to the match before
            compose.waitFor("the jump-back control") { compose.present(NavigationTags.JUMP_BACK) }
            assertTheJumpBackChipIsAboveTheResultsBar()
            assertTrue("it offers page 11", compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ").contains("11"))
            assertEquals(1, app().viewerStates.peek(MAIN_WINDOW)!!.jumps.size)
            // system Back closes S-04 and the reader stays at the current match; the marks are gone
            // (the first Back closes the keyboard that the search box has up; the Back after it is S-04's)
            var backs = 0
            while (compose.present(SearchTags.FIELD) && backs < 3) {
                RealTouch.back()
                backs++
                Thread.sleep(700)
                compose.waitForIdle()
            }
            compose.waitFor("S-04 to close") { !compose.present(SearchTags.FIELD) }
            assertEquals(2, session.place.value.page)
            assertEquals(SearchView.BeforeTyping, search.model.state.view)
            assertTrue("the document is still open after the first Back", compose.present(ViewerTags.page(2)) || compose.present(ViewerTags.page(3)))
        }
    }

    // ---------------------------------------------------------------- recent searches go with the file

    @Test fun clearRecentFilesAndRemoveFromListForgetTheRecentSearchesOfTheFile() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "alpha beta ${it + 1}" }) { session ->
            val store = app().home.recentSearches
            val id: DocumentId = session.id
            openSearch()
            type("alpha")
            compose.waitFor("the search to be remembered") { compose.blockingWithClock { store.recent(id) }.any { it.query == "alpha" } }
            compose.onNodeWithTag(SearchTags.STOP).performClick()
        }
        // the document is closed now and its entry is a clean one in Home's list: Clear recent files takes it, and its searches with it
        compose.blockingWithClock { app().home.refresh() }
        val entry = app().home.state.value.items.first()
        assertTrue("the entry is listed", entry.entry.id == app().home.state.value.items.first().entry.id)
        val id = entry.entry.id
        assertTrue("the search is kept while the file is listed", compose.blockingWithClock { app().home.recentSearches.recent(id) }.isNotEmpty())
        compose.blockingWithClock { app().home.clearRecentFiles() }
        assertTrue("Clear recent files forgot the searches", compose.blockingWithClock { app().home.recentSearches.recent(id) }.isEmpty())
    }

    @Test fun removeFromListForgetsTheRecentSearchesOfThatFile() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2) { "alpha beta ${it + 1}" }) { session ->
            openSearch()
            type("beta")
            compose.waitFor("the search to be remembered") { compose.blockingWithClock { app().home.recentSearches.recent(session.id) }.any { it.query == "beta" } }
            compose.onNodeWithTag(SearchTags.STOP).performClick()
        }
        compose.blockingWithClock { app().home.refresh() }
        val item = app().home.state.value.items.first()
        assertTrue(compose.blockingWithClock { app().home.recentSearches.recent(item.entry.id) }.isNotEmpty())
        val result = compose.blockingWithClock { app().home.remove(item, confirmed = true) }
        assertTrue("the entry was removed (the answer was $result)", result == com.tworabbitssoftware.foldmark.data.store.RemoveResult.Removed)
        assertTrue("Remove from list forgot the searches", compose.blockingWithClock { app().home.recentSearches.recent(item.entry.id) }.isEmpty())
    }

    @Test fun withRememberRecentFilesOffASearchIsNotRecorded() {
        app().home.prefs.remember = false
        try {
            compose.withOpenDocument(context, SearchSelectSupport.small(2) { "alpha beta ${it + 1}" }) { session ->
                val search = searchOf(session)
                openSearch()
                type("beta")
                compose.waitFor("the search to finish") { search.model.state.hits.size == 2 && !search.model.state.searching }
                Thread.sleep(1_500) // a search that was going to be written has been written by now (the counterpart, with the setting on, is `beforeTypingTheBoxIsEmptyAndAFinishedSearchIsRemembered`)
                assertTrue("nothing was recorded", compose.blockingWithClock { app().home.recentSearches.recent(session.id) }.isEmpty())
                assertTrue("and S-04 shows no recent search", search.recent.isEmpty())
            }
        } finally {
            app().home.prefs.remember = true
            // Home's list is read again with the setting back on, so no look at Home that read it off (which forgets the searches of files not listed) is still to come in the next test
            compose.blockingWithClock { app().home.refresh() }
        }
    }

    // ---------------------------------------------------------------- accessibility (the checks of the Accessibility Test Framework, Android 14 and later)

    @Test fun theAccessibilityChecksPassOnEveryStateOfS04() {
        compose.withOpenDocument(context, SearchSelectSupport.small(3) { "alpha beta page ${it + 1}" }) { session ->
            val search = searchOf(session)
            openSearch()
            compose.waitFor("the hint panel") { compose.present(SearchTags.BEFORE) }
            compose.checkAccessibility() // before typing
            type("alpha")
            compose.waitFor("results") { compose.present(SearchTags.STATUS) && statusText().contains("1 of 3") }
            compose.checkAccessibility() // results, with the bottom bar
            if (compose.present(SearchTags.ALL_RESULTS)) compose.onNodeWithTag(SearchTags.ALL_RESULTS).performClick()
            compose.waitFor("the list") { compose.present(SearchTags.LIST) }
            compose.checkAccessibility() // the list of results
            if (compose.present(SearchTags.CLOSE_LIST)) compose.onNodeWithTag(SearchTags.CLOSE_LIST).performClick()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { search.model.setQuery("zzzzqq") }
            compose.waitFor("no results") { compose.present(SearchTags.NO_RESULTS) }
            compose.checkAccessibility() // no results
        }
    }

    @Test fun theAccessibilityChecksPassOnTheNoTextPanel() {
        compose.withOpenDocument(context, fixture(Fixtures.SCANNED_IMAGE)) { _ ->
            openSearch()
            type("total")
            compose.waitFor("the no-text panel") { compose.present(SearchTags.NO_TEXT) }
            compose.checkAccessibility()
        }
    }
}
