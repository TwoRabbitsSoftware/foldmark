// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.PageTextTree
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.DensePdf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-9, the lead's item 5 of WO-6 round 2: the page text reply crosses the binder like the outline, so it has a **byte** budget too ([PageTextTree.MAX_REPLY_BYTES], 128 KB, kept by
 * the engine and again by the receiving side) and a reply that is too large from a live engine is no death. **WO-9 round 3 (rq-58bd39b4f4ab):** the budget was 384 KB and failed in the
 * binder on Android 10 (the buffer of about 1 MB is shared by every reply in flight), so it is 128 KB, and a reply that fails is asked for once more with half of it.
 *
 * What the real caps leave: the letter cap (120,000) and the word cap (20,000) alone keep a reply near 0.9 MB, just under the binder's limit, so on its own the byte budget is what
 * brings it to 128 KB (the first test; its mutant removes the budget in both places). The guard (a reply that is too large from a live engine) cannot be reached with the real caps:
 * the second test lifts nothing and must pass; its mutants lift the caps and the budget so a page really overflows the binder, and then the guard is the only thing standing
 * between the page and an engine restart.
 */
@RunWith(AndroidJUnit4::class)
class PageTextBudgetInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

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

    private fun enginePid(): Int =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.firstOrNull { it.processName.endsWith(":engine") }?.pid ?: -1

    /**
     * The engine process once it has stopped changing: the engine starts a moment after the document is open (and on the first run after an install the first process can be replaced
     * while the app settles), so the id is noted only when it was the same twice, 1.5 s apart. A restart **during** the call under test still fails the test.
     */
    private fun stableEnginePid(): Int {
        var last = enginePid()
        repeat(8) {
            Thread.sleep(1_500)
            val now = enginePid()
            if (now == last && now != -1) return now
            last = now
        }
        return last
    }

    /** The engine's and the app's own recent log lines about page text, for a failure message (what stopped the read, or whether a reply was too large). */
    private fun recentLog(): String =
        env.shell("logcat -d -t 800").lines().filter { "EngineService" in it || "too large" in it || "MuPdfEngine" in it }.takeLast(12).joinToString("\n")

    private fun engines(): String =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.filter { it.processName.endsWith(":engine") }.joinToString { "${it.processName}=${it.pid}" }

    @Test fun aPageOf20000WordsIsCutAtItsByteBudgetAndTheEngineIsNotRestarted() {
        val provider = DeviceProvider(context, "normal", DensePdf.build(words = 20_000, letters = 12))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            val pid = stableEnginePid()
            val text = compose.blockingWithClock { session.pageText(0) }
            val words = text.blocks.sumOf { b -> b.lines.sumOf { it.words.size } }
            val bytes = text.blocks.sumOf { b -> b.lines.sumOf { l -> l.words.sumOf { PageTextTree.bytesOf(it.text.length) } } }
            assertTrue("the page says it was cut short", text.truncated)
            assertTrue("a good part of it is there ($words words), not none\n${recentLog()}", words in MIN_WORDS_OF_A_DENSE_PAGE..PageTextTree.MAX_WORDS)
            assertTrue("within the byte budget ($bytes)", bytes <= PageTextTree.MAX_REPLY_BYTES)
            assertEquals("the same engine process answered: it was not restarted (engines now: ${engines()})", pid, enginePid())
            assertTrue("the document is still open", session.state.value is SessionState.Open)
            // and again: the same answer
            assertEquals(words, compose.blockingWithClock { session.pageText(0) }.blocks.sumOf { b -> b.lines.sumOf { it.words.size } })
            assertEquals(pid, enginePid())
        }
    }

    /**
     * A page that would be about 1.9 MB in a parcel if nothing cut it (40,000 words of 8 letters). Whatever cuts it, the call **answers, says it was cut short, and the live engine is
     * not restarted**. Passes with the real code because of the budget; the mutation proof lifts the caps and the budget and shows that the guard alone still passes it, and that
     * without the guard it fails with an engine death.
     */
    @Test fun aPageThatWouldOverflowTheBinderNeverEndsInAnEngineDeathWhileTheEngineIsAlive() {
        val provider = DeviceProvider(context, "normal", DensePdf.build(words = 40_000, letters = 8, perLine = 100))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            val pid = stableEnginePid()
            val text = compose.blockingWithClock { session.pageText(0) }
            assertTrue("it answered, and says it was cut short", text.truncated)
            assertEquals("the engine process is the same one (engines now: ${engines()})", pid, enginePid())
            assertTrue("the document was not reloaded", session.state.value is SessionState.Open)
        }
    }

    /**
     * WO-9 round 2, MAJ-2 (rq-6ad33d9895b2): **a page at the caps** (the reviewer's: 20,000 words of 9 plain letters in 4,000 lines, 196,000 letters, every old cap held) took 13 to
     * 23 s to read, passed the 10 s deadline, got the engine killed and the document reloaded twice, with the "Reloading document" banner, again every time the page came back. Now
     * the engine reads one letter at a time and stops after about a second: the call answers (text, cut short) well within the deadline, **no reload is counted, the state is never
     * Reloading** (so no banner), the engine process is the same one, and the page stays on screen the same.
     */
    @Test fun aPageAtTheCapsIsReadWithinTheDeadlineAndNothingIsReloaded() {
        val provider = DeviceProvider(context, "normal", DensePdf.build(words = 20_000, letters = 9, fontPt = 0.15f, perLine = 5))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            val pid = stableEnginePid()
            val reloadsBefore = session.reloads.value
            var reloading = false
            // the page is on screen and its text is being read by the viewer; keep looking at it for 12 s, longer than the old 10 s deadline
            val until = System.currentTimeMillis() + 12_000
            compose.waitUntil(30_000) {
                if (session.state.value is SessionState.Reloading) reloading = true
                System.currentTimeMillis() >= until
            }
            val started = System.nanoTime()
            val text = compose.blockingWithClock { session.pageText(0) }
            val seconds = (System.nanoTime() - started) / 1_000_000_000.0
            val words = text.blocks.sumOf { b -> b.lines.sumOf { it.words.size } }
            android.util.Log.i("PAGETEXT", "a page at the caps: $words words, truncated=${text.truncated}, read in $seconds s")
            assertTrue("it answered in $seconds s, well under the 10 s deadline", seconds < 5.0)
            // and it really read the page (the byte budget of 128 KB holds about 2,600 words of this one): a test that passed on an empty answer would prove nothing
            assertTrue("it has a good part of the text ($words words) and says it was cut short\n${recentLog()}", words in MIN_WORDS_OF_A_DENSE_PAGE..PageTextTree.MAX_WORDS && text.truncated)
            assertTrue("never Reloading, so no banner", !reloading && session.state.value is SessionState.Open)
            assertEquals("no reload was counted", reloadsBefore, session.reloads.value)
            assertEquals("the engine process is the same one (engines now: ${engines()})", pid, enginePid())
        }
    }

    /**
     * WO-9 round 3 (rq-58bd39b4f4ab MAJ-1): **several pages' texts asked for at the same time**, each of them a page at the byte budget, **all answered with text**. At 384 KB a reply
     * did not reliably cross the binder on Android 10 when other replies were in flight (the viewer's own page item and a second ask 470 ms apart): the page then had 0 words and the
     * screen reader was told some text was missing. Now the budget is 128 KB, and a reply that still fails is asked for again with half of it, so no page is left with none. Asked
     * six rounds of three pages together, with the viewer asking for page 0 as well, and in the same engine process throughout. Its mutant (the retry removed and the budget back
     * at 384 KB) fails it on Android 10.
     */
    @Test fun severalPagesTextsAskedAtTheSameTimeAreAllAnsweredWithText() {
        val provider = DeviceProvider(context, "normal", DensePdf.build(words = 20_000, letters = 12, pages = 3))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            val pid = stableEnginePid()
            val seen = ArrayList<String>()
            repeat(ROUNDS_OF_CONCURRENT_ASKS) { round ->
                val answers = compose.blockingWithClock {
                    coroutineScope { (0 until 3).map { page -> async { page to session.pageText(page) } }.awaitAll() }
                }
                for ((page, text) in answers) {
                    val words = text.blocks.sumOf { b -> b.lines.sumOf { it.words.size } }
                    seen += "round ${round + 1} page ${page + 1}: $words words, cut short ${text.truncated}"
                    assertTrue("round ${round + 1}, page ${page + 1}: a good part of its text is there ($words words), not none\n${seen.joinToString("\n")}\n${recentLog()}", words >= MIN_WORDS_OF_A_DENSE_PAGE)
                    assertTrue("round ${round + 1}, page ${page + 1} says it was cut short", text.truncated)
                }
            }
            assertEquals("the same engine process answered throughout: it was not restarted (engines now: ${engines()})", pid, enginePid())
            assertTrue("the document is still open", session.state.value is SessionState.Open)
        }
    }

    /** The page text of a page that is cut short is a page the screen reader says has text missing: the node's description says so (NIT-2). */
    @Test fun aPageWhoseTextWasCutShortSaysSoToTheScreenReader() {
        val provider = DeviceProvider(context, "normal", DensePdf.build(words = 20_000, letters = 12))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            fun description(): String =
                compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().firstOrNull()?.config
                    ?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            try {
                compose.waitUntil(30_000) { description().contains("text is missing") }
            } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
                throw AssertionError("the page's description is '${description()}', not one that says some of its text is missing", e)
            }
            assertEquals("Page 1 of 1, some of its text is missing", description())
        }
    }

    private companion object {
        /** What a page at the 128 KB budget keeps, at least: the budget holds about 2,300 words of 12 letters (56 bytes a word), so 1,500 is "a good part" and never none. */
        const val MIN_WORDS_OF_A_DENSE_PAGE = 1_500

        const val ROUNDS_OF_CONCURRENT_ASKS = 6
    }
}
