// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-7 round 3 (the reviewer's MIN-1; spec 04, the reading-place rule): the reader's place is the point at the centre of the viewer, so anything above the viewer
 * that appears after the place was put back (the save status line, a bar laid out late) moves the pages by half of its height. The place is put back only when
 * the screen says what is above the viewer has settled, and the viewer's top and height have stopped moving.
 *
 * Here a header above the viewer appears late, and only then does the screen say it has settled. The place must still be the one that was saved.
 */
@RunWith(AndroidJUnit4::class)
class RestoreAfterLateSettleTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private class WhiteEngine : PdfEngine {
        /** The pages whose pictures were asked for: where the list was (a list at the top never asks for page 4). */
        val asked: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        override val events: Flow<EngineEvent> = emptyFlow()
        private var next = 1L
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), 6, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
            asked += request.page
            return Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
    }

    @Test fun aHeaderThatAppearsLateAboveTheViewerDoesNotMoveTheRestoredPlace() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = DocumentSession(DocumentId("late-settle"), WhiteEngine(), scope)
        runBlocking { session.open(FdProvider { throw java.io.IOException("unused") }, null) }
        val saved = Place(page = 2, centerX = 0.5f, centerY = 0.35f, zoom = 1f)
        session.updatePlace(saved) // what the place note says after the process died
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        var headerShown by mutableStateOf(false)
        var settled by mutableStateOf(false)
        compose.setContent {
            FoldmarkTheme {
                Column(Modifier.size(400.dp, 900.dp)) {
                    if (headerShown) Box(Modifier.fillMaxWidth().height(150.dp).testTag("late-header"))
                    Box(Modifier.weight(1f)) { ViewerScreen(session, viewer, aboveSettled = settled) }
                }
            }
        }
        // the viewer is on screen and waits: the screen has not said that what is above it has settled
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(800)
        compose.waitForIdle()
        // something above it appears late, shrinking the viewer from the top; only then does the screen say it has settled
        headerShown = true
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("late-header").fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(300)
        settled = true
        // the restore runs now; let it and the following of the place finish
        Thread.sleep(1_500)
        compose.waitForIdle()
        val now = session.place.value
        assertEquals("the saved page", saved.page, now.page)
        assertTrue("the saved point on the page: ${saved.centerY} against ${now.centerY}", kotlin.math.abs(now.centerY - saved.centerY) < 0.02f)
        scope.cancel()
    }

    /**
     * Follow-up of the same round (the reviewer's NIT-1, the architect's LOW-1): the wait for the layout to settle has a cap. A header above the pages that changes
     * size on every frame, for ever, never lets the layout settle; after the cap (60 frames, about a second) the place is put back anyway, with the layout as it is.
     */
    @Test fun aHeaderThatNeverStopsChangingSizeDoesNotKeepTheReaderAwayFromTheirPlace() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = WhiteEngine()
        val session = DocumentSession(DocumentId("never-settles"), engine, scope)
        runBlocking { session.open(FdProvider { throw java.io.IOException("unused") }, null) }
        val saved = Place(page = 3, centerX = 0.5f, centerY = 0.4f, zoom = 1f)
        session.updatePlace(saved)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        // The frames are driven by the test, one by one: a header that changes on every frame for ever would never let Compose be idle.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FoldmarkTheme {
                var tick by remember { mutableIntStateOf(0) }
                // one frame after the other, for ever: the header is 150 dp high, then 152 dp, then 150 again
                LaunchedEffect(Unit) { while (true) { withFrameNanos { }; tick++ } }
                Column(Modifier.size(400.dp, 900.dp)) {
                    Box(Modifier.fillMaxWidth().height((150 + tick % 2 * 2).dp))
                    Box(Modifier.weight(1f)) { ViewerScreen(session, viewer, aboveSettled = true) }
                }
            }
        }
        // the page of the saved place is asked for: the place was put back although the layout never settled (a list left at the top asks for the first pages only)
        val end = System.currentTimeMillis() + 20_000
        var frames = 0
        while (3 !in engine.asked && System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            frames++
            Thread.sleep(5) // the engine and the session answer on other threads
        }
        assertTrue("the place was not put back although the layout never settled: after $frames frames the pages asked for are ${engine.asked.sorted()} (page numbers from 0)", 3 in engine.asked)
        scope.cancel()
    }
}
