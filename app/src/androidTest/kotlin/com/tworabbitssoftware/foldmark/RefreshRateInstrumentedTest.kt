// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Dialog
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.Patience
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/** Every change of what the window asks for, from now on, as the window itself reports its attributes. */
internal fun ActivityScenario<MainActivity>.rateChanges(): List<Float> {
    val changes = Collections.synchronizedList(ArrayList<Float>())
    onActivity { activity ->
        val original = activity.window.callback
        var last = activity.window.attributes.preferredRefreshRate
        activity.window.callback = object : Window.Callback by original {
            override fun onWindowAttributesChanged(attrs: WindowManager.LayoutParams) {
                if (attrs.preferredRefreshRate != last) {
                    last = attrs.preferredRefreshRate
                    changes += last
                }
                original.onWindowAttributesChanged(attrs)
            }
        }
    }
    return changes
}

/**
 * NFR-14, the wiring: what the window asks for (`preferredRefreshRate`, read from the window itself), while something moves and at rest. Our emulators have one 60 Hz mode, so these show WHEN the request is
 * made and that it is the display's highest rate, not that a screen speeds up: that takes a real 90 or 120 Hz phone.
 *
 * No Compose test rule: its clock would hold back the app's frames and cancel endless animations, and both matter here. Every touch is injected through the system, as a finger's.
 *
 * A sheet and a menu are windows of their own: a touch there never reaches the Activity, so only the app's scroll report can make the request in those two tests.
 */
@RunWith(AndroidJUnit4::class)
class RefreshRateInstrumentedTest {
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val context get() = instrumentation.targetContext

    @Before fun setUp() {
        resetApp()
        app().settings.setKeepScreenOn(false)
        stylusOfferOff()
        // our emulators have one rate, on which the window is not written: a second, lower one is added, so that the highest stays the screen's own
        ratesForTests = { it + 30f }
    }

    /** The one-time "draw with the stylus only?" question is off: the pen stroke here would raise it, and it covers the tests after it. */
    private fun stylusOfferOff() {
        onMain {
            app().stylusPrefs.drawWithStylusOnly = false
            app().stylusOffer.notNow()
        }
        context.getSharedPreferences("foldmark_ink", android.content.Context.MODE_PRIVATE).edit().putBoolean("stylus_offer_shown", true).commit()
    }

    @After fun tearDown() {
        ratesForTests = null
        app().settings.setKeepScreenOn(false)
        app().patience = Patience()
        onMain {
            app().settings.close()
            app().activeTool.tool = ToolKind.Select
        }
        stylusOfferOff()
        resetApp()
    }

    // ---------------------------------------------------------------- reading the window and the screen

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private fun <T> ActivityScenario<MainActivity>.read(block: (MainActivity) -> T): T {
        var out: T? = null
        onActivity { out = block(it) }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    private fun ActivityScenario<MainActivity>.asked(): Float = read { it.window.attributes.preferredRefreshRate }

    /** The highest rate of the display the window is on, at the resolution it uses now. */
    private fun ActivityScenario<MainActivity>.highest(): Float = read {
        @Suppress("DEPRECATION")
        val display = it.windowManager.defaultDisplay
        display.supportedModes.filter { m -> m.physicalWidth == display.mode.physicalWidth && m.physicalHeight == display.mode.physicalHeight }.maxOf { m -> m.refreshRate }
    }

    private fun await(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + millis
        while (!condition()) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError("Timed out after $millis ms waiting for $what")
            Thread.sleep(50)
        }
    }

    private fun ActivityScenario<MainActivity>.awaitRest(what: String, millis: Long = 8_000) = await("no request $what", millis) { asked() == 0f }

    private fun find(root: AccessibilityNodeInfo?, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (root == null) return null
        if (match(root)) return root
        for (i in 0 until root.childCount) find(root.getChild(i), match)?.let { return it }
        return null
    }

