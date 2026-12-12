// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFPage
import com.tworabbitssoftware.foldmark.core.model.AnnotationInfo
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.flow.toList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * WO-20 (M4d, ink): F-41's acceptance lines and F-84's emulator subset on the real screen, with the real engine. **Real input**: `input touchscreen swipe` and `input stylus swipe` for a drawn
 * line, and events injected through UiAutomation (the stylus tool type, the eraser end, the barrel button, a cancel, a second finger) for what the shell cannot send. Every saved file is left in
 * `evidence/ink/` for `check-pdf.ps1` and `check-ink.ps1` (the Poppler render shows each stroke where it was drawn).
 */
@RunWith(AndroidJUnit4::class)
class InkInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val automation: UiAutomation get() = instrumentation.uiAutomation

    @get:Rule val failureShot = object : org.junit.rules.TestWatcher() {
        override fun failed(e: Throwable?, description: org.junit.runner.Description?) {
            runCatching { saveShot("failed-${description?.methodName}") }
        }
    }

    @Before fun setUp() {
        resetApp(compose)
        com.artifex.mupdf.fitz.Context.init()
        resetInkState()
    }

    @After fun tearDown() {
        try {
            resetInkState()
        } finally {
            resetApp(compose)
        }
    }

    /** The tool, the stylus setting and the offer's memory are the app's: every test starts from the defaults (Select, fingers draw, the offer never shown). */
    private fun resetInkState() {
        instrumentation.runOnMainSync {
            app().activeTool.tool = ToolKind.Select
            app().stylusPrefs.drawWithStylusOnly = false
            app().stylusOffer.notNow()
        }
        // the offer is a dialog that takes the next touch: every test but the offer's own starts with it already shown
        context.getSharedPreferences("foldmark_ink", Context.MODE_PRIVATE).edit().putBoolean("stylus_offer_shown", offerAlreadyShown).commit()
    }

    private var offerAlreadyShown = true

    private fun chooseTool(tool: ToolKind) = instrumentation.runOnMainSync { app().activeTool.tool = tool }

    /**
     * **After a first change and before aiming at a place on the page:** the "N changes, not saved yet" line comes in some time after the first change of a document (tk-c94fc16d4cd0: it varies) and moves the page by its
     * height; a touch aimed at a place before it comes lands that far off (the flake of `oneTapOnTwoStrokesThatCross...`: the tap missed). The test waits for the line, and for the page to settle, and then aims.
     */
    private fun awaitTheLine() {
        waitFor("the save status line, which moves the page", 30_000) { present(com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags.STATUS) }
        settle()
    }

    // ---------------------------------------------------------------- the document and the screen

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun withDocument(pages: Int = 2, block: (ActivityScenario<MainActivity>, DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = pages))
        openedProvider = provider
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            waitFor("the page size") { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            waitFor("the pill") { present(NavigationTags.PILL) }
            Thread.sleep(600)
            compose.waitForIdle()
            if (!warmedUp) {
                // The first document of a fresh emulator draws its first frames slowly (frames of over a second on Android 10) and a touch sent then can be lost or come late: the first test waits for the
                // phone to settle. (The touches a test sends are also counted, see shellSwipe.)
                Thread.sleep(5_000)
                compose.waitForIdle()
                warmedUp = true
            }
            block(scenario, session)
            // (the lead's item D) no touch was turned away because the viewer did not know the page's size yet
            app().viewerStates.peek(MAIN_WINDOW)?.let { assertEquals("touches not offered to ink for want of the page's size", 0, it.touchesWithoutPageSize) }
        }
    }

    /** The file the document of the running test came from: what a Save wrote can be read back from it. */
    private var openedProvider: DeviceProvider? = null

    private fun pageNode(page: Int = 0) = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()

    /** Where a point of the page, in PDF points from its top-left corner, is on the screen. */
    private fun screenOf(xPt: Float, yPt: Float, page: Int = 0): Offset {
        val node = pageNode(page)
        val scale = node.size.width / PAGE_WIDTH_PT
        return Offset(node.positionOnScreen.x + xPt * scale, node.positionOnScreen.y + yPt * scale)
    }

    /** The point of the page, in PDF points, that is at a place of the screen. */
    private fun pointOf(screen: Offset, page: Int = 0): Offset {
        val node = pageNode(page)
        val scale = node.size.width / PAGE_WIDTH_PT
        return Offset((screen.x - node.positionOnScreen.x) / scale, (screen.y - node.positionOnScreen.y) / scale)
    }

    private fun placeNow() = app().sessions.peek(MAIN_WINDOW)!!.place.value

    /** A point of the page list by fractions of its size, in screen pixels: inside the window whatever the window's size (a phone, or the unfolded fold). */
    private fun inList(fx: Float, fy: Float): Offset {
        val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
        return Offset(list.positionOnScreen.x + list.size.width * fx, list.positionOnScreen.y + list.size.height * fy)
    }

    /** The page a screen point is on and the point in PDF points of that page (the pages that are composed are looked at). */
    private fun locate(screen: Offset): Pair<Int, Offset> {
        for (i in 0 until 3) {
            val nodes = compose.onAllNodesWithTag(ViewerTags.page(i)).fetchSemanticsNodes()
            val node = nodes.firstOrNull() ?: continue
            if (screen.y >= node.positionOnScreen.y && screen.y < node.positionOnScreen.y + node.size.height) return i to pointOf(screen, i)
        }
        throw AssertionError("no page is under $screen")
    }

    private fun saveShot(name: String) {
        val dir = File(context.getExternalFilesDir("evidence"), "ink").also { it.mkdirs() }
        java.io.FileOutputStream(File(dir, "$name.png")).use { automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------------------------------------------------------------- the document as saved

    private val evidenceDir get() = File(context.getExternalFilesDir("evidence"), "ink").also { it.mkdirs() }

    /** Saves the session's document as `evidence/ink/<name>.pdf` (reopened and checked by the save itself) and returns the file. */
    private fun save(session: DocumentSession, name: String): File {
        val out = File(evidenceDir, "$name.pdf")
        val written = compose.blockingWithClock { session.writeNewVersion(out) }
        assertTrue("the file saved as $name was reopened and read back", written.write.reopenedOk)
        return out
    }

    private class SavedInk(val page: Int, val points: List<Pair<Float, Float>>, val widthPt: Float, val opacity: Float, val colorArgb: Int)

    /** The ink annotations a saved file holds, read with MuPDF: the points of each (in PDF points from the top-left corner), its width, opacity and colour. */
    private fun inkIn(file: File): List<SavedInk> {
        val document = Document.openDocument(file.path)
        try {
            val out = mutableListOf<SavedInk>()
            for (i in 0 until document.countPages()) {
                val page = document.loadPage(i) as PDFPage
                try {
                    for (a in page.annotations.orEmpty()) {
                        if (a.type != PDFAnnotation.TYPE_INK) continue
                        val list = a.inkList ?: continue
                        val pts = list.flatMap { stroke -> stroke.map { it.x to it.y } }
                        val c = a.color ?: floatArrayOf(0f, 0f, 0f)
                        val argb = (0xFF shl 24) or ((c[0] * 255 + 0.5f).toInt() shl 16) or ((c[1] * 255 + 0.5f).toInt() shl 8) or (c[2] * 255 + 0.5f).toInt()
                        out += SavedInk(i, pts, a.borderWidth, a.opacity, argb)
                    }
                } finally {
                    page.destroy()
                }
            }
            return out
        } finally {
            document.destroy()
        }
    }

    private fun inkCount(session: DocumentSession, name: String): Int = inkIn(save(session, name)).size

    /** What the engine says is under a point of the page: the ink annotations. */
    private fun inkAt(session: DocumentSession, xPt: Float, yPt: Float, page: Int = 0): List<AnnotationInfo> =
        compose.blockingWithClock { session.annotationsAt(page, xPt, yPt) }.filter { it.kind == AnnotationKind.Ink }

    private fun waitForInkAt(session: DocumentSession, xPt: Float, yPt: Float, what: String, page: Int = 0): AnnotationInfo {
        var found: AnnotationInfo? = null
        try {
            waitFor(what, 40_000) {
                found = inkAt(session, xPt, yPt, page).firstOrNull()
                found != null
            }
        } catch (e: AssertionError) {
            val overlay = app().inkOverlays[MAIN_WINDOW]
            throw AssertionError("${e.message} (the overlay took ${overlay?.touchesTaken} touches, a stroke is live: ${overlay?.hasLiveStroke}, tool ${app().activeTool.tool})", e)
        }
        return found!!
    }

    // ---------------------------------------------------------------- injected input

    private class Finger(val id: Int, val x: Float, val y: Float, val tool: Int = MotionEvent.TOOL_TYPE_FINGER, val pressure: Float = 1f)

    private var downTime = 0L

    /** Sends one MotionEvent through the system's input, like a real touch (source touchscreen; a stylus tool also says stylus). */
    private fun inject(action: Int, fingers: List<Finger>, buttonState: Int = 0, flags: Int = 0, eventTime: Long = SystemClock.uptimeMillis()) {
        val props = fingers.map { f -> MotionEvent.PointerProperties().also { it.id = f.id; it.toolType = f.tool } }.toTypedArray()
        val coords = fingers.map { f -> MotionEvent.PointerCoords().also { it.x = f.x; it.y = f.y; it.pressure = f.pressure; it.size = 0.1f } }.toTypedArray()
        val stylus = fingers.any { it.tool == MotionEvent.TOOL_TYPE_STYLUS || it.tool == MotionEvent.TOOL_TYPE_ERASER }
        val source = if (stylus) InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(downTime, eventTime, action, fingers.size, props, coords, 0, buttonState, 1f, 1f, 0, 0, source, flags)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /**
     * One touch from [from] to [to] by one pointer of [tool], in [steps] moves, [stepMillis] apart, ended by a lift, or by [ending]. [pressures] gives the pressure at each step (0 to 1).
     * Returns the times each move was injected ([SystemClock.uptimeMillis]), the first being the down.
     */
    private fun gesture(
        from: Offset, to: Offset, tool: Int = MotionEvent.TOOL_TYPE_STYLUS, steps: Int = 12, stepMillis: Long = 16,
        pressure: (Int) -> Float = { 1f }, buttonState: Int = 0, ending: Ending = Ending.Lift,
    ): List<Long> {
        val overlay = app().inkOverlays[MAIN_WINDOW]
        val taken = overlay?.touchesTaken ?: 0
        val times = gestureOnce(from, to, tool, steps, stepMillis, pressure, buttonState, ending)
        // A touch that the overlay never took was lost before it reached the overlay (see shellSwipe): it is sent again once, and the log says so
        if (overlay != null && app().activeTool.tool != ToolKind.Select) {
            val end = SystemClock.uptimeMillis() + 3_000
            while (overlay.touchesTaken == taken && SystemClock.uptimeMillis() < end) Thread.sleep(50)
            if (overlay.touchesTaken == taken) {
                android.util.Log.w("FOLDMARK-INK", "the injected touch was not taken by the overlay: sent again")
                return gestureOnce(from, to, tool, steps, stepMillis, pressure, buttonState, ending)
            }
        }
        return times
    }

    private fun gestureOnce(
        from: Offset, to: Offset, tool: Int, steps: Int, stepMillis: Long,
        pressure: (Int) -> Float, buttonState: Int, ending: Ending,
    ): List<Long> {
        val times = ArrayList<Long>()
        downTime = SystemClock.uptimeMillis()
        fun at(i: Int) = Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps)
        fun finger(i: Int) = Finger(0, at(i).x, at(i).y, tool, pressure(i))
        times += SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, listOf(finger(0)), buttonState)
        for (i in 1..steps) {
            Thread.sleep(stepMillis)
            times += SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_MOVE, listOf(finger(i)), buttonState)
        }
        Thread.sleep(stepMillis)
        when (ending) {
            Ending.Lift -> inject(MotionEvent.ACTION_UP, listOf(finger(steps)), buttonState)
            Ending.Cancel -> inject(MotionEvent.ACTION_CANCEL, listOf(finger(steps)), buttonState)
            // a lift the system flagged as cancelled: a palm (API 33 and later)
            Ending.LiftFlaggedCancelled -> inject(MotionEvent.ACTION_UP, listOf(finger(steps)), buttonState, flags = MotionEvent.FLAG_CANCELED)
        }
        return times
    }

    private enum class Ending { Lift, Cancel, LiftFlaggedCancelled }

    /** The system's own `input` command, the way the plan names it ("adb shell input stylus swipe" and "input touchscreen swipe"): [source] is `stylus` or `touchscreen`. */
    private fun shellSwipe(source: String, from: Offset, to: Offset, millis: Int = 400) =
        RealTouch.shell("input $source swipe ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} $millis")

    /**
     * A swipe with a drawing tool chosen, from ([x0], [y0]) to ([x1], [y1]) in PDF points of page 1. The overlay counts the touches it takes. The first touch after a cold start of the app (Android 10 or
     * the unfolded fold in the emulator: frames of over a second) can reach the viewer before the page sizes are known, and then the viewer does not offer it to ink and scrolls the page instead; it is
     * then sent again with the screen points worked out anew (and the log says so). A touch the overlay took is never repeated: if its stroke is then missing, the test fails.
     */
    private fun drawSwipe(source: String, x0: Float, y0: Float, x1: Float, y1: Float, millis: Int = 400): Int {
        val overlay = app().inkOverlays[MAIN_WINDOW]
        repeat(3) { attempt ->
            val taken = overlay?.touchesTaken ?: 0
            shellSwipe(source, screenOf(x0, y0), screenOf(x1, y1), millis)
            if (overlay == null || app().activeTool.tool == ToolKind.Select) return attempt + 1
            val end = SystemClock.uptimeMillis() + 8_000
            while (overlay.touchesTaken == taken && SystemClock.uptimeMillis() < end) Thread.sleep(50)
            if (overlay.touchesTaken != taken) return attempt + 1
            android.util.Log.w("FOLDMARK-INK", "swipe ${attempt + 1} was not offered to ink (the viewer had it; touches without a page size: ${app().viewerStates.peek(MAIN_WINDOW)?.touchesWithoutPageSize}): sent again")
            Thread.sleep(1_500)
        }
        return 3
    }

    private fun settle() {
        Thread.sleep(700)
        compose.waitForIdle()
    }

    // ---------------------------------------------------------------- F-41: the pen

    /** The lightest pixel in a small box around [at] on [shot]: the middle of a light stroke on a Night page. */
    private fun lightestNear(shot: Bitmap, at: Offset, radius: Int = 5): Int {
        var best = 0
        var bestSum = -1
        for (y in at.y.toInt() - radius..at.y.toInt() + radius) for (x in at.x.toInt() - radius..at.x.toInt() + radius) {
            val c = shot.getPixel(x.coerceIn(0, shot.width - 1), y.coerceIn(0, shot.height - 1))
            val sum = android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)
            if (sum > bestSum) { bestSum = sum; best = c }
        }
        return best
    }

    /**
     * F-20: given Night, when a pen stroke is drawn and lifted, its colour on screen is the same before and after the lift. While the stylus is down the stroke is drawn by ink's own layer (with the page colours' filter on
     * its paint); after the lift it is drawn by MuPDF into the page's tiles (with the same filter). Black ink is a light grey in Night either way.
     */
    @Test fun inNightAStrokeHasTheSameColourWhileItIsDrawnAndAfterTheLift() {
        withDocument { _, session ->
            app().settings.setPageColors(com.tworabbitssoftware.foldmark.core.model.PageColors.Night)
            waitFor("the pages in Night") { app().viewerStates.peek(MAIN_WINDOW)!!.pageColors == com.tworabbitssoftware.foldmark.core.model.PageColors.Night }
            settle()
            chooseTool(ToolKind.Pen)
            val from = screenOf(150f, 300f)
            val to = screenOf(350f, 300f)
            val middle = screenOf(250f, 300f)
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, from.x, from.y, MotionEvent.TOOL_TYPE_STYLUS)))
            for (i in 1..16) {
                inject(MotionEvent.ACTION_MOVE, listOf(Finger(0, from.x + (to.x - from.x) * i / 16f, from.y, MotionEvent.TOOL_TYPE_STYLUS)))
                Thread.sleep(16)
            }
            Thread.sleep(500) // the live stroke is drawn by ink's layer
            val during = automation.takeScreenshot()
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, to.x, to.y, MotionEvent.TOOL_TYPE_STYLUS)))
            waitForInkAt(session, 250f, 300f, "the stroke committed")
            waitFor("the page drawn again with the stroke") { val r = session.pageRevisions.value[0] ?: 0; r > 0 && session.pageRevisionsDrawn.value[0] == r }
            Thread.sleep(1_000)
            compose.waitForIdle()
            val after = automation.takeScreenshot()
            saveShot("night-stroke-after-lift")
            val a = lightestNear(during, middle)
            val b = lightestNear(after, screenOf(250f, 300f)) // again: the "1 change" line above the pages moved them down after the edit
            fun channels(c: Int) = listOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
            assertTrue("the stroke is a light grey on the Night page while it is drawn (${channels(a)})", android.graphics.Color.red(a) > 150)
            assertTrue("the same colour before and after the lift: ${channels(a)} and ${channels(b)}", channels(a).zip(channels(b)).all { (x, y) -> kotlin.math.abs(x - y) <= 20 })
        }
    }

    @Test fun withThePenOneFingerDrawsALineWhereItWasDrawnAndThePageDoesNotScroll() {
        withDocument { _, session ->
            save(session, "pen-finger-line-base") // the document before any ink, for check-ink.ps1
            chooseTool(ToolKind.Pen)
            val topInList = { pageNode().positionInRoot.y - compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().positionInRoot.y }
            val topBefore = topInList()
            val swipes = drawSwipe("touchscreen", 150f, 250f, 350f, 330f)
            val ink = waitForInkAt(session, 250f, 290f, "the stroke the finger drew")
            settle()
            saveShot("01-pen-finger-line")
            val stroke = ink.strokes.single()
            assertEquals("the stroke starts where the finger went down", 150f, stroke.first().x, 6f)
            assertEquals(250f, stroke.first().y, 6f)
            assertEquals("and ends where it lifted", 350f, stroke.last().x, 6f)
            assertEquals(330f, stroke.last().y, 6f)
            if (swipes == 1) assertEquals("the page did not scroll under the stroke", topBefore, topInList(), 6f) // (a swipe that went to the viewer first did scroll it: see drawSwipe)
            assertEquals("black, the Pen's default, full opacity", 0xFF000000.toInt(), ink.colorArgb)
            assertEquals(1f, ink.opacity, 0.01f)
            val file = save(session, "pen-finger-line")
            val saved = inkIn(file).single()
            assertEquals("the saved file holds the stroke on page 1", 0, saved.page)
            writeSidecar("pen-finger-line", listOf(listOf(150f to 250f, 350f to 330f)), saved.widthPt, base = "pen-finger-line-base")
        }
    }

    /** F-11 (free panning): on a page wider than the window a finger still draws with the Pen, where it was drawn, and the page does not pan under it (the free pan takes only a touch nobody took). */
    @Test fun withThePenOneFingerStillDrawsOnAZoomedPageAndThePageDoesNotPan() {
        withDocument { _, session ->
            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val middle = Offset(list.positionOnScreen.x + list.size.width / 2f, list.positionOnScreen.y + list.size.height / 2f)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(list.size.width / 2f, list.size.height / 2f)) }
            waitFor("the page to be zoomed in") { session.place.value.zoom > 2.3f }
            Thread.sleep(1_000)
            compose.waitForIdle()
            chooseTool(ToolKind.Pen)
            val from = pointOf(middle - Offset(100f, 30f))
            val to = pointOf(middle + Offset(100f, 30f))
            val pageBefore = pageNode().positionOnScreen
            val where = "zoom ${session.place.value.zoom}, the window's middle at ${middle.x.toInt()},${middle.y.toInt()}, the page's corner at ${pageBefore.x.toInt()},${pageBefore.y.toInt()} px, the page ${pageNode().size.width} px wide, the stroke aimed at ${from.x.toInt()},${from.y.toInt()} pt"
            android.util.Log.i("FOLDMARK-INK", where)
            val swipes = drawSwipe("touchscreen", from.x, from.y, to.x, to.y)
            val ink = waitForInkAt(session, (from.x + to.x) / 2f, (from.y + to.y) / 2f, "the stroke the finger drew on the zoomed page")
            settle()
            val stroke = ink.strokes.single()
            assertEquals("the stroke starts where the finger went down ($where)", from.x, stroke.first().x, 6f)
            assertEquals(from.y, stroke.first().y, 6f)
            assertEquals("and ends where it lifted", to.x, stroke.last().x, 6f)
            assertEquals(to.y, stroke.last().y, 6f)
            // The page is compared only when the stroke was the first swipe: an earlier swipe that the viewer had (not offered to ink yet, see drawSwipe) scrolled the page, which is right and not what is tested. Said in the log when it is skipped.
            if (swipes == 1) assertEquals("the page did not pan under the stroke", pageBefore.x, pageNode().positionOnScreen.x, 2f)
            else android.util.Log.w("FOLDMARK-INK", "the page-did-not-pan check was SKIPPED: the stroke needed $swipes swipes, the earlier ones were the viewer's and scrolled the page")
            // (up and down is not compared: the "changes, not saved yet" line comes in after the first stroke and moves the page area by its height, see awaitTheLine)
        }
    }

    /**
     * F-11 line 6: on a page wider than the window, two fingers moved together across and up pan the page in both axes at once (a two-finger drag is always the viewer's), with the Pen chosen (and no ink is made) or with
     * no tool (reading). The fingers go 280 px sideways (to the side where the page has room) and 420 px up, the second finger landing 0.25 of the window's width from the first (as two real fingers land); the page
     * follows by that much. Before the fix of tk-f6af30b3d5cc the pinch began with a jump of half that distance (the centroid of the first finger alone): 145 of 280 px on the phone, 20 of 280 on the fold.
     */
    private fun twoFingersPanAZoomedPage(tool: ToolKind) {
        withDocument(pages = 3) { _, session ->
            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(list.size.width / 2f, list.size.height / 2f)) }
            waitFor("the page to be zoomed in") { session.place.value.zoom > 2.3f }
            Thread.sleep(1_000)
            compose.waitForIdle()
            chooseTool(tool)
            val before = pageNode().positionOnScreen
            val zoomBefore = session.place.value.zoom
            val pageWidthBefore = pageNode().size.width
            // the fingers go 280 px sideways to the side where the page has room (a double tap puts the page somewhere in its width: a move against its edge is held back, which is the edge's rule, not what is tested here)
            val listNode = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val roomLeft = (before.x - listNode.positionOnScreen.x) - (listNode.size.width - pageNode().size.width) // how far the page can still go to the left (its left edge in the list's own frame, the list may stand right of a panel)
            val dx = if (roomLeft >= 330f) -280f else 280f
            val a = inList(if (dx < 0) 0.65f else 0.1f, 0.7f)
            val b = inList(if (dx < 0) 0.9f else 0.35f, 0.7f)
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, a.x, a.y)))
            Thread.sleep(30)
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, a.x, a.y), Finger(1, b.x, b.y)))
            for (i in 1..14) {
                Thread.sleep(16)
                inject(MotionEvent.ACTION_MOVE, listOf(Finger(0, a.x + dx * i / 14f, a.y - 30f * i), Finger(1, b.x + dx * i / 14f, b.y - 30f * i)))
            }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, a.x + dx, a.y - 420f), Finger(1, b.x + dx, b.y - 420f)))
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, a.x + dx, a.y - 420f)))
            waitFor("the page to move under two fingers") { pageNode().positionOnScreen != before }
            settle()
            val after = pageNode().positionOnScreen
            android.util.Log.i("FOLDMARK-INK", "two fingers on the zoomed page ($tool): the page moved by ${after.x - before.x}, ${after.y - before.y} px (the fingers moved $dx, -420; room to the left was $roomLeft, the list at ${listNode.positionOnScreen.x} px; zoom $zoomBefore to ${session.place.value.zoom}, page width $pageWidthBefore to ${pageNode().size.width} px)")
            assertEquals("sideways: the page followed the two fingers", dx, after.x - before.x, 12f)
            assertEquals("up and down: the page followed the two fingers", -420f, after.y - before.y, 12f)
            assertEquals("two fingers made no ink", 0, inkCount(session, "two-fingers-zoomed"))
        }
    }

    @Test fun withThePenTwoFingersPanAZoomedPageInBothAxesAndMakeNoInk() = twoFingersPanAZoomedPage(ToolKind.Pen)

    @Test fun inReadingTwoFingersPanAZoomedPageInBothAxes() = twoFingersPanAZoomedPage(ToolKind.Select)

    /**
     * tk-71d8745234d0: a finger that lands or lifts DURING a two-finger pan only takes a new baseline: the page keeps following the fingers without a jump. The two fingers go 280 px sideways and 420 px up (14 steps);
     * a third finger lands, away from the line between the other two, after step 5, and the FIRST finger lifts after step 10; all the fingers keep moving by the same steps. Without the new baseline the centroid of the
     * event after a landing, and of the event of a lift (it then includes, or no longer includes, that finger), jumps; the jumps do not cancel when a different finger lifts (the end is half the distance between the
     * first and the third finger away from where the fingers went).
     */
    @Test fun inReadingAThirdFingerLandingAndLiftingMidPanDoesNotJumpThePage() {
        // OnePlus, OPPO and realme phones (ColorOS) keep three fingers for their own three-finger swipe: when the third finger lands the system takes the touch from the app
        // ("[Gesture Monitor] OplusExInputReceiver1 ... is stealing touch" after "pilferPointers", OnePlus Nord CE 3 Lite in Test Lab, 2026-12-04: the page then followed only 43 % of the fingers on
        // both axes). Every app gets the same there, so this test cannot measure our pan on those phones (tk-a1e81814824e)
        org.junit.Assume.assumeFalse(
            "a ${android.os.Build.MANUFACTURER} phone: its system takes a three-finger touch for its own three-finger gesture, so the app never sees the third finger's pan",
            android.os.Build.MANUFACTURER.lowercase() in setOf("oneplus", "oppo", "realme"),
        )
        withDocument(pages = 3) { _, session ->
            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(list.size.width / 2f, list.size.height / 2f)) }
            waitFor("the page to be zoomed in") { session.place.value.zoom > 2.3f }
            Thread.sleep(1_000)
            compose.waitForIdle()
            chooseTool(ToolKind.Select)
            val before = pageNode().positionOnScreen
            val listNode = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val roomLeft = (before.x - listNode.positionOnScreen.x) - (listNode.size.width - pageNode().size.width)
            val dx = if (roomLeft >= 330f) -280f else 280f
            val a = inList(if (dx < 0) 0.65f else 0.1f, 0.7f)
            val b = inList(if (dx < 0) 0.9f else 0.35f, 0.7f)
            val c = Offset((a.x + b.x) / 2f, a.y - 250f) // well away from the line between the other two: a third finger there moves the centroid by about a third of 250 px
            fun at(f: Offset, s: Int) = Offset(f.x + dx * s / 14f, f.y - 30f * s)
            fun two(s: Int) = listOf(Finger(0, at(a, s).x, at(a, s).y), Finger(1, at(b, s).x, at(b, s).y))
            fun three(s: Int) = two(s) + Finger(2, at(c, s).x, at(c, s).y)
            fun bc(s: Int) = listOf(Finger(1, at(b, s).x, at(b, s).y), Finger(2, at(c, s).x, at(c, s).y))
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, a.x, a.y)))
            Thread.sleep(30)
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(0))
            for (s in 1..14) {
                Thread.sleep(16)
                when (s) {
                    6 -> inject(MotionEvent.ACTION_POINTER_DOWN or (2 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(5)) // the third finger lands after step 5
                    11 -> inject(MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), three(10)) // and the first finger lifts after step 10
                }
                inject(MotionEvent.ACTION_MOVE, if (s in 6..10) three(s) else if (s >= 11) bc(s) else two(s))
            }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), bc(14))
            inject(MotionEvent.ACTION_UP, listOf(Finger(1, at(b, 14).x, at(b, 14).y)))
            waitFor("the page to move under the fingers") { pageNode().positionOnScreen != before }
            settle()
            val after = pageNode().positionOnScreen
            android.util.Log.i("FOLDMARK-INK", "three fingers mid-pan: the page moved by ${after.x - before.x}, ${after.y - before.y} px (the fingers moved $dx, -420; zoom ${session.place.value.zoom})")
            assertEquals("sideways: the page followed the fingers with no jump", dx, after.x - before.x, 8f)
            assertEquals("up and down: the page followed the fingers with no jump", -420f, after.y - before.y, 8f)
        }
    }

    /**
     * F-11's first acceptance line: a pinch that zooms keeps the content under the fingers. The fingers spread evenly round one point (their centroid stays where it is), the second finger landing after the first as
     * two real fingers do; the point of the page under that place of the screen is the same after the zoom as before it (within 3 points; the jump at the start of a pinch, tk-f6af30b3d5cc, was about 10).
     */
    @Test fun aPinchThatZoomsKeepsThePageUnderTheFingersCentre() {
        withDocument(pages = 3) { _, session ->
            chooseTool(ToolKind.Select)
            val c = inList(0.5f, 0.3f)
            val pointBefore = pointOf(c)
            val left0 = Offset(c.x - 60f, c.y)
            val right0 = Offset(c.x + 60f, c.y)
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, left0.x, left0.y)))
            Thread.sleep(30)
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, left0.x, left0.y), Finger(1, right0.x, right0.y)))
            for (i in 1..14) {
                Thread.sleep(16)
                val half = 60f + 140f * i / 14f
                inject(MotionEvent.ACTION_MOVE, listOf(Finger(0, c.x - half, c.y), Finger(1, c.x + half, c.y)))
            }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, c.x - 200f, c.y), Finger(1, c.x + 200f, c.y)))
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, c.x - 200f, c.y)))
            waitFor("the pinch to zoom in") { session.place.value.zoom > 2.5f }
            Thread.sleep(1_000)
            settle()
            val pointAfter = pointOf(c)
            android.util.Log.i("FOLDMARK-INK", "pinch: the page under the fingers' centre was ${pointBefore.x.toInt()},${pointBefore.y.toInt()} pt and is ${pointAfter.x.toInt()},${pointAfter.y.toInt()} pt, zoom ${session.place.value.zoom}")
            assertEquals("the page point under the centre, across", pointBefore.x, pointAfter.x, 3f)
            assertEquals("the page point under the centre, up and down", pointBefore.y, pointAfter.y, 3f)
        }
    }

    @Test fun withNoDrawingToolOneFingerScrollsAndMakesNoInk() {
        withDocument(pages = 3) { _, session ->
            chooseTool(ToolKind.Select)
            val from = inList(0.5f, 0.75f)
            val to = inList(0.5f, 0.25f)
            val before = placeNow()
            shellSwipe("touchscreen", from, to)
            waitFor("the page to scroll") { placeNow() != before }
            assertEquals("no ink", 0, inkCount(session, "select-drag"))
        }
    }

    @Test fun withThePenTwoFingersScrollAndMakeNoInk() {
        withDocument(pages = 3) { _, session ->
            chooseTool(ToolKind.Pen)
            val before = placeNow()
            val a = inList(0.35f, 0.75f)
            val b = inList(0.65f, 0.75f)
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, a.x, a.y)))
            Thread.sleep(30)
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, a.x, a.y), Finger(1, b.x, b.y)))
            for (i in 1..14) {
                Thread.sleep(16)
                inject(MotionEvent.ACTION_MOVE, listOf(Finger(0, a.x, a.y - 30f * i), Finger(1, b.x, b.y - 30f * i)))
            }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(Finger(0, a.x, a.y - 420f), Finger(1, b.x, b.y - 420f)))
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, a.x, a.y - 420f)))
            waitFor("the page to scroll under two fingers") { placeNow() != before }
            settle()
            assertEquals("two fingers made no ink", 0, inkCount(session, "two-fingers"))
        }
    }

    @Test fun theHighlighterPenMakesAWideTranslucentLine() {
        withDocument { _, session ->
            save(session, "highlighter-line-base")
            chooseTool(ToolKind.HighlighterPen)
            drawSwipe("touchscreen", 120f, 400f, 420f, 400f)
            val ink = waitForInkAt(session, 270f, 400f, "the highlighter stroke")
            assertEquals("its default: 50 % yellow", 0.5f, ink.opacity, 0.01f)
            assertEquals(0xFFFFEB3B.toInt(), ink.colorArgb)
            assertTrue("a wide line: ${ink.strokeWidthPt}", (ink.strokeWidthPt ?: 0f) >= 11.9f)
            settle()
            saveShot("02-highlighter-line")
            writeSidecar("highlighter-line", listOf(listOf(120f to 400f, 420f to 400f)), inkIn(save(session, "highlighter-line")).single().widthPt, base = "highlighter-line-base")
        }
    }

    // ---------------------------------------------------------------- F-41: the eraser

    @Test fun theEraserRemovesAWholeStrokeAndUndoBringsItBack() {
        withDocument { _, session ->
            save(session, "eraser-base")
            chooseTool(ToolKind.Pen)
            drawSwipe("touchscreen", 100f, 300f, 400f, 300f)
            waitForInkAt(session, 250f, 300f, "the first stroke")
            drawSwipe("touchscreen", 100f, 400f, 400f, 440f)
            waitForInkAt(session, 250f, 420f, "the second stroke")
            settle()
            val before = save(session, "eraser-before")
            assertEquals(2, inkIn(before).size)

            awaitTheLine()
            chooseTool(ToolKind.Eraser)
            // one tap on the first stroke, near its end: the whole stroke goes, not a piece of it
            RealTouch.shell("input tap ${screenOf(380f, 300f).x.toInt()} ${screenOf(380f, 300f).y.toInt()}")
            waitFor("the first stroke to be erased", 20_000) { inkAt(session, 250f, 300f).isEmpty() }
            assertTrue("the second stroke is still there", inkAt(session, 250f, 420f).isNotEmpty())
            settle()
            saveShot("03-eraser-after-one-tap")
            val erased = save(session, "eraser-after")
            val left = inkIn(erased)
            assertEquals("one stroke is left in the saved file", 1, left.size)
            writeSidecar("eraser-after", listOf(listOf(100f to 400f, 400f to 440f)), left.single().widthPt, base = "eraser-base")

            compose.blockingWithClock { session.undo() }
            session.pagesChanged()
            waitFor("the stroke to come back", 20_000) { inkAt(session, 250f, 300f).isNotEmpty() }
            val undone = save(session, "eraser-undone")
            assertEquals("Undo brings the stroke back", 2, inkIn(undone).size)
        }
    }

    @Test fun oneTapOnTwoStrokesThatCrossThereRemovesOnlyTheTopOneAndNothingComesBackToBeErased() {
        withDocument { _, session ->
            // two strokes crossing at (250, 300), made through the session: the later one is on top
            val across = com.tworabbitssoftware.foldmark.core.model.InkPoint(100f, 300f) to com.tworabbitssoftware.foldmark.core.model.InkPoint(400f, 300f)
            val down = com.tworabbitssoftware.foldmark.core.model.InkPoint(250f, 200f) to com.tworabbitssoftware.foldmark.core.model.InkPoint(250f, 400f)
            for (line in listOf(across, down)) {
                compose.blockingWithClock {
                    session.perform(com.tworabbitssoftware.foldmark.core.model.EditOp.AddInk(0, listOf(listOf(line.first, line.second)), 0xFF000000.toInt(), 2f, 1f, com.tworabbitssoftware.foldmark.core.model.AnnotationId.newId()))
                }
            }
            session.pagesChanged()
            settle()
            assertEquals("two strokes", 2, inkIn(save(session, "cross-before")).size)
            awaitTheLine()
            chooseTool(ToolKind.Eraser)
            val at = screenOf(250f, 300f)
            RealTouch.shell("input tap ${at.x.toInt()} ${at.y.toInt()}")
            Thread.sleep(2_500) // a second try at the same place would have come by now
            assertEquals("one tap removes one stroke", 1, inkIn(save(session, "cross-after-one-tap")).size)
            // and Undo gives it back for good: nothing erases it again afterwards
            compose.blockingWithClock { session.undo() }
            Thread.sleep(2_500)
            assertEquals("Undo brings it back and it stays", 2, inkIn(save(session, "cross-after-undo")).size)
        }
    }

    @Test fun theEraserNeverRemovesAHighlightOrAnythingButInk() {
        withDocument { _, session ->
            val word = compose.blockingWithClock { session.search("Čačak").toList() }.flatMap { it.hits }.first { it.page == 0 }.quads.single()
            compose.blockingWithClock {
                session.perform(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, listOf(word), 0xFFFFEB3B.toInt()))
            }
            session.pagesChanged()
            settle()
            awaitTheLine()
            chooseTool(ToolKind.Eraser)
            val centre = screenOf((word.ulX + word.lrX) / 2f, (word.ulY + word.lrY) / 2f)
            RealTouch.shell("input tap ${centre.x.toInt()} ${centre.y.toInt()}")
            settle()
            val annots = compose.blockingWithClock { session.annotationsAt(0, (word.ulX + word.lrX) / 2f, (word.ulY + word.lrY) / 2f) }
            assertTrue("the highlight is still there: $annots", annots.any { it.kind == AnnotationKind.Highlight })
        }
    }

    // ---------------------------------------------------------------- F-84: the stylus, the emulator subset

    @Test fun aStylusDrawsWithThePenAndTheShellsStylusSwipeIsAStylus() {
        offerNeverShown()
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            drawSwipe("stylus", 150f, 250f, 350f, 250f)
            val ink = waitForInkAt(session, 250f, 250f, "the stroke the stylus (input stylus swipe) drew")
            assertEquals(150f, ink.strokes.single().first().x, 6f)
            // the offer comes after the first stylus stroke: the proof that the app saw a stylus. Android 10's `input stylus swipe` sends the finger tool type (F-84's own ESTIMATE that the emulator
            // keeps the tool type did not hold there), so on API 29 the stroke is drawn but it is a finger's; the tool types are then proved by the events the tests inject themselves.
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                waitFor("the stylus offer") { compose.onAllNodesWithText("Draw with the stylus only?").fetchSemanticsNodes().isNotEmpty() }
            } else {
                android.util.Log.i("FOLDMARK-INK", "API ${android.os.Build.VERSION.SDK_INT}: `input stylus swipe` is a finger here, the offer is not expected")
            }
        }
    }

    @Test fun withDrawWithStylusOnlyAFingerScrollsAndTheStylusDraws() {
        withDocument(pages = 3) { _, session ->
            chooseTool(ToolKind.Pen)
            instrumentation.runOnMainSync { app().stylusPrefs.drawWithStylusOnly = true }
            val before = placeNow()
            shellSwipe("touchscreen", inList(0.5f, 0.75f), inList(0.5f, 0.25f))
            waitFor("the page to scroll under a finger") { placeNow() != before }
            // the fling has ended: the page is still when the stylus touches it (the place is the same twice, 400 ms apart)
            run {
                var last = placeNow()
                val end = SystemClock.uptimeMillis() + 8_000
                while (SystemClock.uptimeMillis() < end) {
                    Thread.sleep(400)
                    val now = placeNow()
                    if (now == last) break
                    last = now
                }
            }
            settle()
            assertEquals("a finger made no ink", 0, inkCount(session, "stylus-only-finger"))

            val start = inList(0.3f, 0.45f)
            val (page, startPt) = locate(start)
            val topInList = { pageNode(page).positionInRoot.y - compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().positionInRoot.y }
            val scrolled = topInList()
            val mid = pointOf(Offset(start.x + 100f, start.y + 20f), page) // before the stroke: the "1 change" line then pushes the pages down
            gesture(start, Offset(start.x + 200f, start.y + 40f))
            try {
                waitForInkAt(session, mid.x, mid.y, "the stroke the stylus drew", page)
            } catch (e: AssertionError) {
                saveShot("stylus-only-failure")
                throw AssertionError("${e.message}; start=$start page=$page startPt=$startPt mid=$mid place=${placeNow()} ink in the saved file=${inkIn(save(session, "stylus-only-failure")).map { it.page to it.points.first() }}", e)
            }
            // The "1 change" line comes in above the pages after the stroke and the viewer keeps the reading place while it settles: the page ends where it was in the list. A drag that scrolled it would leave it elsewhere.
            try {
                waitFor("the page to be where it was in the list", 6_000) { abs(topInList() - scrolled) < 6f }
            } catch (e: AssertionError) {
                throw AssertionError("the page scrolled while the stylus drew: its top in the list was $scrolled and is ${topInList()} (page $page, place ${placeNow()})", e)
            }
        }
    }

    @Test fun theEraserEndOfTheStylusErasesWhateverToolIsChosen() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            drawSwipe("touchscreen", 100f, 300f, 400f, 300f)
            waitForInkAt(session, 250f, 300f, "the stroke")
            settle()
            val on = screenOf(250f, 300f)
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, on.x, on.y, MotionEvent.TOOL_TYPE_ERASER)))
            Thread.sleep(30)
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, on.x, on.y, MotionEvent.TOOL_TYPE_ERASER)))
            waitFor("the stroke to be erased by the eraser end", 20_000) { inkAt(session, 250f, 300f).isEmpty() }
            assertEquals("no new stroke was drawn by the eraser end", 0, inkCount(session, "eraser-end"))
        }
    }

    @Test fun theBarrelButtonHeldWhileTheStylusTouchesErases() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            drawSwipe("touchscreen", 100f, 300f, 400f, 300f)
            waitForInkAt(session, 250f, 300f, "the stroke")
            settle()
            val on = screenOf(250f, 300f)
            gesture(on, Offset(on.x + 4f, on.y), steps = 2, buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY)
            waitFor("the stroke to be erased with the button", 20_000) { inkAt(session, 250f, 300f).isEmpty() }
            assertEquals(0, inkCount(session, "barrel-button"))
        }
    }

    /**
     * WO-20 round 4 (06 S-03, the reviewer's NOTE-1): what a cancel does depends on who sent it. **A palm's** (a lift flagged as cancelled) and a **finger's** Android cancel (palm rejection sends it too, and a palm's path must not
     * become a line) drop the stroke; **a stylus's Android cancel** is the system's (a gesture, a lost focus, a fold) and the stroke in progress is completed with the points it has.
     */
    @Test fun aStylusStrokeAndroidCancelsIsCompletedAndAFingersOrAPalmsIsDropped() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            val overlay = app().inkOverlays.getValue(MAIN_WINDOW)
            gesture(screenOf(150f, 250f), screenOf(350f, 250f), ending = Ending.Cancel) // the stylus is the default tool of these gestures
            settle()
            assertFalse("the live stroke is gone", overlay.hasLiveStroke)
            waitForInkAt(session, 250f, 250f, "the stylus stroke that Android cancelled is completed and saved")
            gesture(screenOf(150f, 300f), screenOf(350f, 300f), tool = MotionEvent.TOOL_TYPE_FINGER, ending = Ending.Cancel)
            settle()
            assertFalse(overlay.hasLiveStroke)
            assertEquals("a finger's Android cancel may be palm rejection: nothing is saved", 0, inkAt(session, 250f, 300f).size)
            // a lift flagged as cancelled (a palm, API 33 and later)
            gesture(screenOf(150f, 350f), screenOf(350f, 350f), ending = Ending.LiftFlaggedCancelled)
            settle()
            assertFalse(overlay.hasLiveStroke)
            assertEquals("a lift flagged cancelled saves nothing", 0, inkAt(session, 250f, 350f).size)
            saveShot("04-cancelled-stroke-completed")
            // and an ordinary stroke after them still draws
            gesture(screenOf(150f, 400f), screenOf(350f, 400f))
            waitForInkAt(session, 250f, 400f, "an ordinary stroke after the cancelled ones")
        }
    }

    /**
     * WO-20 round 4 (06 S-03): **a fold, an unfold or a recreation under a stroke in progress completes the stroke.** The Activity is rebuilt while the stylus is down and moving: the screen under it leaves the composition, and the stroke
     * the person had drawn so far is saved (it was dropped before).
     */
    @Test fun aStrokeInProgressIsCompletedWhenTheScreenIsRecreatedUnderTheStylus() = recreatedUnderAStroke(MotionEvent.TOOL_TYPE_STYLUS)

    /**
     * The same with **a finger** (WO-18 fix round 2, the lead's decision on F-84 "the screen under the pen or finger leaving"): the rebuild's `ACTION_CANCEL` of a finger is the screen leaving, not a palm, so the stroke
     * drawn so far is saved too. (A finger's `ACTION_CANCEL` with the window staying is still dropped: the cancel test above.)
     */
    @Test fun aStrokeInProgressIsCompletedWhenTheScreenIsRecreatedUnderAFinger() = recreatedUnderAStroke(MotionEvent.TOOL_TYPE_FINGER)

    private fun recreatedUnderAStroke(tool: Int) {
        withDocument { scenario, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val from = screenOf(120f, 300f)
            val to = screenOf(300f, 300f)
            downTime = SystemClock.uptimeMillis()
            fun pen(i: Int) = Finger(0, from.x + (to.x - from.x) * i / 6f, from.y, tool)
            inject(MotionEvent.ACTION_DOWN, listOf(pen(0)))
            for (i in 1..6) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, listOf(pen(i))) }
            scenario.recreate() // a fold, an unfold or a rotation does this, with the stylus still down
            waitForInkAt(session, 210f, 300f, "the stroke the person had drawn when the screen was rebuilt is saved")
            // the lift in the new window is nobody's: it must not draw or break anything
            inject(MotionEvent.ACTION_UP, listOf(pen(6)))
            settle()
            assertEquals("one stroke, not two", 1, inkAt(session, 210f, 300f).size)
        }
    }

    @Test fun pressureChangesTheWidthOfAStylusStrokeButNotAFingers() {
        withDocument { _, session ->
            save(session, "pressure-base")
            chooseTool(ToolKind.Pen)
            gesture(screenOf(100f, 200f), screenOf(400f, 200f), pressure = { 1f })
            waitForInkAt(session, 250f, 200f, "the firm stroke")
            gesture(screenOf(100f, 300f), screenOf(400f, 300f), pressure = { 0.2f })
            waitForInkAt(session, 250f, 300f, "the light stroke")
            gesture(screenOf(100f, 400f), screenOf(400f, 400f), tool = MotionEvent.TOOL_TYPE_FINGER, pressure = { 0.2f })
            waitForInkAt(session, 250f, 400f, "the finger's stroke")
            settle()
            val firm = inkAt(session, 250f, 200f).first().strokeWidthPt!!
            val light = inkAt(session, 250f, 300f).first().strokeWidthPt!!
            val finger = inkAt(session, 250f, 400f).first().strokeWidthPt!!
            val medium = com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults.of(ToolKind.Pen).thicknessPt
            assertEquals("full pressure: the chosen thickness", medium, firm, 0.05f)
            assertTrue("a light touch is thinner: $light < $firm", light < firm - 0.3f)
            assertEquals("a finger reports pressure that is not read: the chosen thickness", medium, finger, 0.05f)
            val widest = inkIn(save(session, "pressure")).maxOf { it.widthPt }
            writeSidecar("pressure", listOf(listOf(100f to 200f, 400f to 200f), listOf(100f to 300f, 400f to 300f), listOf(100f to 400f, 400f to 400f)), widest, base = "pressure-base")
        }
    }

    // ---------------------------------------------------------------- the stylus offer

    /** The offer has never been shown: the test starts with its memory empty and the setting off. */
    private fun offerNeverShown() {
        offerAlreadyShown = false
        resetInkState()
    }

    private fun offerShown() = compose.onAllNodesWithText("Draw with the stylus only?").fetchSemanticsNodes().isNotEmpty()

    @Test fun theOfferShowsOnceAfterTheFirstStylusStrokeAndNotNowKeepsFingersDrawing() {
        offerNeverShown()
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            assertFalse("a finger's stroke makes no offer", run {
                drawSwipe("touchscreen", 100f, 200f, 300f, 200f)
                waitForInkAt(session, 200f, 200f, "a finger's stroke")
                settle()
                offerShown()
            })
            gesture(screenOf(100f, 300f), screenOf(300f, 300f))
            waitFor("the offer after the first stylus stroke") { offerShown() }
            compose.onNodeWithText("Your finger would scroll and zoom, so you can't mark the page by accident. You can change this in Settings.").assertExists()
            saveShot("05-stylus-offer")
            RealTouch.tap(compose.onNodeWithText("Not now").fetchSemanticsNode())
            waitFor("the offer to go") { !offerShown() }
            assertFalse("Not now leaves the setting off", app().stylusPrefs.drawWithStylusOnly)
            // shown once: a second stylus stroke offers nothing
            gesture(screenOf(100f, 400f), screenOf(300f, 400f))
            waitForInkAt(session, 200f, 400f, "the second stylus stroke")
            settle()
            assertFalse("the offer is shown once", offerShown())
        }
    }

    @Test fun turnOnMakesOnlyTheStylusDrawAndBackOrATapOutsideIsNotNow() {
        offerNeverShown()
        withDocument { _, _ ->
            chooseTool(ToolKind.Pen)
            gesture(screenOf(100f, 300f), screenOf(300f, 300f))
            waitFor("the offer") { offerShown() }
            RealTouch.tap(compose.onNodeWithText("Turn on").fetchSemanticsNode())
            waitFor("the offer to go") { !offerShown() }
            assertTrue("Turn on sets Draw with stylus only", app().stylusPrefs.drawWithStylusOnly)
        }
        // Back is Not now
        offerNeverShown()
        withDocument { _, _ ->
            chooseTool(ToolKind.Pen)
            gesture(screenOf(100f, 300f), screenOf(300f, 300f))
            waitFor("the offer") { offerShown() }
            RealTouch.back()
            waitFor("the offer to go") { !offerShown() }
            assertFalse("Back is Not now", app().stylusPrefs.drawWithStylusOnly)
            assertNotNull("and the document is still open", app().sessions.peek(MAIN_WINDOW))
        }
        // a tap outside the dialog is Not now
        offerNeverShown()
        withDocument { _, _ ->
            chooseTool(ToolKind.Pen)
            gesture(screenOf(100f, 300f), screenOf(300f, 300f))
            waitFor("the offer") { offerShown() }
            // well away from the left edge, which Samsung keeps for its back gesture (a tap at x=30 never reached the dialog on the S9, the Flip6 and once a Pixel 9): 10 % of the window's width in, and in the upper part
            // of the window, above the dialog's card (it is centred and a few hundred dp high, and begins about 26 dp in from each side, so a point at that height and that far in is on the dim layer, not on the card)
            val screen = context.resources.displayMetrics
            RealTouch.shell("input tap ${(screen.widthPixels * 0.1f).toInt()} ${(screen.heightPixels * 0.15f).toInt()}")
            waitFor("the offer to go") { !offerShown() }
            assertFalse("a tap outside is Not now", app().stylusPrefs.drawWithStylusOnly)
        }
    }

    // ---------------------------------------------------------------- the Back-gesture band (07)

    @Test fun whileADrawingToolIsOnTheBackGestureBandIsAskedForAndFollowsTheLastTouch() {
        withDocument { scenario, _ ->
            val density = context.resources.displayMetrics.density
            fun rects(): List<android.graphics.Rect> {
                val out = mutableListOf<android.graphics.Rect>()
                instrumentation.runOnMainSync {
                    scenario.onActivity { activity ->
                        fun walk(v: android.view.View) {
                            val at = IntArray(2)
                            v.getLocationInWindow(at)
                            for (r in v.systemGestureExclusionRects) out += android.graphics.Rect(r).also { it.offset(at[0], at[1]) }
                            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                        }
                        walk(activity.window.decorView)
                    }
                }
                return out
            }
            val bandHeights = { rs: List<android.graphics.Rect> -> rs.filter { it.left < 10 * density || it.right > context.resources.displayMetrics.widthPixels - 10 * density }.map { it.height() } }
            chooseTool(ToolKind.Select)
            settle()
            assertTrue("no band while Select is chosen: ${rects()}", bandHeights(rects()).none { it >= 130 * density.toInt() && it <= 201 * density.toInt() && it != 64 * density.toInt() })
            chooseTool(ToolKind.Pen)
            settle()
            val nearTop = inList(0.25f, 0.2f)
            gesture(nearTop, Offset(nearTop.x + 40f, nearTop.y), steps = 2)
            settle()
            val high = rects().filter { abs(it.height() - 200 * density) <= 2f || abs(it.height() - 136 * density) <= 2f }
            assertTrue("a 200 dp band and a 136 dp band: ${rects()}", high.any { abs(it.height() - 200 * density) <= 2f } && high.any { abs(it.height() - 136 * density) <= 2f })
            val bandCentre = high.first { abs(it.height() - 200 * density) <= 2f }.let { (it.top + it.bottom) / 2f }
            val nearBottom = inList(0.25f, 0.8f)
            gesture(nearBottom, Offset(nearBottom.x + 40f, nearBottom.y), steps = 2)
            settle()
            val low = rects().first { abs(it.height() - 200 * density) <= 2f }
            assertTrue("the band moved down with the last touch: $bandCentre -> ${(low.top + low.bottom) / 2f}", (low.top + low.bottom) / 2f > bandCentre + 100f)
        }
    }

    /** Erase and undo twelve times in a row: every erase leaves one stroke and every undo two in the saved file (a rare "undo gave back one" was seen once in a run of the whole class). */
    @Test fun eraseAndUndoTwelveTimesGiveTheSameFilesEachTime() {
        withDocument { _, session ->
            eraseAndUndoRounds(session)
        }
    }

    private fun eraseAndUndoRounds(session: DocumentSession) {
        chooseTool(ToolKind.Pen)
        drawSwipe("touchscreen", 100f, 300f, 400f, 300f)
        waitForInkAt(session, 250f, 300f, "the first stroke")
        drawSwipe("touchscreen", 100f, 400f, 400f, 440f)
        waitForInkAt(session, 250f, 420f, "the second stroke")
        settle()
        awaitTheLine()
        chooseTool(ToolKind.Eraser)
        val failures = ArrayList<String>()
        repeat(12) { i ->
            val at = screenOf(380f, 300f)
            RealTouch.shell("input tap ${at.x.toInt()} ${at.y.toInt()}")
            waitFor("the stroke to be erased", 20_000) { inkAt(session, 250f, 300f).isEmpty() }
            settle()
            val erased = inkIn(save(session, "stress-erased")).size
            compose.blockingWithClock { session.undo() }
            session.pagesChanged()
            waitFor("the stroke to come back", 20_000) { inkAt(session, 250f, 300f).isNotEmpty() }
            val undone = inkIn(save(session, "stress-undone")).size
            android.util.Log.i("FOLDMARK-INK", "round ${i + 1}: after the erase $erased, after the undo $undone")
            if (erased != 1 || undone != 2) failures += "round ${i + 1}: erased=$erased undone=$undone"
        }
        assertTrue("erase and undo: $failures", failures.isEmpty())
    }


    // ---------------------------------------------------------------- the reviewer's two MAJ (round 2)

    /** Eight strokes as fast as handwriting (each a few tens of milliseconds, one right after the other): [ys] are their heights in points. */
    private val fastYs = listOf(120f, 170f, 220f, 270f, 320f, 370f, 420f, 470f)

    /**
     * Draws a stroke at each of [ys] one right after the other and returns **how far the page moved while they were drawn, in points**: something that appears above the pages (the "1 change" line, which came in
     * late on a slow phone) moves them by its height (04 "Reading place"), so a stroke aimed after that lands that much higher on the page: it is saved, only not at the y it was aimed at (round 4: the "lost" stroke of
     * the kill scenario, and probably builder-2's one of eight on pdf-fold). A caller that looks for a stroke looks at its y and at its y less this.
     * (The tests set the tool outside annotate mode; in S-03 the line is part of the top bar from the start and doesn't come in.)
     */
    private fun drawFastStrokes(ys: List<Float>): Float {
        // The first stroke, then the save-status line that it brings (it comes in a moment after the stroke is kept and moves the page down by its own height, 56 dp, which is about 48 pt on a Pixel Fold's
        // window: nearly the 50 pt between the strokes, so "the stroke at the row, or at the row less the move" could not tell a neighbour's stroke from the undone one), the page settled, and then the
        // rest of the strokes fast. No stroke is drawn while the page moves, the ink is where it was aimed, and the move is 0. On `pdf-fold` the line is there within the strokes (39 pt there); on
        // `pdf-pixelfold` and a real Pixel Fold it came about 4 s after the first stroke (Test Lab, 2026-12-06; tk-f08ad7ba2924). No line within 15 s leaves things as they were (the line is not waited for).
        gestureOnce(screenOf(120f, ys.first()), screenOf(300f, ys.first()), MotionEvent.TOOL_TYPE_STYLUS, 3, 4, { 1f }, 0, Ending.Lift)
        runCatching { compose.waitUntil(15_000) { compose.onAllNodesWithTag(RecoveryTags.STATUS_LINE).fetchSemanticsNodes().isNotEmpty() } }
        settle()
        val firstTop = pageNode(0).positionOnScreen.y
        for (y in ys.drop(1)) gestureOnce(screenOf(120f, y), screenOf(300f, y), MotionEvent.TOOL_TYPE_STYLUS, 3, 4, { 1f }, 0, Ending.Lift)
        settle()
        val node = pageNode(0)
        return (node.positionOnScreen.y - firstTop) / (node.size.width / PAGE_WIDTH_PT)
    }

    /** Whether a stroke is at the page's y, or at that y less [shift] (see [drawFastStrokes]). */
    private fun strokeAt(session: DocumentSession, y: Float, shift: Float): Boolean = inkAt(session, 210f, y).isNotEmpty() || (shift != 0f && inkAt(session, 210f, y - shift).isNotEmpty())

    /** One gesture from one device: every event says stylus + touchscreen (a palm that lands first and a stylus that joins it are one stream, as on a phone with a pen; mixed sources are refused by Android 10). */
    private fun injectOneSource(action: Int, fingers: List<Finger>) {
        val props = fingers.map { f -> MotionEvent.PointerProperties().also { it.id = f.id; it.toolType = f.tool } }.toTypedArray()
        val coords = fingers.map { f -> MotionEvent.PointerCoords().also { it.x = f.x; it.y = f.y; it.pressure = f.pressure; it.size = 0.1f } }.toTypedArray()
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /**
     * WO-20 round 3, MIN-1 (the reviewer's probes C and D): a palm that is NOT cancelled by the system (Android 10) lands first and rests, then the stylus draws. The stylus's stroke is saved, the palm's
     * path is not a stroke, and the page does not move or zoom.
     */
    private fun palmFirst(stylusOnly: Boolean) {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            instrumentation.runOnMainSync { app().stylusPrefs.drawWithStylusOnly = stylusOnly }
            settle()
            val before = placeNow()
            val palm = screenOf(80f, 600f)
            val from = screenOf(150f, 300f)
            val to = screenOf(450f, 300f)
            downTime = SystemClock.uptimeMillis()
            fun pen(i: Int) = Finger(1, from.x + (to.x - from.x) * i / 15f, from.y, MotionEvent.TOOL_TYPE_STYLUS)
            fun hand(i: Int) = Finger(0, palm.x + i * 2f, palm.y + i * 3f)
            injectOneSource(MotionEvent.ACTION_DOWN, listOf(hand(0)))
            for (i in 1..3) { Thread.sleep(16); injectOneSource(MotionEvent.ACTION_MOVE, listOf(hand(i))) }
            injectOneSource(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand(3), pen(0)))
            for (i in 1..15) { Thread.sleep(16); injectOneSource(MotionEvent.ACTION_MOVE, listOf(hand(3 + i), pen(i))) }
            injectOneSource(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand(18), pen(15)))
            Thread.sleep(16)
            injectOneSource(MotionEvent.ACTION_UP, listOf(hand(18)))
            settle()
            Thread.sleep(1_500)
            val after = placeNow()
            val saved = inkIn(save(session, "palm-first-$stylusOnly"))
            android.util.Log.i("FOLDMARK-E2E", "palm first, stylus only=$stylusOnly: place $before -> $after; saved strokes ${saved.size}: ${saved.map { it.points.first() to it.points.last() }}")
            assertEquals("one stroke, the stylus's (stylus only=$stylusOnly): ${saved.map { it.points.first() to it.points.last() }}", 1, saved.size)
            assertEquals("it starts where the stylus touched", 150f, saved.single().points.first().first, 8f)
            assertEquals("the page did not zoom", before.zoom, after.zoom, 0.001f)
            assertEquals("the page did not move", before, after)
        }
    }

    /**
     * WO-20 round 4, MIN-1 of the round 3 review (the reviewer's probes E and F): a palm lands first and then **slides** (10 px a frame) while the stylus draws a level line. On Android 10 the system does not drop the palm,
     * so while the pen owns the gesture the palm's changes must be consumed too: the page must not scroll under the pen, and the line stays level.
     */
    private fun palmSlides(stylusOnly: Boolean) {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            instrumentation.runOnMainSync { app().stylusPrefs.drawWithStylusOnly = stylusOnly }
            settle()
            val before = placeNow()
            val palm = screenOf(80f, 600f)
            val from = screenOf(150f, 300f)
            val to = screenOf(450f, 300f)
            downTime = SystemClock.uptimeMillis()
            fun pen(i: Int) = Finger(1, from.x + (to.x - from.x) * i / 15f, from.y, MotionEvent.TOOL_TYPE_STYLUS)
            fun hand(i: Int) = Finger(0, palm.x, palm.y - i * 10f)
            injectOneSource(MotionEvent.ACTION_DOWN, listOf(hand(0)))
            Thread.sleep(16)
            injectOneSource(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand(0), pen(0)))
            for (i in 1..15) { Thread.sleep(16); injectOneSource(MotionEvent.ACTION_MOVE, listOf(hand(i), pen(i))) }
            injectOneSource(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand(15), pen(15)))
            Thread.sleep(16)
            injectOneSource(MotionEvent.ACTION_UP, listOf(hand(15)))
            settle()
            Thread.sleep(1_500)
            val after = placeNow()
            val saved = inkIn(save(session, "palm-slides-$stylusOnly"))
            val ys = saved.flatMap { st -> st.points.map { it.second } }
            android.util.Log.i("FOLDMARK-E2E", "palm slides, stylus only=$stylusOnly: place $before -> $after; strokes ${saved.size}; y ${ys.minOrNull()} .. ${ys.maxOrNull()}")
            assertEquals("one stroke, the stylus's", 1, saved.size)
            assertEquals("the page did not scroll while the pen drew", before, after)
            assertTrue("the line is level (y ${ys.minOrNull()} .. ${ys.maxOrNull()})", ys.max() - ys.min() < 6f)
        }
    }

    @Test fun aPalmThatSlidesWhileThePenDrawsDoesNotScrollThePageWithStylusOnly() = palmSlides(stylusOnly = true)

    @Test fun aPalmThatSlidesWhileThePenDrawsDoesNotScrollThePageWithFingersDrawing() = palmSlides(stylusOnly = false)

    /** The reviewer's probes G and H: a palm rests (still) for the whole time while the stylus draws TWO strokes, a pause between them: both are saved, the palm's none, and the page stays. */
    private fun twoPenStrokesUnderOnePalm(stylusOnly: Boolean) {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            instrumentation.runOnMainSync { app().stylusPrefs.drawWithStylusOnly = stylusOnly }
            settle()
            val before = placeNow()
            val palm = screenOf(80f, 600f)
            downTime = SystemClock.uptimeMillis()
            val hand = Finger(0, palm.x, palm.y)
            injectOneSource(MotionEvent.ACTION_DOWN, listOf(hand))
            for (yPt in listOf(250f, 400f)) {
                val from = screenOf(150f, yPt)
                val to = screenOf(450f, yPt)
                fun pen(i: Int) = Finger(1, from.x + (to.x - from.x) * i / 12f, from.y, MotionEvent.TOOL_TYPE_STYLUS)
                Thread.sleep(16)
                injectOneSource(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand, pen(0)))
                for (i in 1..12) { Thread.sleep(16); injectOneSource(MotionEvent.ACTION_MOVE, listOf(hand, pen(i))) }
                injectOneSource(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(hand, pen(12)))
                Thread.sleep(200)
            }
            injectOneSource(MotionEvent.ACTION_UP, listOf(hand))
            settle()
            Thread.sleep(1_500)
            val saved = inkIn(save(session, "two-pen-strokes-$stylusOnly"))
            assertEquals("two strokes, both the stylus's", 2, saved.size)
            assertEquals("they start where the stylus touched", listOf(150f, 150f), saved.map { Math.round(it.points.first().first / 10f) * 10f })
            assertEquals("the page stayed", before, placeNow())
        }
    }

    @Test fun twoPenStrokesUnderOneRestingPalmAreBothSavedWithStylusOnly() = twoPenStrokesUnderOnePalm(stylusOnly = true)

    @Test fun twoPenStrokesUnderOneRestingPalmAreBothSavedWithFingersDrawing() = twoPenStrokesUnderOnePalm(stylusOnly = false)

    @Test fun aPalmThatLandsFirstDoesNotTakeTheStylusStrokeWithStylusOnly() = palmFirst(stylusOnly = true)

    @Test fun aPalmThatLandsFirstDoesNotTakeTheStylusStrokeWithFingersDrawing() = palmFirst(stylusOnly = false)

    /** WO-20 limit (a): the overlay's own copy of a saved stroke goes when the viewer says the page's new pictures are drawn, not after a fixed time (and never later than the 2 s limit). */
    @Test fun aSavedStrokesOwnCopyGoesWhenThePagesNewPicturesAreDrawn() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val overlay = app().inkOverlays.getValue(MAIN_WINDOW)
            drawFastStrokes(listOf(200f))
            val start = SystemClock.uptimeMillis()
            waitFor("the stroke is in the document", 40_000) { inkAt(session, 210f, 200f).isNotEmpty() }
            waitFor("the copy is gone", 10_000) { overlay.strokesHeldForPicture == 0 }
            val held = SystemClock.uptimeMillis() - start
            val changed = session.pageRevisions.value[0] ?: 0
            android.util.Log.i("FOLDMARK-E2E", "ink copy held until the picture: $held ms (page count $changed, drawn ${session.pageRevisionsDrawn.value[0]})")
            assertTrue("the page changed", changed >= 1)
            assertTrue("the viewer drew the page's new picture (drawn ${session.pageRevisionsDrawn.value[0]} of $changed)", (session.pageRevisionsDrawn.value[0] ?: 0) >= changed)
        }
    }

    /** MAJ-1: Undo right after fast writing takes back the LAST stroke (the queue held each stroke 450 ms, so the last ones were still waiting and Undo took back one in the middle). */
    @Test fun undoRightAfterEightFastStrokesTakesBackTheLastOneAndOnlyIt() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val shift = drawFastStrokes(fastYs)
            val undone = compose.blockingWithClock { session.undo() }
            assertTrue("something was undone", undone != null)
            settle()
            Thread.sleep(3_000) // anything still on its way is in by now
            val present = fastYs.map { y -> strokeAt(session, y, shift) }
            android.util.Log.i("FOLDMARK-E2E", "eight fast strokes after Undo: the page moved $shift points while they were drawn; present $present")
            assertEquals("after Undo the first seven stay and the eighth is gone", listOf(true, true, true, true, true, true, true, false), present)
        }
    }

    /** MAJ-1: a second Undo and a Redo in a row still follow the order of the strokes. */
    @Test fun twoUndosAndARedoAfterFastStrokesFollowTheOrderOfTheStrokes() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val shift = drawFastStrokes(fastYs.take(5))
            compose.blockingWithClock { session.undo() }
            compose.blockingWithClock { session.undo() }
            compose.blockingWithClock { session.redo() }
            settle()
            Thread.sleep(2_000)
            val present = fastYs.take(5).map { y -> strokeAt(session, y, shift) }
            if (present != listOf(true, true, true, true, false)) throw AssertionError("the fifth and the fourth were undone, the fourth redone: wanted [true, true, true, true, false], the page shows $present; ${whatTheDocumentHolds(session, fastYs.take(5), shift)}")
        }
    }

    /** For a failure message: the journal as the session wrote it (+ a stroke added, - deleted, R restored, each by its first point's row), where the page's strokes are (at the row aimed at, and at that row less the page's move), and how often the drain was given up. */
    private fun whatTheDocumentHolds(session: DocumentSession, rows: List<Float>, shift: Float): String {
        val entries = compose.blockingWithClock { session.edits.entriesAfterBase() }
        val seen = HashMap<Any, Int>()
        val journal = entries.joinToString(" ") { e ->
            when (val op = e.op) {
                is com.tworabbitssoftware.foldmark.core.model.EditOp.AddInk -> { val ys = op.strokes[0].map { it.y }; val y = ys.first().toInt(); seen[op.id] = y; if (ys.max() - ys.min() > 2f) "+$y(BENT: rows ${ys.min().toInt()} to ${ys.max().toInt()})" else "+$y" }
                is com.tworabbitssoftware.foldmark.core.model.EditOp.DeleteAnnotation -> "-${seen[op.id]}"
                is com.tworabbitssoftware.foldmark.core.model.EditOp.RestoreAnnotation -> "R${seen[op.id]}"
                else -> op::class.simpleName.orEmpty()
            }
        }
        val hits = rows.joinToString(" ") { y -> "$y:${inkAt(session, 210f, y).size}/${inkAt(session, 210f, y - shift).size}" }
        return "the page moved ${"%.1f".format(shift)} pt; journal [$journal]; ink at the row aimed at / at the row less the move: $hits; the drain was given up ${session.drainsGivenUp.value} times"
    }

    /**
     * **The cause of "a middle stroke is missing" after two undos and a redo** (tk-c94fc16d4cd0). The stroke is not missing: it is **bent**. The first change of the document brings the "1 change, not saved yet" line in a moment
     * after it is made (the journal is written within two seconds), and when that happens while a stroke is being drawn the page moves under the pen by the line's height: the stroke is saved with its first points at one row and
     * the rest at another, so a look at the row it was aimed at (or at that row less the move) finds nothing at the middle of it. The journal and the order of Undo and Redo were right every time (`+120 +170 +135 +270 +320 -320 -270 R270`:
     * the third stroke was aimed at 220). Here the change is made **while the first, slow stroke is drawn** (as the quick stroke before it does in the real test, at a time that varies), so the line comes in under the pen every time.
     * **Every saved stroke must be straight** (the page stood still), and Undo and Redo follow the order of the strokes.
     */
    @Test fun aStrokeDrawnWhileTheLineComesInIsStraightAndUndoAndRedoStillFollowTheOrder() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            // the slow stroke (4 s) at row 120; after its eighth move a change is made (a tiny stroke at row 450, through the session) and the line comes in (it follows the journal's write, within about two seconds)
            val topBefore = pageNode(0).positionOnScreen.y
            val from = screenOf(120f, 120f)
            val to = screenOf(500f, 120f)
            downTime = SystemClock.uptimeMillis()
            fun at(i: Int) = Finger(0, from.x + (to.x - from.x) * i / 130f, from.y, MotionEvent.TOOL_TYPE_STYLUS)
            inject(MotionEvent.ACTION_DOWN, listOf(at(0)))
            for (i in 1..130) {
                Thread.sleep(30)
                inject(MotionEvent.ACTION_MOVE, listOf(at(i)))
                if (i == 8) {
                    compose.blockingWithClock {
                        session.perform(
                            com.tworabbitssoftware.foldmark.core.model.EditOp.AddInk(
                                0, listOf(listOf(com.tworabbitssoftware.foldmark.core.model.InkPoint(200f, 450f), com.tworabbitssoftware.foldmark.core.model.InkPoint(240f, 450f))), 0xFF1E88E5.toInt(), 2f, 1f,
                                com.tworabbitssoftware.foldmark.core.model.AnnotationId.newId(),
                            ),
                        )
                    }
                }
            }
            Thread.sleep(30)
            val topAtTheLift = pageNode(0).positionOnScreen.y
            inject(MotionEvent.ACTION_UP, listOf(at(130)))
            android.util.Log.i("FOLDMARK-UNDO-ORDER", "the page's top was $topBefore px before the slow stroke and $topAtTheLift px at its lift: it ${if (topAtTheLift != topBefore) "MOVED under the pen" else "stood still"}")
            settle()
            // two quick strokes after it
            gestureOnce(screenOf(120f, 220f), screenOf(300f, 220f), MotionEvent.TOOL_TYPE_STYLUS, 3, 4, { 1f }, 0, Ending.Lift)
            gestureOnce(screenOf(120f, 320f), screenOf(300f, 320f), MotionEvent.TOOL_TYPE_STYLUS, 3, 4, { 1f }, 0, Ending.Lift)
            settle()
            Thread.sleep(1_500)
            val rows = listOf(120f, 220f, 320f, 450f)
            val strokes = compose.blockingWithClock { session.edits.entriesAfterBase() }.mapNotNull { (it.op as? com.tworabbitssoftware.foldmark.core.model.EditOp.AddInk)?.strokes?.firstOrNull() }
            val bent = strokes.filter { stroke -> stroke.maxOf { it.y } - stroke.minOf { it.y } > 2f }
            assertEquals("four strokes were saved", 4, strokes.size)
            assertEquals("every saved stroke is straight: the page stood still under the pen; ${whatTheDocumentHolds(session, rows, 0f)}", 0, bent.size)
            compose.blockingWithClock { session.undo() }
            compose.blockingWithClock { session.undo() }
            compose.blockingWithClock { session.redo() }
            settle()
            Thread.sleep(1_000)
            val present = rows.map { y -> inkAt(session, 210f, y).isNotEmpty() }
            assertEquals("the quick strokes at 320 and 220 were undone, the one at 220 redone: ${whatTheDocumentHolds(session, rows, 0f)}", listOf(true, true, false, true), present)
        }
    }

    /** MAJ-1: a Save right after fast writing has every stroke the person saw drawn: the file the save wrote holds all eight. */
    @Test fun aSaveRightAfterEightFastStrokesHasEveryStroke() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            drawFastStrokes(fastYs)
            val outcome = compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            android.util.Log.i("FOLDMARK-INK", "the save said $outcome")
            val saved = File(evidenceDir, "fast-strokes-saved.pdf")
            saved.writeBytes(openedProvider!!.bytes())
            val strokes = inkIn(saved)
            assertEquals("the saved file holds all eight strokes: the save said $outcome", 8, strokes.size)
        }
    }

    /**
     * MAJ-2: a finger resting on the screen while the stylus draws (a palm the system did not cancel, a hand holding the phone) neither zooms nor moves the page, and the stroke is kept
     * whole. The stylus draws away from the finger, which a pinch would answer with a zoom.
     */
    @Test fun aFingerRestingWhileTheStylusDrawsAwayFromItDoesNotZoomOrMoveThePage() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val before = placeNow()
            val from = screenOf(150f, 500f)
            val to = screenOf(450f, 200f)
            val rest = screenOf(60f, 560f)
            downTime = SystemClock.uptimeMillis()
            fun pen(i: Int) = Finger(0, from.x + (to.x - from.x) * i / 20f, from.y + (to.y - from.y) * i / 20f, MotionEvent.TOOL_TYPE_STYLUS)
            inject(MotionEvent.ACTION_DOWN, listOf(pen(0)))
            for (i in 1..2) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, listOf(pen(i))) }
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(pen(2), Finger(1, rest.x, rest.y)))
            for (i in 3..20) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, listOf(pen(i), Finger(1, rest.x, rest.y))) }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(pen(20), Finger(1, rest.x, rest.y)))
            Thread.sleep(16)
            inject(MotionEvent.ACTION_UP, listOf(pen(20)))
            settle()
            val after = placeNow()
            val saved = inkIn(save(session, "palm-rests"))
            saveShot("06-finger-resting-while-the-stylus-draws")
            assertEquals("the zoom: before $before, after $after", before.zoom, after.zoom, 0.001f)
            assertEquals("one stroke was saved", 1, saved.size)
            val points = saved.single().points
            assertEquals("the stroke starts where the stylus touched (x)", 150f, points.first().first, 6f)
            assertEquals("and ends where it lifted (x)", 450f, points.last().first, 6f)
            assertEquals("(y)", 200f, points.last().second, 6f)
        }
    }

    /** MAJ-2: the stylus drawing beside a resting finger on the same spot as in the reviewer's first probe (the finger rests lower, the line runs along). */
    @Test fun aFingerRestingWhileTheStylusDrawsAlongTheRowDoesNotZoom() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            settle()
            val before = placeNow()
            val from = screenOf(100f, 300f)
            val rest = screenOf(300f, 600f)
            downTime = SystemClock.uptimeMillis()
            fun pen(i: Int) = Finger(0, from.x + 20f * i, from.y, MotionEvent.TOOL_TYPE_STYLUS)
            inject(MotionEvent.ACTION_DOWN, listOf(pen(0)))
            for (i in 1..3) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, listOf(pen(i))) }
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(pen(3), Finger(1, rest.x, rest.y)))
            for (i in 4..20) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, listOf(pen(i), Finger(1, rest.x, rest.y))) }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(pen(20), Finger(1, rest.x, rest.y)))
            Thread.sleep(16)
            inject(MotionEvent.ACTION_UP, listOf(pen(20)))
            settle()
            val after = placeNow()
            assertEquals("the zoom: before $before, after $after", before.zoom, after.zoom, 0.001f)
            assertEquals("one stroke was saved", 1, inkIn(save(session, "palm-rests-row")).size)
        }
    }

    /** MAJ-2: two fingers still pinch the page with "Draw with stylus only" on (the pinch handler only ignores a pointer of another kind than the one that touched first). */
    @Test fun aTwoFingerPinchStillZoomsWithDrawWithStylusOnlyOn() {
        withDocument { _, _ ->
            chooseTool(ToolKind.Pen)
            instrumentation.runOnMainSync { app().stylusPrefs.drawWithStylusOnly = true }
            settle()
            val before = placeNow().zoom
            val centre = inList(0.5f, 0.5f)
            fun two(spread: Float) = listOf(Finger(0, centre.x - spread, centre.y), Finger(1, centre.x + spread, centre.y))
            downTime = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, centre.x - 60f, centre.y)))
            inject(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(60f))
            for (i in 1..14) { Thread.sleep(16); inject(MotionEvent.ACTION_MOVE, two(60f + 18f * i)) }
            inject(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), two(60f + 18f * 14))
            inject(MotionEvent.ACTION_UP, listOf(Finger(0, centre.x - 60f - 18f * 14, centre.y)))
            settle()
            val after = placeNow().zoom
            assertTrue("two fingers zoomed the page in: $before -> $after", after > before * 1.3f)
        }
    }

    /** The same pinch with a stylus resting on the screen as well? No: a pinch is two fingers; the stylus is the other kind and is ignored (see the two tests above). */

    // ---------------------------------------------------------------- the first touch (the lead's item D)

    @Test fun aTouchRightAfterAnEditIsStillOfferedToInk() {
        withDocument { _, session ->
            chooseTool(ToolKind.Pen)
            val overlay = app().inkOverlays.getValue(MAIN_WINDOW)
            val missed = ArrayList<String>()
            for (delay in listOf(0L, 8L, 16L, 33L, 66L, 120L)) {
                repeat(4) { round ->
                    // an edit makes the viewer drop every picture and its table of page sizes (session.pagesChanged); the next touch comes `delay` ms later
                    instrumentation.runOnMainSync { session.pagesChanged() }
                    if (delay > 0) Thread.sleep(delay)
                    val taken = overlay.touchesTaken
                    val at = screenOf(120f + round * 30f, 200f + (delay % 7) * 20f)
                    downTime = SystemClock.uptimeMillis()
                    inject(MotionEvent.ACTION_DOWN, listOf(Finger(0, at.x, at.y)))
                    inject(MotionEvent.ACTION_MOVE, listOf(Finger(0, at.x + 20f, at.y + 5f)))
                    inject(MotionEvent.ACTION_UP, listOf(Finger(0, at.x + 20f, at.y + 5f)))
                    val end = SystemClock.uptimeMillis() + 1_500
                    while (overlay.touchesTaken == taken && SystemClock.uptimeMillis() < end) Thread.sleep(10)
                    if (overlay.touchesTaken == taken) missed += "${delay} ms after the edit (round $round)"
                    Thread.sleep(400)
                }
            }
            android.util.Log.i("FOLDMARK-INK", "touches right after an edit not offered to ink: ${missed.size} of 24: $missed")
            assertTrue("a touch right after an edit was not offered to ink: $missed", missed.isEmpty())
        }
    }

    // ---------------------------------------------------------------- NFR-08: how long a stroke takes to show

    @Test fun measureTheTimeFromATouchToTheLineBeingPainted() {
        withDocument { _, _ ->
            chooseTool(ToolKind.Pen)
            val overlay = app().inkOverlays.getValue(MAIN_WINDOW)
            val painted = java.util.concurrent.ConcurrentHashMap<Int, Long>()
            overlay.paintProbe = { points, now -> painted.putIfAbsent(points, now) }
            val latencies = ArrayList<Long>()
            repeat(6) { round ->
                painted.clear()
                val y = 120f + round * 50f
                val times = gesture(screenOf(60f, y), screenOf(520f, y + 40f), steps = 40, stepMillis = 12, pressure = { 0.8f })
                Thread.sleep(300)
                // the n-th move made the stroke n+1 points long (the down is the first); the first paint that has that many points is when it showed
                for (i in 1 until times.size) painted.keys.filter { it > i }.minOrNull()?.let { latencies += painted.getValue(it) - times[i] }
            }
            overlay.paintProbe = null
            assertTrue("measured ${latencies.size} moves", latencies.size >= 100)
            val sorted = latencies.sorted()
            val p50 = sorted[sorted.size / 2]
            val p95 = sorted[(sorted.size * 95) / 100]
            android.util.Log.i("FOLDMARK-NFR08", "touch to the paint pass: n=${sorted.size} min=${sorted.first()} p50=$p50 p95=$p95 max=${sorted.last()} ms")
            File(evidenceDir, "nfr08-latency.txt").writeText("touch (injected) to the paint pass of the line, in ms, n=${sorted.size}: min ${sorted.first()}, p50 $p50, p95 $p95, max ${sorted.last()}\n")
            // NFR-08 says under 25 ms to the line and never over 50 ms on a real device with front-buffer drawing; an emulator on a PC draws in software, so this number is a guard against a regression
            // (the draw pass taking far longer than the frame), not the NFR's own measurement, which needs hardware (OD-21)
            assertTrue("the paint pass of the line is over 250 ms at p95: p95=$p95", p95 <= 250)
        }
    }

    // ---------------------------------------------------------------- what check-ink.ps1 reads

    /** `<name>.ink.txt` next to the saved file: the strokes the render must show (PDF points, top-left origin) and the file they grew from, for check-ink.ps1. */
    private fun writeSidecar(name: String, strokes: List<List<Pair<Float, Float>>>, widthPt: Float, base: String) {
        val lines = ArrayList<String>()
        lines += "pdf=$name.pdf"
        lines += "base=$base.pdf"
        for (stroke in strokes) lines += "stroke page=0 width=$widthPt " + stroke.joinToString(";") { "${it.first},${it.second}" }
        File(evidenceDir, "$name.ink.txt").writeText(lines.joinToString("\n") + "\n")
    }

    private companion object {
        const val PAGE_WIDTH_PT = 595f

        /** Set once the first document of this run has settled. */
        @Volatile var warmedUp = false
    }

}
