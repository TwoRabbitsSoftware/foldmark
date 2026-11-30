// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.OpenRecord
import com.tworabbitssoftware.foldmark.data.files.RegistryEntry
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The whole path of WO-2 and WO-3 together, with the REAL engine, the REAL edit ledger and the app's own open and save code (plan WO-2 step 8): a highlight, a
 * Save into a file of the fake documents provider, the reopen that shows the highlight once, and a working copy that goes missing.
 */
@RunWith(AndroidJUnit4::class)
class IntegrationInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun yellow(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
    }

    private fun tileYellow(session: DocumentSession) = yellow(runBlocking { session.renderTile(TileRequest(0, 1.5f, 0, 0, 512, 512)) })

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    /** Closes the window's session the way the end of a process would leave things: the ledger, the registry and the working copies stay. */
    private fun closeSession() = runBlocking {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private fun highlightFirstNeedle(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "integration"))
        val document = Document.openDocument(copy.path)
        val x: Float
        val y: Float
        try {
            val hit = document.loadPage(0).search("needle1").first().first()
            x = (hit.ul_x + hit.lr_x) / 2f
            y = (hit.ul_y + hit.lr_y) / 2f
        } finally {
            document.destroy()
            copy.delete()
        }
        val range = runBlocking { session.wordAt(0, x, y) }
        assertNotNull(range)
        runBlocking { HighlightTool(app().engine).highlight(session, range!!) }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    /** A highlight made in the app, saved into the provider's file by the app's own Save, and shown once after a reopen. */
    @Test fun aHighlightIsSavedIntoTheUsersFileAndShownOnceAfterAReopen() {
        val provider = DeviceProvider(context, "normal", plain)
        val uri = Uri.parse(provider.address)
        val ledger = app().editLedgers.forDocument(idOf(provider.address))
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        highlightFirstNeedle(session)
        val drawn = tileYellow(session)
        assertTrue("the highlight is drawn", drawn > 60)
        assertEquals(1, ledger.unsavedCount.value)
        assertNotNull("the working copy was recorded in the real ledger before the edit", ledger.workingCopy())

        val saver = app().saverOf(MAIN_WINDOW)!!
        assertEquals(SaveOutcome.Saved, runBlocking { saver.save() })

        val saved = provider.bytes()
        assertTrue("an incremental save starts with the old file's bytes", saved.size > plain.size && saved.copyOf(plain.size).contentEquals(plain))
        assertEquals("the mark and the swap used what the write covered", 1L, ledger.savedUpToSeq.value)
        assertEquals(1L, ledger.baseUpToSeq.value)
        assertEquals(0, ledger.unsavedCount.value)
        assertTrue("the saved file is the working copy now", ledger.workingCopy()!!.readBytes().contentEquals(saved))
        assertEquals("the highlight is still drawn after the swap", drawn, tileYellow(session))
        context.getExternalFilesDir("evidence")?.let {
            it.mkdirs()
            File(it, "integration-real-save.pdf").writeBytes(saved)
            File(it, "integration-real-save.prefix-of.pdf").writeBytes(plain)
        }

        closeSession()
        app().openDocument(MAIN_WINDOW, uri)
        val again = openedSession()
        assertFalse(again.readOnly.value)
        assertEquals("the saved highlight is shown once, not twice", drawn, tileYellow(again))
        assertTrue("and nothing is left to replay", runBlocking { ledger.entriesAfterBase() }.isEmpty())
    }

    /** The ledger's working copy is gone: the document opens read-only on the picked file, makes no new copy, and shows each saved highlight once - also the second time. */
    @Test fun aMissingWorkingCopyOpensReadOnlyTwiceWithoutANewCopyAndShowsTheSavedHighlightOnce() {
        val provider = DeviceProvider(context, "normal", plain)
        val uri = Uri.parse(provider.address)
        val id = idOf(provider.address)
        val ledger = app().editLedgers.forDocument(id)
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        highlightFirstNeedle(session)
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        val savedYellow = tileYellow(session)
        assertTrue(savedYellow > 60)
        val gone = ledger.workingCopy()!!
        closeSession()
        assertTrue("the working copy is lost", gone.delete())
        val workDir = DocumentDirs.of(app().appRoot, id).work
        val filesBefore = workDir.list().orEmpty().sorted()
        val registryBefore = app().registry.entry(id)

        repeat(2) { round ->
            app().openDocument(MAIN_WINDOW, uri)
            val readOnly = openedSession()
            assertTrue("read-only on the picked file (open $round)", readOnly.readOnly.value)
            assertEquals("each saved highlight once - the picked file already holds it (open $round)", savedYellow, tileYellow(readOnly))
            // the document keeps its saver (cycle 31): Save is off, so nothing starts, and no message
            assertEquals(SaveOutcome.SaveIsOff, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
            assertEquals("no new working copy (open $round)", filesBefore, workDir.list().orEmpty().sorted())
            assertEquals("and none recorded (open $round)", gone, ledger.workingCopy())
            assertEquals(registryBefore, app().registry.entry(id))
            closeSession()
        }
    }
    /**
     * Cycle 33 / final round 4b: the ledger's state file cannot be read (damaged), while its journal holds an entry and the user's file already holds a saved
     * highlight. The document opens read-only and unreplayed: the saved highlight is drawn ONCE, the state file is not overwritten, and a Discard changes nothing.
     */
    @Test fun anUnreadableLedgerStateWithJournalEntriesAndASavedFileOpensReadOnlyWithNoHighlightDrawnTwice() =
        untrustedStateOpensReadOnly { "foldmark-ledger 9\nbase 1\nsaved 1\nlast 2\n" }

    /** Final round add-on, MIN-1: ONE line of the state that does not parse (a damaged base mark) is enough, with the working copy readable. */
    @Test fun aDamagedBaseLineWithAReadableWorkingCopyOpensReadOnlyWithNoHighlightDrawnTwice() =
        untrustedStateOpensReadOnly { intact -> intact.lines().joinToString("\n") { if (it.startsWith("base ")) "base x" else it } }

    private fun untrustedStateOpensReadOnly(damage: (intact: String) -> String) {
        val provider = DeviceProvider(context, "normal", plain)
        val uri = Uri.parse(provider.address)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        highlightFirstNeedle(session)
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        val savedYellow = tileYellow(session)
        assertTrue(savedYellow > 60)
        closeSession()
        // one more edit after the save: an entry in the journal that the user's file does not hold
        runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        // the state file is damaged, and the app starts again with ledgers that read it from disk
        val folder = java.security.MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val state = File(File(context.noBackupFilesDir, "edit-ledger"), "$folder/state")
        assertTrue("the ledger's state file is where the test looks", state.isFile)
        val intact = state.readText()
        val damaged = damage(intact)
        assertTrue("the damage changed the state", damaged != intact)
        state.writeText(damaged)
        app().resetEditLedgers()

        app().openDocument(MAIN_WINDOW, uri)
        val readOnly = openedSession()
        assertTrue("read-only: a state that cannot be read says nothing about the marks", readOnly.readOnly.value)
        assertEquals("the saved highlight is drawn once, nothing was replayed onto the user's file", savedYellow, tileYellow(readOnly))
        assertEquals("the state file was not overwritten", damaged, state.readText())
        runCatching { runBlocking { readOnly.discardUnsaved() } } // the ledger refuses to write over the state: nothing changes
        assertTrue("a Discard does not end read-only", readOnly.readOnly.value)
        assertEquals(savedYellow, tileYellow(readOnly))
        assertEquals("the state file is still not overwritten", damaged, state.readText())
    }

    /** Part 4 item 7 (reviewer MIN-4): the registry names a copy that is gone, the ledger has entries and no address: read-only on the picked file, nothing recorded. */
    @Test fun aGoneRegistryCopyWithEntriesAndNoLedgerAddressOpensReadOnlyAndRecordsNothing() {
        val provider = DeviceProvider(context, "normal", plain)
        val uri = Uri.parse(provider.address)
        val id = idOf(provider.address)
        val ledger = app().editLedgers.forDocument(id)
        runBlocking { ledger.append(EditOp.AddHighlight(0, emptyList(), 0)) } // an entry, and no working copy address in the ledger
        assertNull(ledger.workingCopy())
        val dirs = DocumentDirs.of(app().appRoot, id).also { it.ensure() }
        val gone = File(dirs.work, "work-s0-1.pdf")
        app().registry.put(RegistryEntry(id, DocumentIdentity.of(provider.address), provider.address, "Cacak.pdf", OpenRecord(plain.size.toLong(), 1L, "0".repeat(64)), gone.path, 0))
        val registryBefore = app().registry.entry(id)
        val filesBefore = dirs.work.list().orEmpty().sorted()

        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        assertTrue("read-only on the picked file", session.readOnly.value)
        assertEquals("no new seq-0 copy", filesBefore, dirs.work.list().orEmpty().sorted())
        assertNull("none recorded in the ledger", ledger.workingCopy())
        assertEquals("and none in the registry", registryBefore, app().registry.entry(id))
        assertEquals("the entry is still held", 1, ledger.unsavedCount.value)
    }

    /**
     * Part 4 items 2 and 3 (reviewer MAJ-1, architect MIN-1 and MIN-2): a Save killed part-way through the copy, then the working copy is lost. The document
     * opens read-only AND keeps its save handling: "Not saved: the file may be incomplete", D-17 in its read-only form (it knows the document is read-only,
     * the backup is intact), and nothing deleted.
     */
    @Test fun aMissingWorkingCopyWithAnUnfinishedSaveStillShowsMayBeIncompleteAndTheReadOnlyD17() {
        val provider = DeviceProvider(context, "normal", plain)
        val uri = Uri.parse(provider.address)
        val id = idOf(provider.address)
        val ledger = app().editLedgers.forDocument(id)
        // the saver takes the observer when the document opens, so it is set first and armed just before the Save
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun progress(stage: String, done: Long, total: Long) {
                if (armed.get() && stage == "save-copy" && done > 0) throw Crash("killed in the middle of the copy to the user's file")
            }
        }
        app().openDocument(MAIN_WINDOW, uri)
        val session = openedSession()
        highlightFirstNeedle(session)
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        // The fixture is small, so the whole file went out in the first chunk before the kill and the user's file already holds the new version. Make it what a
        // copy that did not finish leaves: neither the old nor the new version, but still a file the engine can open read-only (blanks after the end).
        provider.replaceExternally(provider.bytes() + ByteArray(16) { ' '.code.toByte() }, keepTime = true)
        val gone = ledger.workingCopy()!!
        closeSession()
        assertTrue("the working copy is lost", gone.delete())
        val dirs = DocumentDirs.of(app().appRoot, id)
        assertTrue("a save is pending", File(dirs.save, "journal.kv").isFile)

        app().openDocument(MAIN_WINDOW, uri)
        val readOnly = openedSession()
        assertTrue(readOnly.readOnly.value)
        val saver = app().saverOf(MAIN_WINDOW)
        assertNotNull("the document keeps its saver", saver)
        val status = runBlocking { withTimeout(20_000) { saver!!.status.first { it is SaveStatus.MayBeIncomplete } } }
        assertTrue("Not saved: the file may be incomplete", status is SaveStatus.MayBeIncomplete)
        val info = runBlocking { saver!!.inspectPending() }!!
        assertTrue("D-17 knows it is read-only", info.readOnly)
        assertTrue(info.copyStarted)
        assertTrue("the backup of the old version is intact", info.backupIntact)
        val controller = app().recoveryOf(MAIN_WINDOW)!!
        controller.onResolve()
        waitUntil("D-17 shows") { controller.dialog.value is RecoveryDialogState.Pending }
        assertTrue((controller.dialog.value as RecoveryDialogState.Pending).info.readOnly)
        assertTrue("nothing was deleted: journal and backup are there", File(dirs.save, "journal.kv").isFile && File(dirs.save, "backup.bin").isFile)
        assertEquals(SaveOutcome.SaveIsOff, runBlocking { saver!!.save() })
    }
}
