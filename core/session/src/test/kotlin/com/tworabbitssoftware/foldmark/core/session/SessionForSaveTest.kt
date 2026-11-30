// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** What `data/save` needs from the session: a stable id, the working-copy path, and whether a write of a new version is running. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionForSaveTest {
    private fun TestScope.session(id: String = "Ottery St Catchpole") = DocumentSession(DocumentId(id), FakeEngine(), this, null, retryDelayMillis = 10)

    @Test fun `the session keeps the document id it was made with, through opens and reloads`() = runTest {
        val s = session("Čačak Ćuprija")
        assertEquals(DocumentId("Čačak Ćuprija"), s.id)
        s.open(noFile, null)
        assertEquals(DocumentId("Čačak Ćuprija"), s.id)
        s.close()
    }

    @Test fun `there is no working copy until data files attaches one, and the path is then readable`() = runTest {
        val s = session()
        assertNull(s.workingCopy.value)
        val copy = File("working-copies/Šabac.pdf")
        s.attachWorkingCopy(copy)
        assertSame(copy, s.workingCopy.value)
        val replaced = File("working-copies/Žabalj.pdf")
        s.attachWorkingCopy(replaced)
        assertSame(replaced, s.workingCopy.value)
    }

    @Test fun `no write is in flight at first`() = runTest {
        val s = session()
        assertFalse(s.writeInFlight.value)
        s.awaitNoWrite() // returns at once
    }

    @Test fun `a write is in flight exactly while the tracked block runs`() = runTest {
        val s = session()
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val write = async {
            s.trackWrite {
                started.complete(Unit)
                release.await()
                "written"
            }
        }
        started.await()
        assertTrue(s.writeInFlight.value)
        var done = false
        val waiter = launch { s.awaitNoWrite(); done = true }
        advanceUntilIdle()
        assertFalse("awaitNoWrite waits while the write runs", done)
        release.complete(Unit)
        assertEquals("written", write.await())
        waiter.join()
        assertTrue(done)
        assertFalse(s.writeInFlight.value)
    }

    @Test fun `a write that fails or is cancelled stops counting as in flight`() = runTest {
        val s = session()
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { s.trackWrite<Unit> { throw IOException("disk full") } } }
        assertFalse(s.writeInFlight.value)
        val hung = launch { s.trackWrite { CompletableDeferred<Unit>().await() } }
        advanceUntilIdle()
        assertTrue(s.writeInFlight.value)
        hung.cancel()
        advanceUntilIdle()
        assertFalse(s.writeInFlight.value)
    }

    @Test fun `two writes at once count as one in flight until both end`() = runTest {
        val s = session()
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val a = launch { s.trackWrite { first.await() } }
        val b = launch { s.trackWrite { second.await() } }
        advanceUntilIdle()
        first.complete(Unit)
        advanceUntilIdle()
        assertTrue("one write is still running", s.writeInFlight.value)
        second.complete(Unit)
        a.join(); b.join()
        assertFalse(s.writeInFlight.value)
    }
}
