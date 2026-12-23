// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** WO-4: zoom as a person does it (pinch, double tap, the Zoom row of the Document menu, Ctrl keys), and the page below the bars. */
@RunWith(AndroidJUnit4::class)
class ZoomInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun awaitRoot() {
        // any root: the Document menu is a popup of its own and stays open when the Activity is rebuilt (WO-8), so there can be two roots
        compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitFor(timeoutMillis: Long = 20_000, condition: () -> Boolean) = compose.waitUntil(timeoutMillis, condition)

    private fun launch(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT))
        awaitRoot()
        waitFor { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        waitFor { app().sessions.peek(MAIN_WINDOW)?.knownPageSize(0) != null || app().sessions.peek(MAIN_WINDOW) != null }
        return scenario
    }

    private val session get() = app().sessions.peek(MAIN_WINDOW)!!

    private companion object {
        /** How much test-clock time a long press may take to select its word: the phone's own wait (400 ms unless set otherwise) and then the engine's answer. */
        const val LONG_PRESS_LIMIT_MS = 1_500L
    }

    /** The zoom the session holds (it follows what the page list shows). */
    private val zoom get() = session.place.value.zoom

    private fun waitForZoom(expected: Float, tolerance: Float = 0.06f) {
        waitFor { abs(zoom - expected) < tolerance }
        assertEquals(expected, zoom, tolerance)
    }

    /**
     * Where the bars end on the screen: the status bar, the framework's title bar **while it is showing**, and the document's own top bar (the Compose bar that takes the framework's place while a document shows).
     * The framework's bar is hidden then (MainActivity), and its container is GONE; a gone view keeps the bounds of its last layout, which in a window 600 dp wide or more is the bar's tall size (64 dp: 168 px
     * on a Pixel Fold's inner screen, 21 px more than the app's own bar of 56 dp), so reading it gave a "bar" that no one sees and failed a page that starts exactly below the visible bar (Test Lab, Pixel Fold,
     * 2026-12-06, and `pdf-pixelfold`; tk-f08ad7ba2924).
     */
    private fun barBottomOnScreen(scenario: ActivityScenario<MainActivity>): Int {
        var bottom = 0
        scenario.onActivity { activity ->
            bottom = androidx.core.view.ViewCompat.getRootWindowInsets(activity.window.decorView)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())?.top ?: 0
            if (activity.actionBar?.isShowing == true) {
                val content = activity.findViewById<android.view.View>(android.R.id.content)
                val siblings = content.parent as android.view.ViewGroup
                val container = (0 until siblings.childCount).map { siblings.getChildAt(it) }.first { it !== content && it.javaClass.name.endsWith("ActionBarContainer") }
                val location = IntArray(2)
                container.getLocationOnScreen(location)
                bottom = maxOf(bottom, location[1] + container.height)
            }
        }
        // Both callers have a document open, so the app's own top bar must be there: a renamed tag fails here instead of quietly weakening the check.
        val bar = compose.onNodeWithTag(NavigationTags.TOP_BAR).fetchSemanticsNode()
        return maxOf(bottom, (bar.positionOnScreen.y + bar.size.height).toInt())
    }

    private fun listSize() = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode().size

    private fun openMenu() {
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isNotEmpty() }
    }

    // ---------------------------------------------------------------- pinch and double tap

    @Test fun aPinchZoomsInAroundTheFingersAndThePagesAreSharpAfterwards() {
        launch().use {
            val size = listSize()
            val before = zoom
            assertEquals(1f, before, 0.001f)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
                val c = Offset(size.width / 2f, size.height / 2f)
                pinch(c - Offset(60f, 0f), c - Offset(240f, 0f), c + Offset(60f, 0f), c + Offset(240f, 0f), durationMillis = 400)
            }
            waitFor { zoom > 2.0f }
            assertTrue("the pinch grew the zoom: $zoom", zoom in 2.0f..8f)
            // sharp tiles: tiles for the new page width are in the cache
            val cache = app().viewerStates.peek(MAIN_WINDOW)!!.cache
            waitFor(30_000) { cache.containsLevel((size.width * zoom).roundToInt()) }
            assertTrue("sharp tiles of the new zoom are drawn", cache.containsLevel((size.width * zoom).roundToInt()))
        }
    }

    @Test fun aPinchPastTheTopOfTheRangeStaysAtEightHundredPercent() {
        launch().use {
            val size = listSize()
            repeat(3) {
                compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    pinch(c - Offset(40f, 0f), c - Offset(size.width * 0.45f, 0f), c + Offset(40f, 0f), c + Offset(size.width * 0.45f, 0f), durationMillis = 300)
                }
                Thread.sleep(700)
            }
            waitFor { zoom > 7.9f }
            assertEquals("never beyond 800%", 8f, zoom, 0.001f)
        }
    }

    @Test fun aPinchInBringsTheZoomBackDown() {
        launch().use {
            val size = listSize()
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitForZoom(1.5625f)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { /* the menu is a popup: close it with a tap outside */ }
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
                val c = Offset(size.width / 2f, size.height / 2f)
                pinch(c - Offset(300f, 0f), c - Offset(60f, 0f), c + Offset(300f, 0f), c + Offset(60f, 0f), durationMillis = 400)
            }
            waitFor { zoom < 1.2f }
            // The lowest zoom is Fit page, which is below 100% of the width on a window that is wide for its height (the unfolded fold: 63%, found on pdf-fold),
            // so only the lowest zoom any window allows (5%) is the floor here; "lowered" is the upper bound.
            assertTrue("the pinch in lowered the zoom: $zoom", zoom < 1.2f && zoom >= 0.05f)
        }
    }

    @Test fun aDoubleTapZoomsInAndASecondOneGoesBack() {
        launch().use {
            val size = listSize()
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.3f, size.height * 0.5f)) }
            waitFor { zoom > 2.3f }
            assertEquals(2.5f, zoom, 0.05f)
            Thread.sleep(600)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.6f, size.height * 0.4f)) }
            waitFor { abs(zoom - 1f) < 0.05f }
            assertEquals("back to where it was", 1f, zoom, 0.05f)
        }
    }

    /** MIN-2: a pinch ends the double tap's return, so "double-tap twice" from the pinched zoom comes back to it. */
    @Test fun aPinchEndsTheDoubleTapsReturnSoTwoDoubleTapsComeBackToThePinchedZoom() {
        launch().use {
            val size = listSize()
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.3f, size.height * 0.5f)) }
            waitFor { abs(zoom - 2.5f) < 0.05f }
            Thread.sleep(700)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
                val c = Offset(size.width / 2f, size.height / 2f)
                pinch(c - Offset(60f, 0f), c - Offset(100f, 0f), c + Offset(60f, 0f), c + Offset(100f, 0f), durationMillis = 400) // about 1.7 times
            }
            waitFor { zoom > 3.5f }
            Thread.sleep(700)
            val pinched = zoom
            assertTrue("the pinch took the zoom to about 4x: $pinched", pinched in 3.5f..5f)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.3f, size.height * 0.5f)) }
            waitFor { abs(zoom - pinched) > 0.5f }
            Thread.sleep(700)
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(Offset(size.width * 0.6f, size.height * 0.4f)) }
            waitFor { abs(zoom - pinched) < 0.15f }
            assertEquals("the second double tap is back where the reader was, not at a zoom from before the pinch", pinched, zoom, 0.15f)
        }
    }

    /** NIT-1 (WO-5: the button is part of the document's top bar now): it sits inside the top bar, which starts right below the status bar, not over the first lines. */
    @Test fun theMenuButtonSitsInsideTheTopBarBelowTheStatusBar() {
        launch().use { scenario ->
            var statusBottom = 0
            scenario.onActivity { statusBottom = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0 }
            val bar = compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR).fetchSemanticsNode()
            val button = compose.onNodeWithTag(MenuTags.BUTTON).fetchSemanticsNode()
            assertEquals("the top bar starts right below the status bar", statusBottom.toFloat(), bar.positionOnScreen.y, 1f)
            assertTrue(
                "the button (${button.positionOnScreen.y}, ${button.size.height} high) is inside the bar (${bar.positionOnScreen.y}, ${bar.size.height} high)",
                button.positionOnScreen.y >= bar.positionOnScreen.y - 1f && button.positionOnScreen.y + button.size.height <= bar.positionOnScreen.y + bar.size.height + 1f,
            )
        }
    }

    /** NIT-2: the viewer root takes the keyboard focus, so it must have a spoken name (no unlabeled focusable element). */
    @Test fun everyFocusableElementOfTheViewerHasASpokenName() {
        launch().use {
            val unlabeled = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.RequestFocus)).fetchSemanticsNodes().filter {
                !it.config.contains(SemanticsProperties.ContentDescription) && !it.config.contains(SemanticsProperties.Text)
            }
            assertTrue("focusable nodes without a name: ${unlabeled.map { it.id }}", unlabeled.isEmpty())
            compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Document viewer")), useUnmergedTree = true)
                .fetchSemanticsNodes().also { assertTrue("the root is named", it.isNotEmpty()) }
        }
    }

    // ---------------------------------------------------------------- SH-04, the Zoom row

    @Test fun theZoomRowChangesTheZoomAnnouncesItAndKeepsTheMenuOpen() {
        launch().use {
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_ANNOUNCEMENT).assertTextEquals("100% of fit width")
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitFor { zoom > 1.2f }
            compose.onNodeWithTag(MenuTags.ZOOM_ANNOUNCEMENT).assertTextEquals("125% of fit width")
            compose.onNodeWithTag(MenuTags.MENU).assertIsDisplayed()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitFor { zoom > 1.5f }
            compose.onNodeWithTag(MenuTags.ZOOM_ANNOUNCEMENT).assertTextEquals("156% of fit width")
            compose.onNodeWithTag(MenuTags.ZOOM_OUT).performClick()
            waitFor { zoom < 1.3f }
            compose.onNodeWithTag(MenuTags.ZOOM_ANNOUNCEMENT).assertTextEquals("125% of fit width")
            // the menu stayed open after every step
            compose.onNodeWithTag(MenuTags.MENU).assertIsDisplayed()
            compose.onNodeWithTag(MenuTags.ZOOM_FIT).performClick()
            waitFor { abs(zoom - 1f) < 0.02f }
            compose.onNodeWithTag(MenuTags.ZOOM_ANNOUNCEMENT).assertTextEquals("100% of fit width")
            compose.onNodeWithTag(MenuTags.MENU).assertIsDisplayed()
        }
    }

    @Test fun theMenuShowsTheZoomRowAndOnlyTheRowsAModuleContributedAndItsButtonsHaveSpokenNames() {
        launch().use {
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_OUT).assertContentDescriptionEquals("Zoom out")
            compose.onNodeWithTag(MenuTags.ZOOM_IN).assertContentDescriptionEquals("Zoom in")
            compose.onNodeWithTag(MenuTags.BUTTON).assertContentDescriptionEquals("Document menu")
            // the rows contributed today: Annotate (the viewer's, first), Save a copy (F-71, for every document), Share (WO-12), Settings (WO-13) and Help (WO-14). Every other row nobody contributed is hidden: no dead item.
            val contributed = setOf(
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.Annotate,
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.SaveACopy,
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.Share, com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.Settings,
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.Help, com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.Bookmark, // F-21
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.DiscardChanges, // K30: the row is there for a PDF (this test had not been run since)
            )
            for (id in com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.entries) {
                val shown = compose.onAllNodesWithTag(MenuTags.row(id)).fetchSemanticsNodes().isNotEmpty()
                assertEquals("row $id", id in contributed, shown)
            }
            // 48 dp touch targets
            val density = app().resources.displayMetrics.density
            for (tag in listOf(MenuTags.ZOOM_OUT, MenuTags.ZOOM_FIT, MenuTags.ZOOM_IN, MenuTags.BUTTON)) {
                val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
                assertTrue("$tag is at least 48 dp: ${node.size.height} px", node.size.height >= 48f * density - 1f)
            }
        }
    }

    @Test fun theAccessibilityChecksPassOnTheDocumentMenu() {
        launch().use {
            openMenu()
            if (android.os.Build.VERSION.SDK_INT >= ACCESSIBILITY_CHECKS_FROM_API) {
                compose.enableAccessibilityChecks()
                compose.onNodeWithTag(MenuTags.MENU).tryPerformAccessibilityChecks()
                compose.onNodeWithTag(MenuTags.BUTTON).tryPerformAccessibilityChecks()
            }
        }
    }

    // ---------------------------------------------------------------- the keys

    @Test fun ctrlEqualsCtrlMinusAndCtrlZeroZoomLikeTheButtons() {
        launch().use {
            fun ctrl(key: Key) = compose.onRoot().performKeyInput {
                keyDown(Key.CtrlLeft)
                keyDown(key)
                keyUp(key)
                keyUp(Key.CtrlLeft)
            }
            ctrl(Key.Equals)
            waitFor { zoom > 1.2f }
            assertEquals(1.25f, zoom, 0.03f)
            ctrl(Key.Equals)
            waitFor { zoom > 1.5f }
            ctrl(Key.Minus)
            waitFor { zoom < 1.3f }
            assertEquals(1.25f, zoom, 0.03f)
            ctrl(Key.Zero)
            waitFor { abs(zoom - 1f) < 0.02f }
            assertEquals(1f, zoom, 0.02f)
        }
    }

    // ---------------------------------------------------------------- the zoom is kept

    @Test fun theZoomIsAFractionOfFitWidthAndSurvivesTheActivityBeingRebuilt() {
        launch().use { scenario ->
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitForZoom(1.5625f)
            val kept = session.place.value
            scenario.recreate()
            awaitRoot()
            waitFor { compose.onAllNodesWithTag(ViewerTags.LIST).fetchSemanticsNodes().isNotEmpty() }
            Thread.sleep(1_500)
            assertEquals("the same zoom after the rebuild", kept.zoom, zoom, 0.02f)
            assertEquals(kept.page, session.place.value.page)
        }
    }

    // ---------------------------------------------------------------- the page below the bars

    /** A point on the word [word] of page 1 in PDF points, found with MuPDF in this process. */
    private fun pointOn(word: String): Pair<Float, Float> {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "zoom-test"))
        val document = Document.openDocument(copy.path)
        try {
            val page = document.loadPage(0)
            try {
                val hit = page.search(word).first().first()
                return Pair((hit.ul_x + hit.ur_x + hit.ll_x + hit.lr_x) / 4f, (hit.ul_y + hit.ur_y + hit.ll_y + hit.lr_y) / 4f)
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
            copy.delete()
        }
    }

    @Test fun aWordInTheFirstLineOfPageOneCanBeLongPressedAtRestWithARealTouch() {
        launch().use {
            val size = runBlockingPageSize()
            val (xPt, yPt) = pointOn("Plain")
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val screen = node.positionOnScreen
            val x = (screen.x + xPt * node.size.width / size.widthPt).roundToInt()
            val y = (screen.y + yPt * node.size.height / size.heightPt).roundToInt()
            // A real touch through the system, so a title bar or status bar over the page would take it: the page starts below the bars.
            longPressUntilSelected(x, y)
            waitFor(15_000) { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isNotEmpty() }
            assertTrue("the first line of page 1 starts below the bars: y=${screen.y}", screen.y >= 0f)
        }
    }

    private fun runBlockingPageSize() = compose.blockingWithClock { session.pageSize(0) }

    /**
     * A real finger that goes down at ([x], [y]), stays until the app has begun a selection, then lifts. The app times the long press on the Compose test clock, which moves only while the test waits, and
     * more slowly than the wall clock when a frame is expensive: with `input swipe` held for a fixed 1500 ms the finger lifted before the long press was due on the unfolded fold, and the app saw a tap
     * (K11, tk-fc7da6e06a05). No selection within 15 s of holding still fails.
     *
     * The 15 s only says that the long press came at all. That it did not come late is read from the test clock, the app's own: more than [LONG_PRESS_LIMIT_MS] of it fails too (NIT-1 of rq-dffd16c583a0).
     */
    private fun longPressUntilSelected(x: Int, y: Int) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val selection = selectionOf(session)
        val downTime = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, mustBeTaken: Boolean = true) {
            val properties = arrayOf(android.view.MotionEvent.PointerProperties().also { it.id = 0; it.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(android.view.MotionEvent.PointerCoords().also { it.x = x.toFloat(); it.y = y.toFloat(); it.pressure = 1f; it.size = 0.1f })
            val event = android.view.MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                val taken = automation.injectInputEvent(event, true)
                if (mustBeTaken) assertTrue("the system took the injected event", taken)
            } finally {
                event.recycle()
            }
        }
        val testClock = compose.mainClock.currentTime
        send(android.view.MotionEvent.ACTION_DOWN)
        var up = false
        try {
            waitFor(15_000) { selection.selection != null }
            val taken = compose.mainClock.currentTime - testClock
            android.util.Log.i("FOLDMARK-LONGPRESS", "selected after ${android.os.SystemClock.uptimeMillis() - downTime} ms of holding, $taken ms of the test clock")
            send(android.view.MotionEvent.ACTION_UP)
            up = true
            assertTrue("the long press selected after $taken ms of the test clock; at most $LONG_PRESS_LIMIT_MS", taken <= LONG_PRESS_LIMIT_MS)
        } finally {
            if (!up) send(android.view.MotionEvent.ACTION_CANCEL, mustBeTaken = false)
        }
    }

    @Test fun thePageStartsBelowTheStatusBarAndTheTitleBar() {
        launch().use { scenario ->
            // The page list is laid out first and moved below the bars once they have been measured (the reading-place rule): the position is read when it has stopped moving (the same twice, 250 ms apart),
            // not the moment the node exists (viewer-flakes: on the open fold it was once read at 273 while the bars ended at 292, and 6 runs after it was fine)
            fun pageTop() = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y
            var top = pageTop()
            var steady = false
            var looks = 0
            while (!steady && looks++ < 40) {
                Thread.sleep(250)
                compose.waitForIdle()
                val now = pageTop()
                steady = now == top
                top = now
            }
            val barBottom = barBottomOnScreen(scenario)
            assertTrue("page 1 starts at $top, below the bars that end at $barBottom", top >= barBottom - 1f)
        }
    }

    @Test fun theLongPressSelectionStillWorksAtHigherZoom() {
        launch().use {
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitFor { zoom > 1.2f }
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }
            val size = runBlockingPageSize()
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            // a point somewhere on the page that is on screen: find a word near the window's middle by asking the engine on a grid
            var found = false
            val width = node.size.width
            val height = node.size.height
            val screen = node.positionOnScreen
            outer@ for (yy in listOf(0.2f, 0.25f, 0.3f, 0.35f)) {
                for (xx in listOf(0.25f, 0.3f, 0.35f, 0.4f)) {
                    val word = compose.blockingWithClock { session.wordAt(0, xx * size.widthPt, yy * size.heightPt) }
                    if (word != null) {
                        val x = screen.x + xx * width
                        val y = screen.y + yy * height
                        if (x in 0f..app().resources.displayMetrics.widthPixels.toFloat() && y in 0f..app().resources.displayMetrics.heightPixels.toFloat()) {
                            longPressUntilSelected(x.roundToInt(), y.roundToInt())
                            found = true
                            break@outer
                        }
                    }
                }
            }
            assertTrue("a word was found on screen to press", found)
            waitFor(15_000) { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    // ---------------------------------------------------------------- the page's gesture block reads the zoom of the moment (the review of the scrubber fix, MAJ-1)

    /**
     * The reviewer's probe. The page's gesture block starts at the FIRST touch on the page and then lives on: it kept the handlers of that touch, which close over the page width of that
     * moment. So after a touch at one zoom, a long press at another looked for the word at the old zoom (the point was mapped with the old width): zoom first and press = the word is
     * selected; touch the page twice (the bars go off and on), then zoom and press = nothing, or another word. The word under the finger, as the engine says it, must be the one selected.
     */
    @Test fun aLongPressAfterATouchOnThePageAndAZoomSelectsTheWordUnderTheFinger() {
        launch().use { scenario ->
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            val size = runBlockingPageSize()
            // two real touches on the page (nothing there is a link): the bars go off and come back. The page's gesture block has started, at zoom 1.
            val start = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val tapX = (start.positionOnScreen.x + start.size.width * 0.5f).roundToInt()
            val tapY = (start.positionOnScreen.y + start.size.height * 0.62f).roundToInt()
            ui.executeShellCommand("input tap $tapX $tapY").close()
            waitFor { !state.barsShown }
            Thread.sleep(700) // not a double tap
            ui.executeShellCommand("input tap $tapX $tapY").close()
            waitFor { state.barsShown }
            // zoom in twice, from the Document menu (1.5625 of fit width), and close the menu
            openMenu()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitForZoom(1.5625f)
            ui.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }
            Thread.sleep(1_000) // the layout at the new width has settled
            compose.waitForIdle()
            // The zoom keeps the window's middle in place (the scroll after the zoom is carried out), so the top of the page, where the text is, may be scrolled away: bring the top back with real swipes
            // (a finger moving down), so the rows below are where the first lines are.
            val listNode = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val swipeX = (listNode.positionOnScreen.x + listNode.size.width * 0.5f).roundToInt()
            repeat(3) {
                ui.executeShellCommand("input swipe $swipeX ${(listNode.positionOnScreen.y + listNode.size.height * 0.2f).roundToInt()} $swipeX ${(listNode.positionOnScreen.y + listNode.size.height * 0.85f).roundToInt()} 250").close()
                Thread.sleep(900)
            }
            compose.waitForIdle()
            // a point on the screen where there is a word, and where the zoom of the FIRST touch would have found another word (or none)
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val screen = node.positionOnScreen
            val metrics = app().resources.displayMetrics
            val ratio = 1.5625f
            val barBottom = barBottomOnScreen(scenario)
            var pressX = 0
            var pressY = 0
            var expected: String? = null
            outer@ for (yy in listOf(0.12f, 0.15f, 0.2f, 0.25f, 0.3f, 0.35f, 0.4f, 0.45f)) {
                for (xx in listOf(0.2f, 0.25f, 0.3f, 0.35f, 0.4f, 0.5f, 0.6f)) {
                    val x = screen.x + xx * node.size.width
                    val y = screen.y + yy * node.size.height
                    if (x < 0f || y < barBottom + 16f || x > metrics.widthPixels || y > metrics.heightPixels * 0.9f) continue
                    val here = compose.blockingWithClock { session.wordAt(0, xx * size.widthPt, yy * size.heightPt) } ?: continue
                    // the point the stale handler would have used: the same pixel read at the zoom of the first touch (the page was 1.5625 times narrower)
                    val stale = compose.blockingWithClock { session.wordAt(0, xx * size.widthPt * ratio, yy * size.heightPt * ratio) }
                    if (stale?.text == here.text) continue
                    pressX = x.roundToInt()
                    pressY = y.roundToInt()
                    expected = here.text
                    break@outer
                }
            }
            assertTrue("a word was found on screen that the old zoom would not have found", expected != null)
            longPressUntilSelected(pressX, pressY)
            waitFor(15_000) { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isNotEmpty() }
            val said = selectionOf(app().sessions.peek(MAIN_WINDOW)!!).selected?.text
            assertTrue("the word under the finger ($expected) is the one selected: $said", said != null && said.contains(expected!!))
        }
    }

    // ---------------------------------------------------------------- the double tap keeps the point under the finger (NIT-2 of rq-02459f75b933)

    /** Where a window point is on its page: the page and the fractions across and down it, or null when no page is there. */
    private class Spot(val page: Int, val fx: Float, val fy: Float, val pageHeightPx: Int)

    private fun spotAt(x: Float, y: Float): Spot? {
        for (i in 0 until 6) {
            val node = compose.onAllNodesWithTag(ViewerTags.page(i)).fetchSemanticsNodes().firstOrNull() ?: continue
            val left = node.positionOnScreen.x
            val top = node.positionOnScreen.y
            if (x in left..(left + node.size.width) && y in top..(top + node.size.height)) {
                return Spot(i, (x - left) / node.size.width, (y - top) / node.size.height, node.size.height)
            }
        }
        return null
    }

    private fun doubleTapAtScreen(x: Float, y: Float) {
        val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
        val rel = Offset(x - list.positionOnScreen.x, y - list.positionOnScreen.y)
        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(rel) }
    }

    /**
     * The point of the page under the finger stays under it after a double tap, in both directions (in, then back), within a few dp. The zoom starts at 1.5625 (two steps of the Zoom row). Zooming in goes
     * into the column under the finger when the page's text is known, which centres the column across on purpose: its height still stays. Zooming back keeps both.
     */
    @Test fun aDoubleTapKeepsThePointUnderTheFingerInBothDirections() {
        launch().use {
            openMenu()
            repeat(2) {
                val before = zoom
                compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
                waitFor { zoom > before + 0.01f }
            }
            RealTouch.back()
            waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }
            compose.waitForIdle()
            assertEquals(1.5625f, zoom, 0.01f)
            Thread.sleep(800)
            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val x = list.positionOnScreen.x + list.size.width * 0.3f
            val y = list.positionOnScreen.y + list.size.height * 0.5f
            val tolerancePx = 24f * app().resources.displayMetrics.density
            val start = spotAt(x, y) ?: throw AssertionError("no page under the finger at $x,$y")
            doubleTapAtScreen(x, y)
            waitFor { zoom > 1.8f }
            Thread.sleep(1000)
            compose.waitForIdle()
            val zoomedIn = spotAt(x, y) ?: throw AssertionError("no page under the finger after the double tap")
            val dy = (zoomedIn.fy - start.fy) * zoomedIn.pageHeightPx
            assertEquals("the same page is under the finger after zooming in", start.page, zoomedIn.page)
            assertTrue("zooming in: the point under the finger moved down the page from ${start.fy} to ${zoomedIn.fy} of its height (${dy.roundToInt()} px; more than ${tolerancePx.roundToInt()} px)", abs(dy) <= tolerancePx)
            Thread.sleep(600)
            doubleTapAtScreen(x, y)
            waitFor { abs(zoom - 1.5625f) < 0.05f }
            Thread.sleep(1000)
            compose.waitForIdle()
            val back = spotAt(x, y) ?: throw AssertionError("no page under the finger after the second double tap")
            val dyBack = (back.fy - zoomedIn.fy) * back.pageHeightPx
            val widthBack = compose.onAllNodesWithTag(ViewerTags.page(back.page)).fetchSemanticsNodes().first().size.width
            val dxBack = (back.fx - zoomedIn.fx) * widthBack
            assertTrue("zooming back: the point moved down the page from ${zoomedIn.fy} to ${back.fy} (${dyBack.roundToInt()} px)", abs(dyBack) <= tolerancePx)
            assertTrue("zooming back: the point moved across the page from ${zoomedIn.fx} to ${back.fx} (${dxBack.roundToInt()} px)", abs(dxBack) <= tolerancePx)
        }
    }

    // ---------------------------------------------------------------- one finger sideways: the page follows the finger (the operator's report, 2026-11-20)

    /** The page's left edge on the screen: it moves with the pan. */
    private fun pageLeft(): Float = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.x

    /** The page's left edge once it has stopped moving (a fling carries the page on after the finger is up). */
    private fun settledPageLeft(): Float {
        var last = pageLeft()
        repeat(40) {
            Thread.sleep(250)
            compose.waitForIdle()
            val now = pageLeft()
            if (abs(now - last) < 0.5f) return now
            last = now
        }
        return last
    }

    /** Zooms in with the Zoom row of the Document menu until the page is at least [times] as wide as the window, then closes the menu: the page is wider than the window and can be moved sideways. */
    private fun zoomInUntilWide(times: Float) {
        openMenu()
        val windowWidth = listSize().width
        var clicks = 0
        while (compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().size.width < times * windowWidth && clicks < 20) {
            val before = zoom
            compose.onNodeWithTag(MenuTags.ZOOM_IN).performClick()
            waitFor { zoom > before + 0.01f }
            compose.waitForIdle()
            clicks++
        }
        RealTouch.back()
        waitFor { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
    }

    private fun screenWidth() = app().resources.displayMetrics.widthPixels

    private fun middleY(): Int {
        val node = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
        return (node.positionOnScreen.y + node.size.height / 2f).roundToInt()
    }

    /** A real one-finger swipe sideways, through the system's input, from screen x [fromX] to [toX] in [millis] ms, at the height of the window's middle. */
    private fun swipeSideways(fromX: Int, toX: Int, millis: Int) {
        RealTouch.shell("input swipe $fromX ${middleY()} $toX ${middleY()} $millis")
    }

    /**
     * A finger that goes down at [fromX], moves [distancePx] to the left in [millis] ms in [steps] moves and lifts where it is, at the height of the window's middle, **with the times of its events
     * set by the test**. The system's `input swipe` of 300 px in 80 ms took its times from the clock as it sent each event; in this class on the wide windows (`pdf-fold`, `pdf-pixelfold`) the page was
     * seen to move once, 118 to 146 px, within the first 90 ms and then to stand still: it never followed the finger the 300 px and there was no fling (a log of the page's place every 40 ms; the
     * fling code and the window were not at fault: with the times set here the page follows the finger the 300 px and the fling carries it about 1000 px on after the lift, on `pdf-phone`,
     * `pdf-fold` and `pdf-pixelfold`; tk-8e201a4a0455). The finger's speed is the same on every window, whatever the time each event takes to be handled (each is sent once the one before it has been handled).
     */
    private fun fastSwipeLeft(fromX: Int, distancePx: Int, millis: Long, steps: Int = 8) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val y = middleY().toFloat()
        val downTime = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, eventTime: Long, mustBeTaken: Boolean = true) {
            val properties = arrayOf(android.view.MotionEvent.PointerProperties().also { it.id = 0; it.toolType = android.view.MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(android.view.MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.pressure = 1f; it.size = 0.1f })
            val event = android.view.MotionEvent.obtain(downTime, eventTime, action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                val taken = automation.injectInputEvent(event, true)
                if (mustBeTaken) assertTrue("the system took the injected event", taken)
            } finally {
                event.recycle()
            }
        }
        send(android.view.MotionEvent.ACTION_DOWN, fromX.toFloat(), downTime)
        var x = fromX.toFloat()
        var up = false
        try {
            for (i in 1..steps) {
                val at = downTime + millis * i / steps
                while (android.os.SystemClock.uptimeMillis() < at) Thread.sleep(1)
                x = fromX - distancePx * i / steps.toFloat()
                send(android.view.MotionEvent.ACTION_MOVE, x, at)
            }
            send(android.view.MotionEvent.ACTION_UP, x, downTime + millis + 1)
            up = true
        } finally {
            // a refused move throws above: the finger must not stay down for what comes next (the review's NIT-1, rq-152ef29b05e0)
            if (!up) send(android.view.MotionEvent.ACTION_CANCEL, x, android.os.SystemClock.uptimeMillis(), mustBeTaken = false)
        }
    }

    /** The page pushed to its right edge (the finger goes right, the page goes right), so there is room to go left. */
    private fun pageToTheRight(): Float {
        repeat(3) { swipeSideways((screenWidth() * 0.1f).roundToInt(), (screenWidth() * 0.9f).roundToInt(), 150) }
        return settledPageLeft()
    }

    private fun assertPageFollowsTheFinger() {
        val width = screenWidth()
        val n = 300
        val start = pageToTheRight()
        // a slow drag of n px to the LEFT: the page's left edge goes LEFT, with the finger (a mutant that moves the page against the finger moves it right, and fails here)
        swipeSideways((width * 0.8f).roundToInt(), (width * 0.8f).roundToInt() - n, 1500)
        val afterLeft = settledPageLeft()
        assertTrue("a drag of $n px to the left moved the page's left edge from $start to $afterLeft: it must move LEFT with the finger (by about $n px, more if a fling carried it on)", start - afterLeft > 0.5f * n)
        // a drag of n px to the RIGHT from there: the page's left edge goes RIGHT
        swipeSideways((width * 0.2f).roundToInt(), (width * 0.2f).roundToInt() + n, 1500)
        val afterRight = settledPageLeft()
        assertTrue("a drag of $n px to the right moved the page's left edge from $afterLeft to $afterRight: it must move RIGHT with the finger", afterRight - afterLeft > 0.5f * n)
    }

    @Test fun aOneFingerDragSidewaysMovesThePageWithTheFinger() {
        launch().use {
            zoomInUntilWide(2.5f)
            assertPageFollowsTheFinger()
        }
    }

    @Test fun aFastSwipeLeftFlingsThePageOnToTheLeftAndNeverBackToTheRight() {
        launch().use {
            zoomInUntilWide(3f)
            val width = screenWidth()
            val n = 300
            val start = pageToTheRight()
            fastSwipeLeft((width * 0.8f).roundToInt(), n, 80)
            val after = settledPageLeft()
            val moved = start - after
            android.util.Log.i("FOLDMARK-FLING", "a fast swipe of $n px in 80 ms on a window ${listSize().width} px wide (density ${app().resources.displayMetrics.density}) moved the page from $start to $after: ${moved - n} px of it after the lift")
            assertTrue("a fast swipe of $n px to the left moved the page's left edge from $start to $after (${moved.toInt()} px to the left): the page follows the finger by $n px, and a fling goes on in the direction of the finger after the lift, so at least ${n + n / 2} px to the LEFT", moved >= n + n / 2)
        }
    }

    /** The window's layout direction made right-to-left (what an Arabic or Hebrew phone gives it): the page still follows the finger, because a drag has no reading direction. */
    @Test fun inARightToLeftWindowThePageStillFollowsTheFinger() {
        val scenario = launch()
        scenario.use {
            scenario.onActivity { it.window.decorView.layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL }
            compose.waitForIdle()
            var rtl = false
            scenario.onActivity { rtl = androidx.core.view.ViewCompat.getLayoutDirection(it.findViewById(android.R.id.content)) == androidx.core.view.ViewCompat.LAYOUT_DIRECTION_RTL }
            assertTrue("the window is right-to-left now", rtl)
            zoomInUntilWide(2.5f)
            assertPageFollowsTheFinger()
        }
    }
}
