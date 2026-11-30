// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedger
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.mupdf.Deadlines
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Times `writeNewVersion` on a 100 MB, 1,000-page file, to set `Deadlines.forWrite` from a measurement. The file is not in the repository: it is put in
 * the app's files folder as `big-1000p-100mb.pdf` before the run (see the work order's reply), and the test is skipped without it.
 * The numbers go to the log (tag FOLDMARK-WO3-MEASURE) and to `measure.txt` in the files folder.
 */
@RunWith(AndroidJUnit4::class)
class WriteMeasurementInstrumentedTest {
    @Test fun timeTheWriteOfAHundredMegabyteFile() {
        val big = File(app().filesDir, "big-1000p-100mb.pdf")
        assumeTrue("no big file at ${big.path}", big.isFile)
        resetApp()
        val engine = app().engine
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val report = StringBuilder()
        fun note(line: String) {
            Log.i("FOLDMARK-WO3-MEASURE", line)
            report.appendLine(line)
        }
        note("file ${big.length()} bytes; the deadline for a write of it is ${Deadlines().forWrite(big.length())} ms")
        try {
            repeat(3) { round ->
                val ledger = FileEditLedger(DocumentId("big"), File(app().filesDir, "measure-ledger-$round").also { it.deleteRecursively() })
                val session = DocumentSession(DocumentId("big"), engine, scope, null, edits = ledger)
                val t0 = System.nanoTime()
                val opened = runBlocking { session.open(fileSource(big), null) } as OpenResult.Opened
                val openMs = (System.nanoTime() - t0) / 1_000_000
                assertEquals(1000, opened.pageCount)
                // one highlight, on the first page (a hand-made quad: the file's text is a plain line at the top)
                val tool = HighlightTool(engine)
                val range = com.tworabbitssoftware.foldmark.engine.api.TextRange(0, "bigpage1", listOf(Quad(72f, 70f, 160f, 70f, 72f, 86f, 160f, 86f)))
                runBlocking { tool.highlight(session, range) }
                val out1 = File(app().filesDir, "measure-$round-incremental.pdf")
                val t1 = System.nanoTime()
                val first = runBlocking { session.writeNewVersion(out1) }
                val incrementalMs = (System.nanoTime() - t1) / 1_000_000
                val out2 = File(app().filesDir, "measure-$round-full.pdf")
                val t2 = System.nanoTime()
                val second = runBlocking { session.writeNewVersion(out2) }
                val fullMs = (System.nanoTime() - t2) / 1_000_000
                note(
                    "round $round: open $openMs ms; incremental write $incrementalMs ms (incremental=${first.write.incremental}, reopenedOk=${first.write.reopenedOk}, " +
                        "${first.write.sizeBytes} bytes); full rewrite $fullMs ms (incremental=${second.write.incremental}, reopenedOk=${second.write.reopenedOk}, " +
                        "${second.write.sizeBytes} bytes)",
                )
                assertTrue(first.write.incremental && first.write.reopenedOk)
                assertTrue(!second.write.incremental && second.write.reopenedOk)
                out1.delete()
                out2.delete()
                runBlocking { session.close() }
                File(app().filesDir, "measure-ledger-$round").deleteRecursively()
            }
        } finally {
            File(app().filesDir, "measure.txt").writeText(report.toString())
            scope.cancel()
            resetApp()
        }
    }
}
