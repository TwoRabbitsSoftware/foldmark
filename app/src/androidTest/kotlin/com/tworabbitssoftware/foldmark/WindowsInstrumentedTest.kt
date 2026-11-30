// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.feature.viewer.WindowTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * WO-8 M2e (06, "Foldables and window sizes"): the viewer in every window from 220 dp wide to an unfolded foldable. The windows are made with `wm size` and `wm density` (the
 * display is the window, so its size in dp is what the layout sees; **both are put back when the test ends**), the operator's Honor Magic V5 with its two screens' sizes (ESTIMATE,
 * until P13 on the real phone), a resized display as the stand-in for a resized free-form or split-screen window, and `pdf-fold`'s real fold states. A screenshot of each window
 * goes to the evidence folder (`window-*.png`).
 */
@RunWith(AndroidJUnit4::class)
class WindowsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    /** What every thread was doing, if a test runs 2 minutes (the Honor test once hung 300 s in Espresso's idle wait; viewer-flakes). */
    @get:Rule val hangDump = HangDump()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
        env.setNav(SystemBarsEnvironment.Nav.GESTURE)
    }

    @After fun tearDown() {
        try {
            // the display size and density are shared settings: put back first, whatever happened
            if (DeviceKind.mayChange) {
                runCatching { env.shell("wm size reset") }
                runCatching { env.shell("wm density reset") }
                runCatching { env.shell("cmd device_state state reset") }
            }
            runCatching { env.shell("input keyevent KEYCODE_WAKEUP") }
        } finally {
            try {
                env.end()
            } finally {
                resetApp(compose)
            }
        }
    }

    private companion object {
        /** The longest side, in pixels, a test asks the display to have: under the 2,160 px the Android 10 emulator takes, and under 2,048, because that emulator's system crashed once on a display of 2,024 x 2,097 px. */
        const val MAX_DISPLAY_PX = 1800
    }

    // ---------------------------------------------------------------- helpers

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, timeoutMillis: Long = 30_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis) { runCatching(condition).getOrDefault(false) }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; window ${windowDp()}", e)
        }
    }

    private fun boundsOf(node: SemanticsNodeInteraction): Rect {
        val n = node.fetchSemanticsNode()
        return Rect(
            n.positionOnScreen.x.roundToInt(), n.positionOnScreen.y.roundToInt(),
            (n.positionOnScreen.x + n.size.width).roundToInt(), (n.positionOnScreen.y + n.size.height).roundToInt(),
        )
    }

    /** The bounds of a control once it has stopped moving (the same twice, 250 ms apart): a window that has just changed size is still laying out. */
    private fun settledBounds(tag: String): Rect {
        var last = boundsOf(compose.onNodeWithTag(tag))
        repeat(40) {
            Thread.sleep(250)
            compose.waitForIdle()
            val now = boundsOf(compose.onNodeWithTag(tag))
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun tap(tag: String) = env.tap(settledBounds(tag))

    /** A real touch on [tag] that is done again if its effect does not come (a touch can be lost while the window is still settling: viewer-flakes). */
    private fun tapUntil(what: String, tag: String, effect: () -> Boolean) = TouchRetry.until(compose, what, touch = {
        val b = settledBounds(tag)
        env.tap(b)
        "at ${b.centerX()},${b.centerY()}"
    }, effect = effect)

    /**
     * Opens the Go to page sheet and goes to [number]: **the keyboard's own Go action, not a touch on the Go button.** The keyboard slides up as the number is typed and moves the sheet, so a
     * touch aimed at the bounds the button had a moment before can land on nothing (the "page 5" timeout of viewer-flakes); these tests are about where the reader is, not about the button.
     */
    private fun goToPage(number: String) {
        tapUntil("the page pill", NavigationTags.PILL) { present(NavigationTags.GO_FIELD) }
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput(number)
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performImeAction()
    }

    /** The Activity's own root: a sheet or a menu is a window of its own with a root of its own, so there can be several; the Activity's is the largest. */
    private fun activityRoot() = compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().maxByOrNull { it.size.width.toLong() * it.size.height }!!

    private fun rootSize() = activityRoot().size

    /** The window's size in dp. */
    private fun windowDp(): String = runCatching {
        val size = rootSize()
        val d = context.resources.displayMetrics.density
        "%.0f x %.0f dp".format(size.width / d, size.height / d)
    }.getOrDefault("(unknown)")

    private fun windowWidthDp(): Float = rootSize().width / context.resources.displayMetrics.density

    /**
     * Makes the display [widthDp] x [heightDp] dp (the window is a little shorter: the bars are in it), at [densityDpi]. The Activity is rebuilt by the system, as on a fold. Waits until
     * the window has the new width.
     */
    private fun setDisplayDp(widthDp: Int, heightDp: Int, wantedDensityDpi: Int = 420) {
        DeviceKind.assumeEmulator("sets the display's size and density with wm size and wm density")
        // Android 10 does not take a display override more than about twice its own screen across (2,160 px on the Android 10 emulator, whose screen is 1,080 px wide): a window that large
        // in dp is made at a lower density, which is the same size in dp, and so the same window for the layout
        val densityDpi = minOf(wantedDensityDpi, (MAX_DISPLAY_PX * 160f / maxOf(widthDp, heightDp)).toInt())
        val w = (widthDp * densityDpi / 160f).roundToInt()
        val h = (heightDp * densityDpi / 160f).roundToInt()
        env.shell("wm density $densityDpi")
        env.shell("wm size ${w}x$h")
        // The wait for the new width does not go through Compose's or Espresso's idle wait: once, on Android 10, that wait never ended (the Honor test, 300 s; the app's main thread was idle and
        // no app thread was busy, so the window had stopped drawing and Compose was waiting for a frame). The Activity's own window is read on the main thread instead.
        waitForWindowWidthWithoutEspresso(widthDp)
        awaitComposeIdle()
        Thread.sleep(500)
    }

    /** The width in dp of the resumed Activity's window, read on the main thread without any idle wait; null while there is no resumed Activity (it is being rebuilt). */
    private fun resumedWindowWidthDp(): Float? {
        var result: Float? = null
        instrumentation.runOnMainSync {
            val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).firstOrNull() ?: return@runOnMainSync
            val width = activity.window.decorView.width
            if (width > 0) result = width / activity.resources.displayMetrics.density
        }
        return result
    }

    private fun waitForWindowWidthWithoutEspresso(widthDp: Int, timeoutMillis: Long = 30_000) {
        val end = System.currentTimeMillis() + timeoutMillis
        while (true) {
            val actual = resumedWindowWidthDp()
            if (actual != null && abs(actual - widthDp) <= 2f) return
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting for the window to be ~$widthDp dp wide; it is ${actual ?: "not there"} dp")
            Thread.sleep(100)
        }
    }

    /**
     * Waits for Compose to be idle, and **fails fast** when it is not: after 20 s the test stops, with the state of the window (`dumpsys window`) and every thread's stack in the log
     * (`FOLDMARK-HANG`). Compose is idle only when it has no frame to wait for, and a window that has stopped drawing after a display change gives it none: on Android 10 that was seen once in four
     * runs of the Honor test, the main thread idle and Espresso waiting 300 s. **An earlier version asked the window for a frame after 10 s (`requestLayout`, `invalidate`) and went on: it would have
     * hidden a real "the screen is frozen after the fold changed" bug that a reader sees, so it does not do that any more** (the reviewer's MIN-1): a 20 s failure that says what the window was
     * doing is better than a pass that hides it.
     *
     * The helper thread that runs the idle wait is a daemon and is interrupted when the test gives up; if Espresso's wait ignores that it stays blocked for the rest of the run, which is harmless
     * (it holds nothing) and is why the failure message says to end the run (the reviewer's NIT-2).
     */
    private fun awaitComposeIdle() {
        val idle = java.util.concurrent.CountDownLatch(1)
        val waiter = Thread({ runCatching { compose.waitForIdle() }; idle.countDown() }, "await-compose-idle").also { it.isDaemon = true; it.start() }
        if (idle.await(20, java.util.concurrent.TimeUnit.SECONDS)) {
            waiter.join(1_000)
            return
        }
        HangDump.log("Compose is not idle 20 s after a display change", HangDump.allThreadStacks()) // the window and every thread, the main thread first, in pieces the log does not cut
        waiter.interrupt()
        throw AssertionError("Compose was not idle 20 s after a display change: the window may have stopped drawing (FOLDMARK-HANG in the log has the window and the stacks). The helper thread await-compose-idle may stay blocked: end the run.")
    }

    private fun evidence(name: String) {
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        File(dir, "window-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        android.util.Log.i("WINDOWS", "screenshot window-$name.png (${windowDp()})")
    }

    private fun launchOutlined(pages: Int = 6): ActivityScenario<MainActivity> {
        val outline = listOf(TestOutline("Chapter one", 0), TestOutline("Chapter two", 2), TestOutline("Chapter three", 4))
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = pages, outline = outline))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        return ActivityScenario.launch<MainActivity>(intent).also {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        }
    }

    private fun waitForPage() = waitFor("a page") { present(ViewerTags.LIST) && (0 until 12).any { present(ViewerTags.page(it)) } }

    // ---------------------------------------------------------------- the compact-height rule (06)

    @Test fun aWindowOfCompactHeightHasNoBarsWhileReadingOnlyThePageIndicatorStaysAndATapShowsTheBars() {
        launchOutlined().use {
            // a phone on its side: about 923 x 411 dp
            setDisplayDp(923, 411)
            waitForPage()
            evidence("compact-height-923x411-bars-hidden")
            assertFalse("no top bar", present(NavigationTags.TOP_BAR))
            assertFalse("no scrubber", present(NavigationTags.SCRUBBER))
            assertFalse("no document menu button floating over the page", present(MenuTags.BUTTON))
            waitFor("the page indicator") { present(NavigationTags.PILL) }
            val window = rootSize()
            val pill = compose.onNodeWithTag(NavigationTags.PILL).fetchSemanticsNode()
            assertTrue("the page indicator is at the bottom end, not the centre (design S-02 compact height)", pill.positionInRoot.x > window.width * 0.6f)
            // a tap on the page shows the bars (a real touch)
            val root = activityRoot()
            val cx = root.positionOnScreen.x.roundToInt() + root.size.width / 2
            val cy = root.positionOnScreen.y.roundToInt() + root.size.height / 2
            env.tap(Rect(cx - 20, cy - 20, cx + 20, cy + 20))
            waitFor("the bars") { present(NavigationTags.TOP_BAR) && present(NavigationTags.SCRUBBER) }
            evidence("compact-height-923x411-bars-shown")
            // Contents is a sheet over the page, never a side pane
            tap(ContentsTags.BUTTON)
            waitFor("Contents") { present(ContentsTags.SHEET) }
            assertFalse("no side panel in a window of compact height", present(ContentsTags.PANEL))
            // a second tap turns the bars off again
            env.shell("input keyevent KEYCODE_BACK")
            waitFor("the sheet to close") { !present(ContentsTags.SHEET) }
        }
    }

    @Test fun aTallCompactWindowKeepsItsBarsAndGivesContentsAsASheet() {
        launchOutlined().use {
            setDisplayDp(411, 929)
            waitForPage()
            evidence("compact-411x929-bars-shown")
            waitFor("the top bar and the scrubber") { present(NavigationTags.TOP_BAR) && present(NavigationTags.SCRUBBER) }
            tap(ContentsTags.BUTTON)
            waitFor("Contents as a sheet") { present(ContentsTags.SHEET) }
            assertFalse("a sheet, not a side panel", present(ContentsTags.PANEL))
        }
    }

    // ---------------------------------------------------------------- side panel or sheet by class

    private fun contentsPanelOrSheet(widthDp: Int, heightDp: Int, name: String, densityDpi: Int = 420): String {
        setDisplayDp(widthDp, heightDp, densityDpi)
        waitForPage()
        if (!present(ContentsTags.PANEL) && !present(ContentsTags.SHEET)) {
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            tap(ContentsTags.BUTTON)
        }
        waitFor("Contents") { present(ContentsTags.PANEL) || present(ContentsTags.SHEET) }
        evidence(name)
        return if (present(ContentsTags.PANEL)) "panel" else "sheet"
    }

    @Test fun contentsIsAPanelOnMediumAndExpandedWindowsAndASheetOnCompactOnesAndShortOnes() {
        launchOutlined().use {
            assertEquals("Medium (700 x 900 dp)", "panel", contentsPanelOrSheet(700, 900, "medium-700x900-contents-panel"))
            assertEquals("just under Medium (599 x 900)", "sheet", contentsPanelOrSheet(599, 900, "compact-599x900-contents-sheet"))
            assertEquals("Medium wide but short (700 x 470: the compact-height rule)", "sheet", contentsPanelOrSheet(700, 470, "medium-700x470-compact-height-sheet"))
            assertEquals("the open pdf-fold (852 x 883 dp): Expanded wide, Medium high", "panel", contentsPanelOrSheet(852, 883, "expanded-852x883-contents-panel"))
        }
    }

    // ---------------------------------------------------------------- the smallest windows (06 rule 2)

    @Test fun readingWorksDownTo220dpWideAndTheControlsStayInsideTheWindow() {
        launchOutlined().use {
            setDisplayDp(220, 800)
            waitForPage()
            evidence("smallest-220x800")
            val window = rootSize()
            val page = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            assertTrue("the page fills the window's width (${page.size.width} of ${window.width})", page.size.width >= window.width * 0.9f)
            waitFor("the page indicator") { present(NavigationTags.PILL) }
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            for (tag in listOf(NavigationTags.PILL, ContentsTags.BUTTON, MenuTags.BUTTON, NavigationTags.TOP_BAR_BACK)) {
                val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
                val x = n.positionInRoot.x
                assertTrue("$tag lies inside the 220 dp window (x $x, width ${n.size.width} of ${window.width})", x >= -1f && x + n.size.width <= window.width + 1f)
            }
            // Contents opens (as a sheet) and closes
            tap(ContentsTags.BUTTON)
            waitFor("Contents") { present(ContentsTags.SHEET) }
            env.shell("input keyevent KEYCODE_BACK")
            waitFor("the sheet to close") { !present(ContentsTags.SHEET) }
            assertTrue("the document is still open", app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open)
        }
    }

    /** What the field holds, by its length: a password field's text is read masked, as dots, so only the number of characters can be compared. */
    private fun typedLength(): Int = compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[SemanticsProperties.EditableText].text.length

    @Test fun thePasswordDialogPausesBelow280dpInEitherDirectionAndKeepsWhatWasTyped() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PASSWORD_USER)).use {
            setDisplayDp(360, 800)
            waitFor("the password dialog") { present(OpeningTags.PASSWORD_DIALOG) }
            evidence("d01-360x800-password")
            compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).performTextInput("Cacak-Sabac")
            assertEquals("the 11 characters typed", 11, typedLength())
            // below 280 dp wide: paused, with no field and no action; nothing is lost
            setDisplayDp(250, 800)
            waitFor("the pause") { present(WindowTags.PAUSED) }
            evidence("d01-250x800-paused")
            assertFalse("no password field while paused", present(OpeningTags.PASSWORD_FIELD))
            assertFalse("no Open button while paused", present(OpeningTags.PASSWORD_OPEN))
            // 279 dp is still paused; 281 dp is not
            setDisplayDp(279, 800)
            waitFor("still paused at 279 dp") { present(WindowTags.PAUSED) }
            setDisplayDp(281, 800)
            waitFor("the dialog again at 281 dp") { present(OpeningTags.PASSWORD_FIELD) && !present(WindowTags.PAUSED) }
            assertEquals("what was typed is kept through the pause and the rebuilds", 11, typedLength())
            // and below 280 dp TALL (the other direction): a window 360 wide and 270 tall
            setDisplayDp(360, 270)
            waitFor("paused when too short") { present(WindowTags.PAUSED) }
            evidence("d01-360x270-paused-short")
            setDisplayDp(360, 800)
            waitFor("the dialog again") { present(OpeningTags.PASSWORD_FIELD) }
            assertEquals(11, typedLength())
        }
    }

    // ---------------------------------------------------------------- the Honor Magic V5 (ESTIMATE until P13)

    @Test fun theHonorMagicV5InnerScreenIsExpandedAndGivesAContentsPanel() {
        launchOutlined().use {
            // inner: 2172 x 2352 px at about 403 ppi (06): about 863 x 934 dp
            setDisplayDp(863, 934, 403)
            waitForPage()
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            tap(ContentsTags.BUTTON)
            waitFor("Contents") { present(ContentsTags.PANEL) || present(ContentsTags.SHEET) }
            evidence("honor-unfolded-863x934-contents-panel")
            assertTrue("a side panel on the unfolded V5 (${windowDp()})", present(ContentsTags.PANEL))
        }
    }

    @Test fun theHonorMagicV5OuterScreenIsCompactAndGivesASheetAndOnItsSideItHasNoBars() {
        launchOutlined().use {
            // outer: 1060 x 2376 px at about 405 ppi (06): about 419 x 940 dp
            setDisplayDp(419, 940, 405)
            waitForPage()
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            evidence("honor-folded-419x940-bars-shown")
            tapUntil("the Contents button", ContentsTags.BUTTON) { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
            waitFor("Contents") { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
            assertTrue("a sheet on the folded V5 (${windowDp()})", present(ContentsTags.SHEET) && !present(ContentsTags.PANEL))
            env.shell("input keyevent KEYCODE_BACK")
            waitFor("the sheet to close") { !present(ContentsTags.SHEET) }
            // the outer screen on its side: about 940 x 419 dp, Expanded wide with Compact height
            setDisplayDp(940, 419, 405)
            waitForPage()
            evidence("honor-folded-landscape-940x419-bars-hidden")
            assertFalse("compact height: no top bar while reading (${windowDp()})", present(NavigationTags.TOP_BAR))
            assertTrue("the page indicator stays", present(NavigationTags.PILL))
        }
    }

    // ---------------------------------------------------------------- continuity of what is open

    @Test fun theOpenDocumentMenuStaysOpenWhenTheWindowIsResized() {
        launchOutlined().use {
            setDisplayDp(411, 929)
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            tap(MenuTags.BUTTON)
            waitFor("the menu") { present(MenuTags.MENU) }
            // the window changes shape (a fold, a rotation, split screen, a resize) and the Activity is rebuilt: the menu is still open
            setDisplayDp(500, 900)
            waitFor("the menu to be open still") { present(MenuTags.MENU) }
            evidence("compact-500x900-menu-kept-open")
            setDisplayDp(411, 929)
            waitFor("the menu to be open still") { present(MenuTags.MENU) }
        }
    }

    /**
     * WO-8: the reader's place (the page and the position in it) is kept when the window is resized across the size classes and back, and the document is not reloaded.
     *
     * **It fails only after the earlier tests of this class have run, on Android 10 (`pdf-phone-api29`): run the whole class** (`-Tests com.tworabbitssoftware.foldmark.WindowsInstrumentedTest`),
     * not this test alone, to see it fail (the reviewer's NIT-1 in rq-b6363a457634). Alone it passes: what the earlier tests leave behind (a display override, the density, an Activity that was
     * rebuilt many times) is part of what it checks.
     */
    @Test fun theReadersPlaceIsKeptWhenTheWindowIsResizedAcrossTheClasses() {
        launchOutlined(pages = 12).use {
            setDisplayDp(411, 929)
            waitForPage()
            val session = app().sessions.peek(MAIN_WINDOW)!!
            instrumentation.runOnMainSync { }
            // go to page 5 through the session's navigator (the page list follows), and let it settle
            goToPage("5")
            waitFor("page 5") { session.place.value.page == 4 }
            Thread.sleep(1_000)
            val before = session.place.value
            val revision = session.revision.value
            for ((w, h) in listOf(852 to 883, 220 to 800, 923 to 411, 700 to 900, 411 to 929)) {
                setDisplayDp(w, h)
                waitForPage()
                Thread.sleep(800)
                val now = session.place.value
                assertEquals("the page after a resize to $w x $h", before.page, now.page)
                // the shift is counted in dp, as the fold test counts it (0.03 of a page 852 dp wide is about 33 dp): a page 220 dp wide is only about 285 dp tall, so a shift of
                // 36 dp is 0.12 of it. A page is about 1.29 times as tall as it is wide (TestPdf).
                val shiftDp = abs(before.centerY - now.centerY) * w * 1.294f
                assertTrue("the position in the page after $w x $h: ${before.centerY} against ${now.centerY} ($shiftDp dp)", shiftDp < 40f)
                assertEquals("the document was not reloaded", revision, session.revision.value)
            }
        }
    }

    // ---------------------------------------------------------------- pdf-fold: the real fold

    private fun deviceStates(): List<Pair<Int, String>> {
        val text = env.shell("cmd device_state print-states")
        return Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(text).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
    }

    private fun wake() {
        env.shell("input keyevent KEYCODE_WAKEUP")
        env.shell("wm dismiss-keyguard")
        Thread.sleep(800)
        env.shell("input keyevent KEYCODE_WAKEUP")
        env.shell("wm dismiss-keyguard")
    }

    private fun bringAppBack() {
        val top = env.shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
        if ("${app().packageName}/.MainActivity" in top) return
        env.shell("am start -f 0x20000 -n ${app().packageName}/.MainActivity")
        Thread.sleep(1_000)
    }

    private fun readPlace(): Place? {
        val root = runCatching { activityRoot() }.getOrNull() ?: return null
        val centre = root.size.height / 2f
        for (index in 0 until 4) {
            val node = compose.onAllNodesWithTag(ViewerTags.page(index)).fetchSemanticsNodes().firstOrNull() ?: continue
            val top = node.positionInRoot.y
            val height = node.size.height.toFloat()
            if (centre >= top && centre < top + height) return Place(index, 0.5f, ((centre - top) / height).coerceIn(0f, 1f), 1f)
        }
        return null
    }

    private fun settledPlace(): Place {
        var last: Place? = null
        var stableSince = 0L
        val end = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < end) {
            val now = runCatching { readPlace() }.getOrNull()
            if (now != null && last != null && now.page == last.page && abs(now.centerY - last.centerY) < 0.002f) {
                if (stableSince == 0L) stableSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - stableSince > 700) return now
            } else {
                stableSince = 0L
            }
            last = now
            Thread.sleep(100)
        }
        throw AssertionError("the screen did not settle on a place (${windowDp()})")
    }

    @Test fun twentyFoldsKeepThePlaceAndTheContentsPanelOpenAndItBecomesASheetAndBack() {
        val states = deviceStates()
        val closed = states.firstOrNull { it.second.contains("CLOSED") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        DeviceKind.assumeEmulator("folds the device with cmd device_state")
        assumeTrue("this device cannot fold: $states", closed != null && opened != null)
        env.shell("cmd device_state state $opened")
        wake()
        launchOutlined(pages = 12).use {
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            // this test is about a fold whose open window is wide enough for a side panel (the open pdf-fold, 852 dp); a flip's open window is 360 dp wide
            assumeTrue("the open window is ${windowDp()}: too narrow for a side panel", windowWidthDp() >= 600f)
            val session = app().sessions.peek(MAIN_WINDOW)!!
            // read page 4 and open Contents (a side panel on the open fold)
            goToPage("4")
            waitFor("page 4") { session.place.value.page == 3 }
            tap(ContentsTags.BUTTON)
            waitFor("the panel") { present(ContentsTags.PANEL) }
            evidence("pdf-fold-open-852x883-panel")
            val baseline = settledPlace()
            val revision = session.revision.value
            repeat(20) { cycle ->
                // fold: the emulator sleeps when closed, so it is woken and the app brought back to the front, as a person would
                env.shell("cmd device_state state $closed")
                wake()
                bringAppBack()
                waitFor("the folded window, cycle ${cycle + 1}") { present(ViewerTags.page(0)) || present(ViewerTags.page(3)) || present(ViewerTags.page(2)) || present(ViewerTags.page(4)) }
                waitFor("Contents as a sheet on the folded window, cycle ${cycle + 1}") { present(ContentsTags.SHEET) }
                assertFalse("no side panel on the folded window (${windowDp()})", present(ContentsTags.PANEL))
                if (cycle == 0) evidence("pdf-fold-closed-443-sheet")
                val folded = settledPlace()
                assertEquals("page on the folded window, cycle ${cycle + 1}", baseline.page, folded.page)
                assertTrue("position on the folded window ${baseline.centerY} against ${folded.centerY}", abs(baseline.centerY - folded.centerY) < 0.03f)
                env.shell("cmd device_state state $opened")
                wake()
                bringAppBack()
                waitFor("the panel on the open window, cycle ${cycle + 1}") { present(ContentsTags.PANEL) }
                assertFalse("no sheet on the open window", present(ContentsTags.SHEET))
                val unfolded = settledPlace()
                assertEquals("page on the open window, cycle ${cycle + 1}", baseline.page, unfolded.page)
                assertTrue("position on the open window ${baseline.centerY} against ${unfolded.centerY}", abs(baseline.centerY - unfolded.centerY) < 0.03f)
            }
            assertEquals("the document was opened once", revision, session.revision.value)
            assertEquals("no reload", 0, session.reloads.value)
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    @Test fun inBookPostureNothingIsDrawnOnTheHingeAndContentsIsOnTheOtherSideOfThePage() {
        val states = deviceStates()
        val half = states.firstOrNull { it.second.contains("HALF") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        DeviceKind.assumeEmulator("puts the device in a half-open fold state with cmd device_state")
        assumeTrue("this device has no half-open state: $states", half != null && opened != null)
        env.shell("cmd device_state state $opened")
        wake()
        launchOutlined().use { scenario ->
            waitFor("the top bar") { present(NavigationTags.TOP_BAR) }
            // Contents is open before the fold is half-open: a side panel on a wide window (the open pdf-fold), a sheet on a narrow one (the open pdf-flip)
            tap(ContentsTags.BUTTON)
            waitFor("Contents") { present(ContentsTags.PANEL) || present(ContentsTags.SHEET) }
            env.shell("cmd device_state state $half")
            wake()
            bringAppBack()
            var hinge: Rect? = null
            var vertical = true
            // the Activity is only taken on the main thread; the wait for the fold's report is on this one (waiting on the main thread blocks the very thread that delivers it)
            var host: android.app.Activity? = null
            scenario.onActivity { host = it }
            val activity = host!!
            val info = runBlocking {
                withTimeout(20_000) {
                    WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).first { i -> i.displayFeatures.any { it is FoldingFeature && it.isSeparating } }
                }
            }
            val feature = info.displayFeatures.filterIsInstance<FoldingFeature>().first { it.isSeparating }
            hinge = Rect(feature.bounds)
            vertical = feature.orientation == FoldingFeature.Orientation.VERTICAL
            val h = assertNotNull("the half-open fold separates the window", hinge).let { hinge!! }
            android.util.Log.i("WINDOWS", "hinge $h vertical=$vertical")
            waitFor("the page, the top bar and the panel in the posture") { present(ViewerTags.LIST) && present(NavigationTags.TOP_BAR) && present(ContentsTags.PANEL) }
            Thread.sleep(1_000)
            evidence("pdf-fold-half-open-book-posture")
            fun inWindow(tag: String): Rect {
                val n = compose.onNodeWithTag(tag).fetchSemanticsNode()
                val p = n.positionInWindow
                return Rect(p.x.roundToInt(), p.y.roundToInt(), (p.x + n.size.width).roundToInt(), (p.y + n.size.height).roundToInt())
            }
            fun clearOfHinge(r: Rect): Boolean = if (vertical) r.right <= h.left + 1 || r.left >= h.right - 1 else r.bottom <= h.top + 1 || r.top >= h.bottom - 1
            for (tag in listOf(ViewerTags.LIST, NavigationTags.TOP_BAR, ContentsTags.PANEL, NavigationTags.PILL, NavigationTags.SCRUBBER)) {
                if (!present(tag)) continue
                val r = inWindow(tag)
                assertTrue("$tag $r is not across the hinge $h", clearOfHinge(r))
            }
            val page = inWindow(ViewerTags.LIST)
            val panel = inWindow(ContentsTags.PANEL)
            val sameSide = if (vertical) (page.centerX() < h.centerX()) == (panel.centerX() < h.centerX()) else (page.centerY() < h.centerY()) == (panel.centerY() < h.centerY())
            assertFalse("the page and Contents are on opposite sides of the hinge: page $page, panel $panel, hinge $h", sameSide)
            // unfolded again, the panel is beside the page as usual and the fold's panes are gone
            env.shell("cmd device_state state $opened")
            wake()
            bringAppBack()
            waitFor("the open layout") { present(ContentsTags.PANEL) || present(ContentsTags.SHEET) }
        }
    }
}
