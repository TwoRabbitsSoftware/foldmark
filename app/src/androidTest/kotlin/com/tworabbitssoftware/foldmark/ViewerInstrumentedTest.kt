// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.viewer.TileKey
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import kotlinx.coroutines.isActive
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** WO-1 instrumented tests: the app as a user meets it, with the engine in its own process. */
@RunWith(AndroidJUnit4::class)
class ViewerInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    /** The Activity's composition attaches a moment after the launch returns; queries before that throw "no compose hierarchies". */
    private fun awaitRoot() {
        compose.waitUntil(20_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
    }

    private fun waitForPage(index: Int, timeoutMillis: Long = 20_000) {
        awaitRoot()
        try {
            compose.waitUntil(timeoutMillis) { compose.onAllNodesWithTag(ViewerTags.page(index)).fetchSemanticsNodes().isNotEmpty() }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            android.util.Log.e("FOLDMARK-WO1", "page $index never appeared; the screen holds: " + compose.onRoot().printToString(4))
            throw e
        }
    }

    /** Waits until the page's tiles are drawn: more than a few hundred non-white pixels (the test pages have text). */
    private fun waitUntilDrawn(index: Int, timeoutMillis: Long = 20_000) {
        waitForPage(index, timeoutMillis)
        compose.waitUntil(timeoutMillis) { compose.onNodeWithTag(ViewerTags.page(index)).nonWhitePixels() > MIN_DRAWN_PIXELS }
    }

    @Test fun openingAFixtureDrawsPageOneAndShowsTheRightPageCount() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitUntilDrawn(0)
            // The picture is not only the small preview scaled up: the full-resolution tiles of page 1 are in the cache (the preview alone also
            // passes the pixel count).
            val openSession = app().sessions.peek(MAIN_WINDOW)!!
            val cache = app().viewerStates.peek(MAIN_WINDOW)!!.cache
            val pageWidthPx = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().size.width
            compose.waitUntil(10_000) { cache.contains(TileKey(openSession.revision.value, 0, pageWidthPx, 0, 0)) }
            // Accessibility Test Framework checks (touch size, contrast, names) on the whole screen, with the page drawn
            compose.checkAccessibility()
            // the spoken name of each page says its number and the total (3 pages in the fixture)
            compose.onNodeWithContentDescription("Page 1 of 3").assertExists()
            val state = app().sessions.peek(MAIN_WINDOW)!!.state.value
            assertEquals(SessionState.Open(3), state)
            assertNotNull(enginePid())
            assertNotEquals("the engine is not in the app process", Process.myPid(), enginePid())
        }
    }

    /**
     * The kill meets a render that is running: high-scale tiles are drawn back to back through the session while the reader is on page 3.
     * The reader must see "Reloading" once, come back to the same place, and see the page drawn again.
     */
    @Test fun killingTheEngineWhileATileIsBeingDrawnReturnsToTheSamePage() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitUntilDrawn(0)
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(2)
            waitUntilDrawn(2)
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(5_000) { session.place.value.page == 2 }
            val before = session.place.value
            val oldPid = enginePid()!!
            val scope = CoroutineScope(Dispatchers.Default)
            // record every state the reader would see
            val seen = Collections.synchronizedList(mutableListOf<SessionState>())
            val recording = scope.launch { session.state.collect { seen += it } }
            // keep the engine busy with heavy tiles so the kill lands on a render that is still running
            val drawn = AtomicInteger()
            val busy = scope.launch {
                while (isActive) {
                    runCatching { session.renderTile(TileRequest(0, 6f, 0, 0, 512, 512)) }
                    drawn.incrementAndGet()
                }
            }
            compose.waitUntil(10_000) { drawn.get() >= 10 }
            Process.killProcess(oldPid)
            compose.waitUntil(30_000) { seen.any { it is SessionState.Reloading } && session.state.value is SessionState.Open }
            busy.cancel()
            recording.cancel()
            val states = seen.toList()
            val episodes = states.indices.count { i -> states[i] is SessionState.Reloading && (i == 0 || states[i - 1] !is SessionState.Reloading) }
            assertEquals("the reader saw Reloading once: $states", 1, episodes)
            val newPid = enginePid()
            assertNotNull("a new engine process runs", newPid)
            assertNotEquals("it is a new process", oldPid, newPid)
            assertEquals("same page", before.page, session.place.value.page)
            assertEquals("same place", before, session.place.value)
            compose.onNodeWithTag(ViewerTags.page(2)).assertIsDisplayed()
            // the page is drawn again after the reload (the cache keeps its tiles, and new tiles come from the new process)
            compose.waitUntil(20_000) { compose.onNodeWithTag(ViewerTags.page(2)).nonWhitePixels() > MIN_DRAWN_PIXELS }
        }
    }

    /** Opening another file in the same window, without a reset in between, shows the other file's pages and none of the first file's pictures. */
    @Test fun openingAnotherFileInTheSameWindowShowsTheOtherFilesPages() {
        // the second file alone, as the reference
        val alone = ActivityScenario.launch<MainActivity>(openIntent(Fixtures.SCANNED_IMAGE)).use {
            waitUntilDrawn(0)
            // the fixture is a scan: once its text is read (it has none) the page says so, "Page 1 of 1, scanned image, no text" (WO-9)
            compose.onNode(androidx.compose.ui.test.hasTestTag(ViewerTags.page(0)) and androidx.compose.ui.test.hasContentDescription("Page 1 of 1", substring = true)).assertExists()
            compose.onNodeWithTag(ViewerTags.page(0)).nonWhitePixels()
        }
        resetApp(compose)
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitUntilDrawn(0)
            val first = compose.onNodeWithTag(ViewerTags.page(0)).nonWhitePixels()
            // what a new Intent or "Open with" does: the same window gets another file
            app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.SCANNED_IMAGE))
            compose.waitUntil(20_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(ViewerTags.page(0)) and androidx.compose.ui.test.hasContentDescription("Page 1 of 1", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            waitUntilDrawn(0)
            Thread.sleep(500) // the tiles of the new file arrive
            val second = compose.onNodeWithTag(ViewerTags.page(0)).nonWhitePixels()
            assertNotEquals("not the first file's picture", first, second)
            // within 3 %: the same picture drawn again in the same window comes out within about 1 % (1.07 % on `pdf-pixelfold` and 1.08 % on a real Pixel Fold, whose 4 million pixels round the scan's tiles
            // a little differently), and the first file's picture is far from it (assertNotEquals above)
            assertTrue("it is the second file's picture: $second against $alone", kotlin.math.abs(second - alone) <= alone / 33 + 1)
            val session = app().sessions.peek(MAIN_WINDOW)!!
            assertTrue("a new session was made for the new file", session.revision.value >= 1)
            assertEquals(1, (session.state.value as SessionState.Open).pageCount)
        }
    }

    @Test fun anotherTileRequestAfterTheKillIsServedByTheNewProcess() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitUntilDrawn(0)
            val session = app().sessions.peek(MAIN_WINDOW)!!
            Process.killProcess(enginePid()!!)
            // asking for a page size that is not cached yet goes through the engine
            compose.blockingWithClock {
                val size = session.pageSize(2)
                assertTrue(size.widthPt > 100f)
            }
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    @Test fun theActivityBeingRebuiltKeepsTheSessionThePlaceAndThePictures() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
            waitUntilDrawn(0)
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(1)
            waitUntilDrawn(1)
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(5_000) { session.place.value.page == 1 }
            val before = session.place.value
            val opensBefore = (session.state.value as SessionState.Open).pageCount
            scenario.recreate() // what a fold, a rotation or a resize does
            waitUntilDrawn(1)
            assertEquals("the same session object", session, app().sessions.peek(MAIN_WINDOW))
            assertEquals(opensBefore, (session.state.value as SessionState.Open).pageCount)
            assertEquals(before.page, session.place.value.page)
        }
    }

    @Test fun theBackgroundSignalDropsThePictureCacheAndThePagesAreDrawnAgain() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            waitUntilDrawn(0)
            val cache = app().viewerStates.peek(MAIN_WINDOW)!!.cache
            assertTrue("tiles are cached", cache.tileCount > 0)
            // what Android sends when the app goes to the background
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
                app().onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            }
            assertEquals("the cache is empty after the signal", 0, cache.bytes)
            // the page on screen asks for its tiles again
            compose.waitUntil(20_000) { cache.tileCount > 0 }
            waitUntilDrawn(0)
        }
    }

    @Test fun theHomeOpenFileButtonHasASpokenNameAndAFortyEightDpTarget() {
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitRoot()
            compose.checkAccessibility()
            compose.onNodeWithText("Open file").assertIsDisplayed() // S-01 Home, first run
            val node = compose.onNodeWithText("Open file").fetchSemanticsNode()
            val density = app().resources.displayMetrics.density
            assertTrue("touch target is at least 48 dp", node.touchBoundsInRoot.height >= 48f * density - 1f)
            assertTrue(node.touchBoundsInRoot.width >= 48f * density - 1f)
        }
    }

    private companion object {
        const val MIN_DRAWN_PIXELS = 300
    }
}
