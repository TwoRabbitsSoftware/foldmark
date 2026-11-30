// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Round 3 of the handle fix (the architect's second read), with REAL input:
 *
 * - **MIN-4:** a drag that the system takes away without a cancel (the screen is rebuilt under the finger: a fold, an unfold, a rotation) must not leave the selection "dragging" for good, which
 *   swallowed every long press (no new word could be selected) until the selection was cleared;
 * - **probe 1:** a pinch that starts with one finger on a knob still zooms;
 * - **probe 2:** where the viewer says a knob is (in the window's pixels) is where it is on the screen, whatever lies above the pages (a bar that comes and goes moves the pages).
 */
@RunWith(AndroidJUnit4::class)
class HandlesRound3RealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(400)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val density get() = context.resources.displayMetrics.density

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    private fun doc() = SearchSelectSupport.small(2, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    /** A line low on the page (200 points from its top): in a wide window it is in the lower half of the screen, so the card goes to the top. */
    private fun lowLine() = SearchSelectSupport.small(2, width = 595, height = 842, fontPt = 14, raw = { "BT /F1 14 Tf 20 640 Td ($words) Tj ET" }) { "$words ${it + 1}" }

    private fun longPressOn(session: DocumentSession, word: String) {
        val at = compose.wordRect(session, word, 0).centre
        val p = compose.screenPointOf(session, 0, at.x, at.y)
        val end = System.currentTimeMillis() + 1_900
        automation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
    }

    private fun select(session: DocumentSession, word: String): SelectionController {
        val selection = selectionOf(session)
        longPressOn(session, word)
        compose.waitFor("the selection of $word") { selection.selection?.text == word }
        compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
        Thread.sleep(700)
        return selection
    }

    private fun endKnob(session: DocumentSession, selection: SelectionController): Offset {
        val part = selection.selection!!.parts.filter { it.quads.isNotEmpty() }.last()
        val q = part.quads.last()
        val corner = compose.screenPointOf(session, part.page, q.lrX, q.lrY)
        return Offset(corner.x, corner.y + 8f * density)
    }

    private class Finger(val id: Int, val x: Float, val y: Float)

    private fun inject(action: Int, fingers: List<Finger>, downTime: Long) {
        val props = Array(fingers.size) { i -> MotionEvent.PointerProperties().also { it.id = fingers[i].id; it.toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(fingers.size) { i -> MotionEvent.PointerCoords().also { it.x = fingers[i].x; it.y = fingers[i].y; it.pressure = 1f; it.size = 0.1f } }
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    private fun shell(command: String) = RealTouch.shell(command)

    // ---------------------------------------------------------------- MIN-4

    /**
     * A handle is being dragged and the viewer leaves the screen under the finger (here Settings takes the window's place, the document stays open in its session and the selection with it; a fold
     * that changes the panes, a rotation and a closing document do the same): the coroutine that follows the drag is cancelled, and the system sends no cancel for the touch. Before the fix the
     * selection stayed "dragging" for good: every long press was swallowed, so no new word could be selected, and the card stopped following the knobs, until the selection was cleared.
     */
    @Test fun aDragCutOffByTheViewerLeavingTheScreenLeavesNothingDraggingAndANewWordCanBeSelected() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = select(session, "Cuprija")
            val from = endKnob(session, selection)
            shell("input motionevent DOWN ${from.x.toInt()} ${from.y.toInt()}")
            for (i in 1..4) {
                Thread.sleep(40)
                shell("input motionevent MOVE ${(from.x + 4 * i * density).toInt()} ${from.y.toInt()}")
            }
            compose.waitFor("the handle to be dragged") { selection.dragging }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().settings.open() }
            compose.waitFor("the viewer to be off the screen") { !compose.present(ViewerTags.LIST) }
            shell("input motionevent UP ${(from.x + 4 * 4 * density).toInt()} ${from.y.toInt()}")
            Thread.sleep(500)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().settings.close() }
            compose.waitFor("the viewer to be back") { compose.present(ViewerTags.page(0)) }
            Thread.sleep(1_000)
            android.util.Log.i("FOLDMARK-HANDLE-PROBE", "after the viewer left under a drag: dragging=${selection.dragging}, selection '${selection.selection?.text}'")
            assertFalse("nothing is being dragged any more (the drag was cut off, not ended)", selection.dragging)
            // a long press on a word elsewhere selects it (before the fix: every long press was swallowed)
            longPressOn(session, "Uzice")
            compose.waitFor("a new selection on Uzice (the long press was not swallowed); the selection is '${selection.selection?.text}'") { selection.selection?.text == "Uzice" }
        }
    }

    // ---------------------------------------------------------------- probe 1: a pinch that starts on a knob

    /** Two fingers: the first stays at [first], the second starts at [other] and moves away from it, then both lift. Returns the zoom before and after. */
    private fun pinchFrom(session: DocumentSession, first: Offset, other: Offset): Pair<Float, Float> {
        val before = session.place.value.zoom
        fun two(spread: Float) = listOf(Finger(0, first.x, first.y), Finger(1, other.x + spread, other.y))
        val downTime = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, first.x, first.y)), downTime)
        Thread.sleep(40)
        inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(0f), downTime)
        for (i in 1..14) {
            Thread.sleep(16)
            inject(MotionEvent.ACTION_MOVE, two(20f * i), downTime)
        }
        inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(20f * 14), downTime)
        inject(MotionEvent.ACTION_UP, listOf(Finger(0, first.x, first.y)), downTime)
        // the Compose clock moves only while the test waits on it: the zoom is applied when the pinch has ended and the clock has run
        runCatching { compose.waitFor("the zoom to change", 6_000) { session.place.value.zoom > before * 1.2f } }
        compose.waitForIdle()
        return before to session.place.value.zoom
    }

    @Test fun aPinchWithNothingSelectedZoomsThePage_theFirstControl() {
        compose.withOpenDocument(context, doc()) { session ->
            val centre = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().let { Offset(it.positionOnScreen.x + it.size.width * 0.4f, it.positionOnScreen.y + it.size.height * 0.5f) }
            val (before, after) = pinchFrom(session, centre, Offset(centre.x + 150f, centre.y + 40f))
            android.util.Log.i("FOLDMARK-HANDLE-PROBE", "PROBE pinch with no selection: zoom $before -> $after")
            assertTrue("the first control pinch zoomed the page: $before -> $after", after > before * 1.2f)
        }
    }

    @Test fun aPinchWithTheFirstFingerAwayFromAnyKnobZoomsThePage_theControl() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = select(session, "Cuprija")
            val knob = endKnob(session, selection)
            val (before, after) = pinchFrom(session, Offset(knob.x, knob.y + 500f), Offset(knob.x + 150f, knob.y + 540f))
            android.util.Log.i("FOLDMARK-HANDLE-PROBE", "PROBE pinch away from a knob: zoom $before -> $after")
            assertTrue("the control pinch zoomed the page: $before -> $after", after > before * 1.2f)
        }
    }

    @Test fun aPinchThatStartsWithOneFingerOnAKnobStillZoomsThePage() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = select(session, "Cuprija")
            val knob = endKnob(session, selection)
            val (before, after) = pinchFrom(session, knob, Offset(knob.x + 150f, knob.y + 40f))
            android.util.Log.i("FOLDMARK-HANDLE-PROBE", "PROBE pinch from a knob: zoom $before -> $after, selection '${selection.selection?.text}', dragging ${selection.dragging}")
            assertTrue("the pinch that began with a finger on a knob zoomed the page: $before -> $after", after > before * 1.2f)
            assertFalse("nothing is left dragging", selection.dragging)
        }
    }

    // ---------------------------------------------------------------- probe 2: what lies above the pages

    @Test fun whereTheViewerSaysAKnobIsIsWhereItIsWhateverLiesAbovePages() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = select(session, "Cuprija")
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            val part = selection.selection!!.parts.filter { it.quads.isNotEmpty() }.last()
            val q = part.quads.last()
            fun difference(): Offset {
                val onScreen = compose.screenPointOf(session, part.page, q.lrX, q.lrY)
                val inRoot = state.pointInRoot(part.page, q.lrX, q.lrY) ?: throw AssertionError("the viewer has no place for the knob")
                return Offset(onScreen.x - inRoot.x, onScreen.y - inRoot.y)
            }
            val withBars = difference()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { state.barsShown = false }
            Thread.sleep(1_200)
            val withoutBars = difference()
            InstrumentationRegistry.getInstrumentation().runOnMainSync { state.barsShown = true }
            Thread.sleep(1_200)
            val backAgain = difference()
            android.util.Log.i("FOLDMARK-HANDLE-PROBE", "PROBE pointInRoot: screen minus root with the bars ${withBars}, without ${withoutBars}, back ${backAgain}")
            assertEquals("x", withBars.x, withoutBars.x, 1.5f)
            assertEquals("y: the same difference with the top bar gone (the pages moved, and the viewer's answer moved with them)", withBars.y, withoutBars.y, 1.5f)
            assertEquals("y again", withBars.y, backAgain.y, 1.5f)
        }
    }

    // ---------------------------------------------------------------- MIN-1, the top edge

    /**
     * In a window of compact height (a phone on its side) the bars are off while reading and the page area may reach under the status bar: the card docked at the top must not lie under it
     * (the reviewer's note on MIN-1: the check's top gap is a plain 8 dp, the drawing's is not necessarily the same). Where the card is, against the status bar, with real layout.
     */
    @Test fun inALandscapeWindowTheTopCardIsNotUnderTheStatusBar() {
        RealTouch.withSystemBars(threeButton = false, landscape = true) {
            val provider = DeviceProvider(context, "normal", lowLine())
            val intent = android.content.Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
            androidx.test.core.app.ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                RealTouch.safeArea(scenario) // waits until the Activity is turned the way the display was asked for
                compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
                val session = app().sessions.peek(MAIN_WINDOW)!!
                compose.waitFor("the document to be open") { session.state.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
                compose.waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
                Thread.sleep(1_000)
                val selection = select(session, "Cuprija")
                val menu = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(SelectionTags.MENU)).fetchSemanticsNodes().first()
                val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                val statusBar = if (id > 0) context.resources.getDimensionPixelSize(id) else 0
                val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
                android.util.Log.i("FOLDMARK-HANDLE-PROBE", "landscape: list ${list.size.width}x${list.size.height} at ${list.positionOnScreen.y}, card top ${menu.positionOnScreen.y}, status bar ${statusBar} px, menuAtBottom ${selection.menuAtBottom}")
                assertTrue("the window is landscape (the list is ${list.size.width} x ${list.size.height})", list.size.width > list.size.height)
                // a window that is landscape but tall enough for the bars (the unfolded pdf-fold) docks this card at the bottom: nothing to check there
                org.junit.Assume.assumeFalse("the card is docked at the bottom in this window (list ${list.size.width} x ${list.size.height})", selection.menuAtBottom)
                assertTrue("the top card (top ${menu.positionOnScreen.y}) is below the status bar ($statusBar px)", menu.positionOnScreen.y >= statusBar - 1f)
            }
        }
    }

    // ---------------------------------------------------------------- MIN-3: the half-open fold

    /** The card of SH-07 on a half-open fold (book posture, a vertical hinge): it is inside the page pane, beside the page, never across the hinge (06 rule 1, SH-07 "not across the fold"). */
    @Test fun inBookPostureTheCardIsInThePagePaneAndNotAcrossTheHinge() {
        val states = Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(RealTouch.shell("cmd device_state print-states")).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
        val half = states.firstOrNull { it.second.contains("HALF") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        DeviceKind.assumeEmulator("puts the device in a half-open fold state with cmd device_state")
        org.junit.Assume.assumeTrue("this device has no half-open state: $states", half != null && opened != null)
        try {
            RealTouch.shell("cmd device_state state $half")
            Thread.sleep(2_500)
            RealTouch.shell("input keyevent KEYCODE_WAKEUP")
            compose.withOpenDocument(context, doc()) { session ->
                val state = app().viewerStates.peek(MAIN_WINDOW)!!
                compose.waitFor("the fold to separate the window (the viewer knows the pages' pane)") { state.foldSplit != null }
                val split = state.foldSplit!!
                val selection = select(session, "Cuprija")
                val menu = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(SelectionTags.MENU)).fetchSemanticsNodes().first()
                val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
                val card = androidx.compose.ui.geometry.Rect(menu.positionOnScreen.x, menu.positionOnScreen.y, menu.positionOnScreen.x + menu.size.width, menu.positionOnScreen.y + menu.size.height)
                val pane = androidx.compose.ui.geometry.Rect(list.positionOnScreen.x, list.positionOnScreen.y, list.positionOnScreen.x + list.size.width, list.positionOnScreen.y + list.size.height)
                android.util.Log.i("FOLDMARK-HANDLE-PROBE", "book posture: $split, page pane on screen $pane, card on screen $card, selection '${selection.selection?.text}'")
                assertTrue("the card $card lies inside the page pane $pane (the hinge is outside it)", card.left >= pane.left - 1f && card.right <= pane.right + 1f)
            }
        } finally {
            runCatching { RealTouch.shell("cmd device_state reset") }
            runCatching { opened?.let { RealTouch.shell("cmd device_state state $it") } }
            runCatching { RealTouch.shell("cmd device_state reset") }
        }
    }
}
