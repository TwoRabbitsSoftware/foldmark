// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.content.res.Resources
import android.os.Build
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * K7: Android's start-up screen follows the page colours (Android 13 and later: `SplashScreen.setSplashScreenTheme`). This is the app's side: what it asks the system for when the colours change. What the
 * system then DRAWS is read from a real cold start by `scripts\device-tests\night-startup.ps1` (run by `run-instrumented.ps1 -NightStartup`).
 */
@RunWith(AndroidJUnit4::class)
class NightStartupInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() {
        resetApp(compose)
        SplashTheme.forgetForTests()
    }

    @After fun tearDown() {
        resetApp(compose)
    }

    private fun withTheApp(check: () -> Unit) {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 2), displayName = "Cacak.pdf")
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { check() }
    }

    private fun await(what: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(20_000, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; the splash theme asked for: ${SplashTheme.asked}", e)
        }
    }

    @Test fun nightAndDimAskForTheDarkStartUpScreenAndNormalTakesItBack() {
        assumeTrue("Android 13 and later (the start-up screen's theme can be set from there)", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        withTheApp {
            // the app starts with Normal chosen (a reset app): the default is what it asks for
            await("the first ask") { SplashTheme.asked != null }
            assertEquals("Normal: the default start-up screen", Resources.ID_NULL, SplashTheme.asked)
            app().settings.setPageColors(PageColors.Night)
            await("the dark theme for Night") { SplashTheme.asked == R.style.Theme_Foldmark_SplashDark }
            app().settings.setPageColors(PageColors.Normal)
            await("the default theme again for Normal") { SplashTheme.asked == Resources.ID_NULL }
            app().settings.setPageColors(PageColors.Dim)
            await("the dark theme for Dim") { SplashTheme.asked == R.style.Theme_Foldmark_SplashDark }
        }
    }

    @Test fun beforeAndroid13NothingIsAskedAndTheStartUpScreenFollowsThePhoneAsBefore() {
        assumeTrue("an Android older than 13", Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        withTheApp {
            app().settings.setPageColors(PageColors.Night)
            // settle: what the app asks for is asked within moments of the setting
            Thread.sleep(2_000)
            compose.waitForIdle()
            assertNull("nothing is asked of Android 12 or older", SplashTheme.asked)
        }
    }
}
