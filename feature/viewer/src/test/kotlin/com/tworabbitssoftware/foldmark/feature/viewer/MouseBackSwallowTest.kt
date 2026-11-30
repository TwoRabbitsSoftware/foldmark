// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WO-6 round 2, NIT-2: the Back that Android makes from a mouse's back button is swallowed, exactly, and a real Back is never lost. */
class MouseBackSwallowTest {
    private var time = 1_000_000_000L
    private val swallow = MouseBackSwallow { time }
    private fun advanceMillis(ms: Long) {
        time += ms * 1_000_000L
    }

    @Test fun `with no mouse press a Back is a real Back`() {
        assertFalse(swallow.swallows())
    }

    @Test fun `the Back that comes when the button is let go is swallowed, and only that one`() {
        swallow.pressed()
        advanceMillis(80)
        swallow.released()
        advanceMillis(20)
        assertTrue("the button's Back", swallow.swallows())
        assertFalse("the next Back is the person's", swallow.swallows())
    }

    @Test fun `a slow click, held for a second and a half, still has its Back swallowed`() {
        swallow.pressed()
        advanceMillis(1_500)
        swallow.released()
        advanceMillis(10)
        assertTrue(swallow.swallows())
    }

    @Test fun `a Back long after the release is a real one, so it is not lost`() {
        swallow.pressed()
        advanceMillis(50)
        swallow.released()
        advanceMillis(400)
        assertFalse("more than 300 ms after the release", swallow.swallows())
    }

    @Test fun `a release that never comes does not hold a real Back for ever`() {
        swallow.pressed()
        advanceMillis(2_500)
        assertFalse(swallow.swallows())
    }

    @Test fun `a release with no press of ours changes nothing`() {
        swallow.released()
        assertFalse(swallow.swallows())
    }

    @Test fun `two presses in a row swallow one Back each`() {
        for (i in 0 until 2) {
            swallow.pressed()
            advanceMillis(50)
            swallow.released()
            advanceMillis(10)
            assertTrue("press ${i + 1}", swallow.swallows())
            advanceMillis(500)
        }
    }
}
