// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.data.files.isSeekable
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/** WO-1: the engine API against the real MuPDF engine in its own process, with the app's one engine connection. */
@RunWith(AndroidJUnit4::class)
class EngineInstrumentedTest {
    private val engine get() = app().engine
    private val handles = Collections.synchronizedList(mutableListOf<DocumentHandle>())

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        runBlocking { handles.toList().forEach { runCatching { engine.close(it) } } }
        resetApp()
    }

    private fun tile(page: Int = 0, scale: Float = 1.5f, left: Int = 0, top: Int = 0, w: Int = 512, h: Int = 512) =
        TileRequest(page, scale, left, top, w, h)

    /** Opens [name]; the handle is closed again after the test. */
    private fun open(name: String, password: String? = null): OpenResult =
        runBlocking { engine.open(fixtureSource(name), password) }.also { if (it is OpenResult.Opened) handles += it.handle }

    private fun opened(name: String) = open(name) as OpenResult.Opened

    @Test fun opensARealFileDrawsATileAndCloses() = runBlocking {
        val doc = opened(Fixtures.PLAIN_TEXT)
        assertEquals(3, doc.pageCount)
        val size = engine.pageSize(doc.handle, 0)
        assertEquals(595.3f, size.widthPt, 1f)
        assertEquals(841.9f, size.heightPt, 1f)
        val bitmap = engine.renderTile(doc.handle, tile())
        assertEquals(512, bitmap.width)
        assertEquals(512, bitmap.height)
        assertTrue("the tile is drawn, not blank", nonWhitePixels(bitmap) > 300)
        engine.close(doc.handle)
    }

    @Test fun aSmallerTileAtAnOffsetIsTheSamePictureAsThatPartOfALargerTile() = runBlocking {
        val doc = opened(Fixtures.PLAIN_TEXT)
        val big = engine.renderTile(doc.handle, tile(left = 0, top = 0, w = 512, h = 512))
        val small = engine.renderTile(doc.handle, tile(left = 128, top = 96, w = 256, h = 200))
        val crop = Bitmap.createBitmap(big, 128, 96, 256, 200)
        assertTrue("tile offsets line up", crop.sameAs(small))
    }

    @Test fun aPasswordFileAsksThenRefusesThenOpens() = runBlocking {
        assertEquals(OpenResult.NeedsPassword, open(Fixtures.PASSWORD_USER))
        assertEquals(OpenResult.WrongPassword, open(Fixtures.PASSWORD_USER, "wrong"))
        val doc = open(Fixtures.PASSWORD_USER, Fixtures.PASSWORD) as OpenResult.Opened
        assertTrue(nonWhitePixels(engine.renderTile(doc.handle, tile())) > 300)
    }

    @Test fun aPageThatDoesNotExistIsAnErrorNotACrash() = runBlocking {
        val doc = opened(Fixtures.PLAIN_TEXT)
        assertThrows(java.io.IOException::class.java) { runBlocking { engine.pageSize(doc.handle, 99) } }
        assertThrows(java.io.IOException::class.java) { runBlocking { engine.renderTile(doc.handle, tile(page = 99)) } }
        // the engine still works afterwards
        assertTrue(nonWhitePixels(engine.renderTile(doc.handle, tile())) > 300)
    }

    @Test fun damagedFilesOpenOrFailCleanlyAndNeverTakeTheEngineDown() = runBlocking {
        for (name in listOf(Fixtures.BROKEN_XREF, Fixtures.TRUNCATED, Fixtures.OWNER_RESTRICTED, Fixtures.CJK, Fixtures.SCANNED_IMAGE, Fixtures.JS_FORM)) {
            val result = open(name)
            Log.i("FOLDMARK-WO1", "fixture $name -> $result")
            assertTrue("$name: $result", result is OpenResult.Opened || result is OpenResult.Failed)
            if (result is OpenResult.Opened) assertNotNull(engine.renderTile(result.handle, tile()))
        }
        assertNotNull("the engine process is still there", enginePid())
    }

    /** The engine reads through its own descriptor path first; when that cannot be reopened (here: the file is made unreadable after it was opened) it reads through a Java stream. */
    @Test fun whenThePathCannotBeReopenedTheStreamOverTheDescriptorIsUsed() = runBlocking {
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "stream-fallback"))
        val source = FdProvider {
            val pfd = ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            copy.setReadable(false, false) // an open descriptor still works; opening the path again does not
            pfd
        }
        try {
            val doc = engine.open(source, null) as OpenResult.Opened
            handles += doc.handle
            assertEquals(3, doc.pageCount)
            assertTrue(nonWhitePixels(engine.renderTile(doc.handle, tile())) > 300)
        } finally {
            copy.setReadable(true, false)
            copy.delete()
        }
    }

    @Test fun aPipeIsRefusedAsNotSeekableAndARealFileIsAccepted() {
        val pipe = ParcelFileDescriptor.createPipe()
        try {
            assertTrue("a pipe cannot seek", !pipe[0].isSeekable())
        } finally {
            pipe.forEach { it.close() }
        }
        val file = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "seekable"))
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { assertTrue("a file can seek", it.isSeekable()) }
    }

    @Test fun aFileThatIsNotAPdfFailsCleanlyAndSaysWhy() = runBlocking {
        val junk = File(app().cacheDir, "not-a-pdf.pdf").apply { writeText("this is not a pdf at all") }
        assertEquals(OpenResult.Failed(CannotOpenReason.NotAPdf), engine.open(fileSource(junk), null))
        val empty = File(app().cacheDir, "empty.pdf").apply { writeBytes(ByteArray(0)) }
        assertEquals(OpenResult.Failed(CannotOpenReason.Empty), engine.open(fileSource(empty), null))
        assertNotNull(enginePid())
    }

    // ---------------------------------------------------------------- several documents at once

    @Test fun twoDocumentsAreOpenAtOnceAndEachDrawsItsOwnPages() = runBlocking {
        val a = opened(Fixtures.PLAIN_TEXT)
        val b = opened(Fixtures.SCANNED_IMAGE)
        assertNotEquals("each document has its own handle", a.handle, b.handle)
        assertEquals(3, a.pageCount)
        assertEquals(1, b.pageCount)
        val firstOfA = engine.renderTile(a.handle, tile())
        val firstOfB = engine.renderTile(b.handle, tile())
        assertFalse("the two documents look different", firstOfA.sameAs(firstOfB))
        // drawing one after the other, in any order, gives the same pictures again
        assertTrue(firstOfA.sameAs(engine.renderTile(a.handle, tile())))
        assertTrue(firstOfB.sameAs(engine.renderTile(b.handle, tile())))
        assertTrue(firstOfA.sameAs(engine.renderTile(a.handle, tile())))
    }

    @Test fun closingOneDocumentLeavesTheOtherOpen() = runBlocking {
        val a = opened(Fixtures.PLAIN_TEXT)
        val b = opened(Fixtures.SCANNED_IMAGE)
        engine.close(a.handle)
        assertTrue("the other document still draws", nonWhitePixels(engine.renderTile(b.handle, tile())) > 300)
        assertThrows("the closed one is gone", java.io.IOException::class.java) { runBlocking { engine.renderTile(a.handle, tile()) } }
        engine.close(a.handle) // closing again is harmless
        assertTrue(engine.pageSize(b.handle, 0).widthPt > 100f)
    }

    /** The write runs under the call guard with the write deadline: it works, and a failed one is typed and leaves the engine fine (more in EditPipelineInstrumentedTest). */
    @Test fun aWriteWorksAndAFailedWriteIsTypedAndLeavesTheEngineWorking() = runBlocking {
        val doc = opened(Fixtures.PLAIN_TEXT)
        val out = File(app().cacheDir, "pending-Šabac.pdf")
        try {
            val written = engine.writeNewVersion(doc.handle, out)
            assertTrue(written.reopenedOk)
            assertEquals(out.length(), written.sizeBytes)
        } finally {
            out.delete()
        }
        val failure = assertThrows(com.tworabbitssoftware.foldmark.engine.api.WriteFailedException::class.java) {
            runBlocking { engine.writeNewVersion(doc.handle, File("/system/foldmark-never.pdf")) }
        }
        assertEquals(com.tworabbitssoftware.foldmark.engine.api.WriteFailure.ReadOnly, failure.reason)
        assertTrue("the engine was not killed by it", nonWhitePixels(engine.renderTile(doc.handle, tile())) > 300)
    }

    // ---------------------------------------------------------------- the engine process dies

    /**
     * The kill comes from inside the test (`Process.killProcess` on the engine's pid, same app user), which works on Android 10 as well
     * as on Android 17, so `adb root` is not needed. A short render finishes before a kill, so tiles are drawn back to back on
     * another thread, and the kill comes after twenty of them; the call that was running when the process died must fail with
     * [EngineDiedException].
     */
    @Test fun killingTheEngineWhileTilesAreBeingDrawnFailsTheCallThatWasRunning() {
        val doc = opened(Fixtures.PLAIN_TEXT)
        val oldPid = enginePid()!!
        val drawn = java.util.concurrent.atomic.AtomicInteger()
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val drawer = Thread {
            try {
                while (true) {
                    runBlocking { engine.renderTile(doc.handle, tile(scale = 3f)) }
                    drawn.incrementAndGet()
                }
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        drawer.start()
        val deadline = System.currentTimeMillis() + 20_000
        while (drawn.get() < 20 && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertTrue("tiles were being drawn before the kill", drawn.get() >= 20)
        Process.killProcess(oldPid)
        drawer.join(10_000)
        assertTrue("the drawing stopped because of the kill: ${failure.get()}", failure.get() is EngineDiedException)
        // and the next open starts a new process
        val reopened = open(Fixtures.PLAIN_TEXT)
        assertTrue(reopened is OpenResult.Opened)
        assertNotEquals(oldPid, enginePid())
    }

    @Test fun killingTheEngineIsReportedAndEveryOldHandleIsRefused() = runBlocking {
        val first = opened(Fixtures.PLAIN_TEXT)
        val other = opened(Fixtures.SCANNED_IMAGE)
        val oldPid = enginePid()!!
        val events = Collections.synchronizedList(mutableListOf<EngineEvent>())
        val job = CoroutineScope(Dispatchers.Default).launch { engine.events.collect { events += it } }
        Thread.sleep(100)
        Process.killProcess(oldPid)
        val deadline = System.currentTimeMillis() + 10_000
        while (events.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        job.cancel()
        assertTrue("a Died event arrived: $events", events.any { it is EngineEvent.Died && it.epoch == first.epoch })
        // every handle of the dead process is invalid, not only the one that was in use
        assertThrows(EngineDiedException::class.java) { runBlocking { engine.renderTile(first.handle, tile()) } }
        assertThrows(EngineDiedException::class.java) { runBlocking { engine.pageSize(other.handle, 0) } }
        assertThrows(EngineDiedException::class.java) { runBlocking { engine.writeNewVersion(first.handle, File(app().cacheDir, "pending.pdf")) } }
        val second = opened(Fixtures.PLAIN_TEXT)
        assertTrue("a newer process", second.epoch > first.epoch)
        assertNotEquals(oldPid, enginePid())
        assertTrue(nonWhitePixels(engine.renderTile(second.handle, tile())) > 300)
        // the old handle stays refused although a new process runs
        assertThrows(EngineDiedException::class.java) { runBlocking { engine.renderTile(first.handle, tile()) } }
        engine.close(first.handle) // closing a dead handle does nothing and does not throw
    }

    /** First-page time, engine path: open the file by descriptor in the engine process, then draw the first 512-pixel tile. Comparison only. */
    @Test fun firstPageTime() = runBlocking {
        val big = File("/data/local/tmp/big-1000p-100mb.pdf")
        val source = if (big.canRead()) fileSource(big) else fixtureSource(Fixtures.PLAIN_TEXT)
        val label = if (big.canRead()) "100 MB 1000-page file in place" else "plain-text.pdf"
        fun once(): Long {
            val t0 = System.nanoTime()
            val r = runBlocking { engine.open(source, null) }
            check(r is OpenResult.Opened)
            val size = runBlocking { engine.pageSize(r.handle, 0) }
            val scale = 1080f / size.widthPt
            runBlocking { engine.renderTile(r.handle, TileRequest(0, scale, 0, 0, 512, 512)) }
            val elapsed = System.nanoTime() - t0
            runBlocking { engine.close(r.handle) }
            return elapsed
        }
        once() // starts the engine process; not counted
        val warm = LongArray(9) { once() }
        val text = "first page ($label): warm engine process: median ${millis(median(warm))} (min ${millis(warm.min())}, max ${millis(warm.max())})"
        Log.i("FOLDMARK-WO1", text)
        File(app().filesDir, "out").apply { mkdirs() }.resolve("wo1-first-page.txt").appendText(text + "\n")
    }
}
