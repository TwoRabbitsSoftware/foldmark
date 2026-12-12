// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * WO-4 round 2, MIN-1: the window changes shape under the viewer (a fold, a rotation) and a zoom that was allowed in the wide window (Fit page) is below the
 * narrow window's lowest zoom. The window is a box that changes size, so the test does not depend on the Activity being recreated.
 */
@RunWith(AndroidJUnit4::class)
class ViewerWindowChangeTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private class WhiteEngine(private val pages: Int = 3) : PdfEngine {
        override val events: Flow<EngineEvent> = emptyFlow()
        private var next = 1L

        /** The next question for the size of this page fails, once. */
        @Volatile var failTheSizeOf = -1

        /** Questions that failed. */
        @Volatile var failures = 0

        /** While set, every question for this page's size waits until the test answers it ([held], oldest first); the wait cannot be cancelled, as a call that is inside the engine already. */
        @Volatile var holdTheSizeOf = -1
        val held = java.util.concurrent.CopyOnWriteArrayList<CompletableDeferred<Unit>>()

        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), pages, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int): PageSize {
            if (page == holdTheSizeOf) {
                val answer = CompletableDeferred<Unit>()
                held += answer
                withContext(NonCancellable) { answer.await() }
            }
            if (page == failTheSizeOf) {
                failTheSizeOf = -1
                failures++
                throw IOException("the engine could not say how big the page is")
            }
            return PageSize(595f, 842f)
        }
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap =
            Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
    }

    /** What a test of the 30 pages works with: the document, the viewer's state, the stand-in engine, the box the viewer stands in, and whether the viewer is on the screen at all. */
    private class Viewing(val session: DocumentSession, val viewer: ViewerState, val engine: WhiteEngine) {
        var window by mutableStateOf(DpSize(400.dp, 700.dp))
        var shown by mutableStateOf(true)
    }

    /** A document of 30 white pages in a box that can be narrowed or taken away, once the first page is up. */
    private fun withThirtyPages(block: (Viewing) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = WhiteEngine(pages = 30)
        val session = DocumentSession(DocumentId("jump-during-restore"), engine, scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val on = Viewing(session, ViewerState(PictureCache(64L * 1024 * 1024)), engine)
        compose.setContent { FoldmarkTheme { if (on.shown) Box(Modifier.size(on.window)) { ViewerScreen(on.session, on.viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        try {
            block(on)
        } finally {
            compose.mainClock.autoAdvance = true
            scope.cancel()
        }
    }

    /** The same with the clock stopped: the test then moves the screen one frame at a time. */
    private fun withThirtyPagesFrameByFrame(block: (Viewing) -> Unit) = withThirtyPages {
        compose.mainClock.autoAdvance = false
        block(it)
    }

    private fun Viewing.narrow() = compose.runOnUiThread { window = DpSize(300.dp, 700.dp) }

    private fun Viewing.onTheScreen(there: Boolean) = compose.runOnUiThread { shown = there }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(20)
    }

    /** What the search does for a match: the middle of [page] to the middle of the window. */
    private fun jumpTo(viewer: ViewerState, session: DocumentSession, page: Int) = runBlocking { viewer.centerOn(session, page, 100f, 300f, 200f, 320f) }

    private fun assertTheReaderIsOn(session: DocumentSession, page: Int, why: String) {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        val shown = compose.onAllNodesWithTag(ViewerTags.page(page)).fetchSemanticsNodes().isNotEmpty()
        assertTrue("$why: the reader is on page ${session.place.value.page + 1}, not ${page + 1} (page ${page + 1} on the screen: $shown)", shown && session.place.value.page == page)
    }

    /**
     * tk-700f94efd195: on a wide window the list of results comes beside the page at the moment of the first match, and the jump arrived while the viewer was putting the reader's place back after that change of
     * width. It was thrown away: "1 of 23", "Back to page 1", and the page did not move. Here the window is narrowed, two frames later (the place is being put back: that takes at least eight) the jump is asked.
     */
    @Test fun aJumpAskedWhileThePlaceIsBeingPutBackRunsOnceItIsBack() = withThirtyPagesFrameByFrame { on ->
        on.narrow()
        frames(2)
        jumpTo(on.viewer, on.session, 12)
        frames(2)
        assertTheReaderIsOn(on.session, 12, "a jump asked during the restore")
    }

    @Test fun ofTheJumpsAskedWhileThePlaceIsBeingPutBackOnlyTheNewestRuns() = withThirtyPagesFrameByFrame { on ->
        on.narrow()
        frames(2)
        jumpTo(on.viewer, on.session, 12)
        frames(1)
        jumpTo(on.viewer, on.session, 20)
        frames(1)
        assertTheReaderIsOn(on.session, 20, "the newest of two jumps asked during the restore")
    }

    /** And the other order: the window changes just after a jump was asked. The restore that follows must not take the reader back to where they were before the jump. */
    @Test fun aRestoreThatStartsRightAfterAJumpDoesNotTakeTheReaderBack() = withThirtyPagesFrameByFrame { on ->
        jumpTo(on.viewer, on.session, 12)
        frames(1)
        on.narrow()
        frames(2)
        assertTheReaderIsOn(on.session, 12, "a restore right after a jump")
    }

    /** The page list can leave while a jump is still waiting (a fold, Settings opened): the jump is not done with, and runs when the list is back. */
    @Test fun aJumpCutOffWhileItWaitsRunsWhenThePageListComesBack() = withThirtyPagesFrameByFrame { on ->
        on.narrow()
        frames(2)
        jumpTo(on.viewer, on.session, 12)
        frames(1)
        on.onTheScreen(false)
        frames(3)
        on.onTheScreen(true)
        frames(2)
        assertTheReaderIsOn(on.session, 12, "a jump that was waiting when the page list left")
    }

    /**
     * tk-f740e152811b: a jump that FAILS is done with. Kept as still to do, it ran at the next time the page list came up (a turn, a fold, back from Settings) and took the reader to a page asked for long before.
     * The failure here: the reader goes to page 11 and then to page 26; the file is opened again under the viewer, as after a save (the pages' sizes are forgotten); the reader asks for "Back to page 11", and the
     * engine cannot say how big that page is, once.
     */
    @Test fun aJumpThatFailedIsNotMadeLaterWhenThePageListComesBack() = withThirtyPages { on ->
        for (page in listOf(10, 25)) {
            jumpTo(on.viewer, on.session, page)
            compose.waitUntil(15_000) { on.session.place.value.page == page }
            compose.waitForIdle()
        }
        runBlocking { on.session.swapBase(FdProvider { throw IOException("unused") }) }
        compose.runOnUiThread { on.session.pagesChanged() }
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        assertTrue("page 11's size was forgotten when the file was opened again", on.session.knownPageSize(10) == null)
        on.engine.failTheSizeOf = 10
        assertTrue("there is a step back to take", compose.runOnUiThread { on.viewer.mouseBackPressed() })
        compose.waitUntil(15_000) { on.engine.failures == 1 }
        assertTheReaderIsOn(on.session, 25, "the step back failed, so the reader stays")
        on.onTheScreen(false)
        compose.waitForIdle()
        on.onTheScreen(true)
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.page(25)).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithTag(ViewerTags.page(10)).fetchSemanticsNodes().isNotEmpty() }
        assertTheReaderIsOn(on.session, 25, "the failed step back is not made when the page list comes back")
    }

    /**
     * rq-3738206ca1b1 (NIT-1): a restore cut off while it waits for the engine (the window changes again) must not count as done. It caught the cancellation as "the document was closed" and went on to say the place
     * was back, while the restore that took its place was still waiting: a jump asked then ran in the middle of that restore, which scrolled it away.
     */
    @Test fun aRestoreCutOffWhileItWaitsForTheEngineDoesNotCountAsDone() = withThirtyPages { on ->
        jumpTo(on.viewer, on.session, 20)
        compose.waitUntil(15_000) { on.session.place.value.page == 20 }
        compose.waitForIdle()
        // the file is opened again, as after a save (the pages' sizes are forgotten), and from now the engine holds its answers about the reader's page
        on.engine.holdTheSizeOf = 20
        runBlocking { on.session.swapBase(FdProvider { throw IOException("unused") }) }
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { on.session.pagesChanged() }
        frames(3)
        val before = on.engine.held.size
        on.narrow() // the first restore: eight still frames, then it asks the engine
        frames(15)
        val askedByTheFirst = on.engine.held.drop(before)
        assertTrue("the first restore is waiting for the engine", askedByTheFirst.isNotEmpty())
        val soFar = on.engine.held.size
        compose.runOnUiThread { on.window = DpSize(350.dp, 700.dp) } // the second restore starts and cuts the first off
        frames(15)
        assertTrue("the second restore is waiting for the engine", on.engine.held.size > soFar)
        compose.runOnUiThread { askedByTheFirst.forEach { it.complete(Unit) } } // the engine answers the first, which is cut off by now
        frames(2)
        jumpTo(on.viewer, on.session, 5)
        frames(3)
        on.engine.holdTheSizeOf = -1
        compose.runOnUiThread { on.engine.held.forEach { it.complete(Unit) } }
        frames(3)
        assertTheReaderIsOn(on.session, 5, "a jump asked while the second restore was still waiting")
    }

    @Test fun aZoomBelowTheNarrowWindowsLowestZoomIsRaisedToItAfterTheWindowChangesShape() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = DocumentSession(DocumentId("window-change"), WhiteEngine(), scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        var window by mutableStateOf(DpSize(800.dp, 400.dp)) // landscape
        compose.setContent { FoldmarkTheme { Box(Modifier.size(window)) { ViewerScreen(session, viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(MenuTags.ZOOM_FIT).performClick() // Fit width -> Fit page: below 1 in a window wider than the page is tall
        compose.waitUntil(15_000) { session.place.value.zoom < 0.9f }
        val low = session.place.value.zoom
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(MenuTags.MENU).fetchSemanticsNodes().isEmpty() }

        window = DpSize(400.dp, 800.dp) // portrait: Fit page is above 1 here, so the lowest zoom is 1
        compose.waitUntil(15_000) { session.place.value.zoom >= 0.995f }
        compose.waitForIdle()
        assertTrue("the zoom is at least 1 in the narrow window (it was $low in the wide one): ${session.place.value.zoom}", session.place.value.zoom >= 0.995f)

        compose.onNodeWithTag(ViewerTags.LIST).performTouchInput {
            val c = Offset(width / 2f, height / 2f)
            pinch(c - Offset(300f, 0f), c - Offset(240f, 0f), c + Offset(300f, 0f), c + Offset(240f, 0f), durationMillis = 400) // a small pinch in
        }
        compose.waitForIdle()
        Thread.sleep(800)
        val after = session.place.value.zoom
        assertTrue("a small pinch in stays near fit width: $after", after in 0.995f..1.1f)
        scope.cancel()
    }
}
