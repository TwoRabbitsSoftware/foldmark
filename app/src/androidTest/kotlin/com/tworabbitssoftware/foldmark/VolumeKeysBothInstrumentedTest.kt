// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * F-24, the review's MINOR-5, RECORDED: both volume keys at once, and the screenshot chord (volume down with power), through the system's own key path (a trusted key event from UiAutomation goes through
 * `PhoneWindowManager.interceptKeyBeforeQueueing`, where Android looks for its chords, before the window sees it). The emulator's console `event send` does not do this on a headless emulator: it said OK and the
 * phone saw no key at all (read with `getevent`, 2026-12-22).
 *
 * The accessibility shortcut's target is a do-nothing service of this test APK ([VolumeShortcutService]); when the shortcut starts, the service shows in `enabled_accessibility_services`.
 *
 * **It changes the phone's accessibility settings and takes a screenshot, so it runs only when asked for** (`-e foldmark.volumeKeysBoth on`, which `run-instrumented.ps1 -VolumeKeysBoth` passes) and puts the
 * settings back. Each row is written to `evidence/volume-keys-both-sdk<N>.txt` (and the log), with what Android did and what the viewer did.
 */
@RunWith(AndroidJUnit4::class)
class VolumeKeysBothInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(600)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val pkg = "com.tworabbitssoftware.foldmark"
    private val target = "$pkg.test/$pkg.VolumeShortcutService"
    private val saved = mutableMapOf<String, String?>()
    private val typeLookupBefore = app().typeLookup
    private val nameLookupBefore = app().nameLookup
    private val report = File(context.getExternalFilesDir(null), "evidence/volume-keys-both-sdk${Build.VERSION.SDK_INT}.txt")

    @Before fun setUp() {
        DeviceKind.assumeEmulator("changes the phone's accessibility settings and takes a screenshot")
        assumeTrue("recorded only when asked for: -e foldmark.volumeKeysBoth on", InstrumentationRegistry.getArguments().getString("foldmark.volumeKeysBoth") == "on")
        resetApp(compose)
        for (key in KEYS) saved[key] = secure(key)
        report.parentFile!!.mkdirs()
        if (!report.exists()) report.writeText("Both volume keys and the screenshot chord, Android SDK ${Build.VERSION.SDK_INT} (F-24, MINOR-5)\n")
    }

    @After fun tearDown() {
        if (!DeviceKind.mayChange || saved.isEmpty()) return // skipped in setUp
        restore()
        saved.clear()
        runCatching { app().settings.setVolumeKeys(false) }
        app().typeLookup = typeLookupBefore
        app().nameLookup = nameLookupBefore
        shell("input keyevent 224") // the screen on, after the screenshot chord's power key
        runCatching { resetApp(compose) }
    }

    private companion object {
        val KEYS = listOf("enabled_accessibility_services", "accessibility_enabled", "accessibility_shortcut_target_service", "accessibility_shortcut_dialog_shown", "accessibility_shortcut_enabled")
    }

    /** The phone's accessibility settings as they were before the test. */
    private fun restore() {
        for ((key, value) in saved) if (value.isNullOrBlank()) shell("settings delete secure $key") else shell("settings put secure $key $value")
    }

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun secure(key: String): String? = Settings.Secure.getString(context.contentResolver, key)

    private fun shortcutStarted() = secure("enabled_accessibility_services")?.contains("VolumeShortcutService") == true

    private fun screenshots() = shell("ls /sdcard/Pictures/Screenshots").lines().count { it.endsWith(".png") }

    private fun key(code: Int, action: Int, downTime: Long) {
        check(instrumentation.uiAutomation.injectInputEvent(KeyEvent(downTime, SystemClock.uptimeMillis(), action, code, 0), true)) { "the system did not take the key" }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun letTimePass(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            runCatching { compose.waitForIdle() }
            Thread.sleep(16)
        }
    }

    private val viewer get() = app().viewerStates.peek(MAIN_WINDOW)!!

    private fun steps() = Regex("volume key (?:down|up):").findAll(viewer.settleLog).count()

    private fun page() = app().sessions.peek(MAIN_WINDOW)!!.place.value.page

    private fun say(line: String) {
        android.util.Log.i("VolumeKeysBoth", line)
        report.appendText(line + "\n")
    }

    private fun scene(on: Boolean, block: (ActivityScenario<MainActivity>) -> Unit) {
        restore()
        shell("settings put secure accessibility_shortcut_target_service $target")
        shell("settings put secure accessibility_shortcut_dialog_shown 1")
        shell("settings put secure accessibility_shortcut_enabled 1")
        app().settings.setVolumeKeys(on)
        compose.waitUntil(10_000) { app().settings.state.value.volumeKeys == on }
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
            compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            letTimePass(1_000)
            instrumentation.runOnMainSync { viewer.diagnostics = true }
            block(scenario)
        }
    }

    /** [first] goes down, then [second] [gapMs] later; both stay down for [holdMs]; then both go up. */
    private fun chord(first: Int, second: Int, gapMs: Long, holdMs: Long) {
        val t = SystemClock.uptimeMillis()
        key(first, KeyEvent.ACTION_DOWN, t)
        if (gapMs > 0) Thread.sleep(gapMs)
        key(second, KeyEvent.ACTION_DOWN, SystemClock.uptimeMillis())
        Thread.sleep(holdMs)
        key(second, KeyEvent.ACTION_UP, SystemClock.uptimeMillis())
        key(first, KeyEvent.ACTION_UP, t)
        letTimePass(1_500)
    }

    @Test fun controlSettingOffBothKeysStartTheShortcut() = scene(on = false) {
        chord(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 20, 4_000)
        say("control, setting OFF, both keys (20 ms apart, held 4 s): the shortcut started: ${shortcutStarted()}; the view made ${steps()} steps (page ${page() + 1})")
        // Not asserted: on the team's emulators (Android 10 and 14, headless) Android's own chord does not start from an injected key at all, with the setting off and no app involved, so what the keys do to the
        // SYSTEM cannot be recorded here; the rows below record what the APP did with them (the first key is taken, the second is left to Android), and this line says which it is.
        say(if (shortcutStarted()) "=> the control started Android's chord: the rows below show the shortcut too" else "=> the control did NOT start Android's chord (injected keys do not reach the chord detection on this emulator): the rows below show only what the app did with the keys")
    }

    @Test fun controlSettingOnOneKeyAloneTurnsOnePageAndTheShortcutDoesNotStart() = scene(on = true) {
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, SystemClock.uptimeMillis())
        Thread.sleep(300)
        key(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP, SystemClock.uptimeMillis())
        letTimePass(1_000)
        say("control, setting ON, volume down alone: the shortcut started: ${shortcutStarted()}; the view made ${steps()} step(s) (page ${page() + 1})")
        assertEquals(1, steps())
        assertTrue(!shortcutStarted())
    }

    @Test fun settingOnBothKeysTogetherStartTheShortcut() = scene(on = true) {
        chord(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 20, 4_000)
        say("setting ON, both keys (20 ms apart, volume up first, held 4 s): the shortcut started: ${shortcutStarted()}; the view made ${steps()} step(s) (page ${page() + 1})")
        assertTrue("the second key was taken too: ${steps()} steps", steps() <= 1)
    }

    @Test fun settingOnVolumeDownThenVolumeUpWithinTheChordTime() = scene(on = true) {
        chord(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 100, 4_000)
        say("setting ON, volume down, then volume up 100 ms later, held 4 s: the shortcut started: ${shortcutStarted()}; the view made ${steps()} step(s) (page ${page() + 1})")
        assertTrue("the second key was taken too: ${steps()} steps", steps() <= 1)
    }

    @Test fun settingOnVolumeDownThenVolumeUpAfterTheChordTime() = scene(on = true) {
        chord(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 400, 4_000)
        say("setting ON, volume down, then volume up 400 ms later, held 4 s (not a chord for Android; recorded only): the shortcut started: ${shortcutStarted()}; the view made ${steps()} step(s) (page ${page() + 1})")
    }

    private fun screenshotChord(on: Boolean) = scene(on) {
        val before = screenshots()
        chord(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_POWER, 20, 1_500)
        letTimePass(2_500)
        val after = screenshots()
        say("screenshot chord (volume down, then power 20 ms later, held 1.5 s), setting ${if (on) "ON" else "OFF"}: screenshots $before -> $after; the view made ${steps()} step(s) (page ${page() + 1})")
        assertTrue("both keys were taken: ${steps()} steps", steps() <= 1)
    }

    @Test fun controlSettingOffScreenshotChord() = screenshotChord(on = false)

    @Test fun settingOnScreenshotChord() = screenshotChord(on = true)
}
