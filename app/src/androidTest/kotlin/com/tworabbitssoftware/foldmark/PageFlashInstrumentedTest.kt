// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.flow.toList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The page flash (the lead's item C): after an edit of one page the **other pages keep their pictures** and the **edited page keeps showing its old picture until its new one is ready**, so it
 * never falls back to its small blurry preview. Measured on the real screen: the sharpness of a band of text on the edited page, sampled from the edit until the new picture is there, and the number
 * of pictures the cache holds for the other page.
 */
@RunWith(AndroidJUnit4::class)
class PageFlashInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun shot(name: String) {
        val dir = File(context.getExternalFilesDir("evidence"), "page-flash").also { it.mkdirs() }
        java.io.FileOutputStream(File(dir, "$name.png")).use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The sharpness of the text band of page 0 from [fromFraction] to [toFraction] of its width: the sum of the brightness steps along each row (a blurred line has small steps). */
    private fun sharpness(fromFraction: Float, toFraction: Float): Double {
        val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
        val scale = node.size.width / 595f
        val shot = instrumentation.uiAutomation.takeScreenshot()
        val x0 = (node.positionOnScreen.x + node.size.width * fromFraction).toInt().coerceIn(0, shot.width - 2)
        val x1 = (node.positionOnScreen.x + node.size.width * toFraction).toInt().coerceIn(x0 + 1, shot.width - 1)
        // a wide band: the "1 change" line comes in above the pages after the edit and moves the text down by its height (about 85 points), so the band must hold the text before and after
        val y0 = (node.positionOnScreen.y + 20f * scale).toInt().coerceIn(0, shot.height - 2)
        val y1 = (node.positionOnScreen.y + 220f * scale).toInt().coerceIn(y0 + 1, shot.height - 1)
        var sum = 0.0
        for (y in y0 until y1) {
            var last = luminance(shot.getPixel(x0, y))
            for (x in x0 + 1..x1) {
                val l = luminance(shot.getPixel(x, y))
                sum += abs(l - last)
                last = l
            }
        }
        shot.recycle()
        return sum
    }

    private fun luminance(argb: Int): Int = ((argb shr 16 and 0xFF) * 3 + (argb shr 8 and 0xFF) * 6 + (argb and 0xFF)) / 10

    @Test fun anEditOfOnePageLeavesTheOtherPageAloneAndTheEditedPageNeverGoesBlurry() {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 3))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session: DocumentSession = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            waitFor("the pill") { compose.onAllNodesWithTag(NavigationTags.PILL).fetchSemanticsNodes().isNotEmpty() }
            val cache = app().viewerStates.peek(MAIN_WINDOW)!!.cache
            // the sharp pictures of page 0, and of page 1 where it shows below page 0 (on a phone; in the unfolded fold's wide window page 0 fills the screen and page 1 is not drawn)
            waitFor("sharp pictures of page 0", 30_000) { cache.tilesOf(0) > 0 }
            Thread.sleep(1_500)
            compose.waitForIdle()
            val before0 = cache.tilesOf(0)
            val before1 = cache.tilesOf(1)
            val sharpBefore = sharpness(0.40f, 0.70f)
            assertTrue("there is text to measure: $sharpBefore", sharpBefore > 1_000)
            // (the band is wide, so the text counts as long as it is inside; the measure is relative: the lowest sample after the edit against this one)
            shot("01-before")

            // an edit of page 0: a highlight on its first word
            val word = compose.blockingWithClock { session.search("Čačak").toList() }.flatMap { it.hits }.first { it.page == 0 }.quads.single()
            val range = com.tworabbitssoftware.foldmark.engine.api.TextRange(0, "Čačak", listOf(word))
            val revisionBefore = session.revision.value
            // the cache is read every millisecond from before the edit (the flash is over within the edit's own call: a reader that starts after it sees nothing)
            val fewest0 = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)
            val fewest1 = java.util.concurrent.atomic.AtomicInteger(Int.MAX_VALUE)
            val none0 = java.util.concurrent.atomic.AtomicInteger(0)
            val reads = java.util.concurrent.atomic.AtomicInteger(0)
            val polling = java.util.concurrent.atomic.AtomicBoolean(true)
            val poller = Thread {
                while (polling.get()) {
                    val t0 = cache.tilesOf(0)
                    fewest0.getAndUpdate { minOf(it, t0) }
                    if (t0 == 0) none0.incrementAndGet()
                    fewest1.getAndUpdate { minOf(it, cache.tilesOf(1)) }
                    reads.incrementAndGet()
                    Thread.sleep(1)
                }
            }.also { it.start() }
            compose.blockingWithClock { app().highlightTool.highlight(session, range) }

            // from the edit until the new picture is there (2.5 s): the text band a few times (a screenshot takes longer than the flash)
            val end = SystemClock.uptimeMillis() + 2_500
            var lowest = Double.MAX_VALUE
            var samples = 0
            while (SystemClock.uptimeMillis() < end) {
                lowest = minOf(lowest, sharpness(0.40f, 0.70f))
                samples++
                Thread.sleep(200)
            }
            polling.set(false)
            poller.join()
            val fewestOfPage0 = fewest0.get()
            val fewestOfPage1 = fewest1.get()
            val zeroMillisOfPage0 = none0.get()
            shot("02-after")
            val summary = "cache reads=${reads.get()}, screenshots=$samples\nsharpness of the text band before the edit: $sharpBefore, lowest after: $lowest (${(100 * lowest / sharpBefore).toInt()} % of before)\n" +
                "tiles of page 1 before: $before1, fewest after: $fewestOfPage1\ntiles of page 0 before: $before0, fewest after: $fewestOfPage0, now: ${cache.tilesOf(0)}, reads with none: $zeroMillisOfPage0\n"
            android.util.Log.i("FOLDMARK-FLASH", summary.replace("\n", " | "))
            File(context.getExternalFilesDir("evidence"), "page-flash").also { it.mkdirs() }.resolve("measure.txt").writeText(summary)
            assertTrue("read the cache the whole time: ${reads.get()}", reads.get() >= 200)
            if (before1 > 0) assertEquals("the other page kept every picture at every moment", before1, fewestOfPage1)
            assertTrue("the edited page always had a picture to show (fewest $fewestOfPage0, none in $zeroMillisOfPage0 reads)", fewestOfPage0 > 0)
            assertTrue("the edited page never went blurry: lowest $lowest of $sharpBefore", lowest >= 0.8 * sharpBefore)
            val pageRevisionNow = session.pageRevisions.value[0] ?: 0
            assertEquals("the page changed once", 1, pageRevisionNow)
            assertEquals("the edited page's old pictures went when the new ones came", 0, cache.tilesOlderThan(0, pageRevisionNow))
            assertEquals("the document's revision did not move", revisionBefore, session.revision.value)
        }
    }
}
