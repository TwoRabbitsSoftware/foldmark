// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * M1's end-to-end test with a REAL kill (plan section 6, the M1 row; WO-3 step 7), through the screens a person uses, with the real engine process, the real
 * edit ledger and the app's own save:
 *
 *   start   open a file, long-press a word, Highlight, Save; the copy to the user's file stops halfway and waits to be killed;
 *   (host)  `kill -9` of the app process;
 *   verify  a new process opens the file again: D-17 ("The file may be incomplete. Your complete new version is safe on this phone.") is shown AT ONCE over the
 *           document (S-01, F-70); Later (a real touch) leaves it, and the status line then says "Not saved: the file may be incomplete"; Resolve (a real touch)
 *           shows D-17 again; Finish saving completes the save; the highlight is drawn; the files are left in
 *           the evidence folder for scripts/pdf-checks/check-pdf.ps1 (qpdf --check clean, the first bytes are the old file's, Poppler's render shows the
 *           highlight).
 *
 * The HOST drives it (scripts/android/kill-scenarios.ps1 -Only e2e-highlight-save), because a test cannot kill the process it runs in:
 *
 *   am instrument -e class ...EndToEndKillInstrumentedTest -e scenario e2e-highlight-save -e phase start
 *   kill -9 <the app's process>
 *   am instrument -e class ...EndToEndKillInstrumentedTest -e scenario e2e-highlight-save -e phase verify
 *
 * Without those arguments the test is skipped, so an ordinary run of the whole suite is not affected.
 *
 * **It does not use the Compose test rule.** The rule replaces the app's Compose clock; with it, a coroutine that ends on a background thread (the save, the
 * engine) can drive Compose on that thread and crash the Activity's teardown ("multithreaded access", seen here with the rule). A person does not use that
 * clock either, so this test looks at the screen through the accessibility tree (the way TalkBack does) and touches it with real input events.
 */
class EndToEndKillInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    /** About 300 KB, so the copy to the user's file takes several 64 KB chunks and the process can be stopped in the middle of it. */
    private val original: ByteArray by lazy { TestPdf.build(pages = 3, padBytes = 300_000) }

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what. On the screen: ${describeScreen()}")
            Thread.sleep(100)
        }
    }

    // ---------------------------------------------------------------- the screen, through accessibility

    private val automation
        get() = instrumentation.uiAutomation.also {
            val info = it.serviceInfo
            if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                it.serviceInfo = info
            }
        }

    /** The roots of every window on the screen (the dialogs are windows of their own). */
    private fun roots(): List<AccessibilityNodeInfo> = (automation.windows.mapNotNull { it.root } + listOfNotNull(automation.rootInActiveWindow)).distinct()

    private fun find(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (predicate(node)) return node
            for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)?.let { return it }
            return null
        }
        for (root in roots()) walk(root)?.let { return it }
        return null
    }

    private fun findText(text: String): AccessibilityNodeInfo? = find { it.text?.toString() == text || it.contentDescription?.toString() == text }

    /** The texts and descriptions on the screen, for the message of a timeout. */
    private fun describeScreen(): String {
        val seen = ArrayList<String>()
        fun walk(node: AccessibilityNodeInfo) {
            val t = node.text?.toString() ?: node.contentDescription?.toString()
            if (t != null) seen += t
            for (i in 0 until node.childCount) walk(node.getChild(i) ?: continue)
        }
        runCatching { roots().forEach { walk(it) } }
        return seen.take(40).joinToString(" | ")
    }

    private fun step(message: String) = android.util.Log.i("FOLDMARK-E2E", message)

    private fun textOnScreen(text: String) = findText(text) != null

    private fun bounds(node: AccessibilityNodeInfo): Rect = Rect().also { node.getBoundsInScreen(it) }

    private fun shell(command: String) {
        automation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes() }
    }

    private fun tap(node: AccessibilityNodeInfo) {
        val r = bounds(node)
        shell("input tap ${r.centerX()} ${r.centerY()}")
    }

    /** Finds the node and taps it from the one lookup: the tree is rebuilt while the screen changes, and a second lookup can come back empty. */
    private fun tapText(text: String) {
        var node: AccessibilityNodeInfo? = null
        waitUntil("'$text' is on the screen") {
            node = findText(text)
            node != null
        }
        step("tapping '$text' at ${bounds(node!!)}")
        tap(node!!)
    }

    private fun launchDocument(address: String): ActivityScenario<MainActivity> {
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)
        return ActivityScenario.launch(intent)
    }

    private fun yellow(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
    }

    /** A point on [word] on page 1 in PDF points, found with MuPDF in this process on a copy of the original. */
    private fun pointOn(word: String): Pair<Float, Float> {
        com.artifex.mupdf.fitz.Context.init()
        val copy = File(context.cacheDir, "e2e-original.pdf").also { it.writeBytes(original) }
        val document = Document.openDocument(copy.path)
        try {
            val page = document.loadPage(0)
            try {
                val hit = page.search(word).first().first()
                return Pair((hit.ul_x + hit.ur_x + hit.ll_x + hit.lr_x) / 4f, (hit.ul_y + hit.ur_y + hit.ll_y + hit.lr_y) / 4f)
            } finally {
                page.destroy()
            }
        } finally {
            document.destroy()
            copy.delete()
        }
    }

    @Test fun scenario() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("scenario")
        val phase = args.getString("phase")
        assumeTrue("the real-kill end-to-end test is started by the host script", name == SCENARIO && phase != null)
        val evidence = File(context.getExternalFilesDir("evidence"), "e2e-m1")
        if (phase == "start") start(evidence) else verify(evidence)
    }

    @Volatile private var saveStarted = false

    private fun start(evidence: File) {
        File(context.filesDir, "kill-scenarios/$SCENARIO").deleteRecursively()
        resetApp()
        evidence.deleteRecursively()
        evidence.mkdirs()
        val provider = DeviceProvider(context, "normal", original, token = TOKEN, seed = true)
        File(evidence, "original.pdf").writeBytes(original)
        // The saver takes the observer when the document opens, so it is set first. The copy to the user's file stops here, halfway, and the host kills us.
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                saveStarted = true
                this@EndToEndKillInstrumentedTest.step("save step: $name")
            }

            override fun progress(stage: String, done: Long, total: Long) {
                this@EndToEndKillInstrumentedTest.step("progress $stage $done of $total")
                if (stage == "save-copy" && done >= 100_000) {
                    File(context.filesDir, "kill-scenarios/$SCENARIO/REACHED").also { it.parentFile?.mkdirs() }.writeText(SCENARIO)
                    Thread.sleep(10 * 60_000L) // the host kills the process here
                }
            }
        }
        step("start: launching")
        launchDocument(provider.address)
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        val size = runBlocking { session.pageSize(0) }
        val (xPt, yPt) = pointOn("page")
        // open, highlight ...
        var pageNode: AccessibilityNodeInfo? = null
        waitUntil("page 1 is on the screen") {
            pageNode = find { it.contentDescription?.toString()?.startsWith("Page 1 of") == true }
            pageNode != null
        }
        val page = bounds(pageNode!!)
        // The page is as wide as the window (Fit width) but may be taller than the window (the unfolded fold), so its bounds are cut at the bottom: both
        // axes are scaled by the width, never by the height of the bounds.
        val scale = page.width() / size.widthPt
        val x = page.left + xPt * scale
        val y = page.top + yPt * scale
        step("start: long press at $x, $y on page $page")
        shell("input swipe ${x.toInt()} ${y.toInt()} ${x.toInt()} ${y.toInt()} 1500") // a long press
        step("start: tapping Highlight")
        tapText("Highlight")
        waitUntil("the highlight is in the journal") { session.edits.unsavedCount.value == 1 }
        // ... Save: the status line's Save button; the copy stops halfway
        tapText("Save")
        waitUntil("the save started: a real touch on Save must reach the button", 30_000) { saveStarted }
        step("start: waiting for the kill")
        Thread.sleep(10 * 60_000L) // the host kills the process while the copy is stopped
    }

    private fun verify(evidence: File) {
        val provider = DeviceProvider(context, "normal", original, token = TOKEN, seed = false)
        val id = DocumentIdentity.idOf(DocumentIdentity.of(provider.address))
        // what the kill left in the user's file (kept for the log; D-17 below is what tells the person)
        val cut = provider.bytes()
        File(evidence, "after-kill.bin").writeBytes(cut)
        // OWE-3 (M1's owed item): the kill really tore the copy. Before any recovery runs, the user's file is neither the old version (the kill came before the copy
        // began) nor the complete new one (it came after it ended); and the interrupted save left its journal. Without this the scenario could pass on a kill that
        // tore nothing.
        val journal = com.tworabbitssoftware.foldmark.data.save.SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal()
        org.junit.Assert.assertNotNull("the interrupted save left its journal", journal)
        assertFalse("the user's file is still the old version: the kill came before the copy began", cut.contentEquals(original))
        val isTheNewVersion = cut.size.toLong() == journal!!.newSize && com.tworabbitssoftware.foldmark.data.files.Hashing.of(cut.inputStream()).sha256 == journal.newSha256
        assertFalse("the user's file is already the complete new version: the kill came after the copy ended", isTheNewVersion)

        launchDocument(provider.address).use {
            // the app starts again and opens the same file: the interrupted save is found before the document opens
            // WO-10 (S-01, F-70): opening a file whose save did not finish shows D-17 AT ONCE, over the document. Before that, only the status line said so and
            // its Resolve opened D-17. Either is the way in. D-17 comes a moment after the status line (the file is opened first), so it is given that moment before
            // the status line's Resolve is reached for (D-17 would cover it).
            waitUntil("the status line says the file may be incomplete, or D-17 is already shown") {
                textOnScreen("Not saved: the file may be incomplete") || textOnScreen("Finish saving")
            }
            val shownAtOnce = runCatching { waitUntil("D-17 is shown at once", 10_000) { textOnScreen("Finish saving") } }.isSuccess
            if (shownAtOnce) {
                // Later, with a real touch: D-17 goes and the document stays; the status line still says the save did not finish, and its Resolve brings D-17 back
                tapText("Later")
                waitUntil("D-17 is gone after Later") { !textOnScreen("Finish saving") }
            }
            waitUntil("the status line says the file may be incomplete") { textOnScreen("Not saved: the file may be incomplete") }
            assertTrue("the status line offers Resolve", textOnScreen("Resolve"))
            tapText("Resolve") // D-17 (again, on the at-once path)
            waitUntil("D-17 shows Finish saving") { textOnScreen("Finish saving") }
            assertTrue(
                "D-17 says the file may be incomplete",
                textOnScreen("The file may be incomplete. Your complete new version is safe on this phone."),
            )
            // Finish saving
            tapText("Finish saving")
            val saver = app().saverOf(MAIN_WINDOW)!!
            runBlocking { withTimeout(60_000) { saver.status.first { it is SaveStatus.SavedJustNow || it is SaveStatus.NoChanges } } }
            waitUntil("D-17 is gone") { !textOnScreen("Finish saving") }

            val saved = provider.bytes()
            assertTrue(
                "Finish saving wrote a complete new version: an incremental save starts with the old file's bytes",
                saved.size > original.size && saved.copyOf(original.size).contentEquals(original),
            )
            val dirs = DocumentDirs.of(app().appRoot, id)
            assertFalse("the journal of the interrupted save is gone", File(dirs.save, "journal.kv").exists())
            val session = app().sessions.peek(MAIN_WINDOW)!!
            assertEquals("nothing is left unsaved", 0, session.edits.unsavedCount.value)
            val drawn = yellow(runBlocking { session.renderTile(TileRequest(0, 0.8f, 0, 0, 512, 200)) })
            assertTrue("the highlight is drawn in the open document ($drawn yellow pixels)", drawn > 60)
            File(evidence, "result.pdf").writeBytes(saved)
            File(evidence, "result.prefix-of.pdf").writeBytes(original)
        }
    }

    companion object {
        const val SCENARIO = "e2e-highlight-save"
        private const val TOKEN = "e2e-m1"
    }
}
