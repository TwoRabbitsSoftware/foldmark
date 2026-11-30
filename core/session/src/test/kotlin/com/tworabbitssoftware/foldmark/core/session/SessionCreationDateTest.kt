// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.InkPoint
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.withCreationTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **The date of a mark is the time it was first made, whatever happens to the document afterwards** (WO-18 follow-up, F-43): the session gives an add the time it is made, the journal keeps it, and a replay
 * of the journal (an engine that died and came back, an automatic-save swap, a Restore after the app was closed) hands the engine the same time, not the replay's. Sample text uses place names.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionCreationDateTest {
    private val quad = Quad(10f, 20f, 60f, 20f, 10f, 32f, 60f, 32f)
    private val colour = 0xFF1E88E5.toInt()

    private fun TestScope.session(engine: FakeEngine, ledger: FakeLedger = FakeLedger()) =
        DocumentSession(DocumentId("doc-1"), engine, this, null, retryDelayMillis = 10, edits = ledger).also { it.reloadHook = EngineReplay(engine) }

    @Test fun `an add is given the time it is made, and an add that has a time keeps it`() {
        val markup = EditOp.AddMarkup(0, MarkupKind.Underline, listOf(quad), colour, 1f, AnnotationId("fm-1"))
        assertEquals(0L, markup.createdAtMillis)
        assertEquals(1_700_000_000_000L, (markup.withCreationTime(1_700_000_000_000L) as EditOp.AddMarkup).createdAtMillis)
        val kept = markup.copy(createdAtMillis = 5L)
        assertEquals("a replayed add keeps its first time", 5L, (kept.withCreationTime(1_800_000_000_000L) as EditOp.AddMarkup).createdAtMillis)
        val move = EditOp.MoveAnnotation(0, AnnotationId("fm-1"), 1f, 1f)
        assertEquals("only an add has a creation time", move, move.withCreationTime(7L))
    }

    @Test fun `a mark made now is journaled with its time and a replay after the engine died hands the engine the same time`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger()
        val s = session(engine, ledger)
        s.open(noFile, null)
        val before = System.currentTimeMillis()
        s.perform(EditOp.AddMarkup(0, MarkupKind.Squiggly, listOf(quad), colour, 1f, AnnotationId("fm-m")))
        s.perform(EditOp.AddInk(0, listOf(listOf(InkPoint(5f, 5f), InkPoint(15f, 25f))), 0xFF000000.toInt(), 2f, 1f, AnnotationId("fm-i")))
        val after = System.currentTimeMillis()
        val madeMarkup = engine.createdAtOf.getValue("fm-m")
        val madeInk = engine.createdAtOf.getValue("fm-i")
        assertTrue("the time of the mark is the time it was made ($madeMarkup)", madeMarkup in before..after)
        assertTrue("so is the ink's ($madeInk)", madeInk in before..after)
        val journalled = kotlinx.coroutines.runBlocking { ledger.entriesAfterBase().map { it.op } }
        assertEquals("the journal holds the time", madeMarkup, (journalled[0] as EditOp.AddMarkup).createdAtMillis)
        assertEquals(madeInk, (journalled[1] as EditOp.AddInk).createdAtMillis)
        // time passes, the engine dies and the document is opened again from the journal: the marks get the time they were made, not this one
        engine.createdAtOf.clear()
        Thread.sleep(20)
        engine.emitDied()
        advanceUntilIdle()
        assertEquals("the replay of the markup keeps its first time", madeMarkup, engine.createdAtOf.getValue("fm-m"))
        assertEquals("the replay of the ink keeps its first time", madeInk, engine.createdAtOf.getValue("fm-i"))
        s.close()
    }

    @Test fun `a line of an older journal has no time and still replays`() = runTest {
        val engine = FakeEngine()
        val ledger = FakeLedger()
        ledger.append(EditOp.AddMarkup(0, MarkupKind.Underline, listOf(quad), colour, 1f, AnnotationId("fm-old")))
        val s = session(engine, ledger)
        s.open(noFile, null)
        assertEquals("no time was recorded: the engine is told 0 and uses the replay's time", 0L, engine.createdAtOf.getValue("fm-old"))
        s.close()
    }
}
