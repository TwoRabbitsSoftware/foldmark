// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.mupdf.DocumentOpener
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Two promises of WO-1 that WO-2 and the privacy rules lean on:
 * - PDF scripts never run (check M9), shown on `js-form.pdf`;
 * - the engine says when MuPDF had to repair a file (`wasRepaired`), so Save can become Save a copy.
 */
@RunWith(AndroidJUnit4::class)
class ScriptsAndRepairInstrumentedTest {
    private val engine get() = app().engine

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        runBlocking { handles.forEach { runCatching { engine.close(it) } } }
        resetApp()
    }

    private val handles = mutableListOf<com.tworabbitssoftware.foldmark.engine.api.DocumentHandle>()

    private fun opened(name: String) =
        (runBlocking { engine.open(fixtureSource(name), null) } as OpenResult.Opened).also { handles += it.handle }

    @Test fun aGoodFileIsNotReportedAsRepaired() {
        assertFalse(opened(Fixtures.PLAIN_TEXT).wasRepaired)
        assertFalse(opened(Fixtures.JS_FORM).wasRepaired)
    }

    @Test fun aFileWithABrokenIndexIsReportedAsRepaired() {
        val result = opened(Fixtures.BROKEN_XREF)
        assertTrue("the engine says it repaired the file", result.wasRepaired)
        assertEquals(10, result.pageCount)
    }

    @Test fun aCutOffFileIsReportedAsRepaired() {
        val result = opened(Fixtures.TRUNCATED)
        assertTrue("the engine says it repaired the file", result.wasRepaired)
        assertEquals(10, result.pageCount)
    }

    /** The flag survives opening a good file after a repaired one: it belongs to the document, not to the engine. */
    @Test fun theRepairedFlagBelongsToTheDocumentJustOpened() {
        assertTrue(opened(Fixtures.BROKEN_XREF).wasRepaired)
        assertFalse(opened(Fixtures.PLAIN_TEXT).wasRepaired)
    }

    /**
     * `js-form.pdf` has scripts on the document, the page, and on one field (calculate, format, validate, keystroke) and a button. Each
     * script writes a marker word (a word ending in RAN) into a field when it runs. The test opens the file the way the engine does
     * ([DocumentOpener], the one place the engine opens documents), reads every field, draws the page, reads every field again,
     * and shows that no field changed and none holds a marker.
     */
    @Test fun noScriptRunsWhenAFormWithScriptsIsOpenedAndDrawn() {
        com.artifex.mupdf.fitz.Context.init()
        val descriptor = fixtureSource(Fixtures.JS_FORM).open()
        val outcome = DocumentOpener().open(descriptor, null)
        assertTrue("opened: $outcome", outcome is DocumentOpener.Outcome.Opened)
        val document = (outcome as DocumentOpener.Outcome.Opened).document
        try {
            val page = document.loadPage(0) as PDFPage
            try {
                fun fieldValues(): List<String> = page.widgets.orEmpty().map { "${it.fieldType}|${it.name}|${it.value}" }
                val before = fieldValues()
                assertTrue("the form has fields, so the test means something: $before", before.size >= 3)
                val bitmap = android.graphics.Bitmap.createBitmap(300, 400, android.graphics.Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(-1)
                val device = AndroidDrawDevice(bitmap, 0, 0)
                try {
                    page.run(device, Matrix(300f / page.bounds.x1), null)
                    device.close()
                } finally {
                    device.destroy()
                }
                val after = fieldValues()
                assertEquals("no field changed", before, after)
                for (marker in MARKERS) {
                    assertFalse("no script wrote $marker: $after", after.any { marker in it })
                }
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
            descriptor.close()
        }
    }

    /** The same file through the real engine process: it opens, and its page is drawn (the scripts have nothing to do with drawing). */
    @Test fun theFormWithScriptsOpensAndDrawsThroughTheEngineProcess() = runBlocking {
        val form = opened(Fixtures.JS_FORM)
        assertEquals(1, form.pageCount)
        val tile = engine.renderTile(form.handle, TileRequest(0, 1f, 0, 0, 400, 400))
        assertTrue("drawn, not blank", nonWhitePixels(tile) > 100)
    }

    private companion object {
        val MARKERS = listOf("OPEN-JS-RAN", "PAGE-JS-RAN", "CALC-RAN", "FORMAT-RAN", "BUTTON-JS-RAN")
    }
}
