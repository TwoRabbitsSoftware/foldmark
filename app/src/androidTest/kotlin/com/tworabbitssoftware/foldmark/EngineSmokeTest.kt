// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineDiedException
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The few things that must also work in the R8-shrunk phoneTest build, where MuPDF's native code and the engine service can break:
 * the engine process starts, opens a file, draws, reports a repaired file, holds two documents, and comes back after being killed. It needs no
 * test file provider (the PDFs are copied to the app's cache), so it can run against a build that does not contain one.
 */
@RunWith(AndroidJUnit4::class)
class EngineSmokeTest {
    private val engine get() = app().engine
    private val copies = mutableListOf<File>()
    private val handles = Collections.synchronizedList(mutableListOf<DocumentHandle>())

    @After fun tearDown() {
        runBlocking { handles.toList().forEach { runCatching { engine.close(it) } } }
        copies.forEach { it.delete() }
    }

    /**
     * The PDFs are read from whichever APK holds them (the test APK in the phoneTest build, the app in the debug build, where the shared
     * test provider brings them) and copied into the app's cache, where the app can open them.
     */
    private fun source(name: String): FdProvider {
        val directory = File(app().cacheDir, "smoke")
        val file = try {
            Fixtures.copyTo(InstrumentationRegistry.getInstrumentation().context, name, directory)
        } catch (_: java.io.FileNotFoundException) {
            Fixtures.copyTo(app(), name, directory)
        }
        copies += file
        return fileSource(file)
    }

    private fun open(name: String, password: String? = null) = runBlocking { engine.open(source(name), password) }
        .also { if (it is OpenResult.Opened) handles += it.handle }

    private fun tile(scale: Float = 1.5f) = TileRequest(0, scale, 0, 0, 512, 512)

    @Test fun theEngineProcessOpensAFileAndDrawsATile() = runBlocking {
        val opened = open(Fixtures.PLAIN_TEXT) as OpenResult.Opened
        assertEquals(3, opened.pageCount)
        assertEquals(false, opened.wasRepaired)
        assertNotEquals("the engine is not in the app process", Process.myPid(), enginePid())
        assertTrue("the tile is drawn, not blank", nonWhitePixels(engine.renderTile(opened.handle, tile())) > 300)
    }

    @Test fun twoDocumentsAreOpenAtOnce() = runBlocking {
        val a = open(Fixtures.PLAIN_TEXT) as OpenResult.Opened
        val b = open(Fixtures.SCANNED_IMAGE) as OpenResult.Opened
        assertTrue(nonWhitePixels(engine.renderTile(a.handle, tile())) > 300)
        assertTrue(nonWhitePixels(engine.renderTile(b.handle, tile())) > 300)
        engine.close(a.handle)
        assertTrue("the other one stays open", nonWhitePixels(engine.renderTile(b.handle, tile())) > 300)
    }

    @Test fun aDamagedFileIsReportedAsRepairedAndAFormWithScriptsOpens() = runBlocking {
        assertEquals(true, (open(Fixtures.BROKEN_XREF) as OpenResult.Opened).wasRepaired)
        val form = open(Fixtures.JS_FORM) as OpenResult.Opened
        assertEquals(1, form.pageCount)
        assertTrue(nonWhitePixels(engine.renderTile(form.handle, tile(1f))) > 100)
    }

    @Test fun aPasswordFileAsksAndThenOpens() = runBlocking {
        assertEquals(OpenResult.NeedsPassword, open(Fixtures.PASSWORD_USER))
        assertTrue(open(Fixtures.PASSWORD_USER, Fixtures.PASSWORD) is OpenResult.Opened)
    }

    @Test fun killingTheEngineWhileTilesAreDrawnIsReportedAndTheNextOpenWorks() {
        val doc = open(Fixtures.PLAIN_TEXT) as OpenResult.Opened
        val oldPid = enginePid()!!
        val drawn = AtomicInteger()
        val failure = AtomicReference<Throwable?>()
        val drawer = Thread {
            try {
                while (true) {
                    runBlocking { engine.renderTile(doc.handle, tile(3f)) }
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
        val again = open(Fixtures.PLAIN_TEXT) as OpenResult.Opened
        assertNotEquals(oldPid, enginePid())
        assertTrue(nonWhitePixels(runBlocking { engine.renderTile(again.handle, tile()) }) > 300)
    }
}
