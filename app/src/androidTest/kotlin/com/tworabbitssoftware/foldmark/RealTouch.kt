// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.graphics.Rect
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import kotlin.math.roundToInt
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue

/**
 * Real touches and the system bars, for the tests of plan section 5 ("a real touch for every tappable control") and 04's "System bars and insets": a control must be
 * clear of the status bar, the title bar, the navigation bar (3-button and gesture), the side bars in landscape and display cutouts, and a touch at its place
 * must reach it. A semantic click reaches a node even when a bar covers it, so these go through the system: `input tap x y`, with the bars in place.
 */
internal object RealTouch {
    private const val TAG = "FOLDMARK-REALTOUCH"
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }.toString(Charsets.UTF_8)
    }

    /**
     * A one-finger swipe made of injected touch events whose tool type is FINGER, as a real finger's are. **`input swipe` makes events of an UNKNOWN tool type on Android 10** (tk-3f14c8a4e0fc: the same swipe,
     * tagged finger, pans a zoomed page by the whole of its 200 px, and tagged unknown by none; it holds on the newest Android too), and the free pan takes touch only, so a diagonal shell swipe on a zoomed page
     * did nothing there. Use this where a drag of a finger on a page is the point. It blocks for [millis]: run it on a thread of its own when the Compose clock must tick meanwhile (see `kn-5c8b4468a639`).
     *
     * **Keep [millis] well under the long-press time (400 ms).** The free pan takes a finger that moves before the long-press time only, judged by the events' own times, so when the app's main thread is busy
     * and gets the moves late, a swipe that lasts 400 ms is read as a long press that went on, and nothing pans (measured: a 400 ms swipe never panned with the main thread held for 700 ms; a 200 ms swipe
     * did). The events are not waited for, as the shell's are not: waiting made every later move late too.
     */
    fun fingerSwipe(from: androidx.compose.ui.geometry.Offset, to: androidx.compose.ui.geometry.Offset, millis: Int) {
        val steps = 20
        val down = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, at: androidx.compose.ui.geometry.Offset) {
            val properties = arrayOf(android.view.MotionEvent.PointerProperties().also { it.id = 0; it.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(android.view.MotionEvent.PointerCoords().also { it.x = at.x; it.y = at.y; it.pressure = 1f; it.size = 1f })
            val event = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            automation.injectInputEvent(event, false) // not waited for: the shell's `input swipe` does not wait either, and an app whose main thread is busy must get the moves with the times they were made, not later
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, from)
        for (i in 1..steps) {
            Thread.sleep((millis / steps).toLong())
            send(android.view.MotionEvent.ACTION_MOVE, androidx.compose.ui.geometry.Offset(from.x + (to.x - from.x) * i / steps, from.y + (to.y - from.y) * i / steps))
        }
        send(android.view.MotionEvent.ACTION_UP, to)
    }

    /** A real touch at the middle of [node], through the system's input, not through Compose. */
    fun tap(node: SemanticsNode) {
        val x = (node.positionOnScreen.x + node.size.width / 2f).toInt()
        val y = (node.positionOnScreen.y + node.size.height / 2f).toInt()
        Log.i(TAG, "tap $x,$y (node at ${node.positionOnScreen} ${node.size})")
        shell("input tap $x $y")
    }

    /** The place of [node] on the screen, in pixels. */
    fun boundsOf(node: SemanticsNode): Rect = Rect(
        node.positionOnScreen.x.roundToInt(), node.positionOnScreen.y.roundToInt(),
        (node.positionOnScreen.x + node.size.width).roundToInt(), (node.positionOnScreen.y + node.size.height).roundToInt(),
    )

    /**
     * The place of the control tagged [tag] once it has stopped moving: the same twice, 250 ms apart (a sheet rises with the keyboard, and a tap read from the place it had before the keyboard came
     * falls on the keyboard instead: `kn` "real tap after text input races the keyboard", Android 10 failed every time). [useUnmergedTree]: whether the tag is looked up in the unmerged tree.
     */
    fun settledBounds(compose: ComposeTestRule, tag: String, useUnmergedTree: Boolean = false): Rect {
        fun now() = boundsOf(compose.onAllNodesWithTag(tag, useUnmergedTree).fetchSemanticsNodes().first())
        var last = now()
        repeat(40) {
            Thread.sleep(250)
            compose.waitForIdle()
            val here = now()
            if (here == last) return here
            last = here
        }
        return last
    }

    /** A real touch at the middle of the control tagged [tag], read from where it stands once it has stopped moving (see [settledBounds]). */
    fun tapSettled(compose: ComposeTestRule, tag: String, useUnmergedTree: Boolean = false) {
        val b = settledBounds(compose, tag, useUnmergedTree)
        val x = b.centerX()
        val y = b.centerY()
        Log.i(TAG, "tap $x,$y (settled at $b)")
        shell("input tap $x $y")
    }

    fun back() {
        shell("input keyevent KEYCODE_BACK")
    }

    /**
     * A window under 480 dp tall (a phone on its side) reads without bars (WO-8, compact height): the top bar, with the Document menu button and Back, comes with a tap on the page.
     * Waits for the page, and when the bars are not there, shows them **through the viewer's own state** (what a tap on the page does, `ViewerState.barsShownInCompactHeight`), then waits for
     * them. It does not tap: a fixed point of the page can be a link (which opens the link, not the bars) or lie under a bar, and which it is differs with the phone (WO-8 round 2,
     * rq-09aed747e066 MAJ-2: it timed out on Android 10). The real tap is proved by `WindowsInstrumentedTest.aWindowOfCompactHeight...ATapShowsTheBars`. In a taller window it does nothing.
     */
    fun showBarsWhenTheWindowIsShort(compose: ComposeTestRule) {
        compose.waitUntil(30_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        fun barsAreThere() = compose.onAllNodesWithTag(MenuTags.BUTTON).fetchSemanticsNodes().isNotEmpty()
        if (barsAreThere()) return
        val state = app().viewerStates.peek(MAIN_WINDOW) ?: throw AssertionError("the viewer has no state to show the bars in")
        Log.i(TAG, "the window is short and the bars are hidden: they are shown through the viewer's state")
        InstrumentationRegistry.getInstrumentation().runOnMainSync { state.barsShownInCompactHeight = true }
        compose.waitUntil(10_000) { barsAreThere() }
        compose.waitForIdle()
    }

    /** The package of the window that has the focus now (a system picker is another one), or null. */
    fun foregroundPackage(): String? = automation.rootInActiveWindow?.packageName?.toString()

    /**
     * Where the bars leave room, in pixels on the screen: the status bar, the navigation bar, the side bars and the cutout (the window's insets), and below
     * the framework's title bar when the Activity has one. A popup (a menu, a dialog) is a window of its own and is drawn OVER that title bar: for those, pass
     * [belowTitleBar] = false, and only the real bars (status, navigation, sides, cutout) count.
     */
    class Safe(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** The environment of the [withSystemBars] that is running, so a window measured inside it can wait until it is turned the way that call asked. */
    @Volatile private var environment: SystemBarsEnvironment? = null

    fun safeArea(scenario: ActivityScenario<*>, belowTitleBar: Boolean = true): Safe {
        // The display turns back to portrait between windows and to landscape again only when the next Activity is there: an Activity measured right after its launch
        // can still be portrait, and a "landscape" test would then pass in a portrait window (the reviewer's MIN-1, rq-76fcf71b897c). Wait until it is turned.
        environment?.awaitOrientation(scenario)
        var safe = Safe(0, 0, 0, 0)
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val compat = androidx.core.view.ViewCompat.getRootWindowInsets(decor)
            val insets = compat?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            // the whole screen, bars included: `displayMetrics` leaves the navigation bar out on a version that does not draw edge to edge (Android 10 to 14),
            // and the insets would then be taken off a second time
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.getRealMetrics(metrics)
            val barBottom = if (belowTitleBar) titleBarBottom(activity) else 0
            safe = Safe(
                left = insets?.left ?: 0,
                top = if (belowTitleBar) maxOf(insets?.top ?: 0, barBottom) else (compat?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0),
                right = metrics.widthPixels - (insets?.right ?: 0),
                bottom = metrics.heightPixels - (insets?.bottom ?: 0),
            )
        }
        Log.i(TAG, "safe area ${safe.left},${safe.top} to ${safe.right},${safe.bottom}")
        return safe
    }

    private fun titleBarBottom(activity: Activity): Int {
        val content = activity.findViewById<android.view.View>(android.R.id.content)
        val siblings = content.parent as? android.view.ViewGroup ?: return 0
        val container = (0 until siblings.childCount).map { siblings.getChildAt(it) }.firstOrNull { it !== content && it.javaClass.name.endsWith("ActionBarContainer") } ?: return 0
        if (container.visibility != android.view.View.VISIBLE || container.height == 0) return 0
        val location = IntArray(2)
        container.getLocationOnScreen(location)
        return location[1] + container.height
    }

    /** The control lies wholly inside the safe area: not under any bar, and not under a cutout. */
    fun assertClear(what: String, node: SemanticsNode, safe: Safe) {
        val left = node.positionOnScreen.x
        val top = node.positionOnScreen.y
        val right = left + node.size.width
        val bottom = top + node.size.height
        Log.i(TAG, "$what at $left,$top to $right,$bottom")
        assertTrue("$what starts at $top, under the bars that end at ${safe.top}", top >= safe.top - 1f)
        assertTrue("$what ends at $bottom, under the bars that start at ${safe.bottom}", bottom <= safe.bottom + 1f)
        assertTrue("$what starts at $left, under a side bar or cutout that ends at ${safe.left}", left >= safe.left - 1f)
        assertTrue("$what ends at $right, under a side bar or cutout that starts at ${safe.right}", right <= safe.right + 1f)
    }

    // ---------------------------------------------------------------- the emulator's navigation mode and rotation (put back afterwards)

    /**
     * Waits until the Activity of [scenario] really is in the orientation the running [withSystemBars] asked for (lesson `landscape-tests-must-check-the-activity-is-landscape`): it is
     * [SystemBarsEnvironment.awaitOrientation], the one check the bars tests of the viewer use, not a second copy of it. Without a running [withSystemBars] there is nothing to wait for.
     */
    fun awaitOrientation(scenario: ActivityScenario<*>) {
        environment?.awaitOrientation(scenario)
    }

    /**
     * Runs [block] with 3-button navigation (and landscape when [landscape]) and puts the emulator's settings back, whatever happens. It is builder-1's
     * [SystemBarsEnvironment] (navigation mode, held rotation and auto-rotate saved before the first change, read back and checked after): the same helper the bars
     * tests of the viewer use, not a second one. The navigation mode is set through the system and READ BACK until it holds (no fixed sleep); the rotation is made
     * before the Activity exists, so no Activity is rebuilt by it. `user_rotation` is saved and put back whether auto-rotate was on or off.
     */
    fun <T> withSystemBars(threeButton: Boolean, landscape: Boolean, block: () -> T): T {
        val environment = SystemBarsEnvironment()
        environment.begin()
        this.environment = environment
        try {
            if (threeButton) environment.setNav(SystemBarsEnvironment.Nav.THREE_BUTTON)
            if (landscape) environment.setLandscape(true)
            if (threeButton) assertTrue("3-button navigation is on", environment.navMode() == SystemBarsEnvironment.Nav.THREE_BUTTON.mode)
            // A rotation that settles AFTER the Activity started rebuilds it, and a rebuilt Activity brings the last document back (restoreDocument): a test that
            // expects Home would then find a document. Nothing is remembered to bring back.
            app().lastDocuments.clear(MAIN_WINDOW)
            return block()
        } finally {
            this.environment = null
            environment.end() // puts navigation mode, user rotation and auto-rotate back and fails the run when one still differs (rule 2)
        }
    }
}
