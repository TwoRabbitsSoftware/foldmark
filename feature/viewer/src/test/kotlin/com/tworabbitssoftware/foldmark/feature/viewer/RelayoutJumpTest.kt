// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** F-98, cycle 65: a jump made while a re-layout runs waits until the layout ends, and is made in the new layout. */
@OptIn(ExperimentalCoroutinesApi::class)
class RelayoutJumpTest {
    private val noExact: suspend (JumpTarget) -> Int? = { null }

    @Test fun `a jump with no re-layout running is made at once, as it was`() = runTest {
        val gate = RelayoutGate()
        val landed = mutableListOf<Int>()
        gate.whenLaidOut(this, JumpTarget.Number(7), { 30 }, noExact) { landed += it }
        assertEquals(listOf(7), landed)
    }

    @Test fun `a jump made while a re-layout runs is not made until it ends, and then lands in the new layout`() = runTest {
        val gate = RelayoutGate()
        var pages = 30 // the old layout
        val landed = mutableListOf<Int>()
        gate.lock.lock() // the re-layout begins
        gate.whenLaidOut(this, JumpTarget.Number(12), { pages }, noExact) { landed += it }
        advanceUntilIdle()
        assertTrue("nothing is made while the layout runs: $landed", landed.isEmpty())
        pages = 10 // the layout ends: fewer pages
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals("page 13 does not exist in the new layout: the last page", listOf(9), landed)
    }

    @Test fun `a link or the scrubber lands at the same share of the document in the new layout`() = runTest {
        val gate = RelayoutGate()
        var pages = 30
        val landed = mutableListOf<Int>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Share(15), { pages }, noExact) { landed += it }
        gate.whenLaidOut(this, JumpTarget.Last, { pages }, noExact) { landed += it }
        pages = 60
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals("the middle of 30 pages is the middle of 60; the last page is the last of 60, in the order they were asked", listOf(31, 59), landed)
    }

    @Test fun `a contents entry lands where the new layout's contents put it`() = runTest {
        val gate = RelayoutGate()
        var pages = 30
        val landed = mutableListOf<Int>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Entry("2/1", 15), { pages }, { t -> if (t is JumpTarget.Entry && t.path == "2/1") 41 else null }) { landed += it }
        pages = 60
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals(listOf(41), landed)
    }

    @Test fun `a contents entry whose outline cannot be read lands by its share`() = runTest {
        val gate = RelayoutGate()
        var pages = 30
        val landed = mutableListOf<Int>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Entry("0", 15), { pages }, noExact) { landed += it }
        pages = 60
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals(listOf(31), landed)
    }

    @Test fun `a link lands at its own destination found again in the new layout`() = runTest {
        val gate = RelayoutGate()
        var pages = 30
        val landed = mutableListOf<Int>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Link(15, "ch3.xhtml#target"), { pages }, { t -> if (t is JumpTarget.Link && t.destination == "ch3.xhtml#target") 52 else null }) { landed += it }
        pages = 60
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals("its own destination, not the share (31)", listOf(52), landed)
    }

    @Test fun `a link whose destination the engine cannot find, or that has none, lands by its share`() = runTest {
        val gate = RelayoutGate()
        var pages = 30
        val landed = mutableListOf<Int>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Link(15, "gone.xhtml#nowhere"), { pages }, noExact) { landed += it }
        gate.whenLaidOut(this, JumpTarget.Link(15, null), { pages }, { error("a link with no destination asks nothing") }) { landed += it }
        pages = 60
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals(listOf(31, 31), landed)
    }

    @Test fun `a link made with no re-layout running goes to its page at once`() = runTest {
        val landed = mutableListOf<Int>()
        RelayoutGate().whenLaidOut(this, JumpTarget.Link(12, "ch2.xhtml#a"), { 30 }, { error("nothing is asked when no layout runs") }) { landed += it }
        assertEquals(listOf(12), landed)
    }

    @Test fun `a jump is made while it holds the lock, so the next re-layout cannot begin between the jump and its step`() = runTest {
        val gate = RelayoutGate()
        val seen = mutableListOf<Boolean>()
        gate.lock.lock()
        gate.whenLaidOut(this, JumpTarget.Number(1), { 5 }, noExact) { seen += gate.lock.isLocked }
        gate.lock.unlock()
        advanceUntilIdle()
        assertEquals(listOf(true), seen)
    }

    @Test fun `where a jump lands`() {
        assertEquals(0, RelayoutJump.page(JumpTarget.Number(-3), 10, 20))
        assertEquals(19, RelayoutJump.page(JumpTarget.Last, 10, 20))
        assertEquals("no pages: the first", 0, RelayoutJump.page(JumpTarget.Share(4), 10, 0))
        assertEquals("the same layout: the same page", 4, RelayoutJump.page(JumpTarget.Share(4), 10, 10))
        assertEquals("the middle of the first tenth", 2, RelayoutJump.page(JumpTarget.Share(0), 10, 40))
        assertEquals("the middle of the last tenth", 38, RelayoutJump.page(JumpTarget.Share(9), 10, 40))
        assertEquals("a page past the old end is the old last page", 38, RelayoutJump.page(JumpTarget.Share(99), 10, 40))
        assertEquals("fewer pages: the same share", 5, RelayoutJump.page(JumpTarget.Share(25), 50, 10))
    }

    @Test fun `the outline path names an entry by its indices`() {
        val tree = listOf(
            com.tworabbitssoftware.foldmark.engine.api.OutlineEntry("A", 0),
            com.tworabbitssoftware.foldmark.engine.api.OutlineEntry("B", 4, listOf(com.tworabbitssoftware.foldmark.engine.api.OutlineEntry("B1", 5), com.tworabbitssoftware.foldmark.engine.api.OutlineEntry("B2", null))),
        )
        assertEquals(4, ContentsLogic.pageOfPath(tree, "1"))
        assertEquals(5, ContentsLogic.pageOfPath(tree, "1/0"))
        assertEquals("an entry that goes nowhere", null, ContentsLogic.pageOfPath(tree, "1/1"))
        assertEquals("no such entry", null, ContentsLogic.pageOfPath(tree, "2"))
        assertEquals(null, ContentsLogic.pageOfPath(tree, "x"))
        assertEquals(null, ContentsLogic.pageOfPath(null, "0"))
    }
}
