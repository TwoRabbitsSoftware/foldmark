// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.tworabbitssoftware.foldmark.feature.viewer.CANCEL_AFTER_MILLIS
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningScreen
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** WO-7, Do step 5: the loading cards (opening, copying, a large file). */
@RunWith(AndroidJUnit4::class)
class LoadingCardsTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    // ---------------------------------------------------------------- spoken names (accessibility level 1) and the copy card's title

    /**
     * The card's TITLE is the polite live region (the frames' `status`), and nothing else on the card is: the size and the percentage change many times a second during
     * a copy, and TalkBack would read each change out (rq-8c597f1877ea NIT-1).
     */
    private fun assertStatus(cardTag: String, title: String) {
        val config = compose.onNodeWithText(title).fetchSemanticsNode().config
        val live = if (SemanticsProperties.LiveRegion in config) config[SemanticsProperties.LiveRegion] else null
        assertEquals("the title '$title' is a polite live region", LiveRegionMode.Polite, live)
        val liveNodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and hasAnyAncestor(hasTestTag(cardTag)), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("only the title is a live region on the card", 1, liveNodes.size)
    }

    /** The progress bar of the card has this spoken name (read from the bar's own node: the card merges it into its own). */
    private fun assertBarName(name: String) {
        compose.onNodeWithTag(OpeningTags.PROGRESS, useUnmergedTree = true).assertContentDescriptionEquals(name)
    }

    @Test fun theOpeningCardIsAStatusAndItsBarIsNamedLikeTheCard() {
        compose.setContent { FoldmarkTheme { OpeningScreen("Supplier contract.pdf", null, null, onCancel = {}) } }
        assertStatus(OpeningTags.OPENING_CARD, "Opening the file")
        assertBarName("Opening the file")
    }

    @Test fun theCopyCardNamesTheProviderWhenItIsKnown() {
        compose.setContent { FoldmarkTheme { OpeningScreen("Supplier contract.pdf", 2_202_009L, 6_081_741L, onCancel = {}, providerName = "Drive") } }
        compose.onNodeWithText("Copying from Drive").assertIsDisplayed()
        assertTrue("the old title is gone", compose.onAllNodesWithText("Copying to this phone").fetchSemanticsNodes().isEmpty())
        assertStatus(OpeningTags.OPENING_COPYING, "Copying from Drive")
        assertBarName("Copying from Drive")
    }

    @Test fun theCopyCardSaysCopyingToThisPhoneWhenTheProviderIsNotKnown() {
        for (unknown in listOf<String?>(null, "", "  ")) {
            compose.setContent { FoldmarkTheme { OpeningScreen("Supplier contract.pdf", 2_202_009L, 6_081_741L, onCancel = {}, providerName = unknown) } }
            compose.onNodeWithText("Copying to this phone").assertIsDisplayed()
            assertBarName("Copying to this phone")
            return // one setContent per test: the other values are the same branch (isNullOrBlank)
        }
    }

    @Test fun cancelIsOfferedOnlyAfterTwoSecondsOfOpening() {
        var cancelled = 0
        compose.mainClock.autoAdvance = false
        compose.setContent { FoldmarkTheme { OpeningScreen("Supplier contract.pdf", null, null, onCancel = { cancelled++ }) } }
        compose.onNodeWithText("Opening the file").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(CANCEL_AFTER_MILLIS - 100)
        assertFalse("not yet, at ${CANCEL_AFTER_MILLIS - 100} ms", present(OpeningTags.OPENING_CANCEL))
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertTrue("offered after 2 seconds", present(OpeningTags.OPENING_CANCEL))
        compose.onNodeWithTag(OpeningTags.OPENING_CANCEL).performClick()
        assertEquals(1, cancelled)
    }

    @Test fun whileACopyIsMadeTheCardShowsTheSizeProgress() {
        compose.setContent { FoldmarkTheme { OpeningScreen("Supplier contract.pdf", 2_202_009L, 6_081_741L, onCancel = {}) } }
        compose.onNodeWithTag(OpeningTags.OPENING_COPYING).assertIsDisplayed()
        compose.onNodeWithText("Copying to this phone").assertIsDisplayed()
        compose.onNodeWithText("36%").assertIsDisplayed()
        compose.onNodeWithText("2.1 of 5.8 MB. The file opens when the copy is done.").assertIsDisplayed()
        compose.checkAccessibility()
    }

    /** An engine with 1,240 pages whose first picture is held back until the test lets it go. */
    private class SlowLargeEngine : PdfEngine {
        val release = CompletableDeferred<Unit>()
        override val events: Flow<EngineEvent> = emptyFlow()
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(1), 1_240, wasRepaired = false, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
            release.await()
            return Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
    }

    @Test fun aLargeFileShowsItsCardUntilTheFirstPictureIsDrawn() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = SlowLargeEngine()
        val session = DocumentSession(DocumentId("large"), engine, scope)
        runBlocking { session.open(FdProvider { throw IOException("unused") }, null) }
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        compose.setContent { FoldmarkTheme { Box(Modifier.size(400.dp, 800.dp)) { ViewerScreen(session, viewer) } } }
        compose.waitUntil(15_000) { present(OpeningTags.OPENING_CARD) }
        compose.onNodeWithText("Loading 1,240 pages").assertIsDisplayed()
        assertStatus(OpeningTags.OPENING_CARD, "Loading 1,240 pages")
        assertBarName("Loading")
        compose.onNodeWithText("You can read the pages that are ready. Search starts when loading finishes.").assertIsDisplayed()
        engine.release.complete(Unit)
        compose.waitUntil(15_000) { !present(OpeningTags.OPENING_CARD) }
        scope.cancel()
    }
}
