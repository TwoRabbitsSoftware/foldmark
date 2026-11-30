// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OverlayLayer
import com.tworabbitssoftware.foldmark.feature.viewer.PageGesture
import com.tworabbitssoftware.foldmark.feature.viewer.PageOverlay
import com.tworabbitssoftware.foldmark.feature.viewer.PageSpace
import com.tworabbitssoftware.foldmark.feature.viewer.PageTouch
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.flow.toList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * WO-15 (m3a-search-engine): the viewer's page overlay on the real screen. An overlay drawn at a search hit's shapes stays on its word after the hit was brought to the centre, after a
 * zoom and after a fold; and the input order with three stand-in contributions (search marks, a selection with a handle, ink), all active: a one-finger drag goes to ink; with no ink,
 * a touch on the handle goes to the selection and a tap on a mark to the search; a two-finger drag scrolls the viewer in every case.
 */
@RunWith(AndroidJUnit4::class)
class PageOverlayInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    /** A test that fails leaves a picture of the screen in the evidence folder, so a failure on a phone nobody holds can be looked at. */
    @get:Rule val failureShot = object : org.junit.rules.TestWatcher() {
        override fun failed(e: Throwable?, description: org.junit.runner.Description?) {
            runCatching {
                val dir = java.io.File(context.getExternalFilesDir("evidence"), "overlay").also { it.mkdirs() }
                java.io.FileOutputStream(java.io.File(dir, "failed-${description?.methodName}.png")).use { screenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        try {
            setOverlays(emptyList())
            if (DeviceKind.mayChange) runCatching { RealTouch.shell("cmd device_state state reset") }
        } finally {
            resetApp(compose)
        }
    }

    /** The overlays are Compose state: set on the main thread, as the app would. */
    private fun setOverlays(list: List<PageOverlay>) = instrumentation.runOnMainSync { app().pageOverlays = list }

    /** What the person does after waking the folded phone: the screen is woken and unlocked. */
    private fun wake() {
        RealTouch.shell("input keyevent KEYCODE_WAKEUP")
        RealTouch.shell("wm dismiss-keyguard")
        Thread.sleep(800)
    }

    /** The app is brought back to the front, the same Activity (its task is still there with the same document). */
    private fun bringAppBack() {
        val top = RealTouch.shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
        if ("${app().packageName}/.MainActivity" in top) return
        RealTouch.shell("am start -f 0x20000 -n ${app().packageName}/.MainActivity")
        Thread.sleep(1_000)
    }

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun withDocument(pages: Int, block: (session: DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = pages))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            Thread.sleep(800)
            compose.waitForIdle()
            try {
                block(session)
            } catch (t: Throwable) {
                // the picture of the screen at the moment of the failure (the watcher's picture is taken after the document was closed)
                runCatching {
                    val dir = java.io.File(context.getExternalFilesDir("evidence"), "overlay").also { it.mkdirs() }
                    java.io.FileOutputStream(java.io.File(dir, "at-failure.png")).use { screenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                throw t
            }
        }
    }

    // ---------------------------------------------------------------- stand-in contributions

    /** A stand-in contribution: it draws [quads] of [drawPage] in [color] (a 3 px outline), takes the touches [takes] says yes to, and counts what it was told. */
    private class StandIn(
        override val layer: OverlayLayer,
        private val drags: Boolean,
        private val color: Color? = null,
        private val quads: List<Quad> = emptyList(),
        private val drawPage: Int = 0,
        private val takes: (PageTouch) -> Boolean = { false },
    ) : PageOverlay {
        val offered = AtomicInteger()
        val began = AtomicInteger()
        val moves = AtomicInteger()
        val ends = AtomicInteger()
        val cancels = AtomicInteger()
        val longPresses = AtomicInteger()

        override fun longPress(touch: PageTouch): Boolean {
            longPresses.incrementAndGet()
            return false
        }

        override fun draw(scope: DrawScope, page: Int, space: PageSpace) {
            if (color == null || page != drawPage) return
            for (q in quads) {
                val path = Path().apply {
                    val a = space.toPixels(q.ulX, q.ulY)
                    val b = space.toPixels(q.urX, q.urY)
                    val c = space.toPixels(q.lrX, q.lrY)
                    val d = space.toPixels(q.llX, q.llY)
                    moveTo(a.x, a.y)
                    lineTo(b.x, b.y)
                    lineTo(c.x, c.y)
                    lineTo(d.x, d.y)
                    close()
                }
                scope.drawPath(path, color, style = Stroke(width = 3f))
            }
        }

        override fun touch(touch: PageTouch): PageGesture? {
            offered.incrementAndGet()
            if (!takes(touch)) return null
            began.incrementAndGet()
            return object : PageGesture {
                override val takesDrags = drags
                override fun moved(page: Int, x: Float, y: Float) {
                    moves.incrementAndGet()
                }

                override fun ended(page: Int, x: Float, y: Float) {
                    ends.incrementAndGet()
                }

                override fun cancelled() {
                    cancels.incrementAndGet()
                }
            }
        }
    }

    // ---------------------------------------------------------------- geometry

    private fun pageNode(page: Int) = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()

    private fun listNode() = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()

    /** A point of a page in PDF points, as an offset local to the page list (what a touch of the list is given in). */
    private fun listOffset(page: Int, xPt: Float, yPt: Float): Offset {
        val node = pageNode(page)
        val list = listNode()
        val scale = node.size.width / PAGE_WIDTH_PT
        return Offset(node.positionInRoot.x - list.positionInRoot.x + xPt * scale, node.positionInRoot.y - list.positionInRoot.y + yPt * scale)
    }

    /** A point of the page list by fractions of its size, as a list-local offset: it is inside the window whatever the window's size (a point of the page in PDF points may not be). */
    private fun inList(fx: Float, fy: Float): Offset = listNode().size.let { Offset(it.width * fx, it.height * fy) }

    private fun quadCentre(q: Quad) = Offset((q.ulX + q.urX + q.llX + q.lrX) / 4f, (q.ulY + q.urY + q.llY + q.lrY) / 4f)

    private fun hitQuad(session: DocumentSession, page: Int): Quad =
        compose.blockingWithClock { session.search("cacak").toList() }.flatMap { it.hits }.first { it.page == page }.quads.single()

    private fun placeNow() = app().sessions.peek(MAIN_WINDOW)!!.place.value

    // ---------------------------------------------------------------- the picture

    private class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        override fun toString() = "($left,$top)-($right,$bottom)"
    }

    private fun screenshot(): Bitmap = instrumentation.uiAutomation.takeScreenshot()

    /** The bounding box of the stand-in's magenta outline in [bitmap], or null when there is none. */
    private fun outline(bitmap: Bitmap): Box? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = -1
        var b = -1
        var count = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = pixels[y * w + x]
                val red = (p shr 16) and 0xFF
                val green = (p shr 8) and 0xFF
                val blue = p and 0xFF
                if (red > 200 && green < 70 && blue > 200) {
                    count++
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                }
            }
        }
        return if (count < 20) null else Box(l, t, r, b)
    }

    /** The dark pixels (the page's text) inside [box], shrunk by the outline's width: their count and bounding box. */
    private fun inkIn(bitmap: Bitmap, box: Box): Pair<Int, Box?> {
        val inset = 5
        val w = bitmap.width
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = -1
        var b = -1
        var count = 0
        val row = IntArray(w)
        for (y in (box.top + inset)..(box.bottom - inset)) {
            if (y < 0 || y >= bitmap.height) continue
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in (box.left + inset)..(box.right - inset)) {
                if (x < 0 || x >= w) continue
                val p = row[x]
                val lum = (((p shr 16) and 0xFF) * 3 + ((p shr 8) and 0xFF) * 6 + (p and 0xFF)) / 10
                if (lum < 110) {
                    count++
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    if (y > b) b = y
                }
            }
        }
        return count to (if (count == 0) null else Box(l, t, r, b))
    }

    /** The outline is there and the word's letters are inside it: it is on the word, not beside it. */
    private fun assertOutlineOnTheWord(what: String): Box {
        // the scroll that brings the word to the middle (and a fold's relayout) can take a moment, more on a wide window: look for up to 12 seconds
        // Not only until the outline is on the screen but until it is ON THE WORD: a screenshot taken while the outline is still sliding in shows it cut off at the screen's edge, a few pixels
        // wide, with little text inside (viewer-flakes: once in a whole suite, "after a zoom: little text inside the outline (0,2142)-(11,2213)"). The last look is the one that is judged.
        fun onTheWord(box: Box?, count: Int, ink: Box?) = box != null && ink != null && count >= 40 && ink.width >= box.width * 0.55f && ink.height >= box.height * 0.35f
        var shot = screenshot()
        var box = outline(shot)
        var (count, ink) = if (box == null) 0 to null else inkIn(shot, box)
        val until = System.currentTimeMillis() + 12_000
        while (!onTheWord(box, count, ink) && System.currentTimeMillis() < until) {
            Thread.sleep(500)
            shot = screenshot()
            box = outline(shot)
            val look = if (box == null) 0 to null else inkIn(shot, box)
            count = look.first
            ink = look.second
        }
        if (box == null) throw AssertionError("$what: the overlay's outline is not on the screen")
        Log.i("OVERLAY", "$what: outline $box, $count dark pixels, ink ${ink ?: "none"}")
        assertNotNull("$what: no text inside the outline $box", ink)
        assertTrue("$what: little text inside the outline $box ($count pixels)", count >= 40)
        assertTrue("$what: the word ${ink} fills the outline $box (it is on the word)", ink!!.width >= box.width * 0.55f && ink.height >= box.height * 0.35f)
        return box
    }

    // ---------------------------------------------------------------- the overlay stays on its word

    private fun zoomInTwice() {
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        waitFor("the menu") { present(MenuTags.MENU) }
        compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
        compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
        RealTouch.back()
        waitFor("the menu to close") { !present(MenuTags.MENU) }
        Thread.sleep(1_200)
        compose.waitForIdle()
    }

    @Test fun anOverlayDrawnAtAHitsShapesStaysOnItsWordWhenCentredAndAfterAZoom() {
        withDocument(5) { session ->
            val quad = hitQuad(session, 2)
            setOverlays(listOf(StandIn(OverlayLayer.SearchMarks, drags = false, color = Color.Magenta, quads = listOf(quad), drawPage = 2)))
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            val bounds = floatArrayOf(minOf(quad.ulX, quad.llX), minOf(quad.ulY, quad.urY), maxOf(quad.urX, quad.lrX), maxOf(quad.llY, quad.lrY))
            compose.blockingWithClock { state.centerOn(session, 2, bounds[0], bounds[1], bounds[2], bounds[3]) }
            Thread.sleep(1_500)
            compose.waitForIdle()
            assertEquals("the hit's page is the page in the window's middle", 2, placeNow().page)
            val centred = assertOutlineOnTheWord("centred")
            // the match is in the middle of the page area (F-30: the first match is centred): the middle of the list, up or down by a tenth of it
            val list = listNode()
            val listMiddle = list.positionOnScreen.y + list.size.height / 2f
            assertTrue("the outline's middle ${(centred.top + centred.bottom) / 2} is about the list's middle $listMiddle", abs((centred.top + centred.bottom) / 2f - listMiddle) < list.size.height * 0.1f)
            zoomInTwice()
            // a zoom about the middle of the window moves a word near the page's left edge out of it: the match is brought to the middle again, now sideways too (the page is wider than the window)
            compose.blockingWithClock { state.centerOn(session, 2, bounds[0], bounds[1], bounds[2], bounds[3]) }
            Thread.sleep(1_500)
            compose.waitForIdle()
            assertOutlineOnTheWord("after a zoom")
        }
    }

    @Test fun centringAHitOnAnotherPageRecordsAJumpBackStep() {
        withDocument(5) { session ->
            val quad = hitQuad(session, 3)
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            assertEquals(0, state.jumps.size)
            compose.blockingWithClock { state.centerOn(session, 3, quad.ulX, quad.ulY, quad.lrX, quad.lrY) }
            Thread.sleep(1_200)
            compose.waitForIdle()
            assertEquals(3, placeNow().page)
            assertEquals("a jump from page 1 to page 4 can be undone", 1, state.jumps.size)
            compose.blockingWithClock { state.centerOn(session, 3, quad.ulX, quad.ulY, quad.lrX, quad.lrY) }
            assertEquals("centring again on the page the reader is on is no new jump", 1, state.jumps.size)
        }
    }

    @Test fun theOverlayStaysOnItsWordAfterAFoldAndAnUnfold() {
        val states = Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(RealTouch.shell("cmd device_state print-states")).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
        val closed = states.firstOrNull { it.second.contains("CLOSED") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        DeviceKind.assumeEmulator("folds the device with cmd device_state")
        assumeTrue("this device cannot fold: $states", closed != null && opened != null)
        RealTouch.shell("cmd device_state state $opened")
        Thread.sleep(1_500)
        withDocument(5) { session ->
            val quad = hitQuad(session, 1)
            setOverlays(listOf(StandIn(OverlayLayer.SearchMarks, drags = false, color = Color.Magenta, quads = listOf(quad), drawPage = 1)))
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            compose.blockingWithClock { state.centerOn(session, 1, quad.ulX, quad.ulY, quad.lrX, quad.lrY) }
            Thread.sleep(1_500)
            compose.waitForIdle()
            assertOutlineOnTheWord("unfolded")
            repeat(2) { round ->
                RealTouch.shell("cmd device_state state $closed")
                Thread.sleep(2_500)
                wake()
                RealTouch.shell("cmd device_state state $opened")
                Thread.sleep(2_500)
                wake()
                bringAppBack()
                waitFor("the page after the fold") { present(ViewerTags.page(1)) }
                Thread.sleep(1_000)
                compose.waitForIdle()
                assertOutlineOnTheWord("after fold and unfold ${round + 1}")
            }
        }
    }

    // ---------------------------------------------------------------- the input order

    /** Three stand-ins: ink (takes every touch while [inkOn]), a selection (takes a touch within 25 points of the handle), and marks (takes a touch on the mark). */
    private class Trio(markQuad: Quad) {
        @Volatile var inkOn = true
        val ink = StandIn(OverlayLayer.Ink, drags = true) { inkOn }
        val selection = StandIn(OverlayLayer.Selection, drags = true) { t -> t.page == 0 && abs(t.x - HANDLE_X) < 25f && abs(t.y - HANDLE_Y) < 25f }
        val marks = StandIn(OverlayLayer.SearchMarks, drags = false) { t ->
            t.page == 0 && t.x in minOf(markQuad.ulX, markQuad.llX)..maxOf(markQuad.urX, markQuad.lrX) && t.y in minOf(markQuad.ulY, markQuad.urY)..maxOf(markQuad.llY, markQuad.lrY)
        }
        val all get() = listOf(marks, selection, ink)
    }

    private fun withTrio(block: (Trio, DocumentSession) -> Unit) {
        withDocument(4) { session ->
            val trio = Trio(hitQuad(session, 0))
            setOverlays(trio.all)
            compose.waitForIdle()
            block(trio, session)
        }
    }

    private fun drag(from: Offset, to: Offset) = compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { swipe(from, to, durationMillis = 400) }

    private fun tap(at: Offset) = compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { down(at); advanceEventTime(60); up() }

    private fun twoFingerDrag(a: Offset, b: Offset, dy: Float) = compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
        down(0, a)
        down(1, b)
        val steps = 12
        repeat(steps) {
            advanceEventTime(16)
            updatePointerBy(0, Offset(0f, dy / steps))
            updatePointerBy(1, Offset(0f, dy / steps))
            move()
        }
        up(0)
        up(1)
    }

    private fun scrolled(before: com.tworabbitssoftware.foldmark.core.model.Place, after: com.tworabbitssoftware.foldmark.core.model.Place): Boolean =
        before.page != after.page || abs(before.centerY - after.centerY) > 0.02f

    @Test fun aOneFingerDragGoesToInkAndThePageDoesNotScroll() = withTrio { trio, _ ->
        val before = placeNow()
        drag(inList(0.4f, 0.55f), inList(0.4f, 0.2f))
        compose.waitForIdle()
        assertEquals("ink took the touch", 1, trio.ink.began.get())
        assertTrue("and its moves: ${trio.ink.moves.get()}", trio.ink.moves.get() > 3)
        assertEquals(1, trio.ink.ends.get())
        assertEquals("the others were never asked: ink is first", 0, trio.selection.offered.get() + trio.marks.offered.get())
        assertFalse("the page did not scroll under the pen: $before then ${placeNow()}", scrolled(before, placeNow()))
    }

    @Test fun withNoInkATouchOnTheHandleGoesToTheSelectionNotToTheMarksOrTheViewer() = withTrio { trio, _ ->
        trio.inkOn = false
        val before = placeNow()
        drag(listOffset(0, HANDLE_X, HANDLE_Y), listOffset(0, HANDLE_X, HANDLE_Y + 150f))
        compose.waitForIdle()
        assertEquals("ink was asked and declined", 1, trio.ink.offered.get())
        assertEquals(0, trio.ink.began.get())
        assertEquals("the selection took it", 1, trio.selection.began.get())
        assertTrue(trio.selection.moves.get() > 3)
        assertEquals("the marks were never asked", 0, trio.marks.offered.get())
        assertFalse("and the page did not scroll", scrolled(before, placeNow()))
    }

    @Test fun withNoInkATapOnAMarkGoesToTheSearchAndTheViewerDoesNotSeeIt() = withTrio { trio, session ->
        trio.inkOn = false
        assertTrue("the bars are shown", present(NavigationTags.TOP_BAR))
        tap(listOffset(0, quadCentre(hitQuad(session, 0)).x, quadCentre(hitQuad(session, 0)).y))
        compose.waitForIdle()
        Thread.sleep(500)
        assertEquals("asked in the order ink, selection, marks", listOf(1, 1, 1), listOf(trio.ink.offered.get(), trio.selection.offered.get(), trio.marks.offered.get()))
        assertEquals("the marks took the tap", 1, trio.marks.ends.get())
        assertTrue("the viewer did not take it as a tap on the page: the bars are still shown", present(NavigationTags.TOP_BAR))
    }

    @Test fun aTapOnPlainPageIsTheViewersAndTurnsTheBarsOff() = withTrio { trio, _ ->
        trio.inkOn = false
        assertTrue(present(NavigationTags.TOP_BAR))
        tap(inList(0.4f, 0.6f))
        compose.waitForIdle()
        waitFor("the viewer's tap to turn the bars off") { !present(NavigationTags.TOP_BAR) }
        assertEquals("nobody took it", 0, trio.ink.began.get() + trio.selection.began.get() + trio.marks.began.get())
    }

    @Test fun aDragThatStartsOnAMarkScrollsThePageAndTheMarkNeverGetsATap() = withTrio { trio, session ->
        trio.inkOn = false
        val before = placeNow()
        val centre = quadCentre(hitQuad(session, 0))
        val from = listOffset(0, centre.x, centre.y)
        drag(from, from.copy(y = from.y - 300f))
        compose.waitForIdle()
        assertEquals("the marks were offered it", 1, trio.marks.began.get())
        assertEquals("and gave it up when the finger moved", 1, trio.marks.cancels.get())
        assertEquals(0, trio.marks.ends.get())
        assertTrue("the page scrolled: $before then ${placeNow()}", scrolled(before, placeNow()))
    }

    private fun twoFingerStartingOn(name: String, trio: Trio, at: Offset) {
        val before = placeNow()
        val began = trio.all.sumOf { it.began.get() }
        // the second finger goes to the side with room (the page scrubber is at the right edge: a finger on it would be the scrubber's)
        val width = listNode().size.width
        twoFingerDrag(at, at.copy(x = if (at.x > width / 2f) at.x - 120f else at.x + 120f), dy = -380f)
        compose.waitForIdle()
        Thread.sleep(300)
        assertTrue("$name: a two-finger drag scrolls the viewer: $before then ${placeNow()}", scrolled(before, placeNow()))
        // and by what the fingers moved (380 px up, seen as a share of the page's height in pixels), not twice or half of it (07: a two-finger drag moves the page exactly)
        val after = placeNow()
        if (after.page == before.page) {
            val movedPx = (after.centerY - before.centerY) * pageNode(after.page).size.height
            assertTrue("$name: the page moved $movedPx px for a drag of 380 px", movedPx in 380f * 0.75f..380f * 1.25f)
        }
        val owners = trio.all.filter { it.began.get() > 0 }
        for (owner in owners) assertEquals("$name: a contribution that had the first finger was told it was cancelled", owner.began.get(), owner.cancels.get() + owner.ends.get())
        assertTrue("$name: no contribution kept the gesture (began $began)", owners.all { it.cancels.get() >= 1 || it.began.get() == 0 })
    }

    /**
     * The still finger (WO-15 round 2, rq-3ff9c59d41a2 MIN-2): a finger held still under an active pen sends no moves, so the line that takes the first touch is what keeps the viewer's own
     * long-press timer from starting. Without it the viewer's long press fires after half a second and is offered to the contributions (the selection, WO-16) or becomes the word
     * selection: a pen held still before it draws would start a selection under the pen.
     */
    @Test fun aStillFingerUnderInkIsInksAndNeverTheViewersLongPress() = withTrio { trio, _ ->
        val at = inList(0.4f, 0.5f)
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { longClick(at, durationMillis = 1_500) }
        compose.waitForIdle()
        Thread.sleep(800)
        assertEquals("ink took the touch", 1, trio.ink.began.get())
        assertEquals(1, trio.ink.ends.get())
        assertEquals("no long press was offered to the contributions: the viewer's long-press timer never started", 0, trio.all.sumOf { it.longPresses.get() })
        assertTrue("and no selection of a word began under the pen", app().viewerStates.peek(MAIN_WINDOW)!!.selection == null)
    }

    // each case has a document of its own, so the handle and the mark are where the test looks for them (a page scrolled by an earlier case would put them out of the window)

    @Test fun aTwoFingerDragScrollsTheViewerWhenTheFirstFingerIsInks() = withTrio { trio, _ ->
        twoFingerStartingOn("with ink on", trio, inList(0.4f, 0.6f))
    }

    @Test fun aTwoFingerDragScrollsTheViewerWhenTheFirstFingerIsOnTheHandle() = withTrio { trio, _ ->
        trio.inkOn = false
        twoFingerStartingOn("on the handle", trio, listOffset(0, HANDLE_X, HANDLE_Y))
    }

    @Test fun aTwoFingerDragScrollsTheViewerWhenTheFirstFingerIsOnAMark() = withTrio { trio, session ->
        trio.inkOn = false
        val centre = quadCentre(hitQuad(session, 0))
        twoFingerStartingOn("on a mark", trio, listOffset(0, centre.x, centre.y))
    }

    private companion object {
        const val PAGE_WIDTH_PT = 595f
        const val HANDLE_X = 500f
        const val HANDLE_Y = 200f
    }
}
