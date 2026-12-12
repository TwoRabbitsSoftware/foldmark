// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.Scrubber
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

/**
 * The operator's report on APK 11, "the scroll bar slider jumps to the top of the screen when I try to press it": the handle's drag must start from where the handle IS NOW. The reader scrolls (the progress moves
 * and nothing else changes: the bars, the page count and the travel stay), and then the handle is pressed and dragged a little: the first page it reports must be near the reader's page, not the first page.
 * The scrubber is shown alone here, so the progress is the ONLY thing that changes, as it is when the reader scrolls the pages.
 */
class ScrubberDragTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private var progress by mutableFloatStateOf(0f)
    private val scrubbed = ArrayList<Int>()

    /** [beneath]: when given, a whole-window button lies under the scrubber and calls it when tapped (to see where a tap goes). */
    private fun show(fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, beneath: (() -> Unit)? = null, fixedPage: Int? = null) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), LocalLayoutDirection provides direction) {
                FoldmarkTheme {
                    // the host is shorter than every window the tests run in (Android 10's is about 765 dp), and its own bounds are the window of the "inside the window" checks
                    Box(Modifier.size(300.dp, 600.dp).testTag(HOST)) {
                        if (beneath != null) Box(Modifier.fillMaxSize().clickable { beneath() })
                        Scrubber(page = fixedPage ?: (progress * 59).roundToInt(), pageCount = 60, progress = { progress }, onScrub = { scrubbed += it }, modifier = Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }

    private fun scrollTo(value: Float) {
        compose.runOnUiThread { progress = value }
        compose.waitForIdle()
    }

    /** The box the scrubber is shown in: its real bounds are the window of the tests that check the bubble stays inside it. */
    private val HOST = "scrubber-host"

    private fun bubbles() = compose.onAllNodesWithTag(NavigationTags.SCRUBBER_BUBBLE).fetchSemanticsNodes()

    private fun boundsOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun bubbleText() = compose.onNodeWithTag(NavigationTags.SCRUBBER_BUBBLE).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString("") { it.text }

    /** The handle is pressed and dragged [dy] px down (and more, in later calls, for as long as no [release]): the gesture is carried over from one call to the next. */
    private fun press(dy: Float) {
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performTouchInput {
            down(center)
            var moved = 0f
            while (moved < dy) {
                moveBy(Offset(0f, 20f))
                moved += 20f
            }
        }
        compose.mainClock.advanceTimeBy(100)
    }

    private fun move(dy: Float) {
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performTouchInput { moveBy(Offset(0f, dy)) }
        compose.mainClock.advanceTimeBy(100)
    }

    private fun release() {
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performTouchInput { up() }
    }

    /** A press on the handle and a short drag down. */
    private fun dragOnce() {
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, 20f)) }
            up()
        }
        compose.waitForIdle()
    }

    /**
     * The gesture of the handle is a coroutine that starts at the FIRST touch and then lives on while the reader scrolls. A press that comes AFTER an earlier touch used the progress of that earlier touch (usually near
     * the top): the reader jumped back there. So the handle is touched once first, as the operator did, and only then does the reader scroll.
     */
    @Test fun aDragAfterAnEarlierTouchAndAnOrdinaryScrollStartsFromTheReadersPageNotFromWhereTheEarlierTouchBegan() {
        show()
        dragOnce() // an earlier touch on the handle, at the top: this starts the handle's gesture coroutine
        scrubbed.clear()
        scrollTo(0.5f) // the reader scrolled to about page 30 of 60, by an ordinary scroll: only the progress changed
        dragOnce()
        assertTrue("the drag reported pages", scrubbed.isNotEmpty())
        assertTrue("the first page the drag reports is near page 30, not page 1: $scrubbed", scrubbed.first() in 25..40)
    }

    @Test fun aPressWithATinyMoveReportsNothingAndDoesNotJump() {
        show()
        dragOnce()
        scrubbed.clear()
        scrollTo(0.5f)
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performTouchInput {
            down(center)
            moveBy(Offset(0f, 2f))
            up()
        }
        compose.waitForIdle()
        assertTrue("a press that hardly moves reports no page far from the reader's: $scrubbed", scrubbed.all { it in 25..40 })
    }

    /** A scroll inside one page changes only the progress, which is read where the handle is placed and not while composing: the handle must still follow. */
    @Test fun theHandleFollowsAScrollThatChangesNoPageNumber() {
        show(fixedPage = 20)
        compose.waitForIdle()
        val before = boundsOf(NavigationTags.SCRUBBER)
        scrollTo(0.5f)
        val after = boundsOf(NavigationTags.SCRUBBER)
        assertTrue("the handle moved down: $before, then $after", after.center.y > before.center.y + 100f)
    }

    // ---------------------------------------------------------------- the bubble beside the handle (operator request, 2026-11-19)

    /**
     * While the scrubber is dragged, a bubble beside the handle shows the page it would go to: the page the drag reports, in the pill's format, to the handle's start side and centred on it; it follows the handle;
     * it stays for 0.6 s after the release and is then gone. The Compose clock is moved by hand, so that "still there 0.3 s after the release" and "gone after 0.9 s" can be said exactly.
     */
    @Test fun whileTheHandleIsDraggedABubbleSaysThePageItWouldGoToFollowsTheHandleAndIsGoneAfterTheRelease() {
        show()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        assertEquals("no bubble before a drag", 0, bubbles().size)
        press(120f)
        assertEquals("a bubble while the handle is dragged", 1, bubbles().size)
        assertEquals("it says the page the drag reports, in the pill's format", "${scrubbed.last() + 1} / 60", bubbleText())
        val handle1 = boundsOf(NavigationTags.SCRUBBER)
        val bubble1 = boundsOf(NavigationTags.SCRUBBER_BUBBLE)
        assertTrue("to the handle's start side, not over it: bubble $bubble1 handle $handle1", bubble1.right <= handle1.left)
        assertEquals("centred on the handle", handle1.center.y, bubble1.center.y, 2f)
        move(200f)
        val handle2 = boundsOf(NavigationTags.SCRUBBER)
        val bubble2 = boundsOf(NavigationTags.SCRUBBER_BUBBLE)
        assertTrue("the handle moved down", handle2.center.y > handle1.center.y + 150f)
        assertEquals("the bubble followed it", handle2.center.y, bubble2.center.y, 2f)
        assertEquals("and says the new page", "${scrubbed.last() + 1} / 60", bubbleText())
        assertTrue("a later page", scrubbed.last() > 0)
        release()
        compose.mainClock.advanceTimeBy(300)
        assertEquals("0.3 s after the release it is still there", 1, bubbles().size)
        compose.mainClock.advanceTimeBy(600)
        assertEquals("0.9 s after the release it is gone", 0, bubbles().size)
    }

    /** A second drag brings it back; a release and a new press within the 0.6 s keep it up (no flicker). */
    @Test fun aNewPressBeforeTheBubbleIsGoneKeepsItUp() {
        show()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        press(120f)
        release()
        compose.mainClock.advanceTimeBy(300)
        press(120f)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("still dragging: the bubble is up", 1, bubbles().size)
        release()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, bubbles().size)
    }

    /** The handle is a slider for TalkBack; the bubble only says it again, so it is marked invisible to the user and offers no action. The handle's own description stays as it was. */
    @Test fun theBubbleIsNotInTheTalkBackTreeAndTakesNoTouches() {
        show()
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        press(120f)
        val bubble = compose.onNodeWithTag(NavigationTags.SCRUBBER_BUBBLE).fetchSemanticsNode().config
        assertTrue("hidden from accessibility (TalkBack does not get it)", bubble.contains(SemanticsProperties.HideFromAccessibility))
        assertTrue("no action", bubble.none { it.value is androidx.compose.ui.semantics.AccessibilityAction<*> })
        val handle = compose.onNodeWithTag(NavigationTags.SCRUBBER).fetchSemanticsNode().config
        assertTrue("the handle is still the slider", handle.contains(SemanticsProperties.ProgressBarRangeInfo) && handle.contains(SemanticsActions.SetProgress))
        assertTrue("and is not hidden", !handle.contains(SemanticsProperties.HideFromAccessibility))
        release()
        compose.mainClock.advanceTimeBy(1_000)
    }

    /**
     * At the very top and the very bottom of the track, at 200% text, and in a right-to-left language, the bubble is whole inside the window and does not lie on the handle: at the top the drag is taken back
     * past the first page, at the bottom past the last one, so the handle (and the bubble with it) is at the end of the track.
     */
    private fun bubbleStaysInside(atTop: Boolean, rtl: Boolean, fontScale: Float = 2f) {
        compose.runOnUiThread { progress = if (atTop) 0f else 1f }
        show(fontScale = fontScale, direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        val sign = if (atTop) 1f else -1f
        press(60f * sign) // the slop is passed, away from the end
        move(-600f * sign) // and back past the end of the track
        val handle = boundsOf(NavigationTags.SCRUBBER)
        val bubble = boundsOf(NavigationTags.SCRUBBER_BUBBLE)
        val window = boundsOf(HOST)
        assertTrue("the bubble is whole inside the window: bubble $bubble window $window", bubble.left >= window.left && bubble.right <= window.right && bubble.top >= window.top && bubble.bottom <= window.bottom)
        assertTrue("and does not lie on the handle: bubble $bubble handle $handle", bubble.right <= handle.left + 0.5f || bubble.left >= handle.right - 0.5f)
        assertTrue("and the handle is at the end of the track: $handle", if (atTop) handle.top < 1f else handle.bottom > window.bottom - 1f)
        assertTrue("the bubble is taller than its 32 dp minimum at 200% text, so it grew: ${bubble.height}", bubble.height > with(compose.density) { 32.dp.toPx() })
        release()
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test fun atTheTopAtTwoHundredPercentTextTheBubbleStaysInTheWindow() = bubbleStaysInside(atTop = true, rtl = false)

    /** At 300% text the bubble is taller than the handle's 64 dp, so centring it on the handle would put it over the end of the track: it is moved back inside (the clamp). */
    @Test fun atTheTopAtThreeHundredPercentTextTheBubbleIsHeldInsideTheTrack() = bubbleStaysInside(atTop = true, rtl = false, fontScale = 3f)

    @Test fun atTheBottomAtThreeHundredPercentTextTheBubbleIsHeldInsideTheTrack() = bubbleStaysInside(atTop = false, rtl = false, fontScale = 3f)

    @Test fun atTheBottomAtTwoHundredPercentTextTheBubbleStaysInTheWindow() = bubbleStaysInside(atTop = false, rtl = false)

    @Test fun atTheTopInARightToLeftLanguageTheBubbleIsOnTheOtherSideOfTheHandleAndInTheWindow() = bubbleStaysInside(atTop = true, rtl = true)

    @Test fun atTheBottomInARightToLeftLanguageTheBubbleIsOnTheOtherSideOfTheHandleAndInTheWindow() = bubbleStaysInside(atTop = false, rtl = true)

    // ---------------------------------------------------------------- Remove animations, and no touches (the reviewer's GO on the spec line, rq-88e5bd6f4a1b)

    private val animatorScale = "animator_duration_scale"

    private fun shellSync(command: String) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).use { it.readBytes() }
    }

    /** Runs [block] with the animator duration scale at [value] ("Remove animations" is 0) and puts the setting back as it was, also when [block] fails, and says so if it did not go back. */
    private fun withAnimatorScale(value: String, block: () -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's animation scale (put back only in a finally)")
        val resolver = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val before = android.provider.Settings.Global.getString(resolver, animatorScale)
        try {
            shellSync("settings put global $animatorScale $value")
            block()
        } finally {
            shellSync(if (before == null) "settings delete global $animatorScale" else "settings put global $animatorScale $before")
        }
        assertEquals("the animator duration scale is back as it was", before, android.provider.Settings.Global.getString(resolver, animatorScale))
    }

    /** With the animations on, the bubble still fades for 0.15 s after its 0.6 s: 0.65 s after the release it is still there (fading). */
    @Test fun withAnimationsOnTheBubbleFadesAfterItsSixHundredMillis() {
        withAnimatorScale("1") {
            show()
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeByFrame()
            press(120f)
            release()
            compose.mainClock.advanceTimeBy(650)
            assertEquals("0.65 s after the release the bubble is still fading", 1, bubbles().size)
            compose.mainClock.advanceTimeBy(500)
            assertEquals(0, bubbles().size)
        }
    }

    /** With "Remove animations" on (the animator duration scale is 0) nothing decorative moves: the bubble is there for the same 0.6 s and then goes at once, without the fade. */
    @Test fun withRemoveAnimationsOnTheBubbleGoesAtOnceAndNotWithAFade() {
        withAnimatorScale("0") {
            show()
            compose.mainClock.autoAdvance = false
            compose.mainClock.advanceTimeByFrame()
            press(120f)
            release()
            compose.mainClock.advanceTimeBy(500)
            assertEquals("0.5 s after the release it is still there", 1, bubbles().size)
            compose.mainClock.advanceTimeBy(150)
            assertEquals("0.65 s after the release it is gone, with no fade", 0, bubbles().size)
        }
    }

    /** The bubble takes no touches: a tap where it shows goes to what is beneath it (here a whole-window button), after the release and also while another finger holds the handle. */
    @Test fun aTapWhereTheBubbleShowsGoesToWhatIsBeneathIt() {
        var taps = 0
        show(beneath = { taps++ })
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeByFrame()
        // while the handle is held, a second finger taps on the bubble
        press(120f)
        val whileHeld = boundsOf(NavigationTags.SCRUBBER_BUBBLE).center
        compose.onRoot().performTouchInput {
            down(1, whileHeld)
            up(1)
        }
        compose.mainClock.advanceTimeBy(100)
        assertEquals("a second finger's tap on the bubble reached what is beneath", 1, taps)
        release()
        compose.mainClock.advanceTimeBy(300)
        assertEquals("the bubble is still there after the release", 1, bubbles().size)
        val afterRelease = boundsOf(NavigationTags.SCRUBBER_BUBBLE).center
        compose.onRoot().performTouchInput { click(afterRelease) }
        compose.mainClock.advanceTimeBy(100)
        assertEquals("and a tap on it after the release does too", 2, taps)
    }
}
