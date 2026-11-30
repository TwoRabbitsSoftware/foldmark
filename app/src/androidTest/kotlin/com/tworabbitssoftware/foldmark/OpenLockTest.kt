// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** The per-window lock of FoldmarkApp.openDocument: requests that arrive together must not leave a session behind that nobody closed. */
@RunWith(AndroidJUnit4::class)
class OpenLockTest {
    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitFor(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(25)
        }
        return condition()
    }

    private fun DocumentSession.isLive() = state.value.let {
        it is SessionState.Open || it is SessionState.Opening || it is SessionState.Reloading || it is SessionState.NeedsPassword
    }

    @Test fun twoOpenRequestsAtOnceEndWithOneLiveSessionAndEveryOtherSessionClosed() {
        repeat(15) { round ->
            resetApp()
            val knownBefore = app().sessions.recentSessions.toSet()
            // a document is already shown, so both requests have something to close
            app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT))
            assertTrue(waitFor(20_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open })
            val start = CountDownLatch(1)
            val first = thread { start.await(); app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.SCANNED_IMAGE)) }
            val second = thread { start.await(); app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.LINKS_OUTLINE)) }
            start.countDown()
            first.join()
            second.join()
            // The requests are carried out in the app scope, after the calls returned: wait until the document, the first request and the second request
            // have each had their session, and the window shows a session that is open.
            assertTrue("round $round: three sessions were made", waitFor(20_000) { app().sessions.recentSessions.count { it !in knownBefore } >= 3 })
            assertTrue("round $round: the window shows an open session", waitFor(20_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open })
            val shown = app().sessions.peek(MAIN_WINDOW)!!

            Thread.sleep(300) // anything that was going to go wrong has had time to
            val created = app().sessions.recentSessions.filter { it !in knownBefore }
            // The harm itself, whatever the number of sessions: no live session besides the one the window shows (an orphan holds a document in the engine
            // and reloads its own file into it whenever the engine restarts).
            val orphans = created.filter { it !== shown && it.isLive() }
            assertTrue("round $round: no two live sessions for one window, but these are live as well: ${orphans.map { it.id to it.state.value }}", orphans.isEmpty())
            val live = created.filter { it.isLive() }
            assertEquals("round $round: one live session, the others closed: ${created.map { it.state.value }}", 1, live.size)
            assertSame("round $round: and it is the window's", shown, live.single())
        }
    }
}
