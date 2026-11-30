// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * WO-25 (M7b), spec 08 "Motion and timing": with the phone's "Remove animations" on (the animator scale at 0) **the saving bar stays still**, and so does the spinner of SH-05. Shown in
 * [MotionRemovedActivity], a process of its own (see [Motion]), so this class and its twin [AnimationsOnM7bTest] both give a result in a whole suite. What moves in this seat's modules (read from
 * the code, `grep` of every animation call): only these two progress indicators, Material's sheet slide and ripple, and `animateScrollToItem` in the list of search results (a Compose scroll animation,
 * which the same setting turns into a jump).
 */
class AnimationsRemovedM7bTest {
    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @Test fun withRemoveAnimationsOnTheCheckingBarStaysStill() = Motion.withAnimatorScale("0") {
        assertFalse("with Remove animations on the thin bar of Checking stays still (spec 08)", Motion.screenMoves(MotionRemovedActivity::class.java, "checking"))
    }

    /**
     * The guard of [Motion.screenMoves] has its own test (the reviewer's probe, rq-6467a011a28c MIN-1): a host that shows NOTHING (a `WHAT` the host does not know) is not "still", it is a test that
     * saw nothing, and the check must fail instead of passing. If this ever fails, "stays still" passes for an empty screen again.
     */
    @Test fun anEmptyHostIsNotJudgedStillTheCheckFailsInstead() = Motion.withAnimatorScale("0") {
        var failure: AssertionError? = null
        try {
            Motion.screenMoves(MotionRemovedActivity::class.java, "nothing")
        } catch (e: AssertionError) {
            failure = e
        }
        assertTrue("the check failed for an empty host (it must not pass)", failure != null)
        assertTrue("it failed because nothing was drawn: ${failure?.message}", failure?.message?.contains("not drawn") == true)
    }

    @Test fun withRemoveAnimationsOnTheShareSpinnerStaysStill() = Motion.withAnimatorScale("0") {
        assertFalse("with Remove animations on the spinner of the share sheet stays still", Motion.screenMoves(MotionRemovedActivity::class.java, "preparing"))
    }
}
