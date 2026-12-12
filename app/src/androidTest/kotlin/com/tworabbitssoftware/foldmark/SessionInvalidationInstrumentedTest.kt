// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.sign.PlaceOutcome
import com.tworabbitssoftware.foldmark.feature.sign.ResourceTextWidth
import com.tworabbitssoftware.foldmark.feature.sign.SessionSignaturePlacer
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The bug of WO-22 that the page-flash review found, **in the real viewer**: a typed signature placed through the app's placer was saved and journaled but **not drawn** (the placer only called
 * `perform`, which told the viewer nothing). Now the session tells the viewer which page changed after every edit, so the page's count moves and its picture changes; Undo and Redo of the placed
 * signature draw the page again too. The pictures are the real page node of the real activity.
 */
@RunWith(AndroidJUnit4::class)
class SessionInvalidationInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    /**
     * A picture of the page node, without the strip at the right edge where the page-turn buttons float (they fade in and out over the page and are not the page), and [clear]: how many of its rows
     * from the top have nothing drawn over them, which is down to the top of the page pill (the pill, and the bottom inset under it, move with the window). It was a fixed 1,500 rows, drawn on the
     * emulators; on a Galaxy Z Fold8 those rows reached the pill, which rose 135 px between the first picture and the next, and a correct undo was called wrong (Test Lab, 2026-12-03, tk-468cb7458c18).
     */
    private class Shot(val bitmap: Bitmap, val clear: Int) {
        /** Only the rows above [line]: the page with nothing over it. */
        fun above(line: Int): Bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, minOf(line, bitmap.height))
    }

    private fun picture(): Shot {
        val node = compose.onNodeWithTag(ViewerTags.page(0))
        val page = node.fetchSemanticsNode().boundsInRoot
        val pill = compose.onAllNodesWithTag(NavigationTags.PILL).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
        val full = node.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        val clear = pill?.takeIf { it.top < page.bottom && it.bottom > page.top }?.let { (it.top - page.top).toInt() } ?: full.height
        return Shot(Bitmap.createBitmap(full, 0, 0, full.width * 85 / 100, full.height), clear.coerceIn(1, full.height))
    }

    /** The two pictures are the same page: the same in every row that neither has anything drawn over ([line] when given, else the lower of their two [Shot.clear]). */
    private fun same(a: Shot, b: Shot, line: Int = minOf(a.clear, b.clear)): Boolean = a.bitmap.width == b.bitmap.width && a.above(line).sameAs(b.above(line))

    private fun DocumentSession.countOfPage0() = pageRevisions.value[0] ?: 0

    @Test fun aTypedSignaturePlacedThroughThePlacerIsDrawn_andUndoAndRedoDrawItAgain() {
        compose.withOpenDocument(context, TestPdf.build(pages = 3)) { session ->
            val placer = SessionSignaturePlacer({ session }, ResourceTextWidth(app()))
            // the picture that stays: the viewer may draw a coarse picture first, so a picture counts when it is the same twice, 0.5 s apart
            fun settled(): Shot {
                var last = picture()
                var steady = last
                compose.waitFor("the page's picture to stop changing") {
                    Thread.sleep(500)
                    steady = picture()
                    val same = steady.clear == last.clear && same(steady, last)
                    last = steady
                    same
                }
                return steady
            }
            Thread.sleep(1_500) // the first picture of the page is drawn
            val blank = settled()
            fun keep(name: String, b: Bitmap) {
                val dir = java.io.File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
                java.io.File(dir, "session-invalidation-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
            keep("1-blank", blank.bitmap)
            val revision = session.revision.value
            val count = session.countOfPage0()

            val outcome = compose.blockingWithClock { placer.place(SignatureArt.Typed("Cacak Cuprija", TypeStyle.Caveat), SignTarget(null, page = 0)) }
            assertEquals(PlaceOutcome.Placed, outcome)
            assertEquals("the page's count moved by the session itself (the placer calls nothing else)", count + 1, session.countOfPage0())
            assertEquals("and the document's revision did not (it is one page)", revision, session.revision.value)
            compose.waitFor("the page's picture shows the signature") { !same(picture(), blank) }
            val placed = settled()
            keep("2-placed", placed.bitmap)
            assertTrue("the signature is on the page", !same(placed, blank))

            compose.blockingWithClock { session.undo() }
            assertEquals("undo moves the count", count + 2, session.countOfPage0())
            compose.waitFor("the page is drawn again without the signature") { !same(picture(), placed) }
            val undone = settled()
            keep("3-undone", undone.bitmap)
            // ONE line for the three pictures: the rows where the signature showed (the check below) are the rows where it must be gone, so a page that kept it cannot pass
            val line = minOf(blank.clear, placed.clear, undone.clear)
            // the three pictures have the same width, so a "differs" below is the page and never only the size (review rq-41f9684f7d62, NIT-2)
            assertEquals("the placed picture is as wide as the blank one", blank.bitmap.width, placed.bitmap.width)
            assertEquals("the undone picture is as wide as the blank one", blank.bitmap.width, undone.bitmap.width)
            assertTrue("the signature shows in the rows that are compared (above row $line)", !same(placed, blank, line))
            assertTrue("the page without the signature is the page as it was (rows above $line)", same(undone, blank, line))

            compose.blockingWithClock { session.redo() }
            assertEquals("redo moves the count", count + 3, session.countOfPage0())
            compose.waitFor("the signature is drawn again") { !same(picture(), blank) }
            assertTrue("the same signature as the first time", same(settled(), placed))
        }
    }
}
