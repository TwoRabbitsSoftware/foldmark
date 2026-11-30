// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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

    /** The page as drawn, without the strip at the right edge where the page-turn buttons float (they fade in and out over the page and are not the page) and the rows below 1500 px (the page pill moves with the window: on the foldable the node is a little taller or shorter from one picture to the next). */
    private fun picture(): Bitmap = compose.onNodeWithTag(ViewerTags.page(0)).captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false).let { Bitmap.createBitmap(it, 0, 0, it.width * 85 / 100, minOf(it.height, 1500)) }

    private fun DocumentSession.countOfPage0() = pageRevisions.value[0] ?: 0

    @Test fun aTypedSignaturePlacedThroughThePlacerIsDrawn_andUndoAndRedoDrawItAgain() {
        compose.withOpenDocument(context, TestPdf.build(pages = 3)) { session ->
            val placer = SessionSignaturePlacer({ session }, ResourceTextWidth(app()))
            // the picture that stays: the viewer may draw a coarse picture first, so a picture counts when it is the same twice, 0.5 s apart
            fun settled(): Bitmap {
                var last = picture()
                var steady = last
                compose.waitFor("the page's picture to stop changing") {
                    Thread.sleep(500)
                    steady = picture()
                    val same = steady.sameAs(last)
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
            keep("1-blank", blank)
            val revision = session.revision.value
            val count = session.countOfPage0()

            val outcome = compose.blockingWithClock { placer.place(SignatureArt.Typed("Cacak Cuprija", TypeStyle.Caveat), SignTarget(null, page = 0)) }
            assertEquals(PlaceOutcome.Placed, outcome)
            assertEquals("the page's count moved by the session itself (the placer calls nothing else)", count + 1, session.countOfPage0())
            assertEquals("and the document's revision did not (it is one page)", revision, session.revision.value)
            compose.waitFor("the page's picture shows the signature") { !picture().sameAs(blank) }
            val placed = settled()
            keep("2-placed", placed)
            assertTrue("the signature is on the page", !placed.sameAs(blank))

            compose.blockingWithClock { session.undo() }
            assertEquals("undo moves the count", count + 2, session.countOfPage0())
            compose.waitFor("the page is drawn again without the signature") { !picture().sameAs(placed) }
            val undone = settled()
            keep("3-undone", undone)
            assertTrue("the page without the signature is the page as it was", undone.sameAs(blank))

            compose.blockingWithClock { session.redo() }
            assertEquals("redo moves the count", count + 3, session.countOfPage0())
            compose.waitFor("the signature is drawn again") { !picture().sameAs(blank) }
            assertTrue("the same signature as the first time", settled().sameAs(placed))
        }
    }
}
