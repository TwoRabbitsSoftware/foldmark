// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The session keeps what the engine said about "repaired": the save step and the repaired hint read it from here. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepairedTest {
    private fun TestScope.session(engine: FakeEngine) = DocumentSession(DocumentId("Čačak"), engine, this, null, retryDelayMillis = 10)

    @Test fun `nothing is repaired before anything is open`() = runTest {
        assertFalse(session(FakeEngine()).wasRepaired.value)
    }

    @Test fun `a repaired file sets it`() = runTest {
        val s = session(FakeEngine())
        s.open(FakeFile(pages = 10, repaired = true), null)
        assertTrue(s.wasRepaired.value)
        s.close()
    }

    @Test fun `a good file leaves it false, also after a repaired one in another session`() = runTest {
        val engine = FakeEngine()
        val repaired = session(engine)
        repaired.open(FakeFile(pages = 10, repaired = true), null)
        val good = session(engine)
        good.open(FakeFile(pages = 3, repaired = false), null)
        assertTrue(repaired.wasRepaired.value)
        assertFalse(good.wasRepaired.value)
        repaired.close()
        good.close()
    }

    @Test fun `opening a good file in a session that held a repaired one clears it`() = runTest {
        val s = session(FakeEngine())
        s.open(FakeFile(pages = 10, repaired = true), null)
        s.open(FakeFile(pages = 3, repaired = false), null)
        assertFalse(s.wasRepaired.value)
        s.close()
    }

    @Test fun `a reload sets it from the new answer, both ways`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 10, repaired = true), null)
        assertTrue(s.wasRepaired.value)
        engine.repairedAnswers += false // the reopened document is not reported as repaired
        engine.emitDied()
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Open)
        assertFalse("the reload's answer is the one that counts", s.wasRepaired.value)
        engine.repairedAnswers += true
        engine.emitDied()
        advanceUntilIdle()
        assertTrue("and back", s.wasRepaired.value)
        s.close()
    }

    @Test fun `a reload of a repaired file keeps it true`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(FakeFile(pages = 10, repaired = true), null)
        engine.emitDied()
        advanceUntilIdle()
        assertTrue(s.state.value is SessionState.Open)
        assertTrue(s.wasRepaired.value)
        s.close()
    }

    @Test fun `it is false again after a close, a failed open or a password question`() = runTest {
        val s = session(FakeEngine())
        s.open(FakeFile(pages = 10, repaired = true), null)
        s.close()
        assertFalse(s.wasRepaired.value)
        val failing = FakeEngine().also { it.cannotOpenBecause = CannotOpenReason.Damaged }
        val t = session(failing)
        t.open(FakeFile(pages = 10, repaired = true), null)
        assertFalse(t.wasRepaired.value)
        val asking = session(FakeEngine(needsPassword = "secret"))
        asking.open(FakeFile(pages = 2, repaired = true), null)
        assertFalse(asking.wasRepaired.value)
    }
}
