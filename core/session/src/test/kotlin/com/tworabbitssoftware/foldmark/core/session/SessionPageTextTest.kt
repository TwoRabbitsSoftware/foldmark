// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.PageText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** WO-9 round 2 (rq-6ad33d9895b2 MAJ-2a): the text of a page is read without the reload that other engine calls cause; a failure leaves the document as it was. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionPageTextTest {
    private fun TestScope.session(engine: FakeEngine) = DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10)

    @Test fun `the text of a page is what the engine reads, and says when it was cut short`() = runTest {
        val engine = FakeEngine()
        engine.textByPage[0] = PageText(emptyList(), truncated = true)
        val s = session(engine)
        s.open(noFile, null)
        assertTrue(s.pageText(0).truncated)
        s.close()
    }

    @Test fun `a page text that failed because the engine died does not reload the document, and is thrown for the page to show no text`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val opens = engine.openCalls
        engine.pageTextFailure = EngineDiedException()
        try {
            s.pageText(0)
            fail("a failed read is thrown")
        } catch (_: IOException) {
        }
        assertEquals("no second open: the document was not reloaded", opens, engine.openCalls)
        assertEquals("no reload was counted", 0, s.reloads.value)
        assertTrue("the document is still open", s.state.value is SessionState.Open)
        s.close()
    }

    @Test fun `a page text that failed for any other reason is thrown too, and nothing is reloaded`() = runTest {
        val engine = FakeEngine()
        val s = session(engine)
        s.open(noFile, null)
        val opens = engine.openCalls
        engine.pageTextFailure = IOException("the reply failed")
        try {
            s.pageText(1)
            fail("a failed read is thrown")
        } catch (e: IOException) {
            assertEquals("the reply failed", e.message)
        }
        assertEquals(opens, engine.openCalls)
        assertEquals(0, s.reloads.value)
        s.close()
    }
}
