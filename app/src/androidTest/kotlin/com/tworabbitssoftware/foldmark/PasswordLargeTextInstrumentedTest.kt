// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * D-01 at a large text size (tk-e45fe52fbcbd; found on pdf-phone-360 while night reading was brought into vc1, tk-f0b950741934): **the password field is not under the status bar and not behind the keyboard,
 * and Cancel and Open are on the screen**, with the keyboard up and the screen settled. At 200 % text the explanation is long, the field sits low in the card, and Android lifted the whole window until the
 * field cleared the keyboard (lesson kn-199802e50f2b): the field ended half under the status bar and the explanation was cut by it. The explanation may scroll out of view above the field; it must not be cut
 * by the status bar.
 *
 * Read from the screen: each part's visible bounds (clipped by its scroll area, moved by the window's own place on the screen) against the status bar's bottom and the keyboard's top. The phone's font size is
 * set (an emulator only; put back in a `finally`), and the wait is the screen's own clock moving, not a plain sleep (the card moves a quarter of a second after the keyboard has settled).
 */
@RunWith(AndroidJUnit4::class)
class PasswordLargeTextInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val env = SystemBarsEnvironment()

    /** What a run reads: the parts' visible rectangles on the screen, the status bar's bottom and the keyboard's top, all in pixels of the screen. */
    private class Screen(val title: Part, val explanation: Part, val field: Part, val cancel: Part, val open: Part, val coveredTop: Int, val windowTop: Int, val keyboardTop: Int) {
        override fun toString() = "title $title; explanation $explanation; field $field; Cancel $cancel; Open $open; the status bar and the title bar cover the top $coveredTop px, the window's top is at $windowTop, the keyboard starts at $keyboardTop"
    }

    /** One part: its whole size and the visible rectangle (empty when it is scrolled out of its scroll area). */
    private class Part(val whole: Int, val visible: Rect) {
        val fullyVisible get() = !visible.isEmpty && visible.height() >= whole - 2
        override fun toString() = "[${visible.top}..${visible.bottom} of $whole]"
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** Waits with the Compose clock moving: the screen's own waits (the keyboard's settling) only run while the test looks. */
    private fun pause(millis: Long) {
        val end = System.currentTimeMillis() + millis
        do {
            compose.waitForIdle()
            Thread.sleep(40)
        } while (System.currentTimeMillis() < end)
    }

    private fun keyboardTop(): Int? {
        KeyboardProbe.ask(null)
        val window = runCatching { instrumentation.uiAutomation.windows }.getOrDefault(emptyList()).firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        return bounds.top.takeIf { it > 0 }
    }

    /**
     * Gboard shows a banner, "Keyboard font size updated" with an OK button, the first time its keyboard comes after the phone's font size changed: it takes most of a sideways screen, and a person sees it once.
     * It is dismissed (its OK tapped) so that the keyboard measured is the keyboard a person types on. True when it was there.
     */
    private fun dismissTheKeyboardFontBanner(): Boolean {
        val automation = instrumentation.uiAutomation
        val windows = runCatching { automation.windows }.getOrDefault(emptyList()).filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        for (w in windows) {
            val root = w.root ?: continue
            if (root.findAccessibilityNodeInfosByText("Keyboard font size updated").isEmpty()) continue
            val ok = root.findAccessibilityNodeInfosByText("OK").firstOrNull() ?: continue
            return ok.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        }
        return false
    }

    private fun partOrHidden(node: SemanticsNode?): Part = if (node == null) Part(0, Rect()) else part(node)

    /** The card's scrolling area on the screen: what lies outside it is clipped (a part scrolled out of it is not on the screen, whatever its own bounds say). */
    private fun scrollAreaOnScreen(): Rect {
        // the card's own scroll container: the nearest ancestor of the card that scrolls (the screen has others)
        var node: SemanticsNode? = compose.onNodeWithTag(OpeningTags.PASSWORD_DIALOG).fetchSemanticsNode()
        while (node != null && androidx.compose.ui.semantics.SemanticsActions.ScrollBy !in node.config) node = node.parent
        if (node == null) return Rect(0, 0, Int.MAX_VALUE, Int.MAX_VALUE)
        val x = node.positionOnScreen.x.toInt()
        val y = node.positionOnScreen.y.toInt()
        return Rect(x, y, x + node.size.width, y + node.size.height)
    }

    /** [node]'s whole size and what of it is on the screen: its own rectangle there, cut by the scrolling area and by the top of the screen (a window lifted by the keyboard lies partly above it). */
    private fun part(node: SemanticsNode): Part {
        val x = node.positionOnScreen.x.toInt()
        val y = node.positionOnScreen.y.toInt()
        val own = Rect(x, y, x + node.size.width, y + node.size.height)
        val visible = Rect(own)
        val ok = visible.intersect(scrollAreaOnScreen()) && visible.intersect(Rect(0, 0, Int.MAX_VALUE, Int.MAX_VALUE))
        return Part(node.size.height, if (ok) visible else Rect())
    }

    /** Opens the locked file at the phone font size [fontScale] (turned sideways when [landscape]), waits for the keyboard and for the screen to settle, and runs [check] on what is on the screen. */
    private fun shown(fontScale: Float, landscape: Boolean, check: (Screen) -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's font size")
        resetApp(compose)
        env.begin()
        val old = env.shell("settings get system font_scale").trim()
        try {
            env.shell("settings put system font_scale $fontScale")
            Thread.sleep(1_500)
            if (landscape) env.setLandscape(true)
            ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PASSWORD_USER)).use { scenario ->
                if (landscape) env.awaitOrientation(scenario)
                compose.waitUntil(60_000) { present(OpeningTags.PASSWORD_DIALOG) }
                // the field takes the focus itself and the keyboard comes; real time, with the screen's clock moving
                val end = System.currentTimeMillis() + 30_000
                while (keyboardTop() == null && System.currentTimeMillis() < end) pause(300)
                pause(1_500)
                if (dismissTheKeyboardFontBanner()) pause(1_500)
                pause(3_500)
                // what covers the top: the status bar and, from Android 15, the app's title bar drawn over the content; and where the window itself is (a window lifted by the keyboard has its top above the screen)
                var coveredTop = 0
                var windowTop = 0
                scenario.onActivity { activity ->
                    val status = ViewCompat.getRootWindowInsets(activity.window.decorView)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                    val barId = activity.resources.getIdentifier("action_bar_container", "id", "android")
                    val bar = if (barId != 0) activity.window.decorView.findViewById<android.view.View>(barId) else null
                    val barBottom = if (bar != null && bar.isShown) IntArray(2).also { bar.getLocationOnScreen(it) }.let { it[1] + bar.height } else 0
                    coveredTop = maxOf(status, barBottom)
                    windowTop = IntArray(2).also { activity.window.decorView.getLocationOnScreen(it) }[1]
                }
                val keyboard = checkNotNull(keyboardTop()) { "the keyboard did not come up" }
                val screen = Screen(
                    // a part scrolled far out of the way is not in the semantics tree at all: it counts as hidden
                    title = partOrHidden(compose.onAllNodes(hasText("This file needs a password")).fetchSemanticsNodes().firstOrNull()),
                    explanation = partOrHidden(compose.onAllNodes(hasText("is protected", substring = true)).fetchSemanticsNodes().firstOrNull()),
                    field = part(compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode()),
                    cancel = part(compose.onNodeWithTag(OpeningTags.PASSWORD_CANCEL).fetchSemanticsNode()),
                    open = part(compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNode()),
                    coveredTop = coveredTop, windowTop = windowTop, keyboardTop = keyboard,
                )
                saveScreenshot("d01-${if (landscape) "landscape" else "upright"}-x$fontScale")
                check(screen)
            }
        } finally {
            try {
                if (old == "null" || old.isEmpty()) env.shell("settings delete system font_scale") else env.shell("settings put system font_scale $old")
                Thread.sleep(1_000)
            } finally {
                try { env.end() } finally { resetApp(compose) }
            }
        }
    }

    private fun saveScreenshot(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        val dir = java.io.File(instrumentation.targetContext.getExternalFilesDir("evidence"), "d01-large-text").also { it.mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The field and the two buttons are wholly on the screen: below the status bar and above the keyboard. */
    private fun assertKeyPartsOnTheScreen(s: Screen) {
        for ((name, p) in listOf("the field" to s.field, "Cancel" to s.cancel, "Open" to s.open)) {
            assertTrue("$name is wholly visible: $s", p.fullyVisible)
            assertTrue("$name is not under the status bar or the title bar (top ${p.visible.top}, they cover ${s.coveredTop}): $s", p.visible.top >= s.coveredTop)
            assertTrue("$name is above the keyboard (bottom ${p.visible.bottom}, the keyboard starts at ${s.keyboardTop}): $s", p.visible.bottom <= s.keyboardTop)
        }
    }

    /**
     * What scrolls away above the field goes under the bars, as every page does, and is not cut by the status bar: **the window itself was not lifted** (its top is at the top of the screen). A window lifted by
     * the keyboard had the card's top, with the explanation, drawn over the status bar's band.
     */
    private fun assertNotCutByTheStatusBar(s: Screen) {
        assertTrue("the window was not lifted by the keyboard (its top is at ${s.windowTop}): $s", s.windowTop >= 0)
    }

    @Test fun atTwoHundredPercentTextUprightTheFieldAndTheButtonsAreOnTheScreenAndNothingIsCutByTheStatusBar() = shown(2f, landscape = false) { s ->
        assertKeyPartsOnTheScreen(s)
        assertNotCutByTheStatusBar(s)
    }

    /** A card between "fits" and "far too tall": the rule that puts the field first (tk-89fd42f86f90, NIT-4) has to be right here too. */
    @Test fun atOneHundredAndFiftyPercentTextUprightTheFieldAndTheButtonsAreOnTheScreenAndNothingIsCutByTheStatusBar() = shown(1.5f, landscape = false) { s ->
        assertKeyPartsOnTheScreen(s)
        assertNotCutByTheStatusBar(s)
    }

    @Test fun atTwoHundredPercentTextSidewaysTheFieldAndTheButtonsAreOnTheScreenAndNothingIsCutByTheStatusBar() = shown(2f, landscape = true) { s ->
        assertKeyPartsOnTheScreen(s)
        assertNotCutByTheStatusBar(s)
    }

    /** No change at normal size: the card fits above the keyboard, so it is not scrolled (the title and the explanation are on the screen, whole). */
    @Test fun atNormalTextSizeUprightTheCardStillFitsWholeAndDoesNotJump() = shown(1f, landscape = false) { s ->
        assertKeyPartsOnTheScreen(s)
        assertTrue("the title is wholly visible (the card did not scroll): $s", s.title.fullyVisible)
        assertTrue("the explanation is wholly visible (the card did not scroll): $s", s.explanation.fullyVisible)
    }
}
