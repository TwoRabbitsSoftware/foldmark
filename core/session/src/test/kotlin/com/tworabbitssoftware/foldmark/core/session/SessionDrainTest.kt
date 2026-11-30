// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WO-20 round 3 (the reviewer's NIT-1 and NIT-2 of the round-2 review): the drain that makes an Undo, a Redo and a Save wait for a tool's queued edits **never gives up silently**, and an Undo made while a
 * Save that locks editing runs drains **after** that save, not before it (it was skipped then).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionDrainTest {
    private fun TestScope.open() = DocumentSession(DocumentId("doc-1"), FakeEngine(), this, null, retryDelayMillis = 10, edits = FakeLedger())

    @After fun reset() {
        DocumentSession.onDrainGivenUp = null
    }

    @Test fun `an Undo that gave up on a tool's queued edits says so, with who and how long`() = runTest {
        val s = open()
        s.open(noFile, null)
        s.drainLimitMillis = 50
        val told = mutableListOf<Pair<Any, Long>>()
        DocumentSession.onDrainGivenUp = { owner, waited -> told += owner to waited }
        val owner = Any()
        s.registerEditDrain(owner) { awaitCancellation() } // a tool whose queue never finishes
        assertEquals(0, s.drainsGivenUp.value)
        s.undo() // goes on after the limit
        assertEquals("counted", 1, s.drainsGivenUp.value)
        assertEquals("told, with the owner and the wait", listOf(owner to 50L), told)
        s.close()
    }

    @Test fun `a tool that finishes in time is not reported`() = runTest {
        val s = open()
        s.open(noFile, null)
        var told = 0
        DocumentSession.onDrainGivenUp = { _, _ -> told++ }
        var drained = 0
        s.registerEditDrain(Any()) { drained++ }
        s.undo()
        assertEquals(1, drained)
        assertEquals(0, told)
        assertEquals(0, s.drainsGivenUp.value)
        s.close()
    }

    @Test fun `an Undo made during a save that locks editing drains after the save, before it takes the lock`() = runTest {
        val s = open()
        s.open(noFile, null)
        val log = mutableListOf<String>()
        s.registerEditDrain(Any()) { log += "drain" }
        val gate = CompletableDeferred<Unit>()
        val saving = async { s.runSave { log += "save running"; gate.await(); log += "save done" } }
        advanceUntilIdle()
        assertTrue(s.saveInProgress.value)
        log.clear() // runSave drained once before it began: what counts is what follows
        val undoing = async { s.undo(); log += "undo done" }
        advanceUntilIdle()
        assertEquals("the Undo waits for the save and does not drain while the save runs", emptyList<String>(), log)
        assertFalse(undoing.isCompleted)
        gate.complete(Unit)
        saving.await()
        undoing.await()
        assertEquals("the save finished, then the Undo drained, then it was done", listOf("save done", "drain", "undo done"), log)
        s.close()
    }
}
