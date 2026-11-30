// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The handle fix's claim (a touch on a knob is the selection's before any control that floats over the pages) against the pen: **ink is asked first, the selection second** (the viewer's input order, WO-15,
 * unchanged), and the claim does not pass ink (`PageOverlay.wouldTake`). So with the pen on, **a stylus touch is ink's everywhere, a knob included** (a stroke that starts at the end of a selected line must
 * draw, not drag a handle), and with "Draw with stylus only" a **finger** is not ink's, so a finger on a knob takes the handle. Real events through the system's input, a stylus by its tool type.
 */
@RunWith(AndroidJUnit4::class)
class PenAndHandlesRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(400)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val density get() = context.resources.displayMetrics.density

    @Before fun setUp() {
        resetApp(compose)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            app().activeTool.tool = ToolKind.Select
            app().stylusPrefs.drawWithStylusOnly = false
            app().stylusOffer.notNow()
        }
    }

    @After fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            app().activeTool.tool = ToolKind.Select
            app().stylusPrefs.drawWithStylusOnly = false
        }
        resetApp(compose)
    }

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    private fun doc() = SearchSelectSupport.small(2, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    private fun inject(action: Int, at: Offset, tool: Int, downTime: Long) {
        val props = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = tool })
        val coords = arrayOf(MotionEvent.PointerCoords().also { it.x = at.x; it.y = at.y; it.pressure = 1f; it.size = 0.1f })
        val source = if (tool == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, source, 0)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /** One touch of [tool] from [from] to [to] in 12 steps. */
    private fun touch(from: Offset, to: Offset, tool: Int) {
        val downTime = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, from, tool, downTime)
        for (i in 1..12) {
            Thread.sleep(30)
            inject(MotionEvent.ACTION_MOVE, Offset(from.x + (to.x - from.x) * i / 12, from.y + (to.y - from.y) * i / 12), tool, downTime)
        }
        Thread.sleep(200)
        inject(MotionEvent.ACTION_UP, to, tool, downTime)
        Thread.sleep(1_200)
    }

    private fun longPressOn(session: DocumentSession, word: String) {
        val at = compose.wordRect(session, word, 0).centre
        val p = compose.screenPointOf(session, 0, at.x, at.y)
        val end = System.currentTimeMillis() + 1_900
        automation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
    }

    private fun selectedWithThePenChosen(session: DocumentSession): SelectionController {
        val selection = selectionOf(session)
        longPressOn(session, "Cuprija")
        compose.waitFor("the selection of Cuprija") { selection.selection?.text == "Cuprija" }
        compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
        Thread.sleep(700)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().activeTool.tool = ToolKind.Pen }
        Thread.sleep(700)
        assertTrue("the selection is still shown with the pen chosen", selection.selection?.text == "Cuprija")
        return selection
    }

    private fun knob(session: DocumentSession, selection: SelectionController): Offset {
        val part = selection.selection!!.parts.filter { it.quads.isNotEmpty() }.last()
        val q = part.quads.last()
        val corner = compose.screenPointOf(session, part.page, q.lrX, q.lrY)
        return Offset(corner.x, corner.y + 8f * density)
    }

    private fun inkTouches() = app().inkOverlays[MAIN_WINDOW]?.touchesTaken ?: -1

    @Test fun withThePenOnAStylusOnAKnobDrawsAndDoesNotDragTheHandle() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = selectedWithThePenChosen(session)
            val from = knob(session, selection)
            val before = inkTouches()
            touch(from, Offset(from.x + 90f * density, from.y), MotionEvent.TOOL_TYPE_STYLUS)
            assertTrue("ink took the stylus touch on the knob (touches ${before} -> ${inkTouches()})", inkTouches() > before)
            assertEquals("and the handle did not move", "Cuprija", selection.selection?.text)
        }
    }

    @Test fun withThePenOnAStylusElsewhereDraws() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = selectedWithThePenChosen(session)
            val k = knob(session, selection)
            val from = Offset(k.x, k.y + 300f * density)
            val before = inkTouches()
            touch(from, Offset(from.x + 90f * density, from.y), MotionEvent.TOOL_TYPE_STYLUS)
            assertTrue("ink took the stylus touch away from the knob (touches ${before} -> ${inkTouches()})", inkTouches() > before)
            assertEquals("the selection is as it was", "Cuprija", selection.selection?.text)
        }
    }

    @Test fun withThePenOnAndDrawWithStylusOnlyAFingerOnAKnobTakesTheHandle() {
        compose.withOpenDocument(context, doc()) { session ->
            val selection = selectedWithThePenChosen(session)
            InstrumentationRegistry.getInstrumentation().runOnMainSync { app().stylusPrefs.drawWithStylusOnly = true }
            val from = knob(session, selection)
            val before = inkTouches()
            touch(from, Offset(from.x + 90f * density, from.y), MotionEvent.TOOL_TYPE_FINGER)
            val text = selection.selection?.text
            assertTrue("a finger on the knob took the handle: the selection is '$text'", text != null && text.startsWith("Cuprija") && text.length > "Cuprija".length)
            assertEquals("ink took no touch of the finger", before, inkTouches())
        }
    }
}
