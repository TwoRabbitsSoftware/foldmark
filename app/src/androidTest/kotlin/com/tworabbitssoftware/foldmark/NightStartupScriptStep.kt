// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.res.Resources
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.PageColors
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A STEP of `scripts\device-tests\night-startup.ps1`, not a test of its own: it chooses the page colours in the app (with `-e foldmark.pageColors night|dim|normal`), waits until the app has asked Android
 * for the matching start-up theme (K7, `SplashTheme`), and ends. **It leaves the choice in place** (no reset) so that the script can kill the process and start the app cold. Without the argument, or below
 * Android 13, it skips itself.
 */
@RunWith(AndroidJUnit4::class)
class NightStartupScriptStep {
    @Test fun chooseThePageColoursFromTheScript() {
        val wanted = InstrumentationRegistry.getArguments().getString("foldmark.pageColors")
        assumeTrue("a step of the night-startup script: it passes -e foldmark.pageColors", wanted != null)
        assumeTrue("Android 13 and later", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        val colours = PageColors.entries.first { it.key == wanted }
        val expected = if (colours == PageColors.Normal) Resources.ID_NULL else R.style.Theme_Foldmark_SplashDark
        SplashTheme.forgetForTests()
        ActivityScenario.launch(MainActivity::class.java).use {
            app().settings.setPageColors(colours)
            val end = SystemClock.uptimeMillis() + 30_000
            while (SplashTheme.asked != expected && SystemClock.uptimeMillis() < end) Thread.sleep(100)
            assertEquals("the start-up theme the app asked for after '$wanted'", expected, SplashTheme.asked)
            Thread.sleep(500) // Android writes the theme down in its own process
        }
    }
}
