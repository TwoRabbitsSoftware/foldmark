// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The status bar (the system's strip with the clock and the battery) has the colour of the app's top bar under it, in light and dark and in every colour theme, on Home and in the viewer
 * (tk-89dba277c2e8: a Galaxy A04 on Android 14 showed Samsung's blue above Foldmark's white bar). The test looks at the real screen: a screenshot, the commonest colour of the status bar
 * against the commonest colour of the top bar just under it (the clock and the icons are at the sides; the middle of the strip is the bar's own colour).
 *
 * The navigation bar tests (Android 14 and older, an emulator only) look at the strip at the bottom: its buttons follow the app's light or dark, so the bar must too, whatever light or dark the phone itself is in (they
 * set the phone's night mode and put it back). The other tests change only the app's own settings (light or dark, colour theme) and put them back.
 */
@RunWith(AndroidJUnit4::class)
class StatusBarLookTest {
    private companion object {
        /** The log tag: a skipped navigation bar test says SKIPPED (and why), a run one says RUNNING. */
        const val TAG = "FOLDMARK-STATUSBAR"
    }

    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val testName = org.junit.rules.TestName()

    private val modeBefore = app().settings.state.value.colourMode
    private val themeBefore = app().settings.state.value.colourTheme

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        setLook(modeBefore, themeBefore)
        resetApp(compose)
    }

    private fun setLook(mode: ColourMode, theme: ColourTheme) {
        app().settings.setColourMode(mode)
        app().settings.setColourTheme(theme)
        compose.waitUntil(10_000) { app().settings.state.value.let { it.colourMode == mode && it.colourTheme == theme } }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The commonest colour of the pixels in the rows [fromY] until [toY], in the columns [fromX] to [toX] tenths of the width (the status bar's clock and icons are at the sides; the gesture bar's line is in the middle). */
    private fun commonColour(shot: Bitmap, fromY: Int, toY: Int, fromX: Int = 4, toX: Int = 6): Int {
        val counts = HashMap<Int, Int>()
        for (y in fromY until toY) for (x in shot.width * fromX / 10..shot.width * toX / 10 step 4) counts.merge(shot.getPixel(x, y) or 0xFF000000.toInt(), 1, Int::plus)
        return counts.maxByOrNull { it.value }!!.key
    }

    private fun near(a: Int, b: Int) = (0..2).all { abs(((a shr (it * 8)) and 0xFF) - ((b shr (it * 8)) and 0xFF)) <= 3 }

    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)

    /** Takes a screenshot and checks the status bar against the bar under it; [name] names the picture in the evidence folder. */
    private fun checkStatusBar(scenario: ActivityScenario<MainActivity>, name: String) {
        var statusBar = 0
        scenario.onActivity { statusBar = ViewCompat.getRootWindowInsets(it.window.decorView)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0 }
        assertTrue("the status bar has a height ($statusBar px)", statusBar > 8)
        saveScreenshot(name)
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
        val above = commonColour(shot, 2, statusBar - 2)
        val below = commonColour(shot, statusBar + 2, statusBar + 10)
        assertTrue("$name: the status bar is ${hex(above)} and the top bar under it is ${hex(below)}: they must be the same colour", near(above, below))
    }

    private fun dark(c: Int) = (0.2126 * ((c shr 16) and 0xFF) + 0.7152 * ((c shr 8) and 0xFF) + 0.0722 * (c and 0xFF)) / 255 < 0.5

    /**
     * The bottom strip (the navigation bar) below Android 15: its buttons follow the app's light or dark (light buttons in a dark app), so the bar must be light or dark with them; on Home it also has the colour of the
     * screen right above it. [name] names the picture.
     */
    private fun checkNavigationBar(scenario: ActivityScenario<MainActivity>, name: String, appDark: Boolean, screenAbove: Boolean) {
        var nav = 0
        scenario.onActivity { nav = ViewCompat.getRootWindowInsets(it.window.decorView)?.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0 }
        assertTrue("the navigation bar has a height ($nav px)", nav > 8)
        saveScreenshot(name)
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()!!
        val bar = commonColour(shot, shot.height - nav + 2, shot.height - 2, 0, 2)
        assertTrue("$name: the navigation bar is ${hex(bar)} (${if (dark(bar)) "dark" else "light"}) in a ${if (appDark) "dark" else "light"} app, whose buttons are ${if (appDark) "light" else "dark"}", dark(bar) == appDark)
        if (screenAbove) {
            val above = commonColour(shot, shot.height - nav - 12, shot.height - nav - 2, 0, 2)
            assertTrue("$name: the navigation bar is ${hex(bar)} and the screen right above it ${hex(above)}: they must be the same colour", near(bar, above))
        }
    }

    /** Skips the test (an assumption), after one log line that names it, so that a reader can count the skips: `adb logcat -d -s FOLDMARK-STATUSBAR | grep SKIPPED` (one line per skipped test). */
    private fun skipped(why: String): Nothing {
        Log.w(TAG, "SKIPPED ${testName.methodName}: $why")
        throw org.junit.AssumptionViolatedException(why)
    }

    /** Runs [body] with the phone's own light or dark set to [systemDark] (an emulator only: it changes the phone, and is put back). */
    private fun withSystemLook(systemDark: Boolean, body: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 35) skipped("Android 15 and later draw the app under the navigation bar: it has no colour of its own to check")
        if (!DeviceKind.mayChange) skipped("a real phone: the test changes the phone's night mode, which a real phone must not be made to do")
        fun shell(command: String) = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes().toString(Charsets.UTF_8).trim() }
        // Android 11 to 14 can also print a scheduled mode (custom_schedule, custom_bedtime): `cmd uimode night yes|no|auto` cannot put that back, so the test does not change it
        val now = shell("cmd uimode night")
        val before = Regex("""\b(yes|no|auto)\b""").find(now)?.value ?: skipped("the phone's night mode is '$now', not yes, no or auto: the test could not put it back exactly")
        Log.i(TAG, "RUNNING ${testName.methodName}: the phone's night mode is $before; the test sets ${if (systemDark) "yes" else "no"} and puts $before back")
        try {
            shell("cmd uimode night ${if (systemDark) "yes" else "no"}")
            Thread.sleep(1_500)
            body()
        } finally {
            shell("cmd uimode night $before")
            shell("sync")
        }
    }

    private fun homeNavigationBar(systemDark: Boolean, appMode: ColourMode) = withSystemLook(systemDark) {
        setLook(appMode, ColourTheme.Ink)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(30_000) { present(HomeTags.SCREEN) }
            checkNavigationBar(scenario, "navbar-home-system-${if (systemDark) "dark" else "light"}-app-${appMode.key}", appMode == ColourMode.Dark, screenAbove = true)
        }
        resetApp(compose)
    }

    private fun home(mode: ColourMode, theme: ColourTheme) {
        setLook(mode, theme)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(30_000) { present(HomeTags.SCREEN) }
            checkStatusBar(scenario, "statusbar-home-${theme.key}-${mode.key}")
        }
        resetApp(compose)
    }

    private fun viewer(mode: ColourMode, theme: ColourTheme) {
        setLook(mode, theme)
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) && present(NavigationTags.TOP_BAR) }
            checkStatusBar(scenario, "statusbar-viewer-${theme.key}-${mode.key}")
        }
        resetApp(compose)
    }

    @Test fun homeEveryThemeInLight() = ColourTheme.entries.forEach { home(ColourMode.Light, it) }

    @Test fun homeEveryThemeInDark() = ColourTheme.entries.forEach { home(ColourMode.Dark, it) }

    @Test fun navigationBarOnHomeInADarkAppOnALightSystem() = homeNavigationBar(systemDark = false, appMode = ColourMode.Dark)

    @Test fun navigationBarOnHomeInALightAppOnADarkSystem() = homeNavigationBar(systemDark = true, appMode = ColourMode.Light)

    @Test fun navigationBarOnHomeInALightAppOnALightSystem() = homeNavigationBar(systemDark = false, appMode = ColourMode.Light)

    @Test fun navigationBarOnHomeInADarkAppOnADarkSystem() = homeNavigationBar(systemDark = true, appMode = ColourMode.Dark)

    @Test fun navigationBarInTheViewerInADarkAppOnALightSystem() = withSystemLook(systemDark = false) {
        setLook(ColourMode.Dark, ColourTheme.Ink)
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) && present(NavigationTags.TOP_BAR) }
            checkNavigationBar(scenario, "navbar-viewer-system-light-app-dark", appDark = true, screenAbove = false)
        }
        resetApp(compose)
    }

    @Test fun navigationBarInTheViewerInALightAppOnADarkSystem() = withSystemLook(systemDark = true) {
        setLook(ColourMode.Light, ColourTheme.Ink)
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) && present(NavigationTags.TOP_BAR) }
            checkNavigationBar(scenario, "navbar-viewer-system-dark-app-light", appDark = false, screenAbove = false)
        }
        resetApp(compose)
    }

    @Test fun viewerInLightAndDark() {
        viewer(ColourMode.Light, ColourTheme.Ink)
        viewer(ColourMode.Dark, ColourTheme.Ink)
        viewer(ColourMode.Light, ColourTheme.Ember)
        viewer(ColourMode.Dark, ColourTheme.Plum)
    }
}
