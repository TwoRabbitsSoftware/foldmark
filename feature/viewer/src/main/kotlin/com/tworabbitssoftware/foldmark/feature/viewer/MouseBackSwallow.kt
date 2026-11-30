// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

/**
 * Which Back is the mouse's. When the mouse's back button acts as the jump-back control, Android still makes a Back out of the same button (the system's back callback
 * runs when the button is **let go**), and that Back must do nothing; the next one is a real one (F-12, 07). WO-6 round 2 (NIT-2) made the window exact instead of a second
 * after the press:
 *
 * - from the press **until the release** (up to [HELD_MAX_NANOS], so a release that never arrives cannot hold a real Back for ever) the Back is the button's;
 * - for [AFTER_RELEASE_NANOS] after the release it still is (the key and the callback come a few milliseconds after);
 * - the first Back taken ends it, so one press swallows one Back.
 *
 * **The 2 s cap is a trade-off, kept on purpose** (the review's NIT-2): a button held longer than [HELD_MAX_NANOS] lets its own Back through, so the document closes after the jump-back. That is rare (a
 * mouse button is not held for seconds), and the alternative is worse: a release that never arrives (the pointer loop was cancelled, the window lost focus) would swallow a REAL Back for ever.
 */
class MouseBackSwallow(private val now: () -> Long = System::nanoTime) {
    private var pressedAt = 0L
    private var releasedAt = 0L
    private var held = false
    private var active = false

    /** The button went down and acted as the jump-back control. */
    fun pressed() {
        pressedAt = now()
        releasedAt = 0L
        held = true
        active = true
    }

    /** The button was let go. Ignored when no press of ours is on. */
    fun released() {
        if (!active || !held) return
        held = false
        releasedAt = now()
    }

    /** True if the Back that arrives now is the button's: it is swallowed, and the next one is not. */
    fun swallows(): Boolean {
        if (!active) return false
        val t = now()
        val mine = if (held) t - pressedAt in 0 until HELD_MAX_NANOS else t - releasedAt in 0 until AFTER_RELEASE_NANOS
        if (mine) {
            active = false // one press, one Back
        } else if (!held) {
            active = false // the time is over: nothing is waited for any more
        }
        return mine
    }

    companion object {
        const val HELD_MAX_NANOS = 2_000_000_000L
        const val AFTER_RELEASE_NANOS = 300_000_000L
    }
}
