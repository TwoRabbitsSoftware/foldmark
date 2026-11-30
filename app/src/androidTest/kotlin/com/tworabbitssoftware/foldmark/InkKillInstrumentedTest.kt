// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationKind
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * WO-20 round 2, the reviewer's MAJ-1 ("a kill during the pile-up misses strokes the person saw drawn"): **a kill during fast writing**, with a REAL kill, driven by the host like
 * `EndToEndKillInstrumentedTest` (`scripts/android/kill-scenarios.ps1 -Only e2e-ink-fast-strokes`):
 *
 *   am instrument -e class ...InkKillInstrumentedTest -e scenario e2e-ink-fast-strokes -e phase start     (draws eight strokes, one right after the other, then waits to be killed)
 *   kill -9 <the app's process>
 *   am instrument -e class ...InkKillInstrumentedTest -e scenario e2e-ink-fast-strokes -e phase verify    (opens the file again)
 *
 * The strokes are drawn with real touch events (through UiAutomation) on the real screen. The marker the host waits for is written the moment the last finger lifts, so the kill comes while the
 * strokes may still be on their way into the journal. **What must hold after the next start:** the strokes that are there are the FIRST ones drawn and every one of them is counted as an
 * unsaved edit (no stroke is missing in the middle, none is half there), and at least the first one is there. (With the old queue, which held each stroke 450 ms, the first five were
 * there when the person pressed Undo and the rest were still waiting: here that wait is gone, so in practice all eight are there.)
 *
 * It does not use the Compose test rule, for the reason `EndToEndKillInstrumentedTest` gives. Without the arguments the test is skipped.
 */
class InkKillInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val original: ByteArray by lazy { TestPdf.build(pages = 3, padBytes = 4_000) }

    /** The pages' y (points from the top) of the eight strokes: a horizontal line each, from 120 to 300 points across. */
    private val ys = (0 until 8).map { 120f + 50f * it }

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(100)
        }
    }

    private val automation: UiAutomation
        get() = instrumentation.uiAutomation.also {
            val info = it.serviceInfo
            if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                it.serviceInfo = info
            }
        }

    private fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (predicate(node)) return node
            for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        for (root in (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)).distinct()) walk(root)?.let { return it }
        return null
    }

    private fun launchDocument(address: String): ActivityScenario<MainActivity> =
        ActivityScenario.launch(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address))

    private var downTime = 0L

    private fun touch(action: Int, x: Float, y: Float) {
        val props = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.pressure = 1f; it.size = 0.1f })
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            automation.injectInputEvent(event, true)
        } finally {
            event.recycle()
        }
    }

    @Test fun scenario() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("scenario")
        val phase = args.getString("phase")
        assumeTrue("the real-kill ink test is started by the host script", name == SCENARIO && phase != null)
        if (phase == "start") start() else verify()
    }

    private fun start() {
        File(context.filesDir, "kill-scenarios/$SCENARIO").deleteRecursively()
        resetApp()
        val provider = DeviceProvider(context, "normal", original, token = TOKEN, seed = true)
        launchDocument(provider.address)
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        var pageNode: AccessibilityNodeInfo? = null
        waitUntil("page 1 is on the screen") {
            pageNode = find { it.contentDescription?.toString()?.startsWith("Page 1 of") == true }
            pageNode != null
        }
        Thread.sleep(5_000) // the first frames of a fresh start are slow: the first touch waits for them
        instrumentation.runOnMainSync { app().activeTool.tool = ToolKind.Pen }
        // eight strokes, one right after the other (a few milliseconds of finger time each). Where the page is on the screen is looked up before each one: the "1 change" line comes in above the pages
        // when the first stroke is in the document and moves them down by its height
        // **The page moves under the strokes** (the reading-place rule, 04: something that appears above the pages moves them by its height). On Android 17 the "1 change" line came in after the fourth stroke was
        // aimed, the page moved down by its height (148 px) and the stroke landed 81 points higher on the page: it was SAVED, only not where the test had aimed (round 4, the "lost stroke"). And the accessibility
        // tree is a moment behind the screen: its bounds still said the old place while the finger touched the new one. So the test notes where the page's top was for each stroke, and a stroke counts when it is
        // at the place it was aimed at OR that place less the distance the page moved in all.
        val notes = File(context.filesDir, "kill-scenarios/$SCENARIO/strokes.txt").also { it.parentFile?.mkdirs(); it.delete() }
        for ((n, y) in ys.withIndex()) {
            val node = find { it.contentDescription?.toString()?.startsWith("Page 1 of") == true } ?: pageNode!!
            val page = Rect().also { node.getBoundsInScreen(it) }
            val scale = page.width() / 595f
            val sy = page.top + y * scale
            downTime = SystemClock.uptimeMillis()
            touch(MotionEvent.ACTION_DOWN, page.left + 120f * scale, sy)
            for (i in 1..3) {
                Thread.sleep(4)
                touch(MotionEvent.ACTION_MOVE, page.left + (120f + 60f * i) * scale, sy)
            }
            touch(MotionEvent.ACTION_UP, page.left + 300f * scale, sy)
            if (n == ys.lastIndex) {
                // the last finger is up: the host may kill us now, while the strokes are on their way into the journal
                File(context.filesDir, "kill-scenarios/$SCENARIO/REACHED").also { it.parentFile?.mkdirs() }.writeText(SCENARIO)
            }
            val after = Rect().also { r -> (find { it.contentDescription?.toString()?.startsWith("Page 1 of") == true } ?: node).getBoundsInScreen(r) }
            notes.appendText("$n $y ${page.top} ${after.top} $scale\n")
            android.util.Log.i("FOLDMARK-E2E", "ink kill: stroke $n aimed at $y, the page top was ${page.top} before and ${after.top} after the touch")
        }
        Thread.sleep(10 * 60_000L)
    }

    private fun verify() {
        val provider = DeviceProvider(context, "normal", original, token = TOKEN, seed = false)
        launchDocument(provider.address).use {
            waitUntil("the session is open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            // the journal is replayed into the document while it opens: wait until the count has stopped moving
            var last = -1
            var still = 0
            waitUntil("the unsaved count to settle") {
                val now = session.edits.unsavedCount.value
                still = if (now == last) still + 1 else 0
                last = now
                still >= 10
            }
            val unsaved = session.edits.unsavedCount.value
            // the changes the killed run had not saved are HELD when the file opens again (the document is read-only, with the note "Earlier unsaved changes can't be shown"): the person's choice to
            // bring them back is the session's restoreHeld, which the recovery panel calls
            if (session.unreplayedCount.value > 0) runBlocking { session.restoreHeld() }
            // what the document holds, read from the file a save of it writes (MuPDF reads it back): the heights of the ink strokes it has
            fun strokeHeights(): List<Float> = runCatching {
                val out = File(context.cacheDir, "ink-kill-check.pdf")
                runBlocking { session.writeNewVersion(out) }
                com.artifex.mupdf.fitz.Context.init()
                val d = com.artifex.mupdf.fitz.Document.openDocument(out.path)
                try {
                    val pg = d.loadPage(0) as com.artifex.mupdf.fitz.PDFPage
                    try {
                        pg.annotations.orEmpty().filter { it.type == com.artifex.mupdf.fitz.PDFAnnotation.TYPE_INK }.mapNotNull { a -> a.inkList?.firstOrNull()?.firstOrNull()?.y }
                    } finally { pg.destroy() }
                } finally { d.destroy() }
            }.getOrElse { emptyList() }
            val heights = strokeHeights()
            // how far the page moved while the strokes were drawn, in points (see start()): from the first top noted to the lowest one
            val noted = runCatching { File(context.filesDir, "kill-scenarios/$SCENARIO/strokes.txt").readLines().map { l -> l.split(' ').map { it.toFloat() } } }.getOrDefault(emptyList())
            val moved = if (noted.isEmpty()) 0f else (noted.maxOf { maxOf(it[2], it[3]) } - noted.first()[2]) / noted.first()[4]
            val present = ys.map { y -> heights.any { h -> kotlin.math.abs(h - y) < 5f || kotlin.math.abs(h - (y - moved)) < 5f } }
            android.util.Log.i("FOLDMARK-E2E", "ink kill: the page moved $moved points while the strokes were drawn; the strokes were aimed at $ys")
            val ops = runBlocking { session.edits.entriesAfterBase() }.map { it.op }
            android.util.Log.i("FOLDMARK-E2E", "ink kill: unsaved=$unsaved present=$present readOnly=${session.readOnly.value} journal ops=${ops.size} heights in the document: $heights")
            assertTrue("at least the first stroke is there: $present (unsaved $unsaved, readOnly ${session.readOnly.value}, heights $heights)", present.first())
            val count = present.count { it }
            assertEquals("the strokes that are there are the FIRST ones drawn, none missing in the middle: $present", List(8) { it < count }, present)
            assertEquals("every stroke that is there is counted as an unsaved edit", count, unsaved)
        }
    }

    companion object {
        const val SCENARIO = "e2e-ink-fast-strokes"
        private const val TOKEN = "e2e-ink"
    }
}
