// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The "Reloading document" message, held steady so it can be read: an engine whose reopen waits at a gate.
 * (The real kill test is in [ViewerInstrumentedTest].)
 */
@RunWith(AndroidJUnit4::class)
class ReloadingBannerTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private class GatedEngine : PdfEngine {
        private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 8)
        override val events: Flow<EngineEvent> = _events
        @Volatile var gate: CompletableDeferred<Unit>? = null
        private var epoch = 0L

        fun kill() {
            gate = CompletableDeferred()
            _events.tryEmit(EngineEvent.Died(epoch))
        }

        override suspend fun open(source: FdProvider, password: String?): OpenResult {
            gate?.await()
            epoch++
            return OpenResult.Opened(DocumentHandle(epoch), 3, wasRepaired = false, epoch = epoch)
        }

        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)

        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
            val bitmap = Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xFFFFFFFF.toInt())
            Canvas(bitmap).drawLine(0f, 0f, request.width.toFloat(), request.height.toFloat(), Paint().apply { strokeWidth = 6f })
            return bitmap
        }

        override suspend fun close(handle: DocumentHandle) = Unit

        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: java.io.File): com.tworabbitssoftware.foldmark.engine.api.WriteResult =
            throw com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet("writeNewVersion: WO-3")

        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): com.tworabbitssoftware.foldmark.engine.api.TextRange? =
            throw com.tworabbitssoftware.foldmark.engine.api.NotImplementedYet("wordAt: WO-3")

        override fun shutdown() = Unit
    }

    @Test fun theMessageIsShownWhileTheEngineRestartsThePagesStayAndItGoesAway() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = GatedEngine()
        val session = DocumentSession(DocumentId("banner"), engine, scope)
        runBlocking { session.open(FdProvider { throw java.io.IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { ViewerScreen(session, viewer) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Reloading document").assertDoesNotExistCompat()

        engine.kill()
        compose.waitUntil(10_000) { session.state.value is SessionState.Reloading }
        compose.onNodeWithText("Reloading document").assertIsDisplayed()
        // Accessibility Test Framework checks on the screen that shows the message
        compose.checkAccessibility()
        // read out when it appears, without taking the focus
        compose.onNodeWithText("Reloading document").assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        // the pages are still there while the document reloads
        assertTrue(compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty())

        engine.gate!!.complete(Unit)
        compose.waitUntil(10_000) { session.state.value is SessionState.Open }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Reloading document").fetchSemanticsNodes().isEmpty() }
        assertEquals(SessionState.Open(3), session.state.value)
        scope.cancel()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExistCompat() =
        assertTrue(fetchSemanticsNodesOrEmpty().isEmpty())

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.fetchSemanticsNodesOrEmpty() =
        try { listOf(fetchSemanticsNode()) } catch (_: AssertionError) { emptyList() }
}
