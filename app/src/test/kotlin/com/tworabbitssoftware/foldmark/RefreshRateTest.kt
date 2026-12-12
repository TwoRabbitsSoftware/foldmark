// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.view.KeyEvent
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** NFR-14's choice of rate and its timing, on a pretend clock. */
class RefreshRateTest {
    /** A clock, the screen's highest rate (which a test may change, as a fold does), the changes of what is asked with their times, and the one timer. */
    private class Phone {
        var time = 10_000L
        var screen = 120f
        var reads = 0
        val changes = ArrayList<Pair<Long, Float>>()
        private var timerAt: Long? = null
        val request: RefreshAsk = RefreshAsk({ time }, { reads++; screen }, { changes += time to it }, { timerAt = time + it })

        /** Lets [millis] pass, running the timer when it falls due. */
        fun pass(millis: Long) {
            val end = time + millis
            while (true) {
                val due = timerAt?.takeIf { it <= end } ?: break
                time = due
                timerAt = null
                request.check()
            }
            time = end
        }

        /** [count] frames, one every [gap] ms, as an animation draws them. */
        fun frames(count: Int, gap: Long = 16) = repeat(count) {
            pass(gap)
            request.frame()
        }

        fun rates() = changes.map { it.second }
    }

    /** Stands for the phone's own overscroll: it writes down what it was given. */
    private class PlatformOverscroll : OverscrollEffect {
        val calls = ArrayList<String>()
        override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
            calls += "scroll ${delta.y}"
            return performScroll(delta) / 2f
        }

