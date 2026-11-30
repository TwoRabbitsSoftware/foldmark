// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The operator's report (2026-11-21, a real phone): "When selecting text, only the initial selection works - the handles to expand selection don't seem to work."
 *
 * Every touch here goes through the system's input (`input swipe`, `input motionevent`), like a finger, with a page of real size (A4, 595 x 842 points) and text of a real size, not through Compose's
 * test input (which skips the system's timing of events). A handle is dragged on a page with the finger down for a while, as a person does.
 */
@RunWith(AndroidJUnit4::class)
class SelectionHandlesRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(400)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val density get() = context.resources.displayMetrics.density

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val words = "Cacak Cuprija Djurdjevdan Sabac Zabalj Ljig Valjevo Uzice Kraljevo Nis"

    /** An A4 document of [pages] pages, a line of words at the top of each (14 points, the size of a body of text). */
    private fun doc(pages: Int) = SearchSelectSupport.small(pages, width = 595, height = 842, fontPt = 14) { "$words ${it + 1}" }

    /** Runs [command] without waiting for it (the Compose clock must keep ticking), and waits until [millis] have passed (the finger is up again). */
    private fun shellFor(command: String, millis: Long) {
        val end = System.currentTimeMillis() + millis
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= end }
    }

    private fun longPressOn(session: DocumentSession, word: String, page: Int = 0) {
        val at = compose.wordRect(session, word, page).centre
        val p = compose.screenPointOf(session, page, at.x, at.y)
        shellFor("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500", 1_900)
    }

    /** The screen place of the knob of a handle: under the corner of the line (the start handle: the lower left of the first letter; the end handle: the lower right of the last). */
    private fun knob(session: DocumentSession, selection: SelectionController, start: Boolean): Offset {
        val parts = selection.selection!!.parts.filter { it.quads.isNotEmpty() }
        val part = if (start) parts.first() else parts.last()
        val q = if (start) part.quads.first() else part.quads.last()
        val corner = compose.screenPointOf(session, part.page, if (start) q.llX else q.lrX, if (start) q.llY else q.lrY)
        return Offset(corner.x, corner.y + 8f * density)
    }

    /** The screen place just inside the end of [word] (a drag that ends there has taken the whole word) and just inside its start. */
    private fun past(session: DocumentSession, word: String, page: Int = 0): Offset = wordRect(session, word, page).let { compose.screenPointOf(session, page, it.right - 1f, (it.top + it.bottom) / 2f) }

    private fun before(session: DocumentSession, word: String, page: Int = 0): Offset = wordRect(session, word, page).let { compose.screenPointOf(session, page, it.left + 1f, (it.top + it.bottom) / 2f) }

    private fun wordRect(session: DocumentSession, word: String, page: Int) = compose.wordRect(session, word, page)

    private fun selectionOfWord(session: DocumentSession, word: String, page: Int = 0): SelectionController {
        val selection = selectionOf(session)
        longPressOn(session, word, page)
        compose.waitFor("the selection of $word") { selection.selection?.text == word }
        compose.waitFor("the menu") { compose.present(SelectionTags.MENU) }
        Thread.sleep(700)
        return selection
    }

    @Test fun theEndHandleIsDraggedOverTheNextWordsWithARealSwipe() {
        compose.withOpenDocument(context, doc(1)) { session ->
            val selection = selectionOfWord(session, "Cuprija")
            val from = knob(session, selection, start = false)
            val to = past(session, "Sabac")
            shellFor("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 800", 1_200)
            compose.waitFor("the end handle to take the words along (selected: ${selection.selection?.text})") { selection.selection?.text?.contains("Sabac") == true }
            assertTrue(selection.selection!!.text, selection.selection!!.text.startsWith("Cuprija"))
        }
    }

    @Test fun theStartHandleIsDraggedBackOverThePreviousWordsWithARealSwipe() {
        compose.withOpenDocument(context, doc(1)) { session ->
            val selection = selectionOfWord(session, "Djurdjevdan")
            val from = knob(session, selection, start = true)
            val to = before(session, "Cacak")
            shellFor("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 800", 1_200)
            compose.waitFor("the start handle to take the words along (selected: ${selection.selection?.text})") { selection.selection?.text?.startsWith("Cacak") == true }
            assertTrue(selection.selection!!.text, selection.selection!!.text.endsWith("Djurdjevdan"))
        }
    }

    @Test fun theEndHandleIsDraggedWithSeparateTouchEventsAndPausesLikeAFinger() {
        compose.withOpenDocument(context, doc(1)) { session ->
            val selection = selectionOfWord(session, "Cuprija")
            val from = knob(session, selection, start = false)
            val to = past(session, "Ljig")
            val steps = 8
            val thread = Thread {
                fun at(i: Int) = Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps)
                RealTouch.shell("input motionevent DOWN ${from.x.toInt()} ${from.y.toInt()}")
                for (i in 1..steps) {
                    Thread.sleep(60)
                    RealTouch.shell("input motionevent MOVE ${at(i).x.toInt()} ${at(i).y.toInt()}")
                }
                Thread.sleep(200)
                RealTouch.shell("input motionevent UP ${to.x.toInt()} ${to.y.toInt()}")
            }
            thread.start()
            compose.waitFor("the end handle to take the words along (selected: ${selection.selection?.text})", 40_000) { selection.selection?.text?.contains("Ljig") == true }
            thread.join()
            assertTrue(selection.selection!!.text, selection.selection!!.text.startsWith("Cuprija"))
        }
    }

    @Test fun theEndHandleIsDraggedOntoTheNextPage() {
        // small pages (300 x 150 points), so that the next page is on the screen in a tall window and in a wide one
        compose.withOpenDocument(context, SearchSelectSupport.small(3, fontPt = 14) { "Valjevo Uzice ${it + 1}" }) { session ->
            val selection = selectionOfWord(session, "Valjevo")
            val from = knob(session, selection, start = false)
            val to = past(session, "Uzice", page = 1)
            shellFor("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 1000", 1_400)
            compose.waitFor("the selection to run over two pages (selected: ${selection.selection?.text})") { selection.selection?.parts?.size == 2 }
            assertTrue(selection.selection!!.text, selection.selection!!.text.startsWith("Valjevo"))
        }
    }

    /** A page of text as a real document has: [lines] lines of 20 words in 9 points. */
    private fun densePage() = SearchSelectSupport.small(1, width = 595, height = 842, fontPt = 9, lines = 58) { "$words $words" }

    /**
     * The engine answers one call at a time and a call that is waited for cannot be taken back: a handle dragged over a page of real text asks it a question at every move, and each question the next move
     * cancels is thrown away when it is answered. The selection must follow the finger **while it is still down**, at the pace the engine answers, not only when it is lifted.
     */
    @Test fun theSelectionFollowsTheFingerWhileItIsStillDownOnAPageOfRealText() {
        compose.withOpenDocument(context, densePage()) { session ->
            val selection = selectionOfWord(session, "Cuprija")
            val start = selection.selection!!.parts.first().quads.first()
            val farWord = compose.wordRect(session, "Sabac", page = 0, nth = 30)
            // how long the engine takes for a question like the ones a drag asks
            val took = LongArray(8) {
                val t0 = System.nanoTime()
                compose.blockingWithClock { session.textBetween(com.tworabbitssoftware.foldmark.engine.api.TextPoint(0, start.ulX + 1f, (start.ulY + start.llY) / 2f), com.tworabbitssoftware.foldmark.engine.api.TextPoint(0, farWord.centre.x, farWord.centre.y)) }
                (System.nanoTime() - t0) / 1_000_000
            }
            android.util.Log.i("FOLDMARK-HANDLES", "the engine's answers to a question over 30 lines took ${took.toList()} ms")
            val from = knob(session, selection, start = false)
            val to = compose.screenPointOf(session, 0, farWord.centre.x, farWord.centre.y)
            val initial = selection.selection!!.text
            val sent = System.currentTimeMillis()
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 2000").close()
            // The swipe lasts 2 s. While the finger is down the selection is watched all the time (the engine answers in 100 to 600 ms, so a single look at one moment may fall between two answers) and the
            // longest it was is kept; the watching stops well before the finger lifts (a lift asks the last question and would count as an answer to it).
            var longest = initial.length
            compose.waitFor("the finger to be nearly up (the longest selection so far: $longest letters)") {
                longest = maxOf(longest, selection.selection?.text?.length ?: 0)
                System.currentTimeMillis() >= sent + 1_700
            }
            val whileDown = longest
            compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= sent + 2_300 }
            compose.waitFor("the selection to be over many lines at the end (${selection.selection?.text?.length} letters; engine answers ${took.toList()} ms)", 20_000) { selection.selection!!.text.length > 600 }
            assertTrue("the selection followed the finger while it was down: ${initial.length} letters -> $whileDown letters (the engine's answers took ${took.toList()} ms)", whileDown > initial.length + 100)
        }
    }
}
