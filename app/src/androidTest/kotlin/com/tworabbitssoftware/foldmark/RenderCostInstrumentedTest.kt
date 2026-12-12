// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.testing.fakeprovider.BigPdf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * **What a tile costs, and how high the engine's memory goes while the tiles are asked for** (the Fold6 finding, tk-3a1f4e584d61, fix A of tk-f1403dfc4d29). The engine keeps MuPDF's cache to its budget by looking at the
 * native heap **once a second** and, since fix A, **after every tile**; the first does not hold a fast phone to the budget (the peak follows the check interval), and the second could cost time (a picture the store
 * dropped has to be decoded again). So this class asks the engine for tiles **one after the other as fast as it answers**, the way a fast scroll and a deep zoom do, times each one, and samples the engine process's native
 * memory every 100 ms. It writes **the median, the 95th percentile and the longest of the times, and the engine's peak** to the evidence (`render-cost-*.txt`) and to the log (`RENDERCOST`).
 *
 * - **Phase "scroll"**: the pages of the file in turn (up to 240 steps: three rounds over a 60-page file, the first 240 pages of the long one), two tiles each at the page-list's scale (1.5).
 * - **Phase "zoom"**: eight pages, nine tiles each (a 3 x 3 block) at 6 times the scale, the block a screen shows at that zoom.
 * The two files are the memory test's: 330 MB (60 pages sharing 30 pictures of 11 MB) and 1,000 pages. Nothing is asserted about the times (they are what the phone does; a number is only worth something next to the same
 * number before a change, and the table of tk-f1403dfc4d29 is that); what is asserted is that every tile came back and that the engine process was not replaced.
 */
@RunWith(AndroidJUnit4::class)
class RenderCostInstrumentedTest {
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(900)

    private val engine get() = app().engine
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder get() = File(context.cacheDir, "render-cost")
    private val opened = mutableListOf<DocumentHandle>()

    @Before fun setUp() {
        resetApp()
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        runBlocking { opened.toList().forEach { runCatching { engine.close(it) } } }
        folder.deleteRecursively()
        resetApp()
    }

    /** Samples the engine process's native heap (PSS, KB) every 100 ms and keeps the peak and the process id. */
    private class EngineSampler(context: Context) {
        private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        private val running = AtomicBoolean(true)
        @Volatile var peakNativeKb = 0
        @Volatile var peakPssKb = 0
        val pids = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        private val thread = Thread {
            while (running.get()) {
                runCatching {
                    val pid = am.runningAppProcesses?.firstOrNull { it.processName.endsWith(":engine") }?.pid ?: -1
                    if (pid > 0) {
                        pids += pid
                        val info = am.getProcessMemoryInfo(intArrayOf(pid))[0]
                        peakPssKb = maxOf(peakPssKb, info.totalPss)
                        peakNativeKb = maxOf(peakNativeKb, info.memoryStats["summary.native-heap"]?.toIntOrNull() ?: 0)
                    }
                }
                Thread.sleep(100)
            }
        }.also { it.isDaemon = true }

        fun start() = thread.start()

        fun stop() {
            running.set(false)
            thread.join(2_000)
        }
    }

    private class Times(val label: String) {
        val millis = ArrayList<Double>()

        fun add(nanos: Long) { millis += nanos / 1_000_000.0 }

        /** The value at [percent] of the sorted times (nearest rank). */
        fun percentile(percent: Int): Double = millis.sorted().let { if (it.isEmpty()) 0.0 else it[((percent / 100.0) * it.size).toInt().coerceIn(1, it.size) - 1] }

        override fun toString(): String = String.format(java.util.Locale.US, "%s: %d tiles, median %.1f ms, p95 %.1f ms, longest %.1f ms, total %.1f s", label, millis.size, percentile(50), percentile(95), millis.maxOrNull() ?: 0.0, millis.sum() / 1000.0)
    }

    private fun measure(name: String, pages: Int, images: Int, imageBytes: Int) {
        val file = File(folder, "$name.pdf")
        BigPdf.write(file, pages, images, imageBytes)
        val handle = (runBlocking { engine.open(fileSource(file), null) } as OpenResult.Opened).also { opened += it.handle }.handle
        val sampler = EngineSampler(context)
        sampler.start()
        val scroll = Times("scroll")
        val zoom = Times("zoom")
        fun tile(times: Times, page: Int, scale: Float, left: Int, top: Int) {
            val started = System.nanoTime()
            val bitmap = runBlocking { engine.renderTile(handle, TileRequest(page, scale, left, top, 512, 512)) }
            times.add(System.nanoTime() - started)
            assertEquals(512, bitmap.width)
        }
        // the first request of a document is not a tile of the scroll (the engine opens its page tree and fonts): it is asked once, and not timed
        tile(Times("warm-up"), 0, 1.5f, 0, 0)
        for (step in 0 until minOf(pages * 3, 240)) { val page = step % pages; tile(scroll, page, 1.5f, 0, 0); tile(scroll, page, 1.5f, 512, 0) }
        for (k in 0 until 8) {
            val page = (10 + k * 7) % pages
            for (row in 3..5) for (col in 3..5) tile(zoom, page, 6f, col * 512, row * 512)
        }
        Thread.sleep(1_500) // the engine's own check once a second runs after the last tile too
        sampler.stop()
        val all = Times("all").also { it.millis += scroll.millis; it.millis += zoom.millis }
        val text = buildString {
            appendLine("render cost: $name ($pages pages, ${file.length() / (1024 * 1024)} MB)")
            appendLine(scroll)
            appendLine(zoom)
            appendLine(all)
            appendLine("engine process: peak native heap ${sampler.peakNativeKb / 1024} MB, peak PSS ${sampler.peakPssKb / 1024} MB (pids ${sampler.pids})")
        }
        File(File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }, "render-cost-$name.txt").writeText(text)
        Log.i("RENDERCOST", text)
        assertEquals("the engine process was not replaced (pids ${sampler.pids})", 1, sampler.pids.size)
        assertTrue("tiles were timed", all.millis.size >= 100)
    }

    @Test fun theTilesOfA330MegabyteFileCostThis() = measure("330mb", pages = 60, images = 30, imageBytes = 11 * 1024 * 1024)

    @Test fun theTilesOfAThousandPageFileCostThis() = measure("1000pages", pages = 1_000, images = 40, imageBytes = 1024 * 1024)
}