    /** The bounds of the node of the window in front that says [label] (its text or its spoken name). */
    private fun awaitNode(label: String): Rect {
        var node: AccessibilityNodeInfo? = null
        try {
            await("'$label' on the screen", 30_000) {
                node = find(automation.rootInActiveWindow) { it.isVisibleToUser && (it.text?.toString() == label || it.contentDescription?.toString() == label) }
                node != null
            }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message}. ${onScreen()}")
        }
        return Rect().also { node!!.getBoundsInScreen(it) }
    }

    /** What the window in front says, for a failure's message. */
    private fun onScreen(): String {
        val said = ArrayList<String>()
        val root = automation.rootInActiveWindow
        find(root) { n ->
            (n.text ?: n.contentDescription)?.let { said += it.toString() }
            false
        }
        return "In front: ${root?.packageName}, saying ${said.take(40)}"
    }

    // ---------------------------------------------------------------- touches

    private fun send(action: Int, x: Float, y: Float, downTime: Long, tool: Int) {
        val properties = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = tool })
        val coordinates = arrayOf(MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.pressure = 0.6f; it.size = 0.1f })
        val source = if (tool == MotionEvent.TOOL_TYPE_STYLUS) InputDevice.SOURCE_STYLUS else InputDevice.SOURCE_TOUCHSCREEN
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, source, 0)
        try {
            assertTrue("the system took the injected event", automation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /**
     * A drag from ([x], [fromY]) to ([x], [toY]) that holds still before it lifts, so that nothing flings. [halfway] runs with the finger still down.
     */
    private fun drag(x: Float, fromY: Float, toY: Float, tool: Int = MotionEvent.TOOL_TYPE_FINGER, halfway: () -> Unit) {
        val down = SystemClock.uptimeMillis()
        var y = fromY
        var up = false
        send(MotionEvent.ACTION_DOWN, x, y, down, tool)
        try {
            for (i in 1..STEPS) {
                Thread.sleep(20)
                y = fromY + (toY - fromY) * i / STEPS
                send(MotionEvent.ACTION_MOVE, x, y, down, tool)
                if (i == STEPS / 2) halfway()
            }
            Thread.sleep(150)
            send(MotionEvent.ACTION_MOVE, x, y, down, tool)
            send(MotionEvent.ACTION_UP, x, y, down, tool)
            up = true
        } finally {
            if (!up) send(MotionEvent.ACTION_CANCEL, x, y, down, tool)
        }
    }

    /** Drags within [area] (upwards through the middle of it) and checks the request while the finger moves, that it ends soon after, and that it changed exactly once on and once off. */
    private fun ActivityScenario<MainActivity>.dragAndCheck(what: String, area: Rect, tool: Int = MotionEvent.TOOL_TYPE_FINGER, whileMoving: () -> Unit = {}) {
        awaitRest("before $what")
        val highest = highest()
        assertTrue("the display says its rate", highest > 0f)
        val changes = rateChanges()
        drag(area.exactCenterX(), area.top + area.height() * 0.75f, area.top + area.height() * 0.35f, tool) {
            assertEquals("$what: the request while it moves", highest, asked(), 0f)
            whileMoving()
        }
        val lifted = SystemClock.uptimeMillis()
        awaitRest("after $what", REST_WITHIN_MILLIS * 4)
        val took = SystemClock.uptimeMillis() - lifted
        assertTrue("$what: no request within $REST_WITHIN_MILLIS ms of rest (it took $took ms)", took <= REST_WITHIN_MILLIS)
        assertEquals("$what: one change on and one off", listOf(highest, 0f), changes.toList())
    }

    private fun ActivityScenario<MainActivity>.wholeWindow(): Rect = read { Rect().also { r -> it.window.decorView.getGlobalVisibleRect(r) } }

    private fun annotateController(): com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController {
        var found: com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController? = null
        onMain { found = app().annotateOf(MAIN_WINDOW, app().sessions.peek(MAIN_WINDOW)!!) }
        return found!!
    }

    private fun openDocument(pages: Int = 3, outline: List<TestOutline> = emptyList()): Intent {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = pages, outline = outline), displayName = "Čačak.pdf")
        return Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
    }

    private fun awaitDocument() {
        await("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.viewer_document_menu))
        Thread.sleep(1_500) // the first pictures of the pages
    }

    // ---------------------------------------------------------------- while it moves

    @Test fun scrollingSettings() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onMain { app().settings.open() }
            awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
            scenario.dragAndCheck("Settings", scenario.wholeWindow())
        }
    }

    @Test fun scrollingHomesList() {
        runBlocking { app().closeDocument(MAIN_WINDOW).join() } // a closed session left by an earlier test would hide Home
        repeat(40) { i ->
            val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 1, label = "Sabac $i"))
            val id = DocumentIdentity.idOf(DocumentIdentity.of(provider.address))
            app().home.store.addBack(RecentEntry(id, provider.address, "Sabac $i.pdf", "Downloads", System.currentTimeMillis() - i * 1_000L, pageCount = 1))
        }
        runBlocking { app().home.refresh() }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitNode("Sabac 0.pdf")
            Thread.sleep(1_000)
            scenario.dragAndCheck("Home's list", scenario.wholeWindow())
        }
    }

    @Test fun scrollingTheContentsSheetInItsOwnWindow() {
        val outline = (1..60).map { TestOutline("Cuprija $it", it - 1) } // an entry for each page: the sheet opens at the first, where the reader is
        ActivityScenario.launch<MainActivity>(openDocument(pages = 60, outline = outline)).use { scenario ->
            awaitDocument()
            // a window of 600 x 480 dp or more shows Contents as a panel beside the page, in the Activity's own window: there is no sheet window of its own to scroll
            val size = scenario.read { it.resources.configuration.screenWidthDp to it.resources.configuration.screenHeightDp }
            assumeTrue("Contents is a panel beside the page in this window (${size.first} x ${size.second} dp), not a sheet in a window of its own", !com.tworabbitssoftware.foldmark.feature.viewer.ContentsLayout.isSidePanel(size.first, size.second))
            // (for a PDF the button is "Contents and bookmarks")
            val button = awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.contents_and_bookmarks_button))
            RealTouch.shell("input tap ${button.centerX()} ${button.centerY()}")
            val first = awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.contents_entry_spoken, "Cuprija 1", 1))
            Thread.sleep(1_000) // the sheet has opened
            val window = scenario.wholeWindow()
            scenario.dragAndCheck("the Contents sheet", Rect(window.left, first.top, window.right, window.bottom - window.height() / 20))
        }
    }

    @Test fun scrollingTheDocumentMenuInItsOwnWindow() {
        DeviceKind.assumeEmulator("changes the phone's font size, so that the menu is longer than the window")
        val old = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            Thread.sleep(1_500)
            ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
                awaitDocument()
                // on its side the window is short: with large text the menu does not fit in it
                scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                await("the window on its side") { scenario.wholeWindow().let { it.width() > it.height() } }
                assumeTrue("a window short enough for the menu to scroll", scenario.read { it.resources.configuration.screenHeightDp } < 480)
                Thread.sleep(2_000)
                onMain { app().viewerStates.peek(MAIN_WINDOW)!!.barsShownInCompactHeight = true } // a short window reads without bars
                val button = awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.viewer_document_menu))
                RealTouch.shell("input tap ${button.centerX()} ${button.centerY()}")
                // the menu is known by one of its rows that show first ("Zoom" until 0.9.3, which put "Bookmark this page" into the menu above it)
                val inTheMenu = listOf(
                    context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.viewer_zoom),
                    context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.bookmark_row_add),
                )
                var menu: AccessibilityNodeInfo? = null
                try {
                    // a node that CAN scroll on: a menu that fits is marked as a scroll area too, and dragging it moves nothing
                    await("the menu, longer than the window", 30_000) {
                        // the menu's own area, not another one behind it: it holds the menu's "Zoom"
                        menu = find(automation.rootInActiveWindow) { node ->
                            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD in node.actionList && find(node) { it.text?.toString() in inTheMenu } != null
                        }
                        menu != null
                    }
                } catch (e: AssertionError) {
                    throw AssertionError("${e.message}. ${onScreen()}")
                }
                Thread.sleep(1_000) // the menu has opened
                saveShot("document-menu")
                val area = Rect().also { menu!!.getBoundsInScreen(it) }
                // the menu is a window of its own, and what it draws is that window's: the request is on it too, not only on the Activity's (K5, tk-dba565736472: it was never written there)
                val highest = scenario.highest()
                scenario.dragAndCheck("the document menu (dragged in $area of a window ${scenario.wholeWindow()})", area) {
                    assertTrue("the menu's own window asks too while it is dragged: ${scenario.askedByOtherWindows()}", highest in scenario.askedByOtherWindows())
                }
                assertTrue("at rest the menu's window asks for nothing: ${scenario.askedByOtherWindows()}", scenario.askedByOtherWindows().all { it == 0f })
                // a fling: what the menu's window asks is recorded while it happens (the request is over half a second after the last movement)
                val seen = Collections.synchronizedSet(HashSet<Float>())
                val flinging = java.util.concurrent.atomic.AtomicBoolean(true)
                val watcher = Thread {
                    while (flinging.get()) {
                        seen += scenario.askedByOtherWindows()
                        Thread.sleep(20)
                    }
                }.also { it.start() }
                try {
                    RealTouch.shell("input swipe ${area.centerX()} ${area.top + area.height() * 3 / 10} ${area.centerX()} ${area.top + area.height() * 8 / 10} 80")
                    Thread.sleep(400)
                } finally {
                    flinging.set(false)
                    watcher.join(5_000)
                }
                assertTrue("a fling in the menu asks on the menu's own window: it asked $seen", highest in seen)
                scenario.awaitRest("after the fling in the menu")
                assertTrue("and the menu's window rests with it: ${scenario.askedByOtherWindows()}", scenario.askedByOtherWindows().all { it == 0f })
            }
        } finally {
            RealTouch.shell(if (old == "null" || old.isEmpty()) "settings delete system font_scale" else "settings put system font_scale $old")
            Thread.sleep(1_000)
        }
    }

    /** What the app's windows other than the Activity's ask for (a menu's pop-up, a sheet's): the attribute of each one's own root. */
    private fun ActivityScenario<MainActivity>.askedByOtherWindows(): List<Float> = read { activity ->
        WindowInspector.getGlobalWindowViews().filter { it !== activity.window.decorView }.mapNotNull { (it.layoutParams as? WindowManager.LayoutParams)?.preferredRefreshRate }
    }

    private fun saveShot(name: String) {
        val bitmap = automation.takeScreenshot() ?: return
        val dir = java.io.File(context.getExternalFilesDir("evidence"), "refresh-rate").also { it.mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun aFlingOfThePages() {
        ActivityScenario.launch<MainActivity>(openDocument(pages = 30)).use { scenario ->
            awaitDocument()
            scenario.awaitRest("before the fling")
            val highest = scenario.highest()
            val changes = scenario.rateChanges()
            val window = scenario.wholeWindow()
            RealTouch.shell("input swipe ${window.centerX()} ${window.height() * 3 / 4} ${window.centerX()} ${window.height() / 4} 80")
            assertEquals("the request as the finger leaves", highest, scenario.asked(), 0f)
            Thread.sleep(250)
            assertEquals("and while the pages still fly", highest, scenario.asked(), 0f)
            scenario.awaitRest("after the fling")
            assertEquals("one change on and one off", listOf(highest, 0f), changes.toList())
        }
    }

    @Test fun aPenStroke() {
        ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
            awaitDocument()
            val annotate = annotateController()
            await("annotate mode to be there") { annotate.availability() == com.tworabbitssoftware.foldmark.feature.annotate.AnnotateAvailability.Available }
            onMain { annotate.enter() }
            await("annotate mode") { annotate.active.value }
            onMain { app().activeTool.tool = ToolKind.Pen }
            Thread.sleep(1_500)
            val window = scenario.wholeWindow()
            scenario.dragAndCheck("a pen stroke", Rect(window.left, window.height() / 4, window.right, window.height() * 3 / 4), MotionEvent.TOOL_TYPE_STYLUS)
        }
    }

    /** NFR-14: a resting thumb's moves, which change no position, do not hold the rate up; the next real move does ask again. */
    @Test fun aFingerThatRestsLetsTheRequestEndWhileItStillTouches() {
        ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
            awaitDocument()
            scenario.awaitRest("before the touch")
            val highest = scenario.highest()
            val changes = scenario.rateChanges()
            val window = scenario.wholeWindow()
            val x = window.exactCenterX()
            val y = window.exactCenterY()
            val down = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, x, y, down, MotionEvent.TOOL_TYPE_FINGER)
            try {
                assertEquals("asked at the touch", highest, scenario.asked(), 0f)
                repeat(75) { // 1.5 s of moves that stay where they are, but for a pixel of jitter
                    Thread.sleep(20)
                    send(MotionEvent.ACTION_MOVE, x + it % 2, y + it / 2 % 2, down, MotionEvent.TOOL_TYPE_FINGER)
                }
                assertEquals("the thumb still touches, and nothing is asked", 0f, scenario.asked(), 0f)
                send(MotionEvent.ACTION_MOVE, x, y - window.height() / 8, down, MotionEvent.TOOL_TYPE_FINGER)
                assertEquals("it moves: asked again", highest, scenario.asked(), 0f)
            } finally {
                send(MotionEvent.ACTION_UP, x, y - window.height() / 8, down, MotionEvent.TOOL_TYPE_FINGER)
            }
            scenario.awaitRest("after the lift")
            assertEquals(listOf(highest, 0f, highest, 0f), changes.toList())
        }
    }

    /**
     * NFR-14: a pen held near the glass while a person reads sends hover events all the time. They must neither ask nor keep a request on. The test counts the events the window got, so that "nothing asked" is not
     * just a hover that never arrived.
     */
    @Test fun aHoveringPenAsksForNothing() {
        ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
            awaitDocument()
            scenario.awaitRest("before the pen comes near")
            val hovers = AtomicInteger()
            scenario.onActivity { activity ->
                val original = activity.window.callback
                activity.window.callback = object : Window.Callback by original {
                    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                        if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) hovers.incrementAndGet()
                        return original.dispatchGenericMotionEvent(event)
                    }
                }
            }
            val window = scenario.wholeWindow()
            val down = SystemClock.uptimeMillis()
            var step = 0
            fun at() = window.exactCenterX() + (step % 40) * 4 to window.exactCenterY() + (step % 25) * 4
            fun hover(action: Int) = send(action, at().first, at().second, down, MotionEvent.TOOL_TYPE_STYLUS)
            fun hoverFor(millis: Long, check: () -> Unit) {
                val end = SystemClock.uptimeMillis() + millis
                while (SystemClock.uptimeMillis() < end) {
                    step++
                    hover(MotionEvent.ACTION_HOVER_MOVE)
                    check()
                    Thread.sleep(16)
                }
            }
            hover(MotionEvent.ACTION_HOVER_ENTER)
            try {
                // from rest: the hover never asks
                val changes = scenario.rateChanges()
                hoverFor(3_000) { assertEquals("a hovering pen asks for nothing", 0f, scenario.asked(), 0f) }
                assertEquals("no change at all", emptyList<Float>(), changes.toList())
                // after a real input: the hover does not keep the request on
                RealTouch.shell("input keyevent KEYCODE_SHIFT_LEFT")
                hoverFor(3_000) {}
                assertEquals("the key's request ended while the pen still hovered", 0f, scenario.asked(), 0f)
                assertEquals("one on, one off", listOf(scenario.highest(), 0f), changes.toList())
            } finally {
                hover(MotionEvent.ACTION_HOVER_EXIT)
            }
            assertTrue("the window got the pen's hover ($hovers events)", hovers.get() > 40) // six seconds of it; a slow emulator takes each event slowly
        }
    }

    @Test fun aScreenReadersScroll() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onMain { app().settings.open() }
            awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
            await("the platform's accessibility") { platformAccessibilityOn() }
            scenario.onActivity { readingOrderAsWithAScreenReaderOn(it) }
            Thread.sleep(1_000)
            scenario.awaitRest("before the screen reader scrolls")
            val highest = scenario.highest()
            val changes = scenario.rateChanges()
            val list = find(automation.rootInActiveWindow) { it.isScrollable }
            assertNotNull("Settings can be scrolled", list)
            assertTrue("scrolled", list!!.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            await("a request for the screen reader's scroll", 5_000) { changes.isNotEmpty() }
            scenario.awaitRest("after it")
            assertEquals(listOf(highest, 0f), changes.toList())
        }
    }

    @Test fun anArrowKeyAndTheMouseWheel() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onMain { app().settings.open() }
            awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
            Thread.sleep(1_000)
            val highest = scenario.highest()
            scenario.awaitRest("before the key")
            var changes = scenario.rateChanges()
            RealTouch.shell("input keyevent KEYCODE_DPAD_DOWN")
            await("a request for the key", 3_000) { changes.isNotEmpty() }
            scenario.awaitRest("after the key")
            assertEquals("the key", listOf(highest, 0f), changes.toList())

            changes = scenario.rateChanges()
            val window = scenario.wholeWindow()
            val now = SystemClock.uptimeMillis()
            val coordinates = arrayOf(MotionEvent.PointerCoords().also { it.x = window.exactCenterX(); it.y = window.exactCenterY(); it.setAxisValue(MotionEvent.AXIS_VSCROLL, -1f) })
            val properties = arrayOf(MotionEvent.PointerProperties().also { it.id = 0; it.toolType = MotionEvent.TOOL_TYPE_MOUSE })
            val wheel = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
            try {
                assertTrue("the system took the wheel", automation.injectInputEvent(wheel, true))
            } finally {
                wheel.recycle()
            }
            await("a request for the wheel", 3_000) { changes.isNotEmpty() }
            scenario.awaitRest("after the wheel")
            assertEquals("the wheel", listOf(highest, 0f), changes.toList())
        }
    }

    /** Not wired in the app: the controller can ask the same on a sheet's or a menu's own window, if real phones show the need. */
    @Test fun theControllerCanAskOnAnotherWindowToo() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var dialog: Dialog
            lateinit var end: () -> Unit
            scenario.onActivity {
                dialog = Dialog(it).apply { setTitle("Žabalj"); show() }
            }
            Thread.sleep(500)
            fun dialogAsks(): Float = scenario.read { dialog.window!!.attributes.preferredRefreshRate }
            scenario.onActivity { end = it.refresh.alsoOn(dialog.window!!.decorView) }
            val highest = scenario.highest()
            scenario.onActivity { it.refresh.request.input() }
            assertEquals(highest, dialogAsks(), 0f)
            assertEquals(highest, scenario.asked(), 0f)
            await("the dialog's request to end", 3_000) { dialogAsks() == 0f }
            scenario.onActivity { it.refresh.request.input() }
            scenario.onActivity { end() }
            assertEquals("taken off the window again", 0f, dialogAsks(), 0f)
            scenario.onActivity { dialog.dismiss() }
        }
    }

    // ---------------------------------------------------------------- one rate, a change of screen, quiet keys

    /** With the screen's own rates (one, on our emulators) the request is made inside the app and the window is never written: no relayout for nothing. The tests' line says so. */
    @Test fun onAScreenWithOneRateTheWindowIsNeverWritten() {
        ratesForTests = null
        showRefreshLineInTests = true
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                onMain { app().settings.open() }
                awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
                Thread.sleep(1_000)
                assumeTrue("this screen has one rate", scenario.read {
                    @Suppress("DEPRECATION")
                    val display = it.windowManager.defaultDisplay
                    isOneRate(display.supportedModes.map { m -> m.refreshRate })
                })
                val highest = scenario.highest()
                val changes = scenario.rateChanges()
                val window = scenario.wholeWindow()
                val only = "Refresh request: off (${highest.roundToInt()} Hz only)"
                drag(window.exactCenterX(), window.height() * 0.7f, window.height() * 0.4f) {
                    assertEquals("the request is made inside the app", highest, scenario.read { it.refresh.request.asked }, 0f)
                    assertEquals("and the window is not written", 0f, scenario.asked(), 0f)
                    await("the line to say $only", 2_000) { scenario.lineSays() == only }
                }
                await("the line to say off", 3_000) { scenario.lineSays() == "Refresh request: off" }
                assertEquals("never written", emptyList<Float>(), changes.toList())
            }
        } finally {
            showRefreshLineInTests = false
        }
    }

    /**
     * A change of the screen while something moves is followed (NFR-14, a fold in a gesture). The screen's rates are pretended (a 90 Hz one appears), and the change is a real one that does not rebuild the
     * Activity: the phone turned from one side to the other.
     */
    @Test fun aChangeOfTheScreenWhileAskingTakesItsNewRate() {
        DeviceKind.assumeEmulator("turns the screen (put back in a finally)")
        val rotation = RealTouch.shell("settings get system user_rotation").trim()
        val auto = RealTouch.shell("settings get system accelerometer_rotation").trim()
        // Android 10 has no `wm user-rotation` and turns by the system setting; on a newer phone the setting alone did not turn it from one side to the other
        val hasCommand = android.os.Build.VERSION.SDK_INT >= 30
        fun turnTo(quarter: Int) = RealTouch.shell(if (hasCommand) "wm user-rotation lock $quarter" else "settings put system user_rotation $quarter")
        // Asked of the system, never of a Context: from Android 12 a Context's Display follows the Context's own configuration, which a half turn does not change (the review's MINOR-2, rq-cf67d3bdcfa5)
        fun turned(): Int {
            val dump = RealTouch.shell("dumpsys display")
            val line = dump.lineSequence().firstOrNull { "mOverrideDisplayInfo=" in it } ?: throw AssertionError("dumpsys display says nothing of the screen's turn")
            return Regex("rotation (\\d)").find(line)?.groupValues?.get(1)?.toInt() ?: throw AssertionError("no rotation in: $line")
        }
        try {
            RealTouch.shell("settings put system accelerometer_rotation 0")
            turnTo(1)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await("the phone on one side") { turned() == 1 }
                Thread.sleep(2_000)
                val before = scenario.read { it }
                val highest = scenario.highest()
                fun moving() = scenario.onActivity { it.refresh.request.input() }
                moving()
                assertEquals(highest, scenario.asked(), 0f)
                val changes = scenario.rateChanges()
                ratesForTests = { it + 90f }
                moving()
                assertEquals("the rate is not read again for a move", highest, scenario.asked(), 0f)
                // "Something still moves" is told by the main thread's own timer, so the request never ends while this thread asks the system, which can take longer than the request's hold
                val main = android.os.Handler(android.os.Looper.getMainLooper())
                val stillMoving = object : Runnable {
                    override fun run() {
                        before.refresh.request.input()
                        main.postDelayed(this, 100)
                    }
                }
                var side = -1
                var asked = emptyList<Float>()
                try {
                    onMain { stillMoving.run() }
                    turnTo(3)
                    val end = SystemClock.uptimeMillis() + 15_000
                    do {
                        Thread.sleep(100)
                        side = turned()
                    } while ((side != 3 || scenario.asked() != 90f) && SystemClock.uptimeMillis() < end)
                    asked = changes.toList() // while it still moves
                } finally {
                    onMain { main.removeCallbacks(stillMoving) }
                }
                assertEquals("the phone is on its other side", 3, side)
                assertEquals("the new screen's rate, while still moving", listOf(90f), asked)
                assertTrue("the same Activity: the change was followed, not rebuilt", scenario.read { it } === before)
            }
        } finally {
            if (hasCommand) RealTouch.shell("wm user-rotation free")
            RealTouch.shell("settings put system user_rotation $rotation")
            RealTouch.shell("settings put system accelerometer_rotation $auto")
        }
    }

    @Test fun theVolumeKeysAskForNothing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onMain { app().settings.open() }
            awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
            Thread.sleep(1_000)
            scenario.awaitRest("before the keys")
            val seen = AtomicInteger()
            scenario.onActivity { activity ->
                val original = activity.window.callback
                activity.window.callback = object : Window.Callback by original {
                    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                        if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) seen.incrementAndGet()
                        return original.dispatchKeyEvent(event)
                    }
                }
            }
            val changes = scenario.rateChanges()
            RealTouch.shell("input keyevent KEYCODE_VOLUME_DOWN")
            RealTouch.shell("input keyevent KEYCODE_VOLUME_UP")
            Thread.sleep(1_500)
            assertTrue("the window got the volume keys ($seen)", seen.get() >= 2)
            assertEquals("and asked for nothing", emptyList<Float>(), changes.toList())
        }
    }

    /**
     * F-24 (0.9.3): with "Volume keys turn pages" on and a document in front, a press that moved the view counts as input (the viewer's own request, as a jump from Go to page makes it); a press at the end of the
     * document, which moved nothing, asks for nothing. `keyCounts` itself still says false for the volume keys (the test above, and RefreshRateTest).
     */
    @Test fun aVolumeKeyThatTurnedAPageAsksForTheRateAndOneAtTheEndAsksForNothing() {
        app().settings.setVolumeKeys(true)
        try {
            ActivityScenario.launch<MainActivity>(openDocument(pages = 3)).use { scenario ->
                awaitDocument()
                await("the setting to be on") { app().settings.state.value.volumeKeys }
                val highest = scenario.highest()
                scenario.awaitRest("before the key")
                var changes = scenario.rateChanges()
                RealTouch.shell("input keyevent KEYCODE_VOLUME_DOWN")
                await("a request for the press that moved the view", 3_000) { changes.isNotEmpty() }
                scenario.awaitRest("after the press")
                assertEquals("the press that turned a page", listOf(highest, 0f), changes.toList())

                // on to the end of the document, however many presses that takes (a phone: a page each; unfolded a page is taller than the window and takes two): until the viewer's note of a press says it moved nothing
                // (the viewer notes each press in its settle log while diagnostics are on)
                val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
                onMain { viewer.diagnostics = true }
                val lastMoved = { Regex("volume key (?:down|up): asked -?\\d+ px, moved (-?\\d+) px").findAll(viewer.settleLog).lastOrNull()?.groupValues?.get(1)?.toInt() }
                var presses = 1
                while (lastMoved() != 0) {
                    check(presses < 20) { "the end of the three pages was not reached in 20 presses (the last press: ${lastMoved()} px)" }
                    RealTouch.shell("input keyevent KEYCODE_VOLUME_DOWN")
                    Thread.sleep(800)
                    presses++
                }
                scenario.awaitRest("at the end of the document")
                changes = scenario.rateChanges()
                RealTouch.shell("input keyevent KEYCODE_VOLUME_DOWN")
                Thread.sleep(1_500)
                assertEquals("a press at the end moved nothing and asked for nothing", emptyList<Float>(), changes.toList())
            }
        } finally {
            app().settings.setVolumeKeys(false)
        }
    }

    // ---------------------------------------------------------------- the tests' line (no build shows it unless a test asks)

    private fun ActivityScenario<MainActivity>.line(): android.widget.TextView? = read { it.window.decorView.findViewWithTag(REFRESH_LINE_TAG) }

    private fun ActivityScenario<MainActivity>.lineSays(): String? = read { it.window.decorView.findViewWithTag<android.widget.TextView>(REFRESH_LINE_TAG)?.text?.toString() }

    /** The tests' line says what is asked, is on the screen under the status bar, and does not change what it shows: one change on and one off, and still nothing afterwards. */
    @Test fun theTestApksLineSaysWhatIsAskedAndDoesNotChangeIt() {
        showRefreshLineInTests = true
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                onMain { app().settings.open() }
                awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
                Thread.sleep(1_000)
                scenario.awaitRest("before the drag")
                assertEquals("Refresh request: off", scenario.lineSays())
                val line = scenario.line()!!
                val place = Rect()
                var statusBar = 0
                scenario.onActivity {
                    assertTrue("the line is on the screen", line.getGlobalVisibleRect(place))
                    statusBar = it.window.decorView.rootWindowInsets.systemWindowInsetTop
                }
                assertTrue("under the status bar ($statusBar px), not behind it: $place", place.top >= statusBar && place.height() > 0)
                val asking = "Refresh request: ${scenario.highest().roundToInt()} Hz"
                scenario.dragAndCheck("Settings with the line", scenario.wholeWindow()) { await("the line to say $asking", 2_000) { scenario.lineSays() == asking } }
                await("the line to say off", 2_000) { scenario.lineSays() == "Refresh request: off" }
                scenario.nothingAskedFor("with the line, after the drag", 2_000)
                saveShot("refresh-line")
            }
        } finally {
            showRefreshLineInTests = false
        }
    }

    @Test fun aDebugBuildShowsNoLineUnlessATestAsks() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(null, scenario.lineSays())
        }
    }

    // ---------------------------------------------------------------- at rest (the battery)

    /** [millis] of samples of the request, all of them nothing, and no change in between. */
    private fun ActivityScenario<MainActivity>.nothingAskedFor(what: String, millis: Long) {
        val changes = rateChanges()
        val end = SystemClock.uptimeMillis() + millis
        while (SystemClock.uptimeMillis() < end) {
            assertEquals("$what: no request", 0f, asked(), 0f)
            Thread.sleep(250)
        }
        assertEquals("$what: no change at all", emptyList<Float>(), changes.toList())
    }

    @Test fun aStillPageForThirtySecondsAsksForNothing() {
        ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
            awaitDocument()
            scenario.awaitRest("once the page is there")
            scenario.nothingAskedFor("a still page", 30_000)
        }
    }

    @Test fun keepingTheScreenOnAsksForNothingOnAStillPage() {
        app().settings.setKeepScreenOn(true)
        ActivityScenario.launch<MainActivity>(openDocument()).use { scenario ->
            awaitDocument()
            await("the screen to be kept on") { scenario.read { it.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0 } }
            scenario.awaitRest("once the page is there")
            scenario.nothingAskedFor("a still page with the screen kept on", 10_000)
        }
    }

    /**
     * The review's MINOR-1 (rq-ef25c0e4b5bb): "Checking the saved file…" has a bar that moves with no end, for as long as a slow provider takes. A touch starts the request; the moving bar must not keep it. The
     * test counts the window's frames too, so that "nothing asked" is not just a bar that stood still.
     */
    @Test fun theEndlessBarOfCheckingASavedFileDoesNotKeepTheRequest() {
        // `s1` keeps only the first 100,000 bytes of the write, so the read-back never matches; with a long patience the line stays at "Checking the saved file…"
        val provider = DeviceProvider(context, "s1", TestPdf.build(pages = 2, padBytes = 300_000), displayName = "Čačak.pdf")
        app().patience = Patience(quietMillis = 30_000)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        DeviceKind.assumeEmulator("turns the phone's animations on (the run script turns them off) and puts the setting back")
        val scale = RealTouch.shell("settings get global animator_duration_scale").trim()
        try {
            RealTouch.shell("settings put global animator_duration_scale 1")
            forgetComposesAnimationScale()
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                awaitDocument()
                val session = app().sessions.peek(MAIN_WINDOW)!!
                val place = placeOfAWord(provider.bytes(), "Cacak")
                runBlocking {
                    val word = session.wordAt(0, place.first, place.second)
                    assertNotNull("a word to highlight", word)
                    com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, word!!)
                }
                val saver = app().saverOf(MAIN_WINDOW)!!
                val save = CoroutineScope(Dispatchers.Default).async { saver.save() }
                val line = awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.recovery.R.string.status_checking))
                val frames = AtomicInteger()
                val counter = ViewTreeObserver.OnDrawListener { frames.incrementAndGet() }
                scenario.onActivity { it.window.decorView.viewTreeObserver.addOnDrawListener(counter) }
                val atTheTouch = scenario.rateChanges()
                RealTouch.shell("input tap ${line.centerX()} ${line.centerY()}") // the person touches the screen while it checks
                val touched = SystemClock.uptimeMillis()
                // the request is nothing from about 3 s after the last input (NFR-14); before that the touch and the bar's first frames may hold it
                Thread.sleep((touched + NOTHING_FROM_MILLIS - SystemClock.uptimeMillis()).coerceAtLeast(0))
                frames.set(0)
                scenario.nothingAskedFor("Checking the saved file, from 3 s after the touch", 5_000)
                val drawn = frames.get()
                scenario.onActivity { it.window.decorView.viewTreeObserver.removeOnDrawListener(counter) }
                assertTrue("the bar was moving all that time ($drawn frames in 5 s)", drawn > 40) // a loaded emulator draws far fewer than 5 s of frames (62 seen); a bar that stands still draws next to none
                assertEquals("the touch had asked, and it ended once", listOf(scenario.highest(), 0f), atTheTouch.toList())
                awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.recovery.R.string.status_checking))
                app().patience = Patience()
                runBlocking { save.await() } // it ends as "not saved", which is not this test's subject
            }
        } finally {
            RealTouch.shell(if (scale == "null") "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $scale")
            forgetComposesAnimationScale()
        }
    }

    /**
     * Compose reads the phone's animation scale once in a process and keeps it, so an earlier test with animations off would leave the bar still. This makes the next window read it again. The cache is internal
     * to Compose and reached by reflection (a test's only): re-check it on a Compose upgrade.
     */
    private fun forgetComposesAnimationScale() = onMain {
        val field = Class.forName("androidx.compose.ui.platform.WindowRecomposer_androidKt").getDeclaredField("animationScale").apply { isAccessible = true }
        val cache = field.get(null)!!
        cache.javaClass.getMethod("clear").invoke(cache)
    }

    /** The middle of the first word [text] on page 1 of [pdf], in the page's own units. */
    private fun placeOfAWord(pdf: ByteArray, text: String): Pair<Float, Float> {
        com.artifex.mupdf.fitz.Context.init()
        val file = java.io.File(context.cacheDir, "refresh-word.pdf").apply { writeBytes(pdf) }
        val document = com.artifex.mupdf.fitz.Document.openDocument(file.path)
        try {
            val hit = document.loadPage(0).search(text).first().first()
            return (hit.ul_x + hit.lr_x) / 2f to (hit.ul_y + hit.lr_y) / 2f
        } finally {
            document.destroy()
            file.delete()
        }
    }

    // ---------------------------------------------------------------- folded and open

    @Test fun theRequestFollowsTheScreenOfAFoldable() {
        DeviceKind.assumeEmulator("folds the device with cmd device_state")
        val states = RealTouch.shell("cmd device_state print-states")
        val found = Regex("""identifier=(\d+)[^\n]*?name='?([A-Z_]+)'?""").findAll(states).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
        val closed = found.firstOrNull { "CLOSED" in it.second }?.first
        val opened = found.firstOrNull { it.second == "OPENED" }?.first
        assumeTrue("this device cannot fold: $found", closed != null && opened != null)
        val screens = ArrayList<String>()
        try {
            for (state in listOf(opened, closed, opened)) {
                RealTouch.shell("cmd device_state state $state")
                Thread.sleep(2_000)
                RealTouch.shell("input keyevent KEYCODE_WAKEUP")
                RealTouch.shell("wm dismiss-keyguard")
                Thread.sleep(1_000)
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    onMain { app().settings.open() }
                    awaitNode(context.getString(com.tworabbitssoftware.foldmark.feature.settings.R.string.settings_title))
                    Thread.sleep(1_000)
                    val window = scenario.wholeWindow()
                    screens += "${window.width()}x${window.height()} at ${scenario.highest()}"
                    scenario.dragAndCheck("Settings with the device in state $state", window)
                }
            }
        } finally {
            RealTouch.shell("cmd device_state state reset")
        }
        assertTrue("folded and open are different screens here: $screens", screens[0] != screens[1])
    }

    private companion object {
        const val STEPS = 20

        /** NFR-14: with only an endless animation on the screen, nothing is asked from about this long after the last input. */
        const val NOTHING_FROM_MILLIS = 3_000L

        /** The longest the request may outlive an input: frames may keep it [FRAMES_COUNT_MILLIS] (a press fading on a slow emulator), then it holds [HOLD_MILLIS]. */
        const val REST_WITHIN_MILLIS = 2_500L
    }
}
