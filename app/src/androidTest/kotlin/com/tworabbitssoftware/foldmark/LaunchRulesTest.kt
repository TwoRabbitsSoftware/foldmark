// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What may start a document from outside: only a debug build's test extra, and only a `content://` address. */
@RunWith(AndroidJUnit4::class)
class LaunchRulesTest {
    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private val isDebugBuild get() = app().applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun launch(configure: Intent.() -> Unit) =
        ActivityScenario.launch<MainActivity>(Intent(app(), MainActivity::class.java).apply(configure))

    private fun waitFor(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    @Test fun aFileAddressInTheLaunchExtraIsRefusedWithTheNoAccessReason() {
        assumeTrue("only a debug build reads the extra", isDebugBuild)
        launch { putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, "file:///data/local/tmp/anything.pdf") }.use {
            assertTrue(waitFor(10_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Failed })
            assertEquals(SessionState.Failed(CannotOpenReason.NoAccess), app().sessions.peek(MAIN_WINDOW)!!.state.value)
        }
    }

    @Test fun otherSchemesInTheLaunchExtraAreRefusedToo() {
        assumeTrue("only a debug build reads the extra", isDebugBuild)
        for (address in listOf("http://example.com/a.pdf", "android.resource://com.tworabbitssoftware.foldmark/1", "javascript:alert(1)")) {
            resetApp()
            launch { putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address) }.use {
                assertTrue(address, waitFor(10_000) { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Failed })
                assertEquals(address, SessionState.Failed(CannotOpenReason.NoAccess), app().sessions.peek(MAIN_WINDOW)!!.state.value)
            }
        }
    }

    /** Any other app can send this exported Activity an address in `data`; it must never be opened (WO-2 adds the "Open with" filter for it). */
    @Test fun anAddressInTheIntentDataIsNeverOpened() {
        assumeTrue("the fixture provider is part of the debug build", isDebugBuild)
        launch { data = FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT) }.use {
            Thread.sleep(2_000)
            assertNull("nothing was opened", app().sessions.peek(MAIN_WINDOW))
        }
    }

    /** The phone build (and the release build) never reads the extra, not even for a good content address. Runs only against that build. */
    @Test fun theLaunchExtraIsIgnoredInThePhoneTestBuild() {
        assumeFalse("this checks the build that is not debuggable", isDebugBuild)
        launch { putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, "content://com.example.nowhere/a.pdf") }.use {
            Thread.sleep(2_000)
            assertNull("nothing was opened", app().sessions.peek(MAIN_WINDOW))
        }
    }
}
