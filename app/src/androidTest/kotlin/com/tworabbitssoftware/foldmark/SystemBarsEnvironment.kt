// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.Activity
import android.app.UiAutomation
import android.graphics.Rect
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue

/**
 * The system settings a bars test changes (navigation mode, the held rotation) and the rule 2 promise to put them back: [begin] before the test, [end] after it.
 *
 * What the system had **before the first test of this process** is read once; [end] puts all three values back (navigation mode, user rotation, auto-rotate:
 * `accelerometer_rotation`, which `UiAutomation.setRotation` changes too) and **fails the run** if any of them still differs, also when the test itself passed.
 */
class SystemBarsEnvironment {
    enum class Nav(val overlay: String, val mode: Int) {
        GESTURE("com.android.internal.systemui.navbar.gestural", 2),
        TWO_BUTTON("com.android.internal.systemui.navbar.twobutton", 1),
        THREE_BUTTON("com.android.internal.systemui.navbar.threebutton", 0),
    }

    /** What the window says the system bars and the display cutout take: left, top, right, bottom, in pixels, and the window's own rectangle. */
    class Bars(
        val left: Int, val top: Int, val right: Int, val bottom: Int, val window: Rect,
        /** What the insets say at the sides, whether or not that part of the bar is inside the window (Android 10 landscape: 132 px at each side, outside the window). */
        val namedLeft: Int = left, val namedRight: Int = right,
    ) {
        override fun toString() = "bars left=$left top=$top right=$right bottom=$bottom in window $window"

        /** The window without the bars and the cutouts: [top] says whether the top ones count (a control near the top is placed below the bars by the viewer). */
        fun safe(top: Boolean = false) = Rect(window.left + left, window.top + (if (top) this.top else 0), window.right - right, window.bottom - bottom)
    }

    private class Settings(val nav: Int?, val userRotation: Int?, val autoRotate: Int?, val dontKeepActivities: Int?) {
        override fun toString() = "navigation_mode=$nav user_rotation=$userRotation accelerometer_rotation=$autoRotate always_finish_activities=$dontKeepActivities"
    }

    private companion object {
        /** Read once, before any test of this process changed anything. */
        var initial: Settings? = null

        /** From this smallest width (dp) the system shows a taskbar in place of the navigation bar. */
        const val TASKBAR_DP = 600
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes().toString(Charsets.UTF_8) }

    private fun setting(namespace: String, key: String): Int? = shell("settings get $namespace $key").trim().toIntOrNull()

    fun navMode(): Int? = setting("secure", "navigation_mode")

    /** The rotation the system holds (0 portrait, 1 landscape): what UiAutomation.setRotation wrote. */
    fun heldRotation(): Int? = setting("system", "user_rotation")

    private fun current() = Settings(navMode(), heldRotation(), setting("system", "accelerometer_rotation"), dontKeepActivities())

    /** "Don't keep activities" (developer option): 0 is how the team's emulators must be left (seat rule 2); a missing value is 0. */
    private fun dontKeepActivities(): Int? = setting("global", "always_finish_activities") ?: 0

