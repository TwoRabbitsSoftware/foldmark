// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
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
import java.io.IOException

/** WO-7, Do step 4: a page that fails shows its own placeholder with Try again; the other pages keep working and Try again draws the page. */
@RunWith(AndroidJUnit4::class)
class PageFailedTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** An engine whose page [brokenPage] cannot be drawn while [broken] is true. */
    private class SometimesBrokenEngine(private val brokenPage: Int, private val pages: Int = 3, private val everyPageBroken: Boolean = false) : PdfEngine {
        @Volatile var broken = true
        val asked = java.util.concurrent.ConcurrentHashMap<Int, Int>()
        override val events: Flow<EngineEvent> = emptyFlow()
        private var next = 1L
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(next++), pages, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
            asked.merge(request.page, 1, Int::plus)
            if ((request.page == brokenPage || everyPageBroken) && broken) throw IOException("Page $brokenPage could not be drawn")
            return Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
    }

    /** NIT-2: the card of a large file that is still loading goes away when the first page fails (that counts as the first picture) and does not come back. */
    @Test fun theLargeFileCardGoesAwayWhenPagesFailAndStaysAway() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = SometimesBrokenEngine(brokenPage = 0, pages = 600, everyPageBroken = true) // no tile is ever cached
        val session = DocumentSession(DocumentId("large-failed"), engine, scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { Box(Modifier.size(400.dp, 900.dp)) { ViewerScreen(session, viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.pageFailed(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(OpeningTags.OPENING_CARD).fetchSemanticsNodes().isEmpty() }
        Thread.sleep(1_000)
        assertTrue("the card is still gone a second later", compose.onAllNodesWithTag(OpeningTags.OPENING_CARD).fetchSemanticsNodes().isEmpty())
        assertTrue("the first picture is counted as done", viewer.firstPictureDone)
        scope.cancel()
    }

    /** F-98, cycle 66: a document of one page has no "other pages": its placeholder says only that the page is damaged. */
    @Test fun aOnePageDocumentWhosePageCannotBeDrawnSaysOnlyThatThePageIsDamaged() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = SometimesBrokenEngine(brokenPage = 0, pages = 1)
        val session = DocumentSession(DocumentId("one-page-failed"), engine, scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { Box(Modifier.size(400.dp, 900.dp)) { ViewerScreen(session, viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.pageFailed(0)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("This page is damaged. Nothing in the file was changed.").assertIsDisplayed()
        assertEquals("and no word of other pages", 0, compose.onAllNodesWithText("The other pages are fine", substring = true).fetchSemanticsNodes().size)
        compose.checkAccessibility()
        scope.cancel()
    }

    @Test fun aFailedPageShowsItsPlaceholderTheOthersWorkAndTryAgainDrawsIt() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = SometimesBrokenEngine(brokenPage = 1)
        val session = DocumentSession(DocumentId("page-failed"), engine, scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { Box(Modifier.size(400.dp, 900.dp)) { ViewerScreen(session, viewer) } } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.pageFailed(1)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(1) // the placeholder is in the middle of its page, which is mostly below the window
        compose.onNodeWithTag(ViewerTags.pageFailed(1)).assertIsDisplayed()
        compose.onNodeWithTag(ViewerTags.tryAgain(1)).assertIsDisplayed()
        assertTrue("page 1 (the first) has no placeholder", compose.onAllNodesWithTag(ViewerTags.pageFailed(0)).fetchSemanticsNodes().isEmpty())
        assertTrue("and was drawn: its tiles were asked for and are in the cache", (engine.asked[0] ?: 0) > 0)
        compose.checkAccessibility()

        engine.broken = false
        val before = engine.asked[1] ?: 0
        compose.onNodeWithTag(ViewerTags.tryAgain(1)).performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(ViewerTags.pageFailed(1)).fetchSemanticsNodes().isEmpty() }
        assertTrue("the page was asked for again", (engine.asked[1] ?: 0) > before)
        assertEquals("the placeholder is gone and the page is drawn", 0, compose.onAllNodesWithTag(ViewerTags.pageFailed(1)).fetchSemanticsNodes().size)
        scope.cancel()
    }
}
