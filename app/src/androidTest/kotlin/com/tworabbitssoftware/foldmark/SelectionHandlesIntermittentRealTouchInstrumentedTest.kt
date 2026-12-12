// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.search.SearchController
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The operator's report of APK 30 (2026-11-22, the Honor Magic V5): "Highlighting sometimes still cannot be resized. Sometimes it works, sometimes the selection can't be changed." **Intermittent, no steps.**
 * Each test here is one hypothesis, tried with REAL input (the system's `input motionevent`, like a finger, on a page of real size and real text), and **says in its message what it saw**: whether the
 * handle was taken (the selection grew) or not, where the menu card was, where the knob was. The diagnostic lines the app writes (`FOLDMARK-HANDLE`, in the logcat) are in the run's log.
 *
 * 1. the menu card covers a knob (here: the reader scrolled after the selection was made, so the card stayed where it was and the knob came under it);
 * 2. the same after a drag that took the end handle far down, lifted, and grabbed again;
 * 3. a knob in the gap between two pages;
 * 4. zoomed in.
 */
@RunWith(AndroidJUnit4::class)
class SelectionHandlesIntermittentRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(500)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val density get() = context.resources.displayMetrics.density

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    private fun doc(pages: Int) = SearchSelectSupport.small(pages, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    // ---------------------------------------------------------------- real input

    private fun shell(command: String) = RealTouch.shell(command)

    /** A finger: down at [from], moves to [to] in [steps] steps of [stepMs] (so a drag is a drag, not a fling), rests [restMs] there, and lifts. Waits until it is up (the Compose clock keeps ticking). */
    private fun finger(from: Offset, to: Offset, steps: Int = 10, stepMs: Long = 40, restMs: Long = 400) {
        val total = steps * stepMs + restMs + 300
        val end = System.currentTimeMillis() + total
        val thread = Thread {
            shell("input motionevent DOWN ${from.x.toInt()} ${from.y.toInt()}")
            for (i in 1..steps) {
                Thread.sleep(stepMs)
                val x = from.x + (to.x - from.x) * i / steps
                val y = from.y + (to.y - from.y) * i / steps
                shell("input motionevent MOVE ${x.toInt()} ${y.toInt()}")
            }
            Thread.sleep(restMs)
            shell("input motionevent UP ${to.x.toInt()} ${to.y.toInt()}")
        }
        thread.start()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
        thread.join()
    }

    /** A long press on [word] (its middle), or on the point [at] of the screen when given (a point of the word that is not under another control). */
    private fun longPressOn(session: DocumentSession, word: String, page: Int = 0, nth: Int = 0, at: Offset? = null) {
        val p = at ?: compose.wordRect(session, word, page, nth).centre.let { compose.screenPointOf(session, page, it.x, it.y) }
        val end = System.currentTimeMillis() + 1_900
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
    }

    private fun selectionOfWord(session: DocumentSession, word: String, page: Int = 0, nth: Int = 0, at: Offset? = null): SelectionController {
        val selection = selectionOf(session)
        longPressOn(session, word, page, nth, at)
        compose.waitFor("the selection of $word") { selection.selection?.text == word }
        compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
        Thread.sleep(700)
        return selection
    }

    /** The knob of a handle on the screen (under the corner of the line, as the overlay draws it). */
    private fun knob(session: DocumentSession, selection: SelectionController, start: Boolean): Offset {
        val parts = selection.selection!!.parts.filter { it.quads.isNotEmpty() }
        val part = if (start) parts.first() else parts.last()
        val q = if (start) part.quads.first() else part.quads.last()
        val corner = compose.screenPointOf(session, part.page, if (start) q.llX else q.lrX, if (start) q.llY else q.lrY)
        return Offset(corner.x, corner.y + 8f * density)
    }

    private class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        fun contains(p: Offset, margin: Float = 0f) = p.x >= left - margin && p.x <= right + margin && p.y >= top - margin && p.y <= bottom + margin
        override fun toString() = "($left,$top)-($right,$bottom)"
    }

    private fun menuBox(): Box? {
        val nodes = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(SelectionTags.MENU)).fetchSemanticsNodes()
        val n = nodes.firstOrNull() ?: return null
        return Box(n.positionOnScreen.x, n.positionOnScreen.y, n.positionOnScreen.x + n.size.width, n.positionOnScreen.y + n.size.height)
    }

    private fun report(what: String) = Log.i("FOLDMARK-HANDLE-PROBE", what)

    /** Drags the end (or start) handle by [dxDp] along the line and says whether the selection changed (a handle that was taken makes it longer). */
    private fun grabAndStretch(session: DocumentSession, selection: SelectionController, startHandle: Boolean, dxDp: Float): Pair<Boolean, String> {
        val before = selection.selection!!.text
        val from = knob(session, selection, startHandle)
        val to = Offset(from.x + dxDp * density * (if (startHandle) -1f else 1f), from.y)
        finger(from, to)
        Thread.sleep(1_500)
        val after = selection.selection?.text
        return (after != null && after != before) to "before='$before' after='$after' knob=(${from.x.toInt()},${from.y.toInt()}) menu=${menuBox()} menuAtBottom=${selection.menuAtBottom}"
    }

    // ---------------------------------------------------------------- 1. the card covers a knob

    private fun scrollTo(delta: Float, x: Float, y: Float) = finger(Offset(x, y), Offset(x, y + delta), steps = 12, stepMs = 40, restMs = 500)

    @Test fun h1_theMenuCardThatStayedWhereItWasCoversAKnobAfterTheReaderScrolls() {
        compose.withOpenDocument(context, doc(6)) { session ->
            compose.goToPage(session, 2)
            val selection = selectionOfWord(session, "Cuprija", page = 2)
            val side = if (selection.menuAtBottom) "bottom" else "top"
            val card = menuBox()!!
            val knobBefore = knob(session, selection, start = false)
            // scroll so that the end knob comes under the middle of the card (the card is docked where it was; it is not placed again when the page moves)
            val delta = (card.top + card.bottom) / 2f - knobBefore.y
            val startY = if (delta > 0) 200f * density else 900f * density
            scrollTo(delta, x = 6f * density, y = minOf(startY, 1800f))
            Thread.sleep(800)
            val knobNow = knob(session, selection, start = false)
            val covered = menuBox()?.contains(knobNow) == true
            report("H1: the menu is at the $side, the card is ${menuBox()}, the end knob moved from (${knobBefore.x.toInt()},${knobBefore.y.toInt()}) to (${knobNow.x.toInt()},${knobNow.y.toInt()}); covered=$covered")
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 60f)
            report("H1: covered=$covered, the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("the card was moved off the knob (covered=$covered) and the grab ${if (grew) "worked" else "did NOT work"}: $what", !covered && grew)
        }
    }

    // ---------------------------------------------------------------- 2. a long drag down, lift, grab again

    @Test fun h1b_theEndHandleDraggedFarDownLiftedAndGrabbedAgain() {
        compose.withOpenDocument(context, SearchSelectSupport.small(2, width = 595, height = 842, fontPt = 9, lines = 58) { "$words $words" }) { session ->
            val selection = selectionOfWord(session, "Cuprija", page = 0, nth = 2)
            val farWord = compose.wordRect(session, "Sabac", page = 0, nth = 44)
            val from = knob(session, selection, start = false)
            val to = compose.screenPointOf(session, 0, farWord.right - 1f, (farWord.top + farWord.bottom) / 2f)
            finger(from, to, steps = 20, stepMs = 60, restMs = 600)
            compose.waitFor("the selection to reach the far line", 30_000) { (selection.selection?.text?.length ?: 0) > 1500 }
            Thread.sleep(1_500)
            val card = menuBox()
            val end = knob(session, selection, start = false)
            report("H1b: the selection has ${selection.selection?.text?.length} letters, the card is $card (menuAtBottom=${selection.menuAtBottom}), the end knob is at (${end.x.toInt()},${end.y.toInt()}), covered=${card?.contains(end)}")
            // grab the end knob again and pull it back up: the selection must get shorter
            val before = selection.selection!!.text.length
            val up = compose.screenPointOf(session, 0, farWord.right - 1f, (compose.wordRect(session, "Sabac", page = 0, nth = 30).let { (it.top + it.bottom) / 2f }))
            finger(end, up, steps = 12, stepMs = 50, restMs = 500)
            Thread.sleep(2_000)
            val after = selection.selection?.text?.length ?: 0
            report("H1b: the second grab: $before -> $after letters; card=${menuBox()} covered=${card?.contains(end)}")
            assertTrue("the second grab of the end handle did not move the selection ($before -> $after letters; the card was $card, the knob at ${end.x.toInt()},${end.y.toInt()})", after < before)
        }
    }

    // ---------------------------------------------------------------- 3. a knob in the gap between two pages

    @Test fun h3_aKnobInTheGapBelowTheLastLineOfAPage() {
        // the text is on the bottom edge of each small page: its knob (8 dp under the line) is below the page, in the gap
        val raw: (Int) -> String = { "BT /F1 14 Tf 20 6 Td (Valjevo Uzice Kraljevo ${it + 1}) Tj ET" }
        compose.withOpenDocument(context, SearchSelectSupport.small(4, width = 300, height = 150, fontPt = 14, raw = raw) { "x" }) { session ->
            // the bottom edge of page 2 at the middle of the window (in a wide window the page is tall: its top at the middle would put the text below the screen)
            val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
            compose.blockingWithClock { viewer.centerOn(session, 1, 150f, 140f, 1f, 1f) }
            compose.waitFor("the reader to be on page 2") { session.place.value.page == 1 }
            Thread.sleep(800)
            val selection = selectionOfWord(session, "Uzice", page = 1)
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 50f)
            report("H3: the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("a knob under the last line of a page (in the gap) was not taken: $what", grew)
        }
    }

    // ---------------------------------------------------------------- 4. zoomed in

    private fun zoomIn(times: Int) {
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        compose.waitForIdle()
        repeat(times) {
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            compose.waitForIdle()
            Thread.sleep(400)
        }
        RealTouch.back()
        compose.waitFor("the menu to close") { compose.onAllNodesWithTagCount(MenuTags.MENU) == 0 }
        Thread.sleep(800)
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String) = onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size

    @Test fun h2_zoomedInTheKnobsAreStillTaken() {
        compose.withOpenDocument(context, doc(3)) { session ->
            zoomIn(3)
            compose.goToPage(session, 0)
            val selection = selectionOfWord(session, "Cacak")
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 60f)
            report("H2: zoomed in, the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("zoomed in, the end handle was not taken: $what", grew)
        }
    }

    // ---------------------------------------------------------------- 8. a control of the viewer that floats over the page: the page scrubber at the end edge

    private fun scrubberBox(): Box? {
        val n = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.SCRUBBER)).fetchSemanticsNodes().firstOrNull() ?: return null
        return Box(n.positionOnScreen.x, n.positionOnScreen.y, n.positionOnScreen.x + n.size.width, n.positionOnScreen.y + n.size.height)
    }

    /**
     * A line that runs to the right margin of its page ends under the scrubber (the 48 dp wide strip at the end edge; its handle is 64 dp high and sits where the reading progress puts it). The knob of the
     * end handle there can lie under the handle: the touch is the scrubber's, the page jumps, the selection is not changed. The reader scrolls until the knob is under the scrubber's handle, as it
     * happens when reading on.
     */
    @Test fun h8_theEndKnobOfALineThatRunsToTheMarginUnderThePageScrubber() {
        // 40 lines on every page, each running to the right margin and ending in its own long word ("KraljevoNisCacakUbZQ1" ... "ZQ40"): one of them has its knob level with the scrubber's handle,
        // wherever the handle is. The word is long so that its start lies left of the scrubber's handle also in a 360 dp window, where the end of a short word lies under the handle and a long press
        // there is the scrubber's (OPPO A38 and OnePlus Nord CE 3 Lite in Test Lab, 2026-12-04: "Timed out waiting for the selection of ZQ3"; tk-a1e81814824e). "Ub" makes up for the three spaces
        // the word took in: without it the line ended 12 pt short and its knob was left of the scrubber's handle on pdf-phone (411 dp), so the test skipped there
        fun last(line: Int) = "KraljevoNisCacakUbZQ$line"
        val raw: (Int) -> String = { _ ->
            "BT /F1 14 Tf 18 TL 12 820 Td " + (1..40).joinToString(" T* ") { "(Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice ${last(it)}) Tj" } + " ET"
        }
        compose.withOpenDocument(context, SearchSelectSupport.small(6, width = 595, height = 842, fontPt = 14, raw = raw) { "x" }) { session ->
            // the middle of the page at the middle of the window: its 40 lines are all around the scrubber's handle
            val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
            compose.blockingWithClock { viewer.centerOn(session, 2, 297f, 420f, 1f, 1f) }
            compose.waitFor("the reader to be on page 3") { session.place.value.page == 2 }
            Thread.sleep(800)
            val handle = scrubberBox() ?: throw AssertionError("no scrubber on the screen")
            // the line whose end knob is nearest to the middle of the scrubber's handle
            var best = 1
            var bestDistance = Float.MAX_VALUE
            for (line in 1..40) {
                val r = compose.wordRect(session, last(line), page = 2)
                val p = compose.screenPointOf(session, 2, r.right, r.bottom)
                val d = kotlin.math.abs(p.y + 8f * density - (handle.top + handle.bottom) / 2f)
                if (d < bestDistance) {
                    best = line
                    bestDistance = d
                }
            }
            // the long press lands on the part of the word that is left of the scrubber's handle (a touch in the handle's box is the scrubber's); none in this window: skip, saying so
            val word = compose.wordRect(session, last(best), page = 2)
            val wordStart = compose.screenPointOf(session, 2, word.left, word.centre.y)
            val wordEnd = compose.screenPointOf(session, 2, word.right, word.centre.y)
            val margin = 4f * density
            val pressRight = if (wordStart.y >= handle.top - margin && wordStart.y <= handle.bottom + margin) minOf(wordEnd.x, handle.left - margin) else wordEnd.x
            org.junit.Assume.assumeTrue(
                "no point of ${last(best)} lies left of the scrubber's handle $handle in this window (the word runs from x=${wordStart.x.toInt()} to ${wordEnd.x.toInt()})", pressRight - wordStart.x >= margin,
            )
            val selection = selectionOfWord(session, last(best), page = 2, at = Offset((wordStart.x + pressRight) / 2f, wordStart.y))
            val knobNow = knob(session, selection, start = false)
            val h = scrubberBox()!!
            val covered = h.contains(knobNow)
            report("H8: line $best, scrubber=$h, end knob=(${knobNow.x.toInt()},${knobNow.y.toInt()}), under the scrubber=$covered, card=${menuBox()}")
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = -60f)
            report("H8: under the scrubber=$covered, the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            org.junit.Assume.assumeTrue("in this window (a wide pane) the end of the line is not under the scrubber: nothing to show here; the handle was ${if (grew) "taken" else "NOT taken"}: $what", covered)
            assertTrue("the end knob under the scrubber ($h) was not taken: $what", grew)
        }
    }

    // ---------------------------------------------------------------- 7. right after the long press, 6. with the search open

    @Test fun h7_theHandleIsTakenRightAfterTheLongPressBeforeTheMenuHasSettled() {
        compose.withOpenDocument(context, doc(2)) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "Cuprija")
            // as soon as the engine has answered (the handles are drawn from then on), without the pause the other tests make
            compose.waitFor("the selection") { selection.selection?.text == "Cuprija" }
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 60f)
            report("H7: right after the long press the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("right after the long press the end handle was not taken: $what", grew)
        }
    }

    /**
     * The search open with the keyboard up leaves the page area a short strip: on a Galaxy S9 (360 x 740 dp) the selection's card was drawn over the selected word and both handles, so neither could be
     * dragged (Test Lab, 2026-12-07; reproduced at 360 x 760 dp). The word is near the top of the strip here: the card must be clear of it and of both knobs, and the end handle must still be taken.
     */
    @Test fun h6_withTheSearchOpenAndItsMarksOnThePage() {
        compose.withOpenDocument(context, doc(3)) { session ->
            searchFor(session, "Sabac")
            val selection = selectionOfWordAtRest(session, "Cuprija")
            saveScreenshot("h6-card-near-the-top")
            assertTheCardIsClearOfTheSelection(session, selection, "with the search open, the word near the top")
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 60f)
            report("H6: with the search open the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("with the search open the end handle was not taken: $what", grew)
        }
    }

    /**
     * The same strip with the word in its middle (the word on page 2, centred with the viewer's own call, the one the search uses): on a short screen the whole card fits neither above nor below it, so the card is cut to the room
     * there is and scrolls. It must still be clear of the word and both knobs, the end handle must be taken, and the last action must still be reached.
     */
    @Test fun h6b_withTheSearchOpenAndTheWordInTheMiddleOfWhatIsLeft() {
        compose.withOpenDocument(context, doc(3)) { session ->
            searchFor(session, "Sabac")
            val word = compose.wordRect(session, "Cuprija", page = 1)
            compose.blockingWithClock { app().viewerStates.peek(MAIN_WINDOW)!!.centerOn(session, 1, word.left, word.top, word.right, word.bottom) }
            val selection = selectionOfWordAtRest(session, "Cuprija", page = 1)
            saveScreenshot("h6b-card-word-in-the-middle")
            assertTheCardIsClearOfTheSelection(session, selection, "with the search open, the word in the middle")
            // read before the card is scrolled: whether it was cut, and that its first action is whole in it (a row is taller at a large text size)
            val cut = rowsAreCut()
            val rows = compose.onNodeWithTag(SelectionTags.MENU).fetchSemanticsNode().boundsInRoot
            val first = compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Copy)).fetchSemanticsNode()
            assertTrue("the first action is whole in the card: ${first.size.height} px of it, ${first.boundsInRoot.height} px in view", first.boundsInRoot.height >= first.size.height - 1 && first.boundsInRoot.bottom <= rows.bottom + 1)
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.SelectAllOnPage)).performScrollIfItScrolls().assertIsDisplayed()
            val (grew, what) = grabAndStretch(session, selection, startHandle = false, dxDp = 60f)
            report("H6b: the word in the middle, the handle was ${if (grew) "TAKEN" else "NOT taken"}: $what")
            assertTrue("with the search open and the word in the middle the end handle was not taken: $what", grew)
            // and the card IS cut here, or this test said nothing about the cut: on a phone up to 800 dp tall the whole card cannot fit; a taller screen has room for it and the cut is not exercised there
            val height = context.resources.configuration.screenHeightDp
            if (height <= 800) assertTrue("on a screen $height dp tall the card is cut and its rows scroll", cut)
            else assumeTrue("the whole card fits on this screen ($height dp tall): the cut card is not exercised here", cut)
        }
    }

    /**
     * K6 (day 8, h6b's picture on the S9): the card, docked above the word, reached the window's end edge and lay on part of the page scrubber's handle. The card keeps the scrubber's column clear, and the
     * search's own previous and next buttons, and every one of its rows can still be reached.
     */
    @Test fun h6c_theCardKeepsClearOfThePageScrubberAndTheSearchButtons() {
        compose.withOpenDocument(context, doc(3)) { session ->
            searchFor(session, "Sabac")
            val word = compose.wordRect(session, "Cuprija", page = 1)
            compose.blockingWithClock { app().viewerStates.peek(MAIN_WINDOW)!!.centerOn(session, 1, word.left, word.top, word.right, word.bottom) }
            selectionOfWordAtRest(session, "Cuprija", page = 1)
            saveScreenshot("h6c-card-and-scrubber")
            // the tagged node is the card's rows; the card itself is 8 dp wider on every side
            val rows = menuBox() ?: throw AssertionError("there is no card")
            val card = Box(rows.left - 8f * density, rows.top - 8f * density, rows.right + 8f * density, rows.bottom + 8f * density)
            val handle = scrubberBox() ?: throw AssertionError("there is no page scrubber: nothing for the card to keep clear of")
            fun at(b: Box) = "(${b.left.toInt()},${b.top.toInt()})-(${b.right.toInt()},${b.bottom.toInt()})"
            assertTrue("the card ${at(card)} reaches into the page scrubber's column (its handle ${at(handle)})", card.right <= handle.left + 1f || card.left >= handle.right - 1f)
            for (tag in listOf(SearchTags.PREVIOUS, SearchTags.NEXT)) {
                val button = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                val meets = button.right > card.left && button.left < card.right && button.bottom > card.top && button.top < card.bottom
                assertTrue("the card ${at(card)} lies on the search's button $tag at $button", !meets)
            }
            val shown = SelectionActionId.entries.filter { compose.onAllNodesWithTag(SelectionTags.action(it)).fetchSemanticsNodes().isNotEmpty() }
            assertTrue("the card has its actions: $shown", SelectionActionId.Copy in shown && SelectionActionId.SelectAllOnPage in shown)
            for (action in shown) compose.onNodeWithTag(SelectionTags.action(action)).performScrollIfItScrolls().assertIsDisplayed()
        }
    }

    /** Whether the card's rows have something to scroll to: the card was cut. */
    private fun rowsAreCut(): Boolean = compose.onAllNodes(hasAnyAncestor(hasTestTag(SelectionTags.MENU)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
        .fetchSemanticsNodes().any { it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f }

    private fun SemanticsNodeInteraction.performScrollIfItScrolls(): SemanticsNodeInteraction = also { runCatching { it.performScrollTo() } }

    private fun searchFor(session: DocumentSession, query: String): SearchController {
        val search = searchOf(session)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            search.open()
            search.model.setQuery(query)
        }
        compose.waitFor("the search marks") { search.model.state.hits.isNotEmpty() && !search.model.state.searching }
        Thread.sleep(800)
        return search
    }

    /**
     * Long-presses [word] once it is still: with the search just opened the keyboard comes up and the match is brought into view, and a finger aimed at where the word was selects nothing (day 6's one try on
     * `pdf-phone-360`). The press is made again if it was lost (it selects the same word if it did land).
     */
    private fun selectionOfWordAtRest(session: DocumentSession, word: String, page: Int = 0): SelectionController {
        val selection = selectionOf(session)
        val rect = compose.wordRect(session, word, page)
        fun point() = compose.screenPointOf(session, page, rect.centre.x, rect.centre.y)
        compose.waitFor("page ${page + 1} to be on the screen") { runCatching { point() }.isSuccess }
        var last = point()
        var still = 0
        val end = System.currentTimeMillis() + 15_000
        while (still < 3 && System.currentTimeMillis() < end) {
            Thread.sleep(300)
            compose.waitForIdle()
            val now = point()
            still = if ((now - last).getDistance() < 1f) still + 1 else 0
            last = now
        }
        TouchRetry.until(compose, "a long press on $word", waitMillis = 6_000, touch = {
            val p = point()
            longPressOn(session, word, page, at = p)
            "at ${p.x.toInt()},${p.y.toInt()}"
        }, effect = { selection.selection?.text == word })
        compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
        Thread.sleep(700)
        return selection
    }

    /** SH-07's card meets neither handle's knob (a circle of 8 dp under its line) nor any line of the selected text, as they are on the screen now. */
    private fun assertTheCardIsClearOfTheSelection(session: DocumentSession, selection: SelectionController, where: String) {
        // the tagged node is the card's rows; the card itself is 8 dp wider on every side
        val rows = menuBox() ?: throw AssertionError("$where: there is no card")
        val card = Box(rows.left - 8f * density, rows.top - 8f * density, rows.right + 8f * density, rows.bottom + 8f * density)
        fun meets(left: Float, top: Float, right: Float, bottom: Float) = right > card.left && left < card.right && bottom > card.top && top < card.bottom
        val radius = 8f * density
        for (start in listOf(true, false)) {
            val k = knob(session, selection, start)
            assertTrue("$where: the card $card meets the ${if (start) "start" else "end"} knob at (${k.x.toInt()},${k.y.toInt()})", !meets(k.x - radius, k.y - radius, k.x + radius, k.y + radius))
        }
        for (part in selection.selection!!.parts) {
            for (q in part.quads) {
                val corners = listOf(q.ulX to q.ulY, q.urX to q.urY, q.llX to q.llY, q.lrX to q.lrY).map { (x, y) -> compose.screenPointOf(session, part.page, x, y) }
                val left = corners.minOf { it.x }
                val top = corners.minOf { it.y }
                val right = corners.maxOf { it.x }
                val bottom = corners.maxOf { it.y }
                assertTrue("$where: the card $card lies on the selected text (${left.toInt()},${top.toInt()})-(${right.toInt()},${bottom.toInt()})", !meets(left, top, right, bottom))
            }
        }
    }

    // ---------------------------------------------------------------- the operator's answers: both handles, anywhere, sometimes nothing and sometimes ANOTHER WORD is selected

    /** A finger that lands, rests [holdMs] without moving (a person who presses a handle and waits a moment), then moves to [to] and lifts. */
    private fun fingerHold(from: Offset, to: Offset, holdMs: Long, steps: Int = 10, stepMs: Long = 40) {
        val total = holdMs + steps * stepMs + 700
        val end = System.currentTimeMillis() + total
        val thread = Thread {
            shell("input motionevent DOWN ${from.x.toInt()} ${from.y.toInt()}")
            Thread.sleep(holdMs)
            for (i in 1..steps) {
                Thread.sleep(stepMs)
                shell("input motionevent MOVE ${(from.x + (to.x - from.x) * i / steps).toInt()} ${(from.y + (to.y - from.y) * i / steps).toInt()}")
            }
            Thread.sleep(300)
            shell("input motionevent UP ${to.x.toInt()} ${to.y.toInt()}")
        }
        thread.start()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
        thread.join()
    }

    /** The place of the stem of a handle on the screen, [fraction] of the way from the corner of the line up to its top (0: the corner, 1: the top). */
    private fun stem(session: DocumentSession, selection: SelectionController, start: Boolean, fraction: Float): Offset {
        val parts = selection.selection!!.parts.filter { it.quads.isNotEmpty() }
        val part = if (start) parts.first() else parts.last()
        val q = if (start) part.quads.first() else part.quads.last()
        val corner = compose.screenPointOf(session, part.page, if (start) q.llX else q.lrX, if (start) q.llY else q.lrY)
        val top = compose.screenPointOf(session, part.page, if (start) q.ulX else q.urX, if (start) q.ulY else q.urY)
        return Offset(corner.x + (top.x - corner.x) * fraction, corner.y + (top.y - corner.y) * fraction)
    }

    private fun titleDoc() = SearchSelectSupport.small(3, width = 595, height = 842, fontPt = 36, raw = { "BT /F1 36 Tf 20 700 Td (Cacak Cuprija Sabac Zabalj) Tj ET" }) { "x" }

    /** The middle of the title line (page point 250, 142) at the middle of the window, so the words of the title are on the screen at any zoom. */
    private fun centreOnTheTitle(session: DocumentSession) {
        val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
        compose.blockingWithClock { viewer.centerOn(session, 0, 250f, 142f, 1f, 1f) }
        Thread.sleep(900)
    }

    /** (A) a person presses a handle and waits a moment before pulling: the hold is not a long press on the word under the finger. */
    @Test fun a_pressingTheKnobAndWaitingBeforeDraggingExtendsTheSelectionAndDoesNotStartANewOne() {
        compose.withOpenDocument(context, doc(2)) { session ->
            val selection = selectionOfWord(session, "Cuprija")
            val from = knob(session, selection, start = false)
            val to = Offset(from.x + 90f * density, from.y)
            fingerHold(from, to, holdMs = 900)
            Thread.sleep(1_500)
            val text = selection.selection?.text
            report("A: knob held 900 ms then dragged: the selection is '$text'")
            assertTrue("after holding the knob and dragging, the selection is '$text' (it must start with Cuprija and be longer)", text != null && text.startsWith("Cuprija") && text.length > "Cuprija".length)
        }
    }

    /** (A) and (B) together, on a title at 200%: the finger lands on the stem of the end handle (it is more than 28 dp from the knob), waits, pulls. */
    @Test fun b_theStemOfAHandleOnATitleAtTwoHundredPercentIsTakenAndAHoldOnItDoesNotSelectAnotherWord() {
        compose.withOpenDocument(context, titleDoc()) { session ->
            zoomIn(3)
            centreOnTheTitle(session)
            val selection = selectionOfWord(session, "Cuprija")
            val knobAt = knob(session, selection, start = false)
            // a finger on the stem's right side: the next word begins there
            val onStem = stem(session, selection, start = false, fraction = 0.8f).let { Offset(it.x + 6f * density, it.y) }
            val away = kotlin.math.hypot(onStem.x - knobAt.x, onStem.y - knobAt.y) / density
            report("B: the stem point is ${away.toInt()} dp from the knob's middle (the reach is 28 dp)")
            val to = Offset(onStem.x + 120f * density, onStem.y)
            fingerHold(onStem, to, holdMs = 900)
            Thread.sleep(1_500)
            val text = selection.selection?.text
            report("B: the stem ${away.toInt()} dp from the knob, held and dragged: the selection is '$text'")
            assertTrue("a finger on the stem (${away.toInt()} dp from the knob) held and dragged: the selection is '$text' (it must start with Cuprija and be longer; another word means a new selection was started)", text != null && text.startsWith("Cuprija") && text.length > "Cuprija".length)
        }
    }

    /** (B) the same without the hold: a plain drag from the stem of the START handle of a title. */
    @Test fun b2_theStemOfTheStartHandleOnATitleAtTwoHundredPercentIsTaken() {
        compose.withOpenDocument(context, titleDoc()) { session ->
            zoomIn(3)
            centreOnTheTitle(session)
            val selection = selectionOfWord(session, "Cuprija")
            val onStem = stem(session, selection, start = true, fraction = 0.8f)
            val to = Offset(onStem.x - 100f * density, onStem.y)
            finger(onStem, to)
            Thread.sleep(1_500)
            val text = selection.selection?.text
            report("B2: the start handle's stem, dragged: the selection is '$text'")
            assertTrue("a drag from the stem of the start handle: the selection is '$text' (it must end with Cuprija and be longer)", text != null && text.endsWith("Cuprija") && text.length > "Cuprija".length)
        }
    }

    /** (A) the operator's "another entire word close to the selection gets selected instead": a hold a little to the right of the end of the word (on the next word) is a press on the handle, not a long press on the next word. */
    @Test fun a2_aHoldJustBesideTheEndOfTheSelectedWordDoesNotSelectTheNextWord() {
        compose.withOpenDocument(context, titleDoc()) { session ->
            zoomIn(3)
            centreOnTheTitle(session)
            val selection = selectionOfWord(session, "Cuprija")
            val corner = stem(session, selection, start = false, fraction = 0.5f) // the middle of the line's end
            val beside = Offset(corner.x + 22f * density, corner.y) // on the next word
            val to = Offset(beside.x + 150f * density, beside.y)
            fingerHold(beside, to, holdMs = 900)
            Thread.sleep(1_500)
            val text = selection.selection?.text
            report("A2: a hold 22 dp beside the end of the word, then a drag: the selection is '$text'")
            assertTrue("a hold 22 dp beside the end of the word then a drag: the selection is '$text' (another word selected instead? it must start with Cuprija and be longer)", text != null && text.startsWith("Cuprija") && text.length > "Cuprija".length)
        }
    }
}
