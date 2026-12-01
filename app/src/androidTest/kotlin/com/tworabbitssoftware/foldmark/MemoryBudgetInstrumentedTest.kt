// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.BigPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * WO-9 M2f: the two memory budgets (technical-approach section 4; NFR-20, NFR-21, NFR-22, NFR-29) on the biggest files the team tests with: a **330 MB** file of big
 * pictures, and a **1,000-page** file. Each is opened in the real app and put through a fast scroll, jumps through the document and a deep zoom with real input, while the
 * memory of the app **and of the engine process** is sampled every 200 ms. The peaks are written to the evidence (`memory-*.txt`), and must stay within the budgets:
 * the picture cache within its 128 MB cap, the engine's native memory near the 100 MB budget, the two processes together far under Play's line (NFR-22), and no crash
 * (neither process was replaced and the document is still open). The app is then **sent Home** (a real background, M8 fix round): the system hides its window and sends `TRIM_MEMORY_UI_HIDDEN`, the picture cache is dropped, and the memory is read
 * again after 10 s.
 */
@RunWith(AndroidJUnit4::class)
class MemoryBudgetInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A big file takes a while to write and to copy: this guard is longer than the usual 5 minutes, and still ends a hung test with a stack. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(900)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 60 s, not after 15 minutes. 60 and not 20 because this class makes the main thread work on big files and bitmaps (tk-f42c2aa7c944). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 60_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

    /**
     * The lines of THIS phone (NIT-1 of rq-58bd39b4f4ab): Android 10 and the newer phone measure very differently, so each has its own (see [Lines]). **A real phone has its own too** (M8 fix round, tk-53a13d631bf7): a
     * real GPU and a real memory manager measure differently from an emulator, so the lines drawn from the emulators' worst values are not its lines. They are keyed by what the phone says it is ([android.os.Build.DEVICE]),
     * and a real phone that has no measured line of its own gets the design bound ([Lines.REAL_PHONE_DESIGN]).
     */
    private val memoryLines: Lines get() = when {
        !DeviceKind.isEmulator -> Lines.REAL_PHONES[android.os.Build.DEVICE] ?: Lines.REAL_PHONE_DESIGN
        android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.Q -> Lines.ANDROID_10
        else -> Lines.NEWER_PHONE
    }

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
    }

    @After fun tearDown() {
        try {
            env.end()
        } finally {
            resetApp(compose)
        }
    }

    // ---------------------------------------------------------------- the probe

    /** One reading of both processes, in KB (PSS) and bytes. */
    class Sample(
        val appPssKb: Int, val appNativeKb: Int, val appJavaKb: Int, val appGraphicsKb: Int,
        val enginePssKb: Int, val engineNativeKb: Int,
        val cacheBytes: Long, val appPid: Int, val enginePid: Int,
    ) {
        val totalPssKb: Int get() = appPssKb + enginePssKb
    }

    private class Probe(private val context: Context, private val state: () -> ViewerState?) {
        private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        private val running = AtomicBoolean(true)
        val samples = java.util.concurrent.CopyOnWriteArrayList<Sample>()
        private val thread = Thread {
            while (running.get()) {
                runCatching { samples += read() }
                Thread.sleep(200)
            }
        }.also { it.isDaemon = true }

        fun start() = thread.start()

        fun stop() {
            running.set(false)
            thread.join(2_000)
        }

        fun read(): Sample {
            val me = android.os.Process.myPid()
            val engine = am.runningAppProcesses?.firstOrNull { it.processName.endsWith(":engine") }?.pid ?: -1
            val pids = if (engine > 0) intArrayOf(me, engine) else intArrayOf(me)
            val info = am.getProcessMemoryInfo(pids)
            fun stat(i: Int, key: String) = info.getOrNull(i)?.memoryStats?.get(key)?.toIntOrNull() ?: 0
            return Sample(
                appPssKb = info[0].totalPss, appNativeKb = stat(0, "summary.native-heap"), appJavaKb = stat(0, "summary.java-heap"), appGraphicsKb = stat(0, "summary.graphics"),
                enginePssKb = if (engine > 0) info[1].totalPss else 0, engineNativeKb = if (engine > 0) stat(1, "summary.native-heap") else 0,
                cacheBytes = state()?.cache?.bytes ?: 0, appPid = me, enginePid = engine,
            )
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String, timeoutMillis: Long = 120_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} place=${app().sessions.peek(MAIN_WINDOW)?.place?.value}", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun boundsOf(node: SemanticsNodeInteraction): Rect {
        val n = node.fetchSemanticsNode()
        return Rect(
            n.positionOnScreen.x.roundToInt(), n.positionOnScreen.y.roundToInt(),
            (n.positionOnScreen.x + n.size.width).roundToInt(), (n.positionOnScreen.y + n.size.height).roundToInt(),
        )
    }

    private fun viewerState(): ViewerState? = app().viewerStates.peek(MAIN_WINDOW)

    private fun mb(kb: Int) = kb / 1024

    /** Writes the report of a run into the evidence folder the run script pulls, and returns it as text. */
    private fun report(name: String, fileBytes: Long, pages: Int, samples: List<Sample>, extra: List<String>): String {
        val peakTotal = samples.maxOf { it.totalPssKb }
        val text = buildString {
            appendLine("memory run: $name")
            appendLine("file: ${fileBytes / (1024 * 1024)} MB, $pages pages; ${samples.size} samples, one every 200 ms")
            appendLine("peak total PSS (app + engine): ${mb(peakTotal)} MB")
            appendLine("peak app PSS: ${mb(samples.maxOf { it.appPssKb })} MB (java heap ${mb(samples.maxOf { it.appJavaKb })} MB, native heap ${mb(samples.maxOf { it.appNativeKb })} MB, graphics ${mb(samples.maxOf { it.appGraphicsKb })} MB)")
            appendLine("peak engine PSS: ${mb(samples.maxOf { it.enginePssKb })} MB (native heap ${mb(samples.maxOf { it.engineNativeKb })} MB)")
            appendLine("peak picture cache: ${samples.maxOf { it.cacheBytes } / (1024 * 1024)} MB (cap ${viewerState()?.cache?.maxBytes?.div(1024 * 1024)} MB)")
            extra.forEach { appendLine(it) }
        }
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        File(dir, "memory-$name.txt").writeText(text)
        android.util.Log.i("MEMORY", text)
        return text
    }

    /**
     * Waits [millis] **with the Compose clock moving** (the screen's coroutines and its fling animation run only while the test lets the clock move: a plain sleep would
     * leave the pages where the finger put them and the tiles not asked for, and the memory measured would be that of a screen that does nothing).
     */
    private fun pause(millis: Long) {
        val end = System.currentTimeMillis() + millis
        do {
            compose.waitForIdle()
            Thread.sleep(40)
        } while (System.currentTimeMillis() < end)
    }

    private fun zoomInBy(times: Int) {
        repeat(times) {
            compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Equals) } }
            pause(300)
        }
    }

    /**
     * The whole run on one file: open, fast scroll, jumps, deep zoom with panning, back to fit width, then the trim. [pages] is what the file holds.
     * Returns the samples taken.
     */
    private fun run(name: String, pages: Int, images: Int, imageBytes: Int) {
        // On our emulators the system is first put in gesture navigation and portrait, so that every run measures the same screen. A real phone (a lab's, a low-end Samsung) is NOT changed:
        // it is measured as it is, which is what a person with that phone has (see docs/testing/device-cloud.md).
        if (DeviceKind.mayChange) {
            env.setNav(SystemBarsEnvironment.Nav.GESTURE)
            env.setLandscape(false)
        }
        val provider = DeviceProvider(context, "normal", ByteArray(0))
        // written straight into the provider's file, a piece at a time (no second copy of 330 MB on the emulator's disk, none in the heap)
        val size = BigPdf.write(provider.backingFile, pages, images, imageBytes)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        val probe = Probe(context) { viewerState() }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor("the first page", 300_000) { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            waitFor("the scrubber") { present(NavigationTags.SCRUBBER) }
            val enginePid = probe.read().enginePid
            val appPid = android.os.Process.myPid()
            probe.start()
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            // the left quarter of the window: the page pill is at the bottom centre and the scrubber on the end edge, and a swipe that starts on them is theirs
            val x = list.left + list.width() / 4
            val log = ArrayList<String>()

            // 1. a fast scroll: long quick flicks down and up
            var furthest = 0
            repeat(30) { i ->
                val down = i % 3 != 2
                val from = if (down) list.bottom - 150 else list.top + 250
                val to = if (down) list.top + 250 else list.bottom - 150
                env.shell("input swipe $x $from $x $to 90")
                pause(60)
                furthest = maxOf(furthest, session.place.value.page)
            }
            log += "fast scroll: 30 flicks; furthest page ${furthest + 1}, now on page ${session.place.value.page + 1}"
            assertTrue("the flicks moved through the document (furthest page ${furthest + 1})", furthest >= 8)

            // 2. jumps through the document (the scrubber), as a person dragging it would land: many pages apart
            val targets = (1..12).map { k -> ((k * 7919L) % pages).toInt() + 1 }
            for (page in targets) {
                compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(page.toFloat()) }
                pause(250)
            }
            log += "jumps: ${targets.size} pages apart, last ${session.place.value.page + 1}"

            // 3. a deep zoom: many steps in, then swipes in every direction at that zoom
            zoomInBy(8)
            val zoomed = session.place.value.zoom
            log += "deep zoom: ${"%.1f".format(java.util.Locale.US, zoomed)}x of fit width"
            assertTrue("the deep zoom was reached (zoom $zoomed)", zoomed >= 4f)
            repeat(16) { i ->
                val dx = if (i % 2 == 0) 400 else -400
                // around the middle of the window: a swipe that starts within about 30 dp of an edge is taken by the system's Back gesture (P8)
                val cx = list.centerX()
                env.shell("input swipe ${cx - dx / 2} ${(list.top + list.bottom) / 2} ${cx + dx / 2} ${(list.top + list.bottom) / 2 + (if (i % 4 < 2) 300 else -300)} 120")
                pause(150)
            }
            pause(1_500)

            // 4. back to fit width, and a last scroll
            compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Zero) } }
            pause(1_500)
            // nothing is drawn for a few seconds: the engine's own check (every second) shrinks MuPDF's store to 40 % of its 100 MB budget while it is above the budget
            pause(AT_REST_MILLIS)
            val atRest = probe.read()

            val peakBeforeTrim = probe.samples.maxOf { it.cacheBytes }
            val cache = viewerState()!!.cache
            val generationBefore = cache.generation
            val cacheBeforeTrim = cache.bytes

            // 5. a REAL background (the M8 fix round): the app is sent Home, so that the system hides its window. The call of `onTrimMemory` with the Activity still on the screen measured something else: on a real GPU the
            // shown window's buffers and HWUI's caches are counted in `graphics` (222 MB on a Pixel 9 in that state, 0 on the emulators). The system itself then sends TRIM_MEMORY_UI_HIDDEN to the app's process.
            // No Compose call is made from here on (the Activity is stopped: the Compose clock has nothing to move).
            env.shell("input keyevent KEYCODE_HOME")
            Thread.sleep(BACKGROUND_MILLIS)
            // the reading of the real background itself, before the test does anything to the app (on an emulator the system sent no trim level to the test's process in 10 s, so this is the app as it was left)
            val rightAfterHome = probe.read()
            var trimBy = "the system (the app was sent Home)"
            if (cache.generation == generationBefore) {
                // the system did not send the level within the wait on this phone: the test sends it itself, so that the rest is still measured, and says so in the report
                instrumentation.runOnMainSync { app().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) }
                Thread.sleep(1_500)
                trimBy = "the test (the system sent no UI_HIDDEN within ${BACKGROUND_MILLIS / 1000} s of Home)"
            }
            val afterTrim = probe.read()
            log += "background: the app was sent Home and measured after ${BACKGROUND_MILLIS / 1000} s; TRIM_MEMORY_UI_HIDDEN came from $trimBy"
            log += "trim: picture cache ${cacheBeforeTrim / (1024 * 1024)} MB -> ${afterTrim.cacheBytes / (1024 * 1024)} MB"
            log += "in the real background, right after the wait and before any trim by the test: native + graphics of both processes ${mb(rightAfterHome.appNativeKb + rightAfterHome.appGraphicsKb + rightAfterHome.engineNativeKb)} MB (app native ${mb(rightAfterHome.appNativeKb)} + graphics ${mb(rightAfterHome.appGraphicsKb)} + engine native ${mb(rightAfterHome.engineNativeKb)}), picture cache ${rightAfterHome.cacheBytes / (1024 * 1024)} MB"
            log += "in the real background, after the trim (the system's, or the test's when the system sent none): native + graphics of both processes ${mb(afterTrim.appNativeKb + afterTrim.appGraphicsKb + afterTrim.engineNativeKb)} MB (app native ${mb(afterTrim.appNativeKb)} + graphics ${mb(afterTrim.appGraphicsKb)} + engine native ${mb(afterTrim.engineNativeKb)})"
            // the system's own account of the two processes at that moment, for the record (`dumpsys meminfo`; the numbers asserted are the same two processes' summary read through ActivityManager)
            val meminfo = listOf(appPid, enginePid).filter { it > 0 }.joinToString("\n") { pid -> "---- dumpsys meminfo $pid\n" + env.shell("dumpsys meminfo $pid").lines().take(40).joinToString("\n") }
            // the dropped tiles give their pixels back after the retire delay; then, as the system does in the background, a collection
            Thread.sleep(com.tworabbitssoftware.foldmark.feature.viewer.PictureCache.RETIRE_DELAY_MILLIS + 1_500)
            val settled = probe.read()
            Runtime.getRuntime().gc()
            Thread.sleep(1_500)
            val collected = probe.read()
            // 5b. the engine process has no screen, and the system sends the "UI hidden" level to the app's process only (`am send-trim-memory` to the engine did not reach its
            // service in the measuring runs): so the app's own trim (step 5) also told the engine, which emptied MuPDF's store (MIN-3: the engine kept 130 to 181 MB there)
            Thread.sleep(3_000)
            val engineTrimmed = probe.read()
            probe.stop()
            val trimLog = env.shell("logcat -d -s EngineService:I").lines().filter { "MuPDF's store emptied" in it }
            log += "at rest (no drawing for ${AT_REST_MILLIS / 1000} s): engine native ${mb(atRest.engineNativeKb)} MB, engine ${mb(atRest.enginePssKb)} MB"
            log += "the engine's own log of the trim: ${trimLog.lastOrNull()?.substringAfter("EngineService:")?.trim() ?: "none"}"
            log += "engine native ${mb(collected.engineNativeKb)} MB -> ${mb(engineTrimmed.engineNativeKb)} MB after the trim, engine ${mb(collected.enginePssKb)} -> ${mb(engineTrimmed.enginePssKb)} MB"
            log += "in the background, both processes: native + graphics ${mb(engineTrimmed.appNativeKb + engineTrimmed.appGraphicsKb + engineTrimmed.engineNativeKb)} MB (app ${mb(engineTrimmed.appNativeKb + engineTrimmed.appGraphicsKb)} + engine ${mb(engineTrimmed.engineNativeKb)}), PSS ${mb(engineTrimmed.totalPssKb)} MB"
            log += "after the trim: app ${mb(afterTrim.appPssKb)} MB (native ${mb(afterTrim.appNativeKb)} MB), engine ${mb(afterTrim.enginePssKb)} MB"
            log += "after the retire delay: app ${mb(settled.appPssKb)} MB (native ${mb(settled.appNativeKb)} MB)"
            log += "after a collection: app ${mb(collected.appPssKb)} MB (native ${mb(collected.appNativeKb)} MB, graphics ${mb(collected.appGraphicsKb)} MB), engine ${mb(collected.enginePssKb)} MB"

            val samples = probe.samples.toList()
            val text = report(name, size, pages, samples, log + meminfo)

            // no crash: the same two processes, the document open
            assertTrue("the document is still open", session.state.value is SessionState.Open)
            assertTrue("the app process was not replaced", samples.all { it.appPid == appPid })
            val enginePids = samples.map { it.enginePid }.filter { it > 0 }.toSet()
            assertEquals("the engine process was not replaced (pids $enginePids, first $enginePid)\n$text", setOf(enginePid), enginePids)

            // the picture cache: within its cap, and dropped on the trim
            assertTrue("the picture cache stayed within its cap: peak $peakBeforeTrim of ${cache.maxBytes}", peakBeforeTrim <= cache.maxBytes + 8L * 1024 * 1024)
            assertTrue("the picture cache is capped at 128 MB", cache.maxBytes <= 128L * 1024 * 1024)
            assertTrue("TRIM_MEMORY_UI_HIDDEN dropped the picture cache (was $cacheBeforeTrim bytes)", cache.generation > generationBefore && afterTrim.cacheBytes < cacheBeforeTrim.coerceAtLeast(1) / 2 + 1)

            // MuPDF's native cache near its 100 MB budget: the engine process's native memory stays well under what an uncapped cache reaches (about 333 MB in the spike)
            val peakEngineNative = samples.maxOf { it.engineNativeKb }
            assertTrue("the engine's native memory stayed under ${memoryLines.enginePeakKb / 1024} MB (peak ${mb(peakEngineNative)} MB)\n$text", peakEngineNative <= memoryLines.enginePeakKb)
            // and the shrink itself (MIN-1): with nothing drawn for a few seconds MuPDF's store has been shrunk, so the engine's native memory is back near the budget
            assertTrue("at rest the engine's native memory is back under ${memoryLines.engineAtRestKb / 1024} MB (${mb(atRest.engineNativeKb)} MB)\n$text", atRest.engineNativeKb <= memoryLines.engineAtRestKb)
            // NFR-22: both processes together far under Play's line and the 160 to 250 MB heavy-use band (with room for the emulator's own overhead)
            val peakTotal = samples.maxOf { it.totalPssKb }
            assertTrue("the two processes together stayed under ${memoryLines.totalPeakKb / 1024} MB (peak ${mb(peakTotal)} MB)\n$text", peakTotal <= memoryLines.totalPeakKb)
            // in the background (after the trim): bitmap memory of the app under 200 MB, and with the engine's native memory counted too (MIN-3)
            assertTrue("after the trim the app's native and graphics memory is under 200 MB (${mb(collected.appNativeKb + collected.appGraphicsKb)} MB)\n$text", collected.appNativeKb + collected.appGraphicsKb <= 200 * 1024)
            // NFR-22: judged on the reading of the REAL background (the app sent Home, after the wait): native + graphics of the app under 200 MB; both processes together under this phone's line below
            assertTrue("in the real background the app's native and graphics memory is under 200 MB (${mb(afterTrim.appNativeKb + afterTrim.appGraphicsKb)} MB)\n$text", afterTrim.appNativeKb + afterTrim.appGraphicsKb <= 200 * 1024)
            val backgroundKb = engineTrimmed.appNativeKb + engineTrimmed.appGraphicsKb + engineTrimmed.engineNativeKb
            assertTrue("in the background both processes together (native + graphics) are under ${memoryLines.backgroundBothKb / 1024} MB (${mb(backgroundKb)} MB)\n$text", backgroundKb <= memoryLines.backgroundBothKb)
            assertTrue("the engine process was not replaced by the trim", engineTrimmed.enginePid == enginePid)
            assertTrue("the engine was told that the UI is hidden and emptied MuPDF's store (its own log: ${trimLog.lastOrNull()})\n$text", trimLog.isNotEmpty())
        }
    }

    companion object {
        /** How long nothing is drawn before the engine at rest is read (its shrink check runs every second). */
        const val AT_REST_MILLIS = 4_000L

        /** How long the app stays in the background before it is measured (the M8 fix round): the system has hidden the window, sent its trim level and let the caches go. */
        const val BACKGROUND_MILLIS = 10_000L
    }

    /**
     * The four lines of one kind of phone, in KB. **Each phone has its own** (WO-9 round 3, NIT-1 of rq-58bd39b4f4ab): the same run peaks at a total of 435 to 525 MB on the newer
     * phone and at about 125 MB on Android 10 (the emulator's memory class caps the picture cache at 32 MB there), so lines drawn from the newer phone alone could not catch a
     * doubling on Android 10. Each is the WORST measured value on that phone plus 40 to 50 %: the same file measures differently from run to run, and two lines set at only a third
     * over two samples failed on the third (rq-6ad33d9895b2 MIN-1, MIN-2); so they catch a regression and do not flake. A doubling fails every one of them on its own phone.
     *
     * - [enginePeakKb]: the engine's native memory at its peak. By design MuPDF's store budget (100 MB) plus the working set above it (the decoded page being drawn, and the second the
     *   engine's own check lets pass before it shrinks the store); an uncapped cache reached about 333 MB in the spike, which it must not.
     * - [engineAtRestKb]: the engine's native memory after 4 s with nothing drawn: the shrink has run, but the open document's own structures stay (a 1,000-page file keeps more than
     *   the 330 MB one).
     * - [totalPeakKb]: both processes together (PSS) at their peak (NFR-22).
     * - [backgroundBothKb]: in the background (after the trim), the app's native and graphics memory plus the engine's native memory, both counted (MIN-3). Told to empty its
     *   store, the engine's allocated native memory falls from about 100 MB to about 10 MB (its own log: 103,012 KB -> 8,823 KB).
     */
    class Lines(val enginePeakKb: Int, val engineAtRestKb: Int, val totalPeakKb: Int, val backgroundBothKb: Int) {
        companion object {
            /**
             * pdf-phone (the newer Android), eight measured runs (WO-9 round 2, 2026-11-18). Measured, the 330 MB file / the 1,000-page file: engine peak 227 to 242 / 185 to 204 MB;
             * at rest 99 to 108 / 153 to 204 MB; both processes at their peak 435 to 458 / 446 to 525 MB; in the background 19 / 52 to 61 MB.
             */
            val NEWER_PHONE = Lines(enginePeakKb = 350 * 1024, engineAtRestKb = 300 * 1024, totalPeakKb = 750 * 1024, backgroundBothKb = 100 * 1024)

            /**
             * pdf-phone-api29 (Android 10), three measured runs of both files (WO-9 round 3, 2026-11-19; the two files measured alike). Measured: the engine's native memory
             * 34 to 38 MB at its peak and at rest; both processes together 126, 170 and 175 MB at their peak; in the background 63 to 66 MB for both. The lines are the worst
             * plus 45 to 50 %: engine 55 MB, both at their peak 255 MB, in the background 100 MB. A doubling fails each of them (engine 76, peak 350, background 132 MB).
             */
            val ANDROID_10 = Lines(enginePeakKb = 55 * 1024, engineAtRestKb = 55 * 1024, totalPeakKb = 255 * 1024, backgroundBothKb = 100 * 1024)

            /**
             * **A real phone with no line of its own yet: the design bound** (the reviewer's NFR-29 reading, M8 fix round tk-53a13d631bf7). The lines above are "the emulator's worst + 40 to 50 %", and a real phone is not an
             * emulator: in Firebase Test Lab (main `aee978e6`) a Galaxy S9 (Android 10) had the engine's native memory at 69 MB at its peak against the 55 MB of [ANDROID_10], and both processes together at 254 against 255 MB.
             * So until a real phone has a measured worst of its own, the bounds are the design's:
             * - [enginePeakKb] 200 MB: MuPDF's store budget (100 MB) plus the working set above it (the page being drawn, and the second the engine's check lets pass before it shrinks the store). An uncapped cache reached about
             *   333 MB in the spike, which this line still catches;
             * - [engineAtRestKb] 200 MB: after the shrink the open document's own structures stay, as on the emulators (a 1,000-page file keeps more);
             * - [totalPeakKb] 750 MB: both processes at their peak, as the newer emulator (a real GPU counts its buffers in PSS): far under what a phone with 3 GB lets an app use;
             * - [backgroundBothKb] 200 MB: NFR-22, native + graphics of both processes in the background (the app sent Home), judged on the reading taken after [BACKGROUND_MILLIS].
             * A measured worst for a phone goes into [REAL_PHONES] under its `Build.DEVICE`, as the emulators' lines were.
             */
            val REAL_PHONE_DESIGN = Lines(enginePeakKb = 200 * 1024, engineAtRestKb = 200 * 1024, totalPeakKb = 750 * 1024, backgroundBothKb = 200 * 1024)

            /**
             * The real phones the team has measured, by `Build.DEVICE` (what Test Lab says: `starlte` is the Galaxy S9, `tokay` the Pixel 9). **Both were measured once only (Test Lab, main `aee978e6`), so they keep the design
             * bound** until a second measurement gives a worst value to draw a line from: the S9 had the engine at 69 MB at its peak and both processes at 254 MB; the Pixel 9 had `graphics` at 222 MB with the old "background"
             * (the trim level sent while the Activity was still shown), which is why the background is now a real one.
             */
            val REAL_PHONES: Map<String, Lines> = mapOf("starlte" to REAL_PHONE_DESIGN, "tokay" to REAL_PHONE_DESIGN)
        }
    }

    // ---------------------------------------------------------------- the plan's two fixtures

    /** 30 pictures of 11 MB (a file of about 330 MB), 60 pages that share them: MuPDF has to decode big images, which is what fills its own cache. */
    @Test fun aFileOf330MegabytesStaysWithinTheBudgetsUnderFastScrollAndDeepZoom() {
        run("330mb", pages = 60, images = 30, imageBytes = 11 * 1024 * 1024)
    }

    /** 1,000 pages sharing 40 pictures of 1 MB (about 40 MB): a long document for the page list, the scrubber and the caches. */
    @Test fun aFileOfAThousandPagesStaysWithinTheBudgetsUnderFastScrollAndDeepZoom() {
        run("1000pages", pages = 1_000, images = 40, imageBytes = 1024 * 1024)
    }
}
