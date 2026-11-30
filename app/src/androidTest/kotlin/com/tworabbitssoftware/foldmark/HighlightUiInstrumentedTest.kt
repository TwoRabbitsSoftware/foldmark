// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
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

/** WO-3: the highlight as a person does it: long press a word, tap Highlight; and the Android restart of the app is covered by scripts/device-tests. */
@RunWith(AndroidJUnit4::class)
class HighlightUiInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)


    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun awaitRoot() {
        compose.waitUntil(20_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
    }

    private fun waitFor(timeoutMillis: Long = 20_000, condition: () -> Boolean) = compose.waitUntil(timeoutMillis, condition)

    /** The yellow pixels of the page node as they are on the screen (a real screenshot, cropped to the node). */
    private fun yellowOnScreen(tag: String): Int {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return 0
        val left = node.positionOnScreen.x.toInt().coerceIn(0, shot.width - 1)
        val top = node.positionOnScreen.y.toInt().coerceIn(0, shot.height - 1)
        val width = node.size.width.coerceAtMost(shot.width - left)
        val height = node.size.height.coerceAtMost(shot.height - top)
        if (width <= 0 || height <= 0) return 0
        val crop = Bitmap.createBitmap(shot, left, top, width, height)
        val pixels = IntArray(crop.width * crop.height)
        crop.getPixels(pixels, 0, crop.width, 0, 0, crop.width, crop.height)
        return pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
    }

    /** A point on the word [word] of page 0 (a word low on the page: the top of the page lies under the status bar and title bar in the screenshots, because the window is edge to edge), in PDF points, found with MuPDF in this process. */
    private fun pointOn(word: String): Pair<Float, Float> {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "ui-test"))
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

    @Test fun aLongPressSelectsAWordTheHighlightButtonAppearsAndTappingItHighlightsAndJournalsIt() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            awaitRoot()
            waitFor { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor { session.knownPageSize(0) != null || runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            val size = compose.blockingWithClock { session.pageSize(0) }
            val (xPt, yPt) = pointOn("outline")
            val pageNode = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val xPx = xPt * pageNode.size.width / size.widthPt
            val yPx = yPt * pageNode.size.height / size.heightPt
            assertEquals("no highlight button before a word is selected", 0, compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().size)
            val yellowBefore = yellowOnScreen(ViewerTags.page(0))
            val placeBefore = session.place.value
            android.util.Log.i("FOLDMARK-WO3", "before: place=$placeBefore pageTop=${pageNode.positionInRoot}")
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(Offset(xPx, yPx)) }
            waitFor { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(HIGHLIGHT_ACTION).performClick()
            waitFor { session.edits.unsavedCount.value == 1 }
            android.util.Log.i("FOLDMARK-WO3", "after: place=${session.place.value} pageTop=${compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionInRoot}")
            assertEquals("the highlight is in the journal", 1, session.edits.unsavedCount.value)
            waitFor { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isEmpty() }
            waitFor(30_000) { yellowOnScreen(ViewerTags.page(0)) > yellowBefore + 60 }
            // a tap on the page after the selection is gone does nothing harmful
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { click(Offset(10f, 10f)) }
            assertTrue(compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun aLongPressOnWhiteSpaceSelectsNothingAndATapClearsASelection() {
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use {
            awaitRoot()
            waitFor { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(Offset(4f, 4f)) }
            Thread.sleep(1_000)
            assertEquals(0, compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().size)
            val size = compose.blockingWithClock { session.pageSize(0) }
            val (xPt, yPt) = pointOn("outline")
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val x = xPt * node.size.width / size.widthPt
            val y = yPt * node.size.height / size.heightPt
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(Offset(x, y)) }
            waitFor { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { click(Offset(4f, 4f)) }
            waitFor { compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().isEmpty() }
            assertEquals("nothing was highlighted", 0, session.edits.unsavedCount.value)
        }
    }
}
