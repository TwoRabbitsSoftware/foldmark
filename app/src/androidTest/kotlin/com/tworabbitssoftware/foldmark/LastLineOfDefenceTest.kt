// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The net under every launch in the app scope: an error that escapes it becomes an error state of the window, and the process stays alive. */
@RunWith(AndroidJUnit4::class)
class LastLineOfDefenceTest {
    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitFor(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    private fun openFixture() {
        app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT))
        assertTrue("the document opened", waitFor(20_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open })
    }

    @Test fun anErrorThatEscapesAWindowLaunchMarksThatWindowsSessionFailedAndTheProcessStaysAlive() {
        openFixture()
        val pid = Process.myPid()
        app().launchForWindow(MAIN_WINDOW) { throw IllegalStateException("test: an error nobody caught, in the window's launch") }
        assertTrue("the session shows the failure", waitFor(10_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Failed })
        assertEquals(SessionState.Failed(CannotOpenReason.Unknown), app().sessions.peek(MAIN_WINDOW)!!.state.value)
        assertEquals("the process is the same one and still alive", pid, Process.myPid())
        // and the app scope still works afterwards
        val answered = CompletableDeferred<Unit>()
        app().launchForWindow(MAIN_WINDOW) { answered.complete(Unit) }
        runBlocking { kotlinx.coroutines.withTimeout(5_000) { answered.await() } }
    }

    @Test fun anErrorInALaunchWithoutAWindowLeavesAnOpenSessionAlone() {
        openFixture()
        val pid = Process.myPid()
        val thrown = CompletableDeferred<Unit>()
        app().appScope.launch {
            thrown.complete(Unit)
            throw IllegalStateException("test: an error nobody caught, in a launch without a window")
        }
        runBlocking { kotlinx.coroutines.withTimeout(5_000) { thrown.await() } }
        Thread.sleep(500)
        assertNotNull(app().sessions.peek(MAIN_WINDOW))
        assertTrue("a healthy open document is not marked failed", app().sessions.peek(MAIN_WINDOW)!!.state.value is SessionState.Open)
        assertEquals(pid, Process.myPid())
    }
}
