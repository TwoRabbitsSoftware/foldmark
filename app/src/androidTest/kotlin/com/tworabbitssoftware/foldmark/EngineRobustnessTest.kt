// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.mupdf.Deadlines
import com.tworabbitssoftware.foldmark.engine.mupdf.MuPdfEngine
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/** Failure paths of the real engine: a call that passes its deadline, a render that is cancelled, an engine that dies while a document opens. */
@RunWith(AndroidJUnit4::class)
class EngineRobustnessTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        scope.cancel()
        resetApp()
    }

    private fun heavyTile(page: Int = 0) = TileRequest(page, 8f, 0, 0, 512, 512)

    /**
     * A call that passes its deadline kills the engine process and counts as a death: the same path as a crash. The slow call is a fake that never returns
     * before its deadline (a hook that waits on a latch), not a render that is only sometimes slower than 1 ms: a small tile can finish in a millisecond.
     */
    @Test fun aCallThatPassesItsDeadlineKillsTheEngineAndTheNormalDeathPathTakesOver() = runBlocking {
        val hold = java.util.concurrent.CountDownLatch(1)
        val slow = java.util.concurrent.atomic.AtomicBoolean(false)
        val engine = MuPdfEngine(app(), Deadlines(tileMillis = 300), beforeEachCall = { if (slow.get()) hold.await() })
        try {
            val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
            val collector = scope.launch { engine.events.collect { events += it } }
            delay(100)
            val doc = engine.open(fixtureSource(Fixtures.PLAIN_TEXT), null) as OpenResult.Opened
            val oldPid = enginePid()!!
            slow.set(true) // from now on a call does not return until the test lets it go
            val thrown = assertThrows(EngineDiedException::class.java) { runBlocking { engine.renderTile(doc.handle, heavyTile()) } }
            slow.set(false)
            assertEquals("the exception names the process that was killed", doc.epoch, thrown.epoch)
            val deadline = System.currentTimeMillis() + 10_000
            while (events.none { it is EngineEvent.Died } && System.currentTimeMillis() < deadline) delay(20)
            collector.cancel()
            assertTrue("a Died event arrived: $events", events.any { it is EngineEvent.Died && it.epoch == doc.epoch })
            while (enginePid() == oldPid && System.currentTimeMillis() < deadline + 10_000) delay(20)
            assertNotEquals("the old engine process is gone", oldPid, enginePid())
            // the handle of the killed process is refused; a new open starts a new process, as after any death
            assertThrows(EngineDiedException::class.java) { runBlocking { engine.pageSize(doc.handle, 0) } }
            val again = engine.open(fixtureSource(Fixtures.PLAIN_TEXT), null) as OpenResult.Opened
            assertTrue(again.epoch > doc.epoch)
            assertTrue(engine.pageSize(again.handle, 0).widthPt > 100f)
        } finally {
            hold.countDown() // lets the abandoned call's worker thread go
            engine.shutdown()
        }
    }

    /** Cancelling the caller of a tile aborts the render in the engine, and the engine is free for the next call. */
    @Test fun cancellingATileCallAbortsTheRenderAndTheEngineStaysUsable() = runBlocking {
        val engine = app().engine
        val big = File("/data/local/tmp/big-1000p-100mb.pdf")
        val source = if (big.canRead()) fileSource(big) else fixtureSource(Fixtures.PLAIN_TEXT)
        val doc = engine.open(source, null) as OpenResult.Opened
        try {
            val started = System.nanoTime()
            engine.renderTile(doc.handle, heavyTile())
            val fullRender = System.nanoTime() - started
            val job = scope.launch { engine.renderTile(doc.handle, heavyTile()) }
            delay(1)
            val cancelledAt = System.nanoTime()
            job.cancel()
            job.join() // returns when the engine is free again
            val cancelledTook = System.nanoTime() - cancelledAt
            android.util.Log.i("FOLDMARK-WO1", "heavy tile ${millis(fullRender)}; cancelled call freed the engine after ${millis(cancelledTook)}")
            assertNotEquals("the engine process was not killed by the cancel", null, enginePid())
            withTimeout(5_000) {
                assertTrue(nonWhitePixels(engine.renderTile(doc.handle, TileRequest(0, 1.5f, 0, 0, 512, 512))) > 100)
            }
        } finally {
            engine.close(doc.handle)
        }
    }

    /**
     * The engine process is killed at different moments around an open. Whatever the timing, the session never throws, never stays at
     * Opening, and ends Open (after a reload) or Failed. (The kill cannot be placed exactly inside the engine's open; this tries eight timings.)
     */
    @Test fun killingTheEngineAroundAnOpenNeverLeavesTheSessionHalfWay() = runBlocking {
        val engine = app().engine
        val died = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val collector = scope.launch { engine.events.collect { died += it } }
        delay(100)
        // make sure a process exists to be killed
        (engine.open(fixtureSource(Fixtures.PLAIN_TEXT), null) as OpenResult.Opened).let { engine.close(it.handle) }
        val outcomes = mutableListOf<String>()
        for (i in 0 until 8) {
            val session = DocumentSession(DocumentId("Šabac $i"), engine, scope, null, retryDelayMillis = 50)
            val opening = scope.async { session.open(fixtureSource(Fixtures.PLAIN_TEXT), null) }
            delay(i * 3L)
            enginePid()?.let { android.os.Process.killProcess(it) }
            val result = withTimeout(60_000) { opening.await() } // does not throw
            // an open session may still be reloading after its own engine died: wait for it to settle
            withTimeout(60_000) {
                while (session.state.value.let { it is SessionState.Opening || it is SessionState.Reloading }) delay(20)
            }
            val settled = session.state.value
            assertTrue("session $i ended $settled after $result", settled is SessionState.Open || settled is SessionState.Failed)
            outcomes += "$i:${result::class.simpleName}/${settled::class.simpleName}"
            session.close()
        }
        collector.cancel()
        android.util.Log.i("FOLDMARK-WO1", "kill around open: $outcomes; died events: ${died.size}")
        assertTrue("the engine was killed at least once", died.isNotEmpty())
    }
}