        override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
            calls += "fling ${velocity.y}"
            performFling(velocity)
        }

        override var isInProgress = false
        override val node: DelegatableNode = object : Modifier.Node() {}
    }

    @Test fun theScrollReportPassesEverythingOnToThePhonesOwnOverscrollSoItsLookStays() {
        val platform = PlatformOverscroll()
        var reports = 0
        val factory = object : OverscrollFactory {
            override fun createOverscrollEffect(): OverscrollEffect = platform
            override fun hashCode() = 1
            override fun equals(other: Any?) = other === this
        }
        val report: () -> Unit = { reports++ }
        val effect = ReportingOverscrollFactory(factory, report).createOverscrollEffect()

        val used = effect.applyToScroll(Offset(0f, 40f), NestedScrollSource.UserInput) { it }
        assertEquals("what the platform's effect answers", 20f, used.y, 0f)
        runBlocking { effect.applyToFling(Velocity(0f, 900f)) { it } }
        assertEquals(listOf("scroll 40.0", "fling 900.0"), platform.calls)
        assertEquals("a scroll, and a fling's start and end", 3, reports)
        assertSame("the platform draws its own stretch", platform.node, effect.node)
        platform.isInProgress = true
        assertEquals(true, effect.isInProgress)

        // equal for the same platform factory and report, so that Compose keeps its effects across recompositions
        assertEquals(ReportingOverscrollFactory(factory, report), ReportingOverscrollFactory(factory, report))
        assertNotEquals(ReportingOverscrollFactory(factory, report), ReportingOverscrollFactory(factory) {})
    }

    @Test fun theHighestRateOfTheResolutionInUseIsChosen() {
        val now = ScreenMode(1080, 2400, 60f)
        val modes = listOf(ScreenMode(1080, 2400, 60f), ScreenMode(1080, 2400, 120f), ScreenMode(1080, 2400, 90f))
        assertEquals(120f, highestRate(now, modes), 0f)
    }

    @Test fun aModeAtAnotherResolutionIsNeverChosen() {
        val now = ScreenMode(1440, 3200, 60f)
        val modes = listOf(ScreenMode(1440, 3200, 60f), ScreenMode(1440, 3200, 90f), ScreenMode(1080, 2400, 144f), ScreenMode(1440, 2400, 165f), ScreenMode(1080, 3200, 120f))
        assertEquals(90f, highestRate(now, modes), 0f)
        assertEquals("no mode listed: the one in use", 60f, highestRate(now, emptyList()), 0f)
    }

    @Test fun onAtTheFirstTouchAndOffHalfASecondAfterTheLast() {
        val phone = Phone()
        phone.request.input()
        assertEquals("asked at the touch itself", listOf(120f), phone.rates())
        repeat(100) { phone.pass(8); phone.request.input() }
        phone.request.input()
        val lifted = phone.time
        phone.pass(HOLD_MILLIS - 1)
        assertEquals("one change so far", listOf(120f), phone.rates())
        phone.pass(1)
        assertEquals("one on, one off", listOf(120f, 0f), phone.rates())
        assertEquals(lifted + HOLD_MILLIS, phone.changes.last().first)
        phone.pass(60_000)
        assertEquals(2, phone.changes.size)
    }

    /** One finger's event at ([x], [y]) as the controller handles it: asks only if it counts. */
    private fun Phone.finger(movement: TouchMovement, x: Float, y: Float, move: Boolean = true) {
        if (movement.counts(move, 1, { 0 }, { x }, { y })) request.input()
    }

    @Test fun aRestingThumbsStillMovesDoNotKeepTheRequest() {
        val phone = Phone()
        val movement = TouchMovement(3f)
        phone.finger(movement, 500f, 900f, move = false) // down
        repeat(300) { // 4.8 s of a thumb that rests: its moves jitter within the slop
            phone.pass(16)
            phone.finger(movement, 500f + (it % 3) - 1, 900f + (it % 2))
        }
        assertEquals("on at the touch, off while the thumb still rests", listOf(120f, 0f), phone.rates())
        assertEquals(HOLD_MILLIS, phone.changes.last().first - phone.changes.first().first)
        phone.finger(movement, 500f, 940f) // it moves again
        assertEquals(listOf(120f, 0f, 120f), phone.rates())
    }

    @Test fun aSlowDragKeepsTheRequestThroughout() {
        val phone = Phone()
        val movement = TouchMovement(3f)
        phone.finger(movement, 500f, 900f, move = false)
        for (i in 1..200) { // 1 px every 16 ms: each single step is within the slop, the drag is not still
            phone.pass(16)
            phone.finger(movement, 500f, 900f - i)
        }
        phone.finger(movement, 500f, 700f, move = false) // up
        phone.pass(HOLD_MILLIS)
        assertEquals(listOf(120f, 0f), phone.rates())
    }

    @Test fun aSecondFingerThatMovesCountsWhileTheFirstRests() {
        val movement = TouchMovement(3f)
        fun two(y: Float) = movement.counts(true, 2, { it }, { 100f }, { if (it == 0) 100f else y })
        assertEquals("a finger not seen before counts", true, two(500f))
        assertEquals("both still", false, two(501f))
        assertEquals("the second one moves", true, two(520f))
    }

    @Test fun framesKeepAFlingsRunOutSmoothAfterTheFingerLifts() {
        val phone = Phone()
        phone.request.input()
        phone.request.input()
        phone.frames(90) // about 1.4 s of frames
        assertEquals("still asking", listOf(120f), phone.rates())
        phone.pass(HOLD_MILLIS)
        assertEquals(listOf(120f, 0f), phone.rates())
    }

    @Test fun anEndlessAnimationNeverKeepsTheRequestOn() {
        val phone = Phone()
        phone.request.input()
        phone.request.input()
        val lifted = phone.time
        phone.frames(2_000) // a spinner: about 32 s of frames with no input
        assertEquals("one on, one off", listOf(120f, 0f), phone.rates())
        val off = phone.changes.last().first
        assertEquals("off about ${FRAMES_COUNT_MILLIS + HOLD_MILLIS} ms after the lift, not when the spinner ends", (FRAMES_COUNT_MILLIS + HOLD_MILLIS).toFloat(), (off - lifted).toFloat(), 20f)
    }

    @Test fun framesWithNoInputAtAllAskForNothing() {
        val phone = Phone()
        phone.frames(500)
        assertEquals(emptyList<Float>(), phone.rates())
    }

    @Test fun framesLongAfterTheLastInputAreIgnored() {
        val phone = Phone()
        phone.request.input()
        phone.pass(FRAMES_COUNT_MILLIS + 1)
        phone.frames(100)
        assertEquals(listOf(120f, 0f), phone.rates())
    }

    @Test fun framesKeepARequestButNeverStartOne() {
        val phone = Phone()
        phone.request.input()
        phone.pass(800) // the request has ended
        phone.frames(60) // an animation that starts a moment later, still within 2 s of the input
        phone.pass(2_000)
        assertEquals("one change on and one off", listOf(120f, 0f), phone.rates())
    }

    @Test fun aFrameNowAndThenDoesNotKeepTheRequest() {
        val phone = Phone()
        phone.request.input()
        val at = phone.time
        repeat(10) { phone.pass(FRAME_GAP_MILLIS + 20); phone.request.frame() } // a cursor's blink, a clock: never in a run
        assertEquals(listOf(120f, 0f), phone.rates())
        assertEquals("off half a second after the input", HOLD_MILLIS, phone.changes.last().first - at)
    }

    @Test fun aFoldInTheMiddleOfAGestureTakesTheNewScreensRate() {
        val phone = Phone()
        phone.request.input()
        phone.screen = 90f // the other screen of a foldable
        phone.request.displayChanged()
        phone.request.input()
        phone.pass(HOLD_MILLIS)
        assertEquals(listOf(120f, 90f, 0f), phone.rates())
    }

    /** Reading the rate asks the system: once when the request switches on, and again only when the screen changes. */
    @Test fun theRateIsReadOncePerGestureAndAgainAfterADisplayChange() {
        val phone = Phone()
        phone.request.input()
        repeat(100) { phone.pass(8); phone.request.input() } // moves
        phone.frames(60) // and a fling's run-out
        assertEquals("one read for the whole gesture", 1, phone.reads)
        phone.screen = 90f
        phone.request.displayChanged()
        assertEquals(2, phone.reads)
        repeat(20) { phone.pass(8); phone.request.input() }
        assertEquals(2, phone.reads)
        assertEquals(90f, phone.request.asked, 0f)
        phone.pass(5_000)
        phone.request.displayChanged() // at rest: nothing to follow
        assertEquals(2, phone.reads)
        phone.request.input()
        assertEquals("the next gesture reads it again", 3, phone.reads)
    }

    @Test fun aFingerThatGoesDownAndStaysStillAsksForNothingTwoSecondsLater() {
        val phone = Phone()
        phone.request.input() // down
        phone.pass(2_000) // no event at all
        assertEquals(listOf(120f, 0f), phone.rates())
        assertEquals(HOLD_MILLIS, phone.changes.last().first - phone.changes.first().first)
    }

    @Test fun aScreenWithOneRateIsToldApart() {
        assertEquals(true, isOneRate(listOf(60f)))
        assertEquals("59.94 and 60 are one rate", true, isOneRate(listOf(60f, 59.94f)))
        assertEquals(false, isOneRate(listOf(60f, 90f)))
        assertEquals(false, isOneRate(listOf(120f, 60f, 120f)))
        val now = ScreenMode(1080, 2400, 60f)
        assertEquals("another resolution's rate does not count", true, isOneRate(ratesAt(now, listOf(now, ScreenMode(720, 1600, 120f)))))
    }

    @Test fun theVolumeAndPowerKeysDoNotCount() {
        for (quiet in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER)) assertEquals("key $quiet", false, keyCounts(quiet))
        for (moving in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_TAB)) assertEquals("key $moving", true, keyCounts(moving))
    }

    @Test fun leavingTheWindowAsksForNothingAtOnceAndForgetsTheInput() {
        val phone = Phone()
        phone.request.input()
        phone.request.stop()
        assertEquals(listOf(120f, 0f), phone.rates())
        phone.frames(10) // back in front, frames alone
        phone.pass(5_000)
        assertEquals(listOf(120f, 0f), phone.rates())
        phone.request.input()
        phone.pass(5_000)
        assertEquals("the next input works as before", listOf(120f, 0f, 120f, 0f), phone.rates())
    }
}
