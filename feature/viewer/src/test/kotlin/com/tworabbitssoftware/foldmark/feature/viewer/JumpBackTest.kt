// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import com.tworabbitssoftware.foldmark.core.model.Place
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-98, cycle 66: a step back ("Back to page ...", Alt+Left, the mouse's back button) made while a re-layout runs waits for it, and goes to the step's place in the new layout. */
@OptIn(ExperimentalCoroutinesApi::class)
class JumpBackTest {
    private fun place(page: Int) = Place(page, 0.5f, 0.25f, 1.5f)

    private fun history(): JumpHistory = JumpHistory().also {
        it.recordJump(place(3), 10)
        it.recordJump(place(10), 20)
    }

    @Test fun `with no re-layout running a step back is made at once, as it was`() = runTest {
        val jumps = history()
        val went = mutableListOf<Place>()
        assertTrue(JumpBack(jumps, RelayoutGate()).step(this, requireVisible = false) { went += it })
        assertEquals(listOf(place(10)), went)
        assertEquals("the step is off, the target is where the reader is", listOf(3, 10), jumps.pages())
    }

    @Test fun `a step back made while a re-layout runs waits, and then goes to the step's place in the new layout`() = runTest {
        val gate = RelayoutGate()
        val jumps = history()
        val went = mutableListOf<Place>()
        gate.lock.lock() // the re-layout runs: it asked for the pages [3, 10, 20]
        val taken = JumpBack(jumps, gate).step(this, requireVisible = false) { went += it }
        advanceUntilIdle()
        assertTrue("the press is taken", taken)
        assertTrue("nothing is made while the layout runs: $went", went.isEmpty())
        assertEquals("and no step is taken off, so the answers still match the steps", listOf(3, 10, 20), jumps.pages())
        jumps.remap(listOf(4, 11, 23)) // the layout ends: its answers are put in
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals("the step's place in the NEW layout", listOf(Place(11, 0.5f, 0f, 1.5f)), went)
        assertEquals(listOf(4, 11), jumps.pages())
    }

    @Test fun `with no step to go back to the press is not taken`() = runTest {
        val gate = RelayoutGate()
        val went = mutableListOf<Place>()
        assertFalse(JumpBack(JumpHistory(), gate).step(this, requireVisible = true) { went += it })
        gate.lock.lock()
        assertFalse("not even while a layout runs", JumpBack(JumpHistory(), gate).step(this, requireVisible = false) { went += it })
        gate.lock.unlock()
        advanceUntilIdle()
        assertTrue(went.isEmpty())
    }

    @Test fun `the keys and the mouse need the control to be showing, the control itself needs a step`() = runTest {
        val jumps = JumpHistory()
        jumps.recordJump(place(3), 10)
        jumps.clear() // the cross: no steps, no control
        assertFalse(JumpBack(jumps, RelayoutGate()).step(this, requireVisible = true) { })
        jumps.recordJump(place(3), 10)
        assertTrue(JumpBack(jumps, RelayoutGate()).step(this, requireVisible = true) { })
    }
}
