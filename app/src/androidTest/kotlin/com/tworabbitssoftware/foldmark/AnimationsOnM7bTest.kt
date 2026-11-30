// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * WO-25 (M7b), spec 08 "Motion and timing", **the control**: with the phone's animator scale at 1 the thin bar of "Checking the saved file" and the spinner of SH-05 move, so the pictures of
 * [AnimationsRemovedM7bTest] can tell motion from stillness. Shown in [MotionOnActivity], a process of its own (see [Motion]): a whole suite runs this class and its twin in one go.
 */
class AnimationsOnM7bTest {
    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @Test fun withAnimationsOnTheCheckingBarMoves() = Motion.withAnimatorScale("1") {
        assertTrue("the thin bar of Checking keeps moving while the file is checked", Motion.screenMoves(MotionOnActivity::class.java, "checking"))
    }

    @Test fun withAnimationsOnTheShareSpinnerMoves() = Motion.withAnimatorScale("1") {
        assertTrue("the spinner of the share sheet turns", Motion.screenMoves(MotionOnActivity::class.java, "preparing"))
    }
}
