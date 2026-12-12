// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * Guards the fix of tk-e32e85151840 (rq-c99ccd98b913). The reading place changes with every scroll frame (the point on the page). A composable that READS it while composing is composed again at every
 * frame, and the page list and every visible page with it: that made the pages slow to scroll on a mid-range phone. Nothing else would notice it coming back, since every test would still pass.
 *
 * The viewer counts how often its composables are composed ([com.tworabbitssoftware.foldmark.feature.viewer.RecompositionProbe], debug and phoneTest builds only). The test scrolls the pages with real touches, inside one
 * page, and the counts must stay small while the place moves at least [MIN_PLACE_UPDATES] times.
 *
 * **Why the test moves the Compose clock itself:** under a Compose test rule the windows' frames run on the rule's clock, which only moves while the test thread waits for the rule. A touch made by a shell
 * command blocks that thread, so Compose would see the whole drag as one frame (the place was written once per drag). The test runs the swipe on another thread and moves the clock a frame at a time.
 */
@RunWith(AndroidJUnit4::class)
class RecompositionGuardInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() {
        resetApp(compose)
    }

    @After fun tearDown() {
        resetApp(compose)
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    /** A real swipe by the shell, while the Compose clock is moved a frame at a time on this thread. */
    private fun dragWithFrames(x: Int, fromY: Int, toY: Int) {
        val swipe = Thread { RealTouch.shell("input swipe $x $fromY $x $toY $DRAG_MILLIS") }
        swipe.start()
        while (swipe.isAlive) {
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(8)
        }
        swipe.join()
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
    }

    @Test fun scrollingThePagesDoesNotComposeTheViewerAgainAtEveryFrame() {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 12), displayName = "Cacak.pdf")
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(60_000) { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitUntil(30_000) { session.state.value is SessionState.Open }
            val probe = app().viewerStates.peek(MAIN_WINDOW)!!.recompositions

            // into the middle of the document, through the scrubber (an action of the screen reader: no touch); then let the pages, their text and their pictures settle
            compose.waitUntil(20_000) { present(NavigationTags.SCRUBBER) }
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
            compose.waitUntil(20_000) { session.place.value.page == 3 }
            var before = probe.report()
            val quiet = System.nanoTime() + 1_500_000_000L
            while (System.nanoTime() < quiet || probe.report() != before) {
                before = probe.report()
                Thread.sleep(300)
                compose.waitForIdle()
            }
            probe.clear()

            val list = compose.onNodeWithTag(ViewerTags.LIST).fetchSemanticsNode()
            val x = (list.positionOnScreen.x + list.size.width / 2f).toInt()
            val top = list.positionOnScreen.y
            val height = list.size.height
            val updates = AtomicInteger()
            val watcher = CoroutineScope(Dispatchers.Main).launch { session.place.collect { updates.incrementAndGet() } }
            try {
                // slow drags to and fro, always towards the middle of the page, so that the place stays on one page (a page change composes the viewer again, rightly). The run scripts turn the animations off,
                // which makes a fling end in one jump; a slow drag moves the place at every frame, as a finger does, and that is what the fault answered with a composition
                repeat(DRAGS) {
                    val forward = session.place.value.centerY < 0.5f
                    val from = if (forward) 0.62f else 0.45f
                    val to = if (forward) 0.45f else 0.62f
                    dragWithFrames(x, (top + height * from).toInt(), (top + height * to).toInt())
                }
                compose.waitForIdle()
            } finally {
                watcher.cancel()
            }
            val moved = updates.get()
            val counts = "$DRAGS drags, the place moved $moved times, composed: ${probe.report()}"
            android.util.Log.i("FOLDMARK-GUARD", counts) // for whoever reads the log of a green run
            assertTrue("the scrolling moved the place often enough to mean something ($counts)", moved >= MIN_PLACE_UPDATES)
            for (name in listOf("ViewerScreen", "ViewerBody", "PageList", "PageListContent")) {
                assertTrue("$name was composed ${probe.count(name)} times, more than $MAX_COMPOSITIONS: something reads the reading place while composing ($counts)", probe.count(name) <= MAX_COMPOSITIONS)
            }
        }
    }

    companion object {
        /** Slow real swipes to and fro on the page list, each [DRAG_MILLIS] long. */
        const val DRAGS = 10
        const val DRAG_MILLIS = 1_000

        /**
         * At least this many changes of the place, as seen by a collector, in [DRAGS] drags: without it a scroll that did not happen would pass. The place changes at each frame of a scroll, so a
         * composable that read it would be composed about this often (the fault: 30 compositions in 40 frames).
         */
        const val MIN_PLACE_UPDATES = 40

        /**
         * The most a composable may be composed in those drags. Measured on the fixed code: 2 for the viewer body, the page list and the page list's content over 10 flings and 105 frames (the figure of the fix).
         * Room is left for a page change, a page size that arrives, a notice; the fault gives about as many as there are frames, at least [MIN_PLACE_UPDATES].
         */
        const val MAX_COMPOSITIONS = 10
    }
}
