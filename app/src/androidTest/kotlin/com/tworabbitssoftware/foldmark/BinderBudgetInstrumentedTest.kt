// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.LinkKind
import com.tworabbitssoftware.foldmark.engine.api.LinkKinds
import com.tworabbitssoftware.foldmark.engine.api.LinkTarget
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestLink
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-6 round 2 (rq-7b6b812bd8a4 MAJ-1): the engine's replies stay under the binder limit **by bytes**, and a reply that is too large is not taken for an engine death. The
 * reviewer's three probe cases on the real engine: an outline of 5,000 titles of 300 letters (3 MB in a parcel), one link address of 600,000 letters, and the second call
 * after a failure. Before the fix each ended in `FAILED BINDER TRANSACTION`, an `EngineDiedException`, a restarted engine and, for the outline, a screen that said "No contents list".
 */
@RunWith(AndroidJUnit4::class)
class BinderBudgetInstrumentedTest {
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

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun withDocument(bytes: ByteArray, block: (session: DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            block(session)
        }
    }

    // ---------------------------------------------------------------- the outline

    @Test fun anOutlineOf5000TitlesOf300LettersIsCutAtItsByteBudgetAndTheEngineIsNotRestarted() {
        val outline = List(5_000) { TestOutline("T$it " + "x".repeat(295), 0) }
        withDocument(TestPdf.build(pages = 3, outline = outline)) { session ->
            val pid = enginePid()
            val list = compose.blockingWithClock { session.outline() }
            assertTrue("the list says it was cut short", list.truncated)
            assertTrue("a good part of it is there (${list.entries.size} entries: about 128 KB of 600-byte titles), not none", list.entries.size in 200..240)
            assertEquals("the first entry whole", "T0 " + "x".repeat(295), list.entries[0].title)
            assertEquals("the same engine process answered: it was not restarted", pid, enginePid())
            assertTrue("the document is still open", session.state.value is SessionState.Open)
            // and again: the same answer, still no restart
            val again = compose.blockingWithClock { session.outline() }
            assertEquals(list.entries.size, again.entries.size)
            assertEquals(pid, enginePid())
        }
    }

    @Test fun anOutlineOf1000TitlesOf60LettersFitsWhole() {
        val outline = List(1_000) { TestOutline("T$it " + "x".repeat(55), 0) }
        withDocument(TestPdf.build(pages = 3, outline = outline)) { session ->
            val list = compose.blockingWithClock { session.outline() }
            assertEquals(1_000, list.entries.size)
            assertTrue(!list.truncated)
        }
    }

    /**
     * The guard on its own (rq-7b6b812bd8a4, "keep a reply that is too large apart from a real death"): whatever the engine sends, the call **answers and the live engine is
     * not restarted**. With the byte budget in place this passes because the reply fits; the mutation proof takes the budget away and shows that it still passes only
     * because a reply that is too large, from a process that is alive, is an empty cut-short list and not an `EngineDiedException`.
     */
    @Test fun anOutlineNeverEndsInAnEngineDeathWhileTheEngineIsAlive() {
        val outline = List(5_000) { TestOutline("T$it " + "x".repeat(295), 0) }
        withDocument(TestPdf.build(pages = 3, outline = outline)) { session ->
            val pid = enginePid()
            val list = compose.blockingWithClock { session.outline() }
            assertTrue("it answered, and says it was cut short", list.truncated)
            assertEquals("the engine process is the same one", pid, enginePid())
            assertTrue("the document was not reloaded", session.state.value is SessionState.Open)
        }
    }

    @Test fun theBoldPartOfAnAddressIsTheHostAndroidWouldOpen() {
        for (uri in listOf(
            "https://www.example.com/tenant-portal/terms", "https://bank.example@evil.example/", "https://user:secret@www.example.com:8443/a/b#c",
            "http://example.org?x=1", "https://www.example.com/me@home?to=a@b", "http://[2001:db8::1]:8080/x",
        )) {
            val shown = com.tworabbitssoftware.foldmark.engine.api.LinkAddress.parts(uri, web = true)!!.host
            assertEquals(uri, android.net.Uri.parse(uri).host, shown)
        }
    }

