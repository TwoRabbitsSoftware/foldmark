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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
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

    private class WhiteEngine : PdfEngine {
        override val events: Flow<EngineEvent> = emptyFlow()
        private var next = 1L
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), 3, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap =
            Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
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
