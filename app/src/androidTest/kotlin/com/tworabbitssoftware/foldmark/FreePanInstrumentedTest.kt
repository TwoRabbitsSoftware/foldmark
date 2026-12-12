// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * F-11 free panning: a page wider than the window follows one finger in both directions at once, a fling goes on in both, at a page's side only the up and down part goes on, and a page that fits the window scrolls up and
 * down only. The pages are measured where they are on the screen (a page's position in the window), the finger is held still for a moment before it lifts (so that no fling is added to a drag), and every wait lets
 * the Compose clock run ([letTimePass]), not Thread.sleep.
 */
@RunWith(AndroidJUnit4::class)
class FreePanInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    /** Lets [millis] of real time pass with the Compose clock running (the v2 rule: delays and animations move only when the test syncs with Compose). */
    private fun letTimePass(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            runCatching { compose.waitForIdle() }
            runCatching { compose.mainClock.advanceTimeByFrame() }
            Thread.sleep(16)
        }
    }

    private val session get() = app().sessions.peek(MAIN_WINDOW)!!

    private val zoom get() = session.place.value.zoom

    private fun listSize() = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().size

    /** The first page that is on the screen, and where it is in the window. */
    private fun firstPage(): Pair<Int, Offset> {
        for (i in 0 until 3) {
            val nodes = compose.onAllNodesWithTag(ViewerTags.page(i)).fetchSemanticsNodes()
            if (nodes.isNotEmpty()) return i to nodes.first().positionInRoot
        }
        throw AssertionError("no page of the document is on the screen")
    }

    /** Opens the document; [zoomed]: at 250% (a double tap), so the page is wider than the window. */
    private fun open(zoomed: Boolean, body: () -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            compose.waitUntil(20_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            if (zoomed) {
                val size = listSize()
                compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.3f, size.height * 0.5f)) }
                compose.waitUntil(20_000) { zoom > 2.3f }
                letTimePass(1_000)
            }
            body()
        }
    }

    /** One finger down at ([fromX], [fromY]) in tenths of the list, moves by ([dx], [dy]) in ten steps, rests for a third of a second (no speed at the lift), lifts. */
    private fun drag(fromX: Float, fromY: Float, dx: Float, dy: Float) {
        val size = listSize()
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
            down(Offset(size.width * fromX, size.height * fromY))
            repeat(10) { moveBy(Offset(dx / 10, dy / 10), delayMillis = 16) }
            advanceEventTime(300)
            up()
        }
        letTimePass(600)
    }

    /** A quick swipe from ([fromX], [fromY]) by ([dx], [dy]), lifted at speed: a fling follows. */
    private fun swipeFast(fromX: Float, fromY: Float, dx: Float, dy: Float) {
        val size = listSize()
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
            val start = Offset(size.width * fromX, size.height * fromY)
            swipe(start, start + Offset(dx, dy), durationMillis = 90)
        }
    }

    /** Waits until the page has stopped moving (a fling's end), and returns where it stopped. */
    private fun settled(): Pair<Int, Offset> {
        var last = firstPage()
        var still = 0
        val end = System.currentTimeMillis() + 15_000
        while (still < 8 && System.currentTimeMillis() < end) {
            letTimePass(100)
            val now = firstPage()
            still = if (now == last) still + 1 else 0
            last = now
        }
        assertTrue("the page stopped moving (the fling ended)", still >= 8)
        return last
    }

    private fun assertNear(what: String, expected: Float, actual: Float, tolerance: Float = 2.5f) =
        assertTrue("$what: expected ${expected.toInt()} px, was ${actual.toInt()} px", abs(expected - actual) <= tolerance)

    // ---------------------------------------------------------------- zoomed

    @Test fun aDiagonalDragMovesThePageByTheFingersDxAndDyAtOnce() = open(zoomed = true) {
        val (index, before) = firstPage()
        drag(0.8f, 0.5f, dx = -300f, dy = -250f)
        val (indexAfter, after) = firstPage()
        assertEquals("the same page is measured", index, indexAfter)
        assertNear("sideways", -300f, after.x - before.x)
        assertNear("up and down", -250f, after.y - before.y)
    }

    @Test fun aDragTheOtherDiagonalMovesBothToo() = open(zoomed = true) {
        drag(0.8f, 0.5f, dx = -400f, dy = -300f) // down in the document and to the right first, so that every direction has room
        val (_, before) = firstPage()
        drag(0.3f, 0.5f, dx = 200f, dy = 150f)
        val (_, after) = firstPage()
        assertNear("sideways", 200f, after.x - before.x)
        assertNear("up and down", 150f, after.y - before.y)
    }

    @Test fun aDiagonalFlingGoesFurtherAlongBothAxes() = open(zoomed = true) {
        val (_, before) = firstPage()
        // the same finger path as the drag above, but lifted at speed
        swipeFast(0.8f, 0.5f, dx = -250f, dy = -300f)
        val (_, after) = settled()
        assertTrue("sideways: the fling went further than the finger (${before.x.toInt()} to ${after.x.toInt()} px, the finger moved -250)", after.x - before.x < -250f - 40f)
        assertTrue("up and down: the fling went further than the finger (${before.y.toInt()} to ${after.y.toInt()} px, the finger moved -300)", after.y - before.y < -300f - 40f)
    }

    @Test fun atThePagesLeftSideTheSidewaysPartStopsAndTheUpAndDownPartGoesOn() = open(zoomed = true) {
        drag(0.1f, 0.5f, dx = 900f, dy = 0f) // to the left edge (the page cannot go further right)
        drag(0.1f, 0.5f, dx = 900f, dy = 0f)
        val (_, atEdge) = firstPage()
        drag(0.3f, 0.5f, dx = 250f, dy = -300f)
        val (_, after) = firstPage()
        assertNear("sideways at the left edge", 0f, after.x - atEdge.x, 1.5f)
        assertNear("up and down goes on", -300f, after.y - atEdge.y)
    }

    @Test fun atThePagesRightSideTheSidewaysPartStopsAndTheUpAndDownPartGoesOn() = open(zoomed = true) {
        repeat(3) { drag(0.95f, 0.5f, dx = -900f, dy = 0f) } // to the right edge
        val (_, atEdge) = firstPage()
        drag(0.8f, 0.5f, dx = -250f, dy = -300f)
        val (_, after) = firstPage()
        assertNear("sideways at the right edge", 0f, after.x - atEdge.x, 1.5f)
        assertNear("up and down goes on", -300f, after.y - atEdge.y)
    }

    // ---------------------------------------------------------------- not zoomed

    @Test fun aPageThatFitsTheWidthMovesUpAndDownOnly() = open(zoomed = false) {
        val (index, before) = firstPage()
        drag(0.5f, 0.6f, dx = -250f, dy = -300f)
        val (indexAfter, after) = firstPage()
        assertEquals(index, indexAfter)
        assertNear("sideways: none", 0f, after.x - before.x, 1f)
        assertTrue("up and down: the page moved with the finger (${(after.y - before.y).toInt()} px)", after.y - before.y < -300f + 60f && after.y - before.y > -300f - 2f)
    }

    // ---------------------------------------------------------------- the other gestures, on a zoomed page

    private val context get() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    private fun shellFor(command: String, millis: Long) {
        val end = System.currentTimeMillis() + millis
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
    }

    /** Opens a one-line document, zooms in by a double tap on the word "Cuprija" itself (which keeps that place where it is), and runs [block] with the session. */
    private fun withZoomedWords(block: (com.tworabbitssoftware.foldmark.core.session.DocumentSession) -> Unit) {
        compose.withOpenDocument(context, SearchSelectSupport.small(1, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }) { session ->
            val at = compose.wordRect(session, "Cuprija", 0).centre
            val p = compose.screenPointOf(session, 0, at.x, at.y)
            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val local = Offset(p.x - list.positionOnScreen.x, p.y - list.positionOnScreen.y)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(local) }
            compose.waitFor("the page to be zoomed in") { zoom > 2.3f }
            letTimePass(1_000)
            block(session)
        }
    }

    private fun wordCentre(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, word: String): Offset {
        val c = compose.wordRect(session, word, 0).centre
        return compose.screenPointOf(session, 0, c.x, c.y)
    }

    /** A real long press on "Cuprija" (the finger rests 1.5 s), and the selection of that word with its menu. */
    private fun selectCuprija(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession): com.tworabbitssoftware.foldmark.feature.search.SelectionController {
        val selection = selectionOf(session)
        val press = wordCentre(session, "Cuprija")
        shellFor("input swipe ${press.x.toInt()} ${press.y.toInt()} ${press.x.toInt()} ${press.y.toInt()} 1500", 1_900)
        compose.waitFor("the selection of Cuprija") { selection.selection?.text == "Cuprija" }
        compose.waitFor("the menu") { compose.present(com.tworabbitssoftware.foldmark.feature.search.SelectionTags.MENU) }
        letTimePass(700)
        return selection
    }

    /** The screen place of the knob of the END handle of the selection. */
    private fun endKnob(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, selection: com.tworabbitssoftware.foldmark.feature.search.SelectionController): Offset {
        val part = selection.selection!!.parts.filter { it.quads.isNotEmpty() }.last()
        val q = part.quads.last()
        val corner = compose.screenPointOf(session, part.page, q.lrX, q.lrY)
        return Offset(corner.x, corner.y + 8f * context.resources.displayMetrics.density)
    }

    /** A selection handle is still dragged with a real swipe on a page wider than the window: the touch is the selection overlay's (it takes the handle's knob before the free pan sees it). */
    @Test fun aSelectionHandleIsStillDraggedOnAZoomedPage() = withZoomedWords { session ->
        val selection = selectCuprija(session)
        val from = endKnob(session, selection)
        val sabac = compose.wordRect(session, "Sabac", 0)
        val to = compose.screenPointOf(session, 0, sabac.right - 1f, (sabac.top + sabac.bottom) / 2f)
        shellFor("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 800", 1_200)
        compose.waitFor("the end handle to take the words along (selected: ${selection.selection?.text})") { selection.selection?.text?.contains("Sabac") == true }
        assertTrue(selection.selection!!.text, selection.selection!!.text.startsWith("Cuprija"))
    }

    /**
     * F-11 line 5: a handle dragged DIAGONALLY moves the handle (the selection grows over the next word) and the page stays where it is, in both axes: the knob's touch is the overlay's, so the free pan does not
     * take it. The finger goes across and down at once (a little below the text's middle at its end).
     */
    @Test fun aSelectionHandleDraggedDiagonallyMovesTheHandleAndNotThePage() = withZoomedWords { session ->
        val selection = selectCuprija(session)
        val pageBefore = firstPage().second
        val from = endKnob(session, selection)
        val sabac = compose.wordRect(session, "Sabac", 0)
        val middle = compose.screenPointOf(session, 0, sabac.right - 1f, (sabac.top + sabac.bottom) / 2f)
        val to = Offset(middle.x, middle.y + 10f * context.resources.displayMetrics.density)
        val thread = Thread {
            val steps = 10
            fun at(i: Int) = Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps)
            RealTouch.shell("input motionevent DOWN ${from.x.toInt()} ${from.y.toInt()}")
            for (i in 1..steps) {
                Thread.sleep(50)
                RealTouch.shell("input motionevent MOVE ${at(i).x.toInt()} ${at(i).y.toInt()}")
            }
            Thread.sleep(200)
            RealTouch.shell("input motionevent UP ${to.x.toInt()} ${to.y.toInt()}")
        }
        thread.start()
        compose.waitFor("the end handle to take the words along (selected: ${selection.selection?.text})", 40_000) { selection.selection?.text?.contains("Sabac") == true }
        thread.join()
        letTimePass(500)
        val pageAfter = firstPage().second
        assertNear("the page's sideways place", pageBefore.x, pageAfter.x, 2f)
        assertNear("the page's up and down place", pageBefore.y, pageAfter.y, 2f)
    }

    /**
     * MIN-1 of the review: a finger that rests past the long-press timeout and then moves is a long press that went on (the selection and its menu are there), not a pan: the page stays where it is. The finger goes
     * down on the word, rests for a second, and moves diagonally across 200 px.
     */
    @Test fun aLongPressThenMovingTheFingerDoesNotPanThePage() = withZoomedWords { session ->
        val selection = selectionOf(session)
        val press = wordCentre(session, "Cuprija")
        val pageBefore = firstPage().second
        val thread = Thread {
            RealTouch.shell("input motionevent DOWN ${press.x.toInt()} ${press.y.toInt()}")
            Thread.sleep(1_100)
            for (i in 1..8) {
                RealTouch.shell("input motionevent MOVE ${(press.x - 25 * i).toInt()} ${(press.y + 25 * i).toInt()}")
                Thread.sleep(40)
            }
            Thread.sleep(200)
            RealTouch.shell("input motionevent UP ${(press.x - 200).toInt()} ${(press.y + 200).toInt()}")
        }
        thread.start()
        compose.waitFor("the long press to select the word") { selection.selection?.text == "Cuprija" }
        thread.join()
        letTimePass(1_000)
        val pageAfter = firstPage().second
        assertNear("the page's sideways place", pageBefore.x, pageAfter.x, 2f)
        assertNear("the page's up and down place", pageBefore.y, pageAfter.y, 2f)
    }
}