    /** The screen says the list was cut short, at its end (04's plain words), and does not claim there is no contents list. */
    @Test fun theContentsSheetOfACutShortListSaysSo() {
        val outline = List(5_000) { TestOutline("T$it " + "x".repeat(295), 0) }
        withDocument(TestPdf.build(pages = 3, outline = outline)) { _ ->
            instrumentation.runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)!!.contentsOpen = true }
            waitFor("the cut-short line") { present(ContentsTags.CUT_SHORT) }
            // The line is not in the list's scrolling (it is a line of its own under the list), so it must come on the screen by itself; the panel or the sheet can still be coming in when
            // the line first exists, so this waits for it (up to 10 s) instead of looking once. It was looked at once and was off the screen on a Galaxy Z Fold8 (Test Lab, 2026-12-03,
            // tk-468cb7458c18). A line that never comes on the screen still fails, saying where it was and how big the window is.
            val line = compose.onNodeWithText("This list is cut short: the document has more entries than the phone can show.")
            val onScreen = runCatching { compose.waitUntil(10_000) { runCatching { line.assertIsDisplayed() }.isSuccess } }.isSuccess
            // the message is built only on a failure, and it cannot throw: on a phone the contents is a sheet, a second root, and onRoot() (exactly one root) would throw (review rq-41f9684f7d62, MIN-1)
            if (!onScreen) {
                val at = runCatching { line.fetchSemanticsNode().boundsInRoot.toString() }.getOrElse { "not found (${it.message})" }
                val metrics = context.resources.displayMetrics
                fail("the cut-short line never came on the screen in 10 s (it is at $at; the display is ${metrics.widthPixels} x ${metrics.heightPixels} px)")
            }
            assertTrue("it is not the 'no contents' line", !present(ContentsTags.EMPTY))
        }
    }

    // ---------------------------------------------------------------- the links

    @Test fun aLinkWithAnAddressOf600000LettersIsKeptAsOneThatIsNotSupportedAndTheEngineIsNotRestarted() {
        val link = TestLink(0, floatArrayOf(60f, 90f, 300f, 120f), uri = "https://example.org/" + "a".repeat(600_000))
        withDocument(TestPdf.build(pages = 3, links = listOf(link))) { session ->
            val pid = enginePid()
            val first = compose.blockingWithClock { session.links(0) }
            assertEquals("the link is there", 1, first.size)
            val target = first[0].target as LinkTarget.Address
            assertEquals("and a tap on it is one the app does not open", LinkKind.Unsupported, LinkKinds.of(target.uri))
            assertTrue("its address was not passed on", target.uri.length < 100)
            assertEquals("the engine was not restarted", pid, enginePid())
            // the second call: nothing is repeated (the answer is remembered) and nothing is restarted
            val second = compose.blockingWithClock { session.links(0) }
            assertEquals(1, second.size)
            assertEquals(pid, enginePid())
            // a page with no links is as quick and as right as before
            assertEquals(0, compose.blockingWithClock { session.links(1) }.size)
        }
    }

    @Test fun aLinkOfExactlyTheLongestAddressKeepsItsAddress() {
        val address = "https://example.org/" + "a".repeat(2_048 - "https://example.org/".length)
        val link = TestLink(0, floatArrayOf(60f, 90f, 300f, 120f), uri = address)
        withDocument(TestPdf.build(pages = 3, links = listOf(link))) { session ->
            val links = compose.blockingWithClock { session.links(0) }
            assertEquals(address, (links.single().target as LinkTarget.Address).uri)
        }
    }

    @Test fun manyLongLinksOnOnePageAreCutAtTheirByteBudgetAndTheEngineIsNotRestarted() {
        val links = List(300) { i -> TestLink(0, floatArrayOf(10f, 10f + i, 100f, 20f + i), uri = "https://example.org/$i/" + "a".repeat(2_000)) }
        withDocument(TestPdf.build(pages = 3, links = links)) { session ->
            val pid = enginePid()
            val found = compose.blockingWithClock { session.links(0) }
            assertTrue("some links are kept, and not all (${found.size})", found.size in 10..299)
            assertEquals(pid, enginePid())
        }
    }
}