    fun waitUntil(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(100)
        }
    }

    fun hasThreeButtonOverlay() = shell("cmd overlay list").contains(Nav.THREE_BUTTON.overlay)

    fun begin() {
        if (initial == null) {
            // Seat rule 2: "Don't keep activities" must be 0 at the start of a run. If an earlier run left it on, it is put back (the tests could not start Activities otherwise)
            // and the run says so, so that it can be told to the lead.
            val left = dontKeepActivities()
            if (left != 0) {
                // a real phone's setting is not ours to change: the test is skipped, saying what to do by hand
                DeviceKind.assumeEmulator("needs \"Don't keep activities\" off, and it is on (always_finish_activities=$left): turn it off in Developer options by hand")
                android.util.Log.w("SystemBarsEnvironment", "always_finish_activities was $left at the start of the run; put back to 0 (seat rule 2)")
                shell("settings put global always_finish_activities 0")
            }
            initial = current()
        }
    }

    fun setNav(nav: Nav) {
        DeviceKind.assumeEmulator("changes the system's navigation mode")
        if (navMode() == nav.mode) return
        shell("cmd overlay enable-exclusive --category ${nav.overlay}")
        waitUntil("navigation mode ${nav.mode}") { navMode() == nav.mode }
        awaitSystem(nav) // the bar is rebuilt: wait until a window reports it, not for a fixed time
    }

    /**
     * Waits until a window shows what the system was just told to be: with [nav] 3-button, a bar that can be tapped (the insets' tappable element), with gesture
     * navigation none. The insets must also not change for 600 ms. This replaces the fixed 3 s sleep that was too short on
     * a slow start (the first test after the switch lost its long press, the sign check's NIT-2). If the system never says so within 20 s the wait fails the test, saying what the window reported.
     */
    private fun awaitSystem(nav: Nav) {
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.enableEdgeToEdge() }
            val end = System.currentTimeMillis() + 20_000
            var last = ""
            var since = System.currentTimeMillis()
            var smallestWidthDp = 0
            while (System.currentTimeMillis() < end) {
                var sample = ""
                var matches = false
                scenario.onActivity { activity ->
                    smallestWidthDp = activity.resources.configuration.smallestScreenWidthDp
                    val decor = activity.window.decorView
                    val root = decor.rootWindowInsets
                    if (root != null) {
                        val insets = WindowInsetsCompat.toWindowInsetsCompat(root, decor)
                        val tap = insets.getInsets(WindowInsetsCompat.Type.tappableElement())
                        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                        val tappable = tap.left + tap.right + tap.bottom > 0
                        sample = "tap=$tap bars=$bars"
                        matches = when (nav) {
                            Nav.THREE_BUTTON -> tappable
                            Nav.GESTURE -> !tappable
                            else -> true
                        }
                    }
                }
                if (sample != last) {
                    last = sample
                    since = System.currentTimeMillis()
                }
                if (matches && System.currentTimeMillis() - since >= 600) return
                Thread.sleep(100)
            }
            // A window this wide (smallest width 600 dp or more) has a taskbar, which lives in the launcher, not a bar of three buttons. On `pdf-pixelfold` (Android 14) the launcher
            // crashes at once when the overlay switches (Launcher3's hotseat sum divides by zero at this size) and stopping it does not help (tk-77b19f4bd66c), so the switch never
            // shows. That says nothing about the app: the test is skipped with the reason. A narrower window keeps the failure.
            if (nav == Nav.THREE_BUTTON && smallestWidthDp >= TASKBAR_DP) {
                org.junit.Assume.assumeTrue("the taskbar never switched to three buttons on this image (smallest width $smallestWidthDp dp: a taskbar screen; not an app failure; navigation_mode=${navMode()}; the last insets: ${last.ifEmpty { "none" }})", false)
            }
            // not a silent fall-through: a test that goes on with the wrong navigation mode measures the wrong bars and passes for nothing
            throw AssertionError("a window never reported the $nav navigation bar within 20 s (navigation_mode=${navMode()}); the last insets it reported: ${last.ifEmpty { "none (the window had no insets yet)" }}")
        }
    }

    /**
     * Turns the display (before an Activity is launched, so it is not rebuilt in the middle of a test) and holds it there until it is called again.
     *
     * **It checks that the display really turned**, from a plain window's configuration, and asks again (up to 4 times) when it did not. The setting `user_rotation`
     * says what was asked, not what happened: on Android 10 a "landscape" test was found running in a portrait window, and every bar check on it passed (they were
     * vacuous). If the display never turns, the test fails here.
     */
    fun setLandscape(on: Boolean) {
        DeviceKind.assumeEmulator("holds the screen's rotation")
        wantsLandscape = on
        var attempt = 0
        while (true) {
            instrumentation.uiAutomation.setRotation(if (on) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
            // the setting is written a moment after the call and sometimes not at all (found on Android 10): wait a while for it, then ask again
            val settingEnd = System.currentTimeMillis() + 8_000
            while (heldRotation() != (if (on) 1 else 0) && System.currentTimeMillis() < settingEnd) Thread.sleep(100)
            var turned = !on
            if (heldRotation() == (if (on) 1 else 0)) {
                Thread.sleep(1_500) // the turn settles
                turned = isLandscapeNow()
                if (turned == on) return
            }
            android.util.Log.w("SystemBarsEnvironment", "asked for ${if (on) "landscape" else "portrait"} (attempt ${attempt + 1}), user_rotation=${heldRotation()}, the display is ${if (turned) "landscape" else "portrait"}")
            if (++attempt >= 4) throw AssertionError("the display did not turn to ${if (on) "landscape" else "portrait"} in $attempt attempts (user_rotation=${heldRotation()}): a test would run in the wrong orientation")
            Thread.sleep(2_000)
        }
    }

    /** What the last [setLandscape] asked for. */
    var wantsLandscape = false
        private set

    /**
     * Waits until the window of [scenario]'s Activity is turned the way [setLandscape] asked, and has stayed so for a moment. The display turns back to portrait when
     * the plain window of the check above closes (the launcher is in front and wants portrait) and turns to landscape again only when the next Activity is there, so an
     * Activity launched right after can still be portrait: a "landscape" test then measured a portrait window (found on pdf-phone and Android 10, where every bar check
     * of such a test was vacuous). If the Activity is still the wrong way round after 6 s the turn is asked for again.
     */
    fun awaitOrientation(scenario: androidx.test.core.app.ActivityScenario<*>) {
        val end = System.currentTimeMillis() + 40_000
        var lastAsk = System.currentTimeMillis()
        var rightSince = 0L
        while (true) {
            var landscape = false
            scenario.onActivity { landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
            val now = System.currentTimeMillis()
            if (landscape == wantsLandscape) {
                if (rightSince == 0L) rightSince = now
                if (now - rightSince >= 1_000) return
            } else {
                rightSince = 0L
                if (now - lastAsk > 6_000) {
                    instrumentation.uiAutomation.setRotation(if (wantsLandscape) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
                    lastAsk = now
                }
            }
            if (now > end) throw AssertionError("the Activity stayed ${if (landscape) "landscape" else "portrait"} although ${if (wantsLandscape) "landscape" else "portrait"} was asked for")
            Thread.sleep(200)
        }
    }

    /** Whether a new plain window is laid out wider than high: the display as an Activity sees it. */
    private fun isLandscapeNow(): Boolean {
        var landscape = false
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
        }
        return landscape
    }

    /**
     * Puts the system back to what it was before the first test, then **checks** that it is (the team's rule 2). Throws when navigation mode, user rotation or
     * auto-rotate still differ, so a test that leaves the device changed fails the run.
     */
    fun end() {
        val before = initial ?: return
        // A real phone was not changed by the test (setNav and setLandscape skip there), so there is nothing to put back, and nothing is written to it
        if (!DeviceKind.mayChange) return
        runCatching {
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_0)
            instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
        // The system finishes the rotation change a moment after UiAutomation.setRotation returned and writes user_rotation and auto-rotate itself (found on the
        // unfolded fold: the values read right after the puts were the old ones). So the saved values are put again until the system holds them, up to 15 seconds.
        var now = current()
        val end = System.currentTimeMillis() + 15_000
        do {
            runCatching { before.userRotation?.let { shell("settings put system user_rotation $it") } }
            runCatching { before.autoRotate?.let { shell("settings put system accelerometer_rotation $it") } }
            runCatching { before.dontKeepActivities?.let { shell("settings put global always_finish_activities $it") } }
            runCatching { Nav.entries.firstOrNull { it.mode == before.nav }?.let { setNav(it) } }
            Thread.sleep(700)
            now = current()
        } while (now.toString() != before.toString() && System.currentTimeMillis() < end)
        assertTrue("the test left the system changed: before the run $before, after the test $now", now.toString() == before.toString())
    }

    /**
     * What the window says the bars and cutouts take, **counting only the part of each bar that lies inside the window**: on Android 10 in 3-button landscape the
     * system places the window beside the bar and the insets still name the bar (the lesson process/test.android10-insets-name-a-bar-outside-the-window), so each side
     * is reduced by the window's distance from that edge of the real display. Edge to edge this is exactly the insets.
     */
    fun bars(activity: Activity): Bars {
        val decor = activity.window.decorView
        val insets = WindowInsetsCompat.toWindowInsetsCompat(decor.rootWindowInsets!!) // no view: the raw insets, not made relative to the view
            .getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val at = IntArray(2).also { decor.getLocationOnScreen(it) }
        val window = Rect(at[0], at[1], at[0] + decor.width, at[1] + decor.height)
        val display = realDisplay(activity)
        return Bars(
            left = (insets.left - window.left).coerceAtLeast(0),
            top = (insets.top - window.top).coerceAtLeast(0),
            right = (insets.right - (display.width() - window.right)).coerceAtLeast(0),
            bottom = (insets.bottom - (display.height() - window.bottom)).coerceAtLeast(0),
            window = window,
            namedLeft = insets.left,
            namedRight = insets.right,
        )
    }

    @Suppress("DEPRECATION")
    private fun realDisplay(activity: Activity): Rect {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) return activity.windowManager.maximumWindowMetrics.bounds
        val size = android.graphics.Point()
        activity.windowManager.defaultDisplay.getRealSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    fun assertClear(what: String, control: Rect, b: Bars, top: Boolean = false) {
        assertTrue("$what $control is under a system bar or a cutout: safe area is ${b.safe(top)} ($b)", b.safe(top).contains(control))
    }

    fun tap(r: Rect) {
        shell("input tap ${r.centerX()} ${r.centerY()}")
    }
}
