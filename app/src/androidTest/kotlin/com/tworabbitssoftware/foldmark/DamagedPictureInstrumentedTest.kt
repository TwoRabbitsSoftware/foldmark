// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.FormatHint
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * **What the real MuPDF does with a damaged picture** (WO-28 round 2, F-98 "Opening": a picture is drawn once as it opens): every cut of a real PNG and of a real JPEG, and a text file with a picture's name, is opened with the
 * picture's type, asked for its size and drawn once at the page list's preview size (160 px wide). The outcome of each is written to the log (`FOLDMARK-PICTURE`, one line each). **What is asserted** is what the opening of a picture relies on: a whole picture draws; a cut in the pixels, a text file and an empty file are
 * opened by MuPDF (one page) and then cannot be drawn. The lines are what the D-04 fixtures were chosen from (WO-28 round 2: a PNG cut right after its header is drawn blank, without an error, and is not such a fixture).
 */
@RunWith(AndroidJUnit4::class)
class DamagedPictureInstrumentedTest {
    private val engine get() = app().engine
    private val opened = mutableListOf<DocumentHandle>()
    private val folder get() = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "damaged-pictures")

    @Before fun setUp() {
        resetApp()
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        runBlocking { opened.toList().forEach { runCatching { engine.close(it) } } }
        folder.deleteRecursively()
        resetApp()
    }

    private fun picture(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) bitmap.setPixel(x, y, Color.rgb(x * 4, y * 4, (x + y) * 2))
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    /** One line of the log: what happens to [bytes] given as [mime]. */
    private fun probe(label: String, bytes: ByteArray, mime: String): String? = runBlocking {
        val file = File(folder, "probe.bin").also { it.writeBytes(bytes) }
        val source = FdProvider { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        val result = try {
            engine.open(source, null, FormatHint(mime, null), null)
        } catch (e: Exception) {
            Log.i("FOLDMARK-PICTURE", "$label (${bytes.size} bytes): open threw ${e.javaClass.simpleName}: ${e.message}")
            return@runBlocking "open threw"
        }
        if (result !is OpenResult.Opened) {
            Log.i("FOLDMARK-PICTURE", "$label (${bytes.size} bytes): open gave $result")
            return@runBlocking "open gave $result"
        }
        opened += result.handle
        val size = try {
            engine.pageSize(result.handle, 0).let { "${it.widthPt} x ${it.heightPt} pt" }
        } catch (e: Exception) {
            "threw ${e.javaClass.simpleName}: ${e.message}"
        }
        var failure: String? = null
        val drawn = try {
            val bitmap = engine.renderTile(result.handle, TileRequest(0, 160f / 64f, 0, 0, 160, 160))
            val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
            "drawn, ${pixels.count { it != Color.WHITE && it != 0 }} of ${pixels.size} pixels are not white"
        } catch (e: Exception) {
            failure = "draw threw ${e.javaClass.simpleName}"
            "draw threw ${e.javaClass.simpleName}: ${e.message}"
        }
        Log.i("FOLDMARK-PICTURE", "$label (${bytes.size} bytes): opened, ${result.pageCount} page(s), format ${result.format}, size $size, $drawn")
        failure
    }

    @Test fun whatMuPdfDoesWithADamagedPicture() {
        val png = picture(Bitmap.CompressFormat.PNG)
        val jpeg = picture(Bitmap.CompressFormat.JPEG)
        assertNull("the whole PNG draws", probe("the whole PNG", png, "image/png"))
        assertNull("the whole JPEG draws", probe("the whole JPEG", jpeg, "image/jpeg"))
        // a cut inside the pixels, a text file and an empty file: MuPDF OPENS them (one page) and cannot load the page, so the draw throws (this is what the opening of a picture catches: D-04)
        assertNotNull("a PNG cut in its pixels cannot be drawn", probe("PNG cut in half", png.copyOf(png.size / 2), "image/png"))
        assertNotNull("a JPEG cut in its pixels cannot be drawn", probe("JPEG cut in half", jpeg.copyOf(jpeg.size / 2), "image/jpeg"))
        assertNotNull("a text file with a picture's name cannot be drawn", probe("a text file as a PNG", "Čačak Ćuprija Đurđevdan Šabac Žabalj".toByteArray(), "image/png"))
        assertNotNull("an empty file cannot be drawn", probe("an empty file as a PNG", ByteArray(0), "image/png"))
        // logged only (what MuPDF does is its own business; a PNG cut after its header is drawn blank, without an error)
        for (cut in listOf(8, 33, 41, 60, png.size - 12, png.size - 1)) probe("PNG cut to $cut", png.copyOf(cut), "image/png")
        for (cut in listOf(2, 20, 40, 100, jpeg.size - 2, jpeg.size - 1)) probe("JPEG cut to $cut", jpeg.copyOf(cut), "image/jpeg")
        probe("PNG bytes whose pixels are wrecked", png.copyOf().also { for (i in 60 until it.size - 12) it[i] = 0x55 }, "image/png")
        assertNotNull("the engine is still there", engine)
    }
}
