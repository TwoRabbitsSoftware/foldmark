// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * INV-1 row 10 with a real kill, for a PROTECTED recovered copy (the next recovery order): the host (scripts/android/kill-scenarios.ps1, scenario `recovered-protected-mid-copy`) starts this test, kills the
 * app's process while the copy is being written to the user's new file, and starts it again to look at what is left.
 *
 *   phase start:  a protected document with 400 unsaved highlights is left the way a kill leaves it and nothing names its folder: Home shows a recovered entry. Save a copy runs with the password and
 *                 stops after the first chunk of the new file was written (the write is cut off).
 *   phase verify: in a new process, the recovered folder is exactly as it was (its working copy, its ledger with every entry, no copy inside it, no confirmation of a copy), the user's own file is untouched, and
 *                 Save a copy can be done again (the password asked, a wrong one refused) and gives a protected copy that opens only with the password.
 *
 * Without those arguments the test is skipped, so an ordinary run of the whole suite is not affected.
 */
class RecoveredCopyKillInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val entries = 400
    private val quad = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private val bytes: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PASSWORD_USER}").use { it.readBytes() } }
    private val provider get() = DeviceProvider(context, "normal", bytes, token = "kill-recovered-protected", seed = false)
    private val root get() = File(context.filesDir, "kill-scenarios/recovered-protected-mid-copy")

    @Test fun scenario() {
        val args = InstrumentationRegistry.getArguments()
        val name = args.getString("scenario")
        val phase = args.getString("phase")
        assumeTrue("a real-kill scenario is started by the host script", name == "recovered-protected-mid-copy" && phase != null)
        if (phase == "start") start() else verify()
    }

    private fun start() {
        resetApp()
        root.deleteRecursively()
        root.mkdirs()
        val source = DeviceProvider(context, "normal", bytes, token = "kill-recovered-protected", seed = true)
        app().openDocument(MAIN_WINDOW, Uri.parse(source.address), openedFromHome = true)
        waitUntil("the file asks for its password") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        runBlocking { session.submitPassword(Fixtures.PASSWORD) }
        waitUntil("the document is open") { session.state.value is SessionState.Open }
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        val id = DocumentIdentity.idOf(DocumentIdentity.of(source.address))
        runBlocking { repeat(entries) { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) } }
        runBlocking {
            session.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        app().registry.remove(id)
        app().resetHome()
        runBlocking { app().home.refresh() }
        val item = app().home.state.value.items.first { it.entry.id == id && it.recovered != null }
        val target = source.newDocument("kill-copy")
        File(root, "TARGET").writeText(target)
        File(root, "ID").writeText(id.value)
        // cut off the write of the new file after its first chunk
        app().saveObserver = object : SaveObserver {
            override fun progress(stage: String, done: Long, total: Long) {
                if (stage == "copy-out" && done > 0L) {
                    File(root, "REACHED").writeText("recovered-protected-mid-copy")
                    Thread.sleep(10 * 60_000L) // the host kills the process here
                }
            }
        }
        runBlocking { app().home.saveRecoveredCopy(item, target, Fixtures.PASSWORD) }
    }

    private fun verify() {
        val problems = ArrayList<String>()
        val target = File(root, "TARGET").readText()
        val id = com.tworabbitssoftware.foldmark.core.model.DocumentId(File(root, "ID").readText())
        runBlocking { app().home.refresh() }
        val item = app().home.state.value.items.firstOrNull { it.entry.id == id && it.recovered != null }
        if (item == null) {
            problems += "the recovered entry is gone after the kill"
        } else {
            if (item.recovered!!.unsavedChanges != entries) problems += "the recovered entry holds ${item.recovered!!.unsavedChanges} changes, expected $entries"
            if (item.recovered!!.copyName != null) problems += "a copy was remembered as confirmed although the write was cut off"
            val dirs = DocumentDirs.of(app().appRoot, id)
            if (dirs.root.walkTopDown().any { it.isFile && it.name.startsWith("copy-") }) problems += "a copy file was left inside the recovered folder"
            if (runBlocking { app().editLedgers.forDocument(id).entriesAfterBase().size } != entries) problems += "the ledger lost entries"
            if (runBlocking { app().home.recoveredCopyPassword(item, null) } != RecoveredCopies.PasswordCheck.NeedsPassword) problems += "the recovered copy is no longer asked for its password"
            if (runBlocking { app().home.recoveredCopyPassword(item, "wrong") } != RecoveredCopies.PasswordCheck.Wrong) problems += "a wrong password is not refused"
            // the same copy again, to a new file
            val again = provider.newDocument("kill-copy-again")
            val saved = runBlocking { app().home.saveRecoveredCopy(item, again, Fixtures.PASSWORD) }
            if (!saved) {
                problems += "Save a copy could not be done again after the kill"
            } else {
                val (needs, ok) = openState(provider.bytesOf(again))
                if (!needs) problems += "the second copy is not protected"
                if (!ok) problems += "the second copy does not open with the password"
            }
        }
        // the user's own file was never written by a copy
        if (!provider.bytes().contentEquals(bytes)) problems += "the user's own file changed"
        // what the cut-off write left in the new file is only that file's: it is not claimed as a copy (no confirmation above)
        runCatching { provider.bytesOf(target) }
        assertTrue("kill scenario recovered-protected-mid-copy: ${problems.joinToString("; ")}", problems.isEmpty())
    }

    /** MuPDF on the bytes directly: is the file protected, and does the fixture's password open it. */
    private fun openState(data: ByteArray): Pair<Boolean, Boolean> {
        com.artifex.mupdf.fitz.Context.init()
        val file = File(context.cacheDir, "kill-check.pdf").also { it.writeBytes(data) }
        try {
            val doc = com.artifex.mupdf.fitz.Document.openDocument(file.path)
            try {
                val needs = doc.needsPassword()
                return needs to (!needs || doc.authenticatePassword(Fixtures.PASSWORD))
            } finally {
                doc.destroy()
            }
        } finally {
            file.delete()
        }
    }
}
