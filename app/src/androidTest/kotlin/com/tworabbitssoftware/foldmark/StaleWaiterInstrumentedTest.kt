// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-7's follow-up (the reviewer's NIT-2): a protected file is left at its password question, and another file is opened in the same window. The first file's
 * waiter wakes up when its session is closed; it must not say "the open has settled" for the window, because the window now belongs to the new file, whose save
 * status line is not known yet (the viewer would put the new document's place back too early, and the line would then move it). The wake-up is late only on a busy
 * phone, so the test makes it late by hand.
 */
@RunWith(AndroidJUnit4::class)
class StaleWaiterInstrumentedTest {
    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(20)
        }
    }

    @Test fun aProtectedFileLeftAtThePasswordDoesNotSettleTheWindowOfTheNextFile() {
        // The window holds a protected file that waits for its password: nothing has settled.
        app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PASSWORD_USER))
        waitUntil("the password is asked for") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
        val current = app().sessions.peek(MAIN_WINDOW)!!
        assertTrue("nothing has settled while the password is asked for", !app().openSettledOf(MAIN_WINDOW).value)

        // An earlier file of this window, which was left at its password question and then closed by another open, has its waiter wake up only now (on a busy phone the
        // wake-up comes late, after the new open began; here the late wake-up is made by hand). Its session is no longer the window's: it must change nothing.
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val stale = com.tworabbitssoftware.foldmark.core.session.DocumentSession(com.tworabbitssoftware.foldmark.core.model.DocumentId("stale-waiter"), app().engine, scope)
        try {
            kotlinx.coroutines.runBlocking { stale.close() }
            assertTrue("the old session is closed", stale.state.value is SessionState.Closed)
            kotlinx.coroutines.runBlocking { app().settleAfterPasswordQuestion(MAIN_WINDOW, stale) { throw AssertionError("the old file's open steps must not run") } }
            assertTrue("the old file's waiter said the window had settled while another file's open was still going on", !app().openSettledOf(MAIN_WINDOW).value)
            assertTrue("and the window's own session is untouched", app().sessions.peek(MAIN_WINDOW) === current && current.state.value is SessionState.NeedsPassword)
        } finally {
            scope.cancel()
        }
    }
}
