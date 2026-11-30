// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.Context
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-29 (M9c): the two sample files that only MuPDF can write, made on the phone from `sample.png`: **PKM** (ETC1) and **JPEG 2000**. They are left in the run's evidence folder
 * (`evidence/maker/`), where the run script pulls them, and the ones in `fixtures/other` were copied from there (see MANIFEST.md, "How the samples were made"). Running this test again
 * proves MuPDF of the app can still write them; it changes nothing in the repository.
 */
@RunWith(AndroidJUnit4::class)
class OtherSampleMakerInstrumentedTest {
    @Test fun muPdfWritesAPkmAndAJpeg2000FromTheSamplePicture() {
        Context.init()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = Fixtures.copyOtherTo(context, "sample.png", File(context.cacheDir, "maker"))
        val out = File(context.getExternalFilesDir(null), "evidence/maker").also { it.mkdirs() }
        val document = Document.openDocument(source.path)
        val pixmap = document.loadPage(0).toPixmap(Matrix(1f), ColorSpace.DeviceRGB, false)
        // PKM is MuPDF's one-bit-per-ink bitmap of a CMYK picture: the writer wants a CMYK (or grey) pixmap
        val cmyk = pixmap.convertToColorSpace(ColorSpace.DeviceCMYK, null, null, 0, false)
        cmyk.saveAsPKM(File(out, "sample.pkm").path)
        cmyk.destroy()
        pixmap.saveAsJPX(File(out, "sample.jp2").path, 80)
        assertTrue("a PKM was written", File(out, "sample.pkm").length() > 16)
        assertTrue("a JPEG 2000 file was written", File(out, "sample.jp2").length() > 100)
        pixmap.destroy()
        document.destroy()
    }
}
