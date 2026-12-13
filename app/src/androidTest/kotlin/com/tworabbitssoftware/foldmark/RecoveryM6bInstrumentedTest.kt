// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.RetiredFolder
import com.tworabbitssoftware.foldmark.data.save.AutoSaver
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.save.SaveStore
import com.tworabbitssoftware.foldmark.data.store.RemoveResult
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.recovery.RecoverForm
import com.tworabbitssoftware.foldmark.feature.recovery.DiscardRowState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.feature.recovery.discardRowState
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WO-11 (M6b) with the REAL app underneath: D-03 and the opt-in replay at open, Resolve, automatic saving, the 30-day warning, where the files live, and the sweep of the
 * document folders that nothing names. **One group per INV-1 row** (technical-approach section 5), each test named after what it proves.
 */
@RunWith(AndroidJUnit4::class)
class RecoveryM6bInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT}").use { it.readBytes() } }
    private val day = 24L * 60 * 60 * 1000

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        app().saveObserver = SaveObserver.None
        resetApp()
    }

    // ---------------------------------------------------------------- helpers

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    /** How long a journal may outlive the save's mark: a few steps of deleting small files (WO 'recovery-autosave-flake'); the measured gap is logged as AUTOSAVE-GAP. */
    private val JOURNAL_BOUND_MILLIS = 5_000L

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    /** The session ends the way a kill ends it for the ledger: what the ledger holds stays. The remembered document stays too, unless [forgetIt]. */
    private fun closeSession(forgetIt: Boolean = false) {
        runBlocking {
            app().sessions.peek(MAIN_WINDOW)?.let {
                it.close()
                app().sessions.release(MAIN_WINDOW)
            }
            app().viewerStates.release(MAIN_WINDOW)
        }
        if (forgetIt) app().lastDocuments.clear(MAIN_WINDOW)
    }

    private fun refresh() = runBlocking { app().home.refresh() }

    private fun items() = app().home.state.value.items

    /** A file in its own fake provider, opened through the app (an ordinary open from Home). */
    private fun openFile(arrival: Boolean = false): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), arrival = arrival)
        openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        return provider to id
    }

    private fun openAgain(provider: DeviceProvider, restoring: Boolean = false) {
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), restoring = restoring, openedFromHome = !restoring)
        openedSession()
    }

    private fun highlightFirstNeedle(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(app(), com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT, File(app().cacheDir, "m6b-test"))
        val document = com.artifex.mupdf.fitz.Document.openDocument(copy.path)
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
        runBlocking { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range!!) }
    }

    private fun highlights(bytes: ByteArray) = Regex("/Subtype\\s*/Highlight").findAll(String(bytes, Charsets.ISO_8859_1)).count()

    private fun dialog() = app().recoveryOf(MAIN_WINDOW)?.dialog?.value

    private fun docDir(id: DocumentId) = DocumentDirs.of(app().appRoot, id).root

    private fun ledgerFolder(id: DocumentId): File {
        val sha = MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(File(app().noBackupFilesDir, "edit-ledger"), sha)
    }

    /** A file with one unsaved change (a highlight in its journal), closed again the way a kill leaves it. */
    private fun withADraft(): Pair<DeviceProvider, DocumentId> {
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession(forgetIt = true)
        return provider to id
    }

    /** A file with a pending save: a Save killed right after its journal was written (the copy never started). Closed again. */
    private fun withAPendingSave(): Pair<DeviceProvider, DocumentId> {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (armed.get() && name == "after-journal") throw Crash("killed after the journal")
            }
        }
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        app().saveObserver = SaveObserver.None
        closeSession(forgetIt = true)
        return provider to id
    }

    /** What nothing names any more: the registry entry file and the list entry are gone (the working copy, ledger and journals stay). */
    private fun orphan(id: DocumentId) {
        closeSession(forgetIt = true)
        app().registry.remove(id)
        app().resetHome() // the list file goes with Home's folder
    }

    private fun writeNote(id: DocumentId) = RetiredFolder.writeNote(DocumentDirs.of(app().appRoot, id))

    private fun recoveredItem(id: DocumentId): HomeItem? = items().firstOrNull { it.entry.id == id && it.recovered != null }

    // ================================================================ D-03 Recover changes (Do 1) and the opt-in replay (cycles 23, 25, 26, 27)

    @Test fun aFreshOpenHoldsTheEntriesReadOnlyAndAsksD03() {
        val (provider, id) = withADraft()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        val d = dialog() as RecoveryDialogState.Recover
        assertEquals(RecoverForm.Restore, d.form)
        assertEquals(1, d.changes)
        assertTrue("the held entry is counted", session.unreplayedCount.value == 1)
        assertTrue("until it is answered the document is read-only", session.readOnly.value)
        assertTrue(session.awaitingAnswer.value)
        assertEquals("the journal still holds it", 1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun d03RestoreReplaysTheHeldEntriesThenEditingStarts() {
        val (provider, id) = withADraft()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        app().recoveryOf(MAIN_WINDOW)!!.onRestoreChanges()
        waitUntil("the answer ends the question") { !session.awaitingAnswer.value }
        waitUntil("the document is writable again") { !session.readOnly.value && session.state.value is SessionState.Open }
        assertEquals(0, session.unreplayedCount.value)
        assertEquals("the restored change is marked unsaved", 1, session.edits.unsavedCount.value)
        assertTrue(dialog() is RecoveryDialogState.None)
        // and the change is really in the document: a Save writes it
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        assertEquals(1, highlights(provider.bytes()))
        assertEquals(id, session.id)
    }

    @Test fun aFreshOpenWithOneHeldEntryThenANewHighlightThenSaveNeverSavesWithTheHeldEntryMissing() {
        val (provider, id) = withADraft()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        val before = provider.bytes()
        // the edit is refused while the question is open (editing waits), and Save is off: the held entry can never be marked saved without being in a file
        var refused = false
        try {
            highlightFirstNeedle(session)
        } catch (_: Throwable) {
            refused = true
        }
        val outcome = runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
        assertTrue("the edit was refused or did nothing: " + refused, refused || session.edits.unsavedCount.value == 1)
        assertEquals("Save isn't available while the question is open", SaveOutcome.SaveIsOff, outcome)
        assertArrayEquals("nothing was written to the user's file", before, provider.bytes())
        assertEquals("the held entry is still unsaved, not marked saved", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        // after Restore, a new highlight and Save: the saved file holds BOTH
        app().recoveryOf(MAIN_WINDOW)!!.onRestoreChanges()
        waitUntil("the document is writable") { !session.readOnly.value && !session.awaitingAnswer.value && session.state.value is SessionState.Open }
        highlightFirstNeedle(session)
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        assertEquals("the saved file holds the held entry AND the new one", 2, highlights(provider.bytes()))
        assertEquals(0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun theReturnFromRecentAppsReplaysSilentlyWithNoQuestion() {
        val (provider, _) = withADraft()
        openAgain(provider, restoring = true)
        val session = openedSession()
        waitUntil("the entry is back in the document") { session.edits.unsavedCount.value == 1 && !session.readOnly.value }
        assertFalse(session.awaitingAnswer.value)
        assertEquals(0, session.unreplayedCount.value)
        assertTrue("no question is asked", dialog() !is RecoveryDialogState.Recover)
    }

    @Test fun d03OffersOnlyRestoreAsACopyWhenTheFileChangedElsewhereAndItWritesTheCopyOnly() {
        val (provider, id) = withADraft()
        val changed = plain + "\n% changed by another app\n".toByteArray()
        provider.replaceExternally(changed, keepTime = false)
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        assertEquals("only Restore as a copy", RecoverForm.AsCopy, (dialog() as RecoveryDialogState.Recover).form)
        val target = provider.newDocument("copy")
        val pickers = app().pickerRequests(MAIN_WINDOW)
        val token = pickers.attach(launchCopy = { pickers.deliverCopy(target) }, launchFind = {})
        try {
            app().recoveryOf(MAIN_WINDOW)!!.onRestoreAsCopy()
            waitUntil("the copy holds the change") { highlights(provider.bytesOf(target)) == 1 }
        } finally {
            pickers.detach(token)
        }
        assertArrayEquals("the file that another app changed is not written", changed, provider.bytes())
        assertEquals("the draft is not deleted by the copy", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals(id, session.id)
    }

    @Test fun d03TheAppCannotTellWhetherTheFileChangedSoItOffersOnlyRestoreAsACopy() {
        val (provider, _) = withADraft()
        provider.setGone(true) // the file cannot be described: the app can't tell
        openAgain(provider)
        openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        assertEquals(RecoverForm.AsCopy, (dialog() as RecoveryDialogState.Recover).form)
    }

    @Test fun d03CancelKeepsTheDraftAndOpensNothing() {
        val (provider, id) = withADraft()
        openAgain(provider)
        openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        app().recoveryOf(MAIN_WINDOW)!!.onCancelRecover()
        waitUntil("the window is back at Home") { app().sessions.peek(MAIN_WINDOW) == null }
        assertEquals("the draft is kept", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        refresh()
        assertEquals(WorkState.Unsaved, items().single { it.entry.id == id }.work)
    }

    @Test fun d03IsNeverShownForAPendingSaveD17IsAndTheEntriesReplayAsBefore() {
        val (provider, _) = withAPendingSave()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-17 shows") { dialog() is RecoveryDialogState.Pending }
        assertFalse("no question for a pending save", session.awaitingAnswer.value)
        assertTrue(dialog() !is RecoveryDialogState.Recover)
    }

    // ================================================================ INV-1 row: Resolve (Do 2)

    @Test fun resolveShowsD17AndDeletesNothing() {
        val (provider, id) = withAPendingSave()
        openAgain(provider)
        openedSession()
        waitUntil("D-17 shows at the open") { dialog() is RecoveryDialogState.Pending }
        app().recoveryOf(MAIN_WINDOW)!!.dismiss() // the user closed it; the status line says "The last save did not finish" with Resolve
        assertTrue(dialog() is RecoveryDialogState.None)
        val before = docDir(id).walkTopDown().filter { it.isFile }.associate { it.path to it.length() }
        app().recoveryOf(MAIN_WINDOW)!!.onResolve()
        waitUntil("Resolve shows D-17") { dialog() is RecoveryDialogState.Pending }
        val after = docDir(id).walkTopDown().filter { it.isFile }.associate { it.path to it.length() }
        assertEquals("not a file was added or deleted", before, after)
        assertTrue("the save is still pending", SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending())
    }

    // ================================================================ INV-1 row: D-03's Discard (Do 1)

    // ================================================================ K31: the Discard changes row and D-11 after Later

    /** The row's state as the app works it out from the live numbers (the window's glue only passes these on). */
    private fun rowState(session: DocumentSession) = discardRowState(
        session.readOnlyReason.value,
        session.edits.discardableCount.value,
        runBlocking { app().recoveryOf(MAIN_WINDOW)!!.savePending.first() },
    )

    @Test fun afterLaterTheChangesInTheKeptNewVersionStayAndOnlyALaterEditIsDiscarded() {
        val (provider, _) = withAPendingSave()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-17 shows") { dialog() is RecoveryDialogState.Pending }
        val recovery = app().recoveryOf(MAIN_WINDOW)!!
        recovery.onLater()
        waitUntil("D-17 is closed") { dialog() is RecoveryDialogState.None }
        waitUntil("the kept change is counted as unsaved") { session.edits.unsavedCount.value == 1 }
        assertEquals("a Discard would drop none of it (INV-1)", 0, session.edits.discardableCount.value)
        assertEquals("the row is unavailable and says why", DiscardRowState.HeldBySave, rowState(session))
        val row = com.tworabbitssoftware.foldmark.feature.recovery.discardChangesMenuRow(app(), recovery, DiscardRowState.HeldBySave)!!
        assertEquals("Discard changes", row.label)
        assertFalse(row.enabled)
        assertEquals("Changes from the unfinished save stay until it's finished", row.disabledReason)
        assertEquals("Discard changes, Unavailable. Changes from the unfinished save stay until it's finished", row.spokenName)
        recovery.onDiscardTapped()
        assertEquals("D-11 says it is about the changes since the unfinished save", RecoveryDialogState.ConfirmDiscard(savePending = true), dialog())
        recovery.dismiss()

        highlightFirstNeedle(session)
        waitUntil("the new edit can be discarded") { session.edits.discardableCount.value == 1 }
        assertEquals("the status line's count still counts both", 2, session.edits.unsavedCount.value)
        assertEquals(DiscardRowState.Available, rowState(session))
        recovery.onDiscardTapped()
        assertEquals(RecoveryDialogState.ConfirmDiscard(savePending = true), dialog())
        recovery.onDiscardConfirmed()
        waitUntil("the Discard is done") { dialog() is RecoveryDialogState.None && session.edits.discardableCount.value == 0 && session.edits.unsavedCount.value == 1 }
        assertEquals("the change inside the kept new version stays", 1, session.edits.unsavedCount.value)
        assertEquals(DiscardRowState.HeldBySave, rowState(session))
    }

    @Test fun d11KeepsItsOldFormWhenNoSaveIsPending() {
        openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        waitUntil("one unsaved change") { session.edits.discardableCount.value == 1 && session.edits.unsavedCount.value == 1 }
        assertEquals(DiscardRowState.Available, rowState(session))
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardTapped()
        assertEquals(RecoveryDialogState.ConfirmDiscard(savePending = false), dialog())
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardConfirmed()
        waitUntil("nothing is left to discard") { session.edits.discardableCount.value == 0 && dialog() is RecoveryDialogState.None }
        assertEquals(DiscardRowState.NothingToDiscard, rowState(session))
    }

    @Test fun d03DiscardDeletesOnlyTheDraftAndTheDocumentThenEdits() {
        val (provider, id) = withADraft()
        val before = provider.bytes()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        val copyBefore = app().editLedgers.forDocument(id).workingCopy()
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardChanges()
        waitUntil("the question is answered") { !session.awaitingAnswer.value && !session.readOnly.value && session.state.value is SessionState.Open }
        assertEquals("the draft is gone", 0, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals(0, session.unreplayedCount.value)
        assertArrayEquals("the user's file is untouched", before, provider.bytes())
        assertNotNull("the working copy is still there", copyBefore)
        assertTrue(copyBefore!!.isFile)
        assertFalse("no pending save was made", SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending())
        // editing starts
        highlightFirstNeedle(session)
        assertEquals(1, session.edits.unsavedCount.value)
    }

    @Test fun d03DiscardNeverTouchesAPendingSave() {
        val (provider, id) = withAPendingSave()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-17 shows") { dialog() is RecoveryDialogState.Pending }
        val journal = SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal()!!
        val unsavedBefore = app().editLedgers.forDocument(id).unsavedCount.value
        // the user closed D-17; D-03 is not shown for a pending save, but if a Discard were asked anyway, nothing may go: D-17 comes back and the journal, backup and entries stay
        app().recoveryOf(MAIN_WINDOW)!!.dismiss()
        assertTrue(dialog() is RecoveryDialogState.None)
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardChanges()
        waitUntil("D-17 comes back instead of the draft being dropped") { dialog() is RecoveryDialogState.Pending }
        assertTrue("the kept new version stays", File(journal.pendingFile).isFile)
        assertTrue("the backup stays", File(journal.backupFile).isFile)
        assertNotNull("the journal stays", SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal())
        assertEquals("no entry was dropped", unsavedBefore, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals(id, session.id)
    }

    // ================================================================ INV-1 row: Save automatically (Do 4)

    @Test fun saveAutomaticallyIsOffByDefaultAndSavesNothing() {
        assertFalse(app().home.prefs.saveAutomatically)
        val (provider, id) = openFile()
        val before = provider.bytes()
        highlightFirstNeedle(openedSession())
        Thread.sleep(AutoSaver.QUIET_MILLIS + 2_500)
        assertArrayEquals("nothing is saved on its own while the setting is off", before, provider.bytes())
        assertEquals(1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    /**
     * Waits until the file has the highlight, nothing is unsaved AND no journal is left, all within 40 s, and returns how long the journal outlived the mark (in ms). **Why all three:** a save
     * marks the ledger at Match (`unsavedCount` is 0 from then on) BEFORE it deletes its journal (`SaveCore.deleteAll`, then the swap), so a test that looks the moment `unsavedCount` reaches 0 can
     * find the journal still there (it did, now and then, in a long suite on a slow phone: "a clean save leaves nothing pending"). **The bound:** the journal may outlive the mark by
     * [JOURNAL_BOUND_MILLIS] and no more, so a journal that never goes away (a real bug: D-17 on the next open of a file that was saved cleanly) still fails.
     */
    private fun waitForACleanAutomaticSave(provider: DeviceProvider, id: DocumentId): Long {
        val end = System.currentTimeMillis() + 40_000
        var markedAt = 0L
        while (true) {
            val saved = highlights(provider.bytes()) == 1 && app().editLedgers.forDocument(id).unsavedCount.value == 0
            val pending = SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending()
            val now = System.currentTimeMillis()
            if (saved && markedAt == 0L) markedAt = now
            if (saved && !pending) return now - markedAt
            if (saved && now - markedAt > JOURNAL_BOUND_MILLIS) throw AssertionError("a finished save left its journal behind: it outlived the mark by ${now - markedAt} ms (the bound is $JOURNAL_BOUND_MILLIS ms)")
            if (now > end) throw AssertionError("Timed out waiting: the file was saved a few seconds after the change")
            Thread.sleep(50)
        }
    }

    @Test fun saveAutomaticallyRunsForAnUnsavedFile() {
        app().home.prefs.saveAutomatically = true
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        val gap = waitForACleanAutomaticSave(provider, id)
        android.util.Log.i("AUTOSAVE-GAP", "the journal outlived the mark by $gap ms")
    }

    /**
     * The race of the test above, made visible: with the deletion held back for 1.5 s (a test observer sleeps at the step after the mark) the file is saved and nothing is unsaved while the journal
     * is still there. The test looks between the two, as the old test could on a slow phone, and then sees the journal go within the bound.
     */
    @Test fun theJournalOutlivesTheMarkForAMomentAndThenGoes() {
        app().home.prefs.saveAutomatically = true
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (name == "after-mark") Thread.sleep(1_500)
            }
        }
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        var sawMarkedWithJournal = false
        val end = System.currentTimeMillis() + 40_000
        while (true) {
            val saved = highlights(provider.bytes()) == 1 && app().editLedgers.forDocument(id).unsavedCount.value == 0
            val pending = SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending()
            if (saved && pending) sawMarkedWithJournal = true
            if (saved && !pending) break
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: the save did not finish")
            Thread.sleep(50)
        }
        assertTrue("between the mark and the deletion the file is saved, nothing is unsaved and the journal is still there", sawMarkedWithJournal)
    }

    @Test fun saveAutomaticallyWhenLeavingSavesAtOnce() {
        app().home.prefs.saveAutomatically = true
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        runBlocking { app().saveAutomaticallyWhenLeaving(MAIN_WINDOW) } // what Back and onStop call
        assertEquals(1, highlights(provider.bytes()))
        assertEquals(0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun saveAutomaticallyDoesNotRunWithAPendingSave() {
        val (provider, id) = withAPendingSave()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-17 shows") { dialog() is RecoveryDialogState.Pending }
        val journalBefore = SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal()!!
        val fileBefore = provider.bytes()
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        try {
            assertEquals("Save isn't available while a save is pending", SaveOutcome.SaveIsOff, runBlocking { auto.saveWhenLeaving() })
            assertEquals(SaveOutcome.SaveIsOff, runBlocking { app().saverOf(MAIN_WINDOW)!!.save(automatic = true) })
        } finally {
            auto.stop()
        }
        assertEquals("the journal is as it was", journalBefore, SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal())
        assertArrayEquals("the user's file is as it was", fileBefore, provider.bytes())
    }

    @Test fun saveAutomaticallyNeverRunsWhileTheDocumentIsReadOnlyAndMakesNoMarkNoSwapNoBackup() {
        val (provider, id) = withADraft()
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        assertTrue(session.readOnly.value)
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        try {
            assertNull("nothing is started", runBlocking { auto.saveWhenLeaving() })
            assertEquals(SaveOutcome.SaveIsOff, runBlocking { app().saverOf(MAIN_WINDOW)!!.save(automatic = true) })
        } finally {
            auto.stop()
        }
        val dirs = DocumentDirs.of(app().appRoot, id)
        assertFalse("no journal", SaveStore(dirs).mayBePending())
        assertFalse("no backup", dirs.backupFile.exists())
        assertEquals("no mark moved", 1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    private fun statusNow(): com.tworabbitssoftware.foldmark.data.save.SaveStatus = runBlocking { kotlinx.coroutines.withTimeout(10_000) { app().saverOf(MAIN_WINDOW)!!.status.first() } }

    /** LOW-2 (the architect): an automatic save that stops because another app changed the file says so in the status line: no dialog, nothing written, the changes kept. */
    @Test fun anAutomaticSaveThatStoppedBecauseTheFileChangedElsewhereSaysSoInTheStatusLineWithNoDialog() {
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        val changed = plain + "\n% changed by another app\n".toByteArray()
        provider.replaceExternally(changed, keepTime = false)
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        try {
            assertTrue("it stopped at the changed file", runBlocking { auto.saveWhenLeaving() } is SaveOutcome.ChangedElsewhere)
        } finally {
            auto.stop()
        }
        assertEquals("the status line says why", com.tworabbitssoftware.foldmark.data.save.SaveStatus.NotSaved(com.tworabbitssoftware.foldmark.data.save.FailReason.ChangedElsewhere), statusNow())
        assertTrue("no dialog was opened", dialog() is RecoveryDialogState.None)
        assertArrayEquals("nothing was written to the file that another app changed", changed, provider.bytes())
        assertEquals("the change is kept", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertFalse("and no pending save was left", SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending())
        // D-07 comes at the next manual Save
        app().recoveryOf(MAIN_WINDOW)!!.onSave()
        waitUntil("the next manual Save asks with D-07") { dialog() is RecoveryDialogState.ChangedElsewhere }
    }

    @Test fun anAutomaticSaveThatStoppedForLowStorageShowsTheLowStorageLineWithNoDialog() {
        app().freeSpace = com.tworabbitssoftware.foldmark.data.save.FreeSpace { 0L } // the saver takes it when the document opens
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        val before = provider.bytes()
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        try {
            assertTrue("it stopped for room", runBlocking { auto.saveWhenLeaving() } is SaveOutcome.LowStorage)
        } finally {
            auto.stop()
        }
        assertTrue("the status line says Low storage", statusNow() is com.tworabbitssoftware.foldmark.data.save.SaveStatus.LowStorage)
        assertTrue("no dialog was opened", dialog() is RecoveryDialogState.None)
        assertArrayEquals(before, provider.bytes())
        assertEquals(1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun editingStaysPossibleDuringAnAutomaticSaveAndTheMarkCoversOnlyWhatTheWriteHeld() {
        val reached = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        // the saver takes the observer when the document is opened, so it is set first
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (name == "after-backup") {
                    reached.countDown()
                    letGo.await(60, TimeUnit.SECONDS)
                }
            }
        }
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        val saving = CoroutineScope(Dispatchers.Default).async { auto.saveWhenLeaving() }
        try {
            assertTrue("the automatic save reached its middle", reached.await(40, TimeUnit.SECONDS))
            assertTrue("a save is running (the Discard waits on this)", session.saveRunning.value)
            assertFalse("but editing does not wait for it", session.saveInProgress.value)
            // a second highlight goes in while the first save is still writing
            val edit = CoroutineScope(Dispatchers.Default).async { highlightFirstNeedle(session) }
            val done = runBlocking { withTimeoutOrNull(20_000) { edit.await() } }
            assertNotNull("the edit was not held up by the automatic save", done)
        } finally {
            letGo.countDown()
        }
        val outcome = runBlocking { saving.await() }
        auto.stop()
        assertEquals(SaveOutcome.Saved, outcome)
        assertEquals("the file holds only the first highlight (the second came after the write)", 1, highlights(provider.bytes()))
        assertEquals("the mark covers the seq the write held: the second highlight is still unsaved", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals("the document shows both", 2, session.edits.lastSeq.value.toInt())
        // and the next save saves it
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        assertEquals(2, highlights(provider.bytes()))
    }

    @Test fun aDiscardWaitsForAnAutomaticSaveThatIsRunning() {
        val reached = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        // the saver takes the observer when the document is opened, so it is set first
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (name == "after-backup") {
                    reached.countDown()
                    letGo.await(60, TimeUnit.SECONDS)
                }
            }
        }
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        val auto = AutoSaver(app().saverOf(MAIN_WINDOW)!!, session, CoroutineScope(Dispatchers.Default), enabled = { true })
        val saving = CoroutineScope(Dispatchers.Default).async { auto.saveWhenLeaving() }
        lateinit var discard: kotlinx.coroutines.Job
        try {
            assertTrue(reached.await(40, TimeUnit.SECONDS))
            // the save is in its middle: only now is the Discard asked (asked earlier it could run before the save started, and there would be nothing to wait for)
            discard = CoroutineScope(Dispatchers.Default).launch { session.discardUnsaved() }
            runBlocking { delay(1_500) }
            assertFalse("the Discard has not run: it waits for the save", discard.isCompleted)
            assertTrue("the highlight is still in the journal", app().editLedgers.forDocument(id).unsavedCount.value == 1)
        } finally {
            letGo.countDown()
        }
        assertEquals(SaveOutcome.Saved, runBlocking { saving.await() })
        runBlocking { withTimeoutOrNull(30_000) { discard.join() } }
        assertTrue("then it runs", discard.isCompleted)
        auto.stop()
        assertEquals("the saved highlight is in the user's file, not dropped", 1, highlights(provider.bytes()))
    }

    // ================================================================ INV-1 row: the 30-day draft removal (Do 3)

    private fun ageTheDraft(id: DocumentId, ageMillis: Long) {
        val then = System.currentTimeMillis() - ageMillis
        ledgerFolder(id).walkTopDown().forEach { it.setLastModified(then) }
    }

    @Test fun aThirtyOneDayOldDraftWithTheAppNotOpenedSinceDayThirtyIsStillThereAndTheWarningShowsAndItGoesNoSoonerThanThreeDaysLater() {
        val (_, id) = withADraft()
        ageTheDraft(id, 31 * day)
        val t0 = System.currentTimeMillis()
        var now = t0
        app().home.nowMillis = { now }
        refresh()
        // day 31, the app was not opened since day 30: the draft is there, and the warning is for Home to show
        var item = items().single { it.entry.id == id }
        assertEquals(WorkState.Unsaved, item.work)
        assertEquals("the warning shows for it", listOf(id), app().home.state.value.warnings.map { it.item.entry.id })
        assertTrue("its marker says how old it is", item.draftDays >= 31)
        // it was not SHOWN yet (nothing drew it): ten days later it is still not removed
        now = t0 + 10 * day
        refresh()
        assertEquals("never removed while its warning has not been shown", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        // now Home draws it: the three days start here
        runBlocking { app().home.draftWarningShown(id) }
        now = t0 + 12 * day + day / 2 // two and a half days after it was shown
        refresh()
        assertEquals("no sooner than three days after the warning was first shown", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        runBlocking { app().home.draftWarningShown(id) } // shown again: the clock still counts from the FIRST time
        now = t0 + 13 * day
        refresh()
        assertEquals("three days after the first showing the draft goes", 0, app().editLedgers.forDocument(id).unsavedCount.value)
        item = items().single { it.entry.id == id }
        assertEquals(WorkState.Clean, item.work)
        assertTrue(app().home.state.value.warnings.isEmpty())
    }

    @Test fun aPendingSavePastThirtyDaysStaysWhateverItsWarningSays() {
        val (_, id) = withAPendingSave()
        ageTheDraft(id, 45 * day)
        val t0 = System.currentTimeMillis()
        var now = t0
        app().home.nowMillis = { now }
        refresh()
        runBlocking { app().home.draftWarningShown(id) }
        now = t0 + 20 * day
        refresh()
        refresh()
        val item = items().single { it.entry.id == id }
        assertEquals("still a pending save", WorkState.Pending, item.work)
        assertTrue("its journal, backup and kept new version stay", SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal()?.let { File(it.pendingFile).isFile && File(it.backupFile).isFile } == true)
        assertTrue("no warning is made for a pending save", app().home.state.value.warnings.isEmpty())
        assertEquals("its entries are untouched", 1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    /** A draft is restored and saved: the file is clean. */
    private fun saveTheDraft(provider: DeviceProvider) {
        openAgain(provider)
        val session = openedSession()
        waitUntil("D-03 shows") { dialog() is RecoveryDialogState.Recover }
        app().recoveryOf(MAIN_WINDOW)!!.onRestoreChanges()
        waitUntil("the question is answered") { !session.awaitingAnswer.value && !session.readOnly.value && session.state.value is SessionState.Open }
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        closeSession(forgetIt = true)
    }

    /** A new edit in a clean file: a NEW draft. */
    private fun aNewDraft(provider: DeviceProvider, id: DocumentId) {
        openAgain(provider)
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession(forgetIt = true)
    }

    /**
     * The architect's MAJ-1, first half: the old draft's warning was shown, the draft was saved, a NEW edit made a new draft, and no Home refresh came in between (so nothing cleared the record).
     * The new draft is 31 days old and its warning was never shown: it must NOT be removed, and the warning shows; it goes only 3 days after it was shown for THIS draft.
     */
    @Test fun aSavedDraftsOldShowingDoesNotLetALaterDraftGoWithoutItsOwnWarning() {
        val (provider, id) = withADraft()
        ageTheDraft(id, 31 * day)
        val shownAt = System.currentTimeMillis()
        var now = shownAt
        app().home.nowMillis = { now }
        refresh()
        runBlocking { app().home.draftWarningShown(id) } // the first draft's warning was shown
        saveTheDraft(provider)
        aNewDraft(provider, id)
        // the new draft's last change is fixed by hand, a day after that showing: the phone's file times are coarse and its clock can be set by the host, so the order of two times a few seconds apart is not left to them
        val changedAt = shownAt + day
        ledgerFolder(id).walkTopDown().forEach { it.setLastModified(changedAt) }
        now = changedAt + 31 * day // the new draft is 31 days old; no refresh has run since the new edit
        refresh()
        assertEquals("not removed: its own warning was never shown", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals("and its warning shows", listOf(id), app().home.state.value.warnings.map { it.item.entry.id })
        // it goes only 3 days after the warning is shown for THIS draft
        runBlocking { app().home.draftWarningShown(id) }
        now += 2 * day
        refresh()
        assertEquals("two days after its own showing: still there", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        now += day
        refresh()
        assertEquals("three days after its own showing: it goes", 0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    /**
     * MAJ-1, second half: a refresh that finds the file clean forgets the showing. Shown with the clock AHEAD (a showing "in the future" of the later edit), where the age rule alone would
     * accept the stale record: only forgetting it keeps the new draft safe.
     */
    @Test fun aRefreshThatFindsTheFileCleanForgetsTheOldShowing() {
        val (provider, id) = withADraft()
        ageTheDraft(id, 31 * day)
        val real = System.currentTimeMillis()
        var now = real + 10 * day // the clock was ahead when the first warning was shown
        app().home.nowMillis = { now }
        refresh()
        runBlocking { app().home.draftWarningShown(id) } // recorded as real + 10 days
        saveTheDraft(provider)
        refresh() // the file is clean: the showing of that draft goes
        aNewDraft(provider, id)
        ledgerFolder(id).walkTopDown().forEach { it.setLastModified(real) } // the new draft's last change, fixed by hand (the phone's file times are coarse)
        now = real + 31 * day // the clock is right again; the new draft is 31 days old
        refresh()
        assertEquals("not removed: no warning was shown for this draft", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals(listOf(id), app().home.state.value.warnings.map { it.item.entry.id })
    }

    @Test fun aYoungDraftIsNeverWarnedAbout() {
        val (_, id) = withADraft()
        ageTheDraft(id, 5 * day)
        refresh()
        assertTrue(app().home.state.value.warnings.isEmpty())
        assertEquals(0, items().single { it.entry.id == id }.draftDays)
    }

    // ================================================================ INV-1 row: Android clears storage when space is low (Do 5)

    @Test fun androidClearsStorageEverySaveAndDraftFileIsUnderTheFilesFolderAndClearingTheCacheLeavesThemAll() {
        val (provider, id) = withAPendingSave()
        // a second document with a plain draft
        val (_, draftId) = withADraft()
        val cache = listOf(context.cacheDir, context.externalCacheDir).filterNotNull().map { it.canonicalFile }
        val persistent = listOf(context.filesDir.canonicalFile, context.noBackupFilesDir.canonicalFile)
        val mine = listOf(docDir(id), docDir(draftId), ledgerFolder(id), ledgerFolder(draftId), File(app().appRoot, "registry"))
        val files = mine.flatMap { it.walkTopDown().filter { f -> f.isFile }.toList() }
        assertTrue("there are save and draft files to look at", files.size >= 6)
        for (f in files) {
            val p = f.canonicalFile
            assertTrue("$p is under the files folder", persistent.any { p.path.startsWith(it.path) })
            assertTrue("$p is not in a cache folder", cache.none { p.path.startsWith(it.path) })
        }
        // Android empties the cache folder when space is low
        val before = files.map { it.path to it.length() }.toSet()
        for (c in listOf(context.cacheDir, context.externalCacheDir).filterNotNull()) c.listFiles().orEmpty().forEach { it.deleteRecursively() }
        val after = mine.flatMap { it.walkTopDown().filter { f -> f.isFile }.toList() }.map { it.path to it.length() }.toSet()
        assertEquals("clearing the cache left every save and draft file", before, after)
        // the app still opens the document and finds its draft and its pending save
        openAgain(provider)
        openedSession()
        waitUntil("D-17 shows: the pending save survived") { dialog() is RecoveryDialogState.Pending }
    }

    // ================================================================ INV-1 row: the sweep never deletes an only copy (Do 6)

    private fun trashIsEmpty() = File(app().appRoot, RetiredFolder.TRASH).listFiles().orEmpty().isEmpty()

    @Test fun aCleanArrivalWhoseRegistryAndListEntriesAreBothDeletedIsKeptAndHomeOffersItAsRecovered() {
        val (_, id) = openFile(arrival = true)
        orphan(id)
        refresh()
        assertTrue("the sweep keeps its folder", docDir(id).isDirectory)
        val item = recoveredItem(id)
        assertNotNull("Home offers it as a recovered entry", item)
        assertEquals(0, item!!.recovered!!.unsavedChanges)
        assertEquals(WorkState.Clean, item.work)
        // and again at the next refresh: still kept
        refresh()
        assertTrue(docDir(id).isDirectory)
    }

    @Test fun aFolderWithTheRetiredNoteAndNothingAfterItsLatestMarkIsRemoved() {
        val (_, id) = openFile()
        orphan(id)
        writeNote(id)
        refresh()
        assertFalse("the folder is gone", docDir(id).exists())
        assertTrue("docs-trash is emptied", trashIsEmpty())
        assertNull(recoveredItem(id))
    }

    @Test fun aFolderWithoutTheNoteIsNeverRemovedEvenWithNothingAfterItsMark() {
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }) // saved: nothing after the latest mark
        assertEquals(0, app().editLedgers.forDocument(id).unsavedCount.value)
        orphan(id)
        refresh()
        refresh()
        assertTrue("no note, so the folder stays", docDir(id).isDirectory)
        assertNotNull(recoveredItem(id))
        assertEquals(1, highlights(provider.bytes()))
    }

    @Test fun aNotedFolderWithAnEntryAfterItsMarkIsKeptAndShownAsRecoveredWithUnsavedChanges() {
        val (_, id) = withADraft()
        orphan(id)
        writeNote(id)
        refresh()
        assertTrue(docDir(id).isDirectory)
        assertEquals(1, recoveredItem(id)!!.recovered!!.unsavedChanges)
        assertEquals(1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun aNotedFolderWithASaveJournalIsKeptAndShownAsAnOrdinaryUnfinishedEntry() {
        val (_, id) = withAPendingSave()
        orphan(id)
        writeNote(id)
        refresh()
        assertTrue(docDir(id).isDirectory)
        assertTrue(SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending())
        val item = items().single { it.entry.id == id }
        assertNull("an ordinary entry, not a recovered one", item.recovered)
        assertEquals(WorkState.Pending, item.work)
    }

    @Test fun aNotedFolderWithATempJournalIsKept() {
        val (_, id) = withAPendingSave()
        val dirs = DocumentDirs.of(app().appRoot, id)
        // a whole temp journal and no journal: the cut-off end of a replace (it IS the journal)
        assertTrue(dirs.journalFile.renameTo(File(dirs.journalFile.path + ".tmp")))
        orphan(id)
        writeNote(id)
        refresh()
        assertTrue("kept", docDir(id).isDirectory)
        assertTrue(File(dirs.journalFile.path + ".tmp").isFile)
        assertEquals(WorkState.Pending, items().single { it.entry.id == id }.work)
    }

    @Test fun aNotedFolderWithADamagedNoteIsKept() {
        val (_, id) = openFile()
        orphan(id)
        DocumentDirs.of(app().appRoot, id).retiredNote.writeText("this is not a note")
        refresh()
        assertTrue("a damaged note is not a tombstone", docDir(id).isDirectory)
        assertNotNull(recoveredItem(id))
    }

    @Test fun aNotedFolderWhoseLedgerStateCannotBeTrustedIsKept() {
        val (_, id) = openFile()
        orphan(id)
        writeNote(id)
        File(ledgerFolder(id), "state").writeText("this is not a state file\n")
        app().resetEditLedgers() // the ledger is read again from its files
        refresh()
        assertTrue("an untrusted state may be the only trace of unsaved work: kept", docDir(id).isDirectory)
        assertTrue(ledgerFolder(id).isDirectory)
        val item = recoveredItem(id)
        assertNotNull(item)
        assertFalse("only Save a copy is offered for it", item!!.recovered!!.canRemove)
        assertTrue(item.recovered!!.unreadableNotes)
        assertEquals("and Remove is refused until a copy was saved", RemoveResult.NotOffered, runBlocking { app().home.remove(item, confirmed = true) })
        assertTrue(docDir(id).isDirectory)
    }

    /**
     * MIN-1 (the architect): a recovered entry whose notes cannot be read (an untrusted ledger state) has no way out until a Save a copy of it was read back as intact: before the copy Remove is
     * refused, after it Remove is offered, asks (and says the app couldn't read all of the notes), and removes it, ledger and folder, with nothing left in the trashes.
     */
    @Test fun anEntryWhoseNotesCouldNotBeReadCanBeRemovedOnlyAfterACopyWasSavedAndReadBack() {
        val (provider, id) = withADraft()
        orphan(id)
        File(ledgerFolder(id), "state").appendText("this line was never written by the app\n")
        app().resetEditLedgers()
        refresh()
        var item = recoveredItem(id)!!
        assertTrue(item.recovered!!.unreadableNotes)
        assertFalse("before the copy only Save a copy is offered", item.recovered!!.canRemove)
        assertEquals(RemoveResult.NotOffered, runBlocking { app().home.remove(item, confirmed = true) })
        assertTrue("nothing was touched", docDir(id).isDirectory && ledgerFolder(id).isDirectory)
        val target = provider.newDocument("way-out")
        assertTrue("the copy was saved and read back", runBlocking { app().home.saveRecoveredCopy(item, target) })
        assertEquals("the copy holds the change", 1, highlights(provider.bytesOf(target)))
        refresh()
        item = recoveredItem(id)!!
        assertTrue("after an intact copy Remove is offered", item.recovered!!.canRemove)
        assertTrue("and its question will say the notes could not be read", item.recovered!!.unreadableNotes)
        assertEquals(RemoveResult.NeedsConfirmation, runBlocking { app().home.remove(item, confirmed = false) })
        assertTrue(docDir(id).isDirectory)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = true) })
        assertFalse("the folder is gone", docDir(id).exists())
        assertFalse("and the ledger", ledgerFolder(id).exists())
        assertNull(recoveredItem(id))
        assertTrue(trashIsEmpty())
        assertTrue(File(app().noBackupFilesDir, "edit-ledger-trash").listFiles().orEmpty().isEmpty())
    }

    /** The same way out for a damaged save note: the folder holds a journal nobody can read; after an intact copy it can go, and the trash is emptied although a journal is in it (the user confirmed). */
    /**
     * Cycle 47: the confirmed copy and its NAME are kept INSIDE the recovered folder, so after a restart (nothing of Home's memory is left) Remove is still offered, naming the copy, and the record
     * goes with the folder: a later folder with the same id never finds an old confirmed copy (the reviewer's NITs on cycle 47).
     */
    @Test fun theConfirmedCopyAndItsNameAreRememberedAfterARestartAndGoWithTheFolder() {
        val (provider, id) = withADraft()
        orphan(id)
        File(ledgerFolder(id), "state").appendText("this line was never written by the app\n")
        app().resetEditLedgers()
        refresh()
        assertNull("no copy yet", recoveredItem(id)!!.recovered!!.copyName)
        val target = provider.newDocument("remembered")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(recoveredItem(id)!!, target) })
        val copyName = app().targetIo.meta(target)?.displayName
        assertNotNull(copyName)
        val dirs = DocumentDirs.of(app().appRoot, id)
        assertTrue("the confirmation is kept inside the folder", dirs.confirmedCopyNote.isFile)
        app().resetHome() // a restart: Home's own memory is gone
        refresh()
        val after = recoveredItem(id)!!.recovered!!
        assertTrue("Remove is still offered after the restart", after.canRemove)
        assertEquals("and its question names the copy", copyName, after.copyName)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(recoveredItem(id)!!, confirmed = true) })
        assertFalse("the record went with the folder", dirs.confirmedCopyNote.exists())
        assertTrue(trashIsEmpty())
        // a later folder with the same id (nothing named it, its save note is damaged): it finds no old confirmed copy
        File(dirs.work, "work-s0-1.pdf").also { it.parentFile!!.mkdirs() }.writeBytes(plain)
        dirs.save.mkdirs()
        dirs.journalFile.writeText("this is not a save note\n")
        refresh()
        val later = recoveredItem(id)!!.recovered!!
        assertTrue(later.unreadableNotes)
        assertFalse("a copy that was confirmed for the earlier folder opens nothing here", later.canRemove)
        assertNull(later.copyName)
    }

    /** The reviewer's F-6: closing a document stops its automatic save FIRST, then saves once for leaving, then closes the session. */
    @Test fun closingADocumentStopsItsAutomaticSaveFirstThenSavesForLeavingThenClosesTheSession() {
        val (provider, id) = openFile()
        val session = openedSession()
        // the change is made while the timer cannot run (the setting is switched on after it): it is the leaving that saves
        highlightFirstNeedle(session)
        app().home.prefs.saveAutomatically = true
        val steps = java.util.concurrent.CopyOnWriteArrayList<String>()
        app().closeStepHook = { steps += it }
        try {
            runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        } finally {
            app().closeStepHook = {}
        }
        assertEquals(listOf("stop-autosaver", "save-when-leaving", "close-session"), steps.toList())
        assertEquals("the leaving save wrote the change", 1, highlights(provider.bytes()))
        assertEquals(0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    /** The reviewer's F-7: a recovered entry's Save a copy leaves the recovered folder as it was (its temporary version is written outside it), and old leftovers of a kill are swept. */
    @Test fun aRecoveredCopyWritesItsTemporaryVersionOutsideTheFolderAndTheSweepClearsOldLeftovers() {
        val (provider, id) = withADraft()
        orphan(id)
        refresh()
        val dirs = DocumentDirs.of(app().appRoot, id)
        fun snapshot() = dirs.root.walkTopDown().filter { it.isFile && it.name != "confirmed-copy.kv" }.associate { it.path to (it.length() to it.lastModified()) }
        val before = snapshot()
        val temp = File(app().noBackupFilesDir, "recovered-copy-tmp")
        // only what THIS copy makes is looked at (the review's MIN-2): a young folder that an earlier run or a kill scenario left is none of this test's business, and this test removes its own at the end
        val leftBefore = temp.list().orEmpty().toSet()
        val target = provider.newDocument("outside")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(recoveredItem(id)!!, target) })
        assertEquals("the recovered folder is as it was (no copy-*.pdf, nothing else)", before, snapshot())
        assertEquals("and its temporary version is gone: this copy left nothing new in recovered-copy-tmp", leftBefore, temp.list().orEmpty().toSet())
        // what a kill left: an old one goes with the sweep, a young one (a copy that may be running) stays
        val stale = File(temp, "doc-stale-1").also { File(it, "save").mkdirs(); File(it, "save/copy-1.pdf").writeBytes(plain); it.setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1000L) }
        val young = File(temp, "doc-young-1").also { File(it, "save").mkdirs(); File(it, "save/copy-1.pdf").writeBytes(plain) }
        // the review NIT-1 of WO-11: an OLD folder whose copy is still being written (a slow provider) stays; the same folder goes once no copy is writing into it
        val slow = File(temp, "doc-slow-1").also { File(it, "save").mkdirs(); File(it, "save/copy-1.pdf").writeBytes(plain); it.setLastModified(System.currentTimeMillis() - 3 * 60 * 60 * 1000L) }
        RecoveredCopies.markRunning(slow, true)
        try {
            refresh()
            assertFalse("an old leftover goes", stale.exists())
            assertTrue("a young one stays", young.exists())
            assertTrue("an old folder whose copy is still being written stays", slow.exists())
        } finally {
            RecoveredCopies.markRunning(slow, false)
        }
        refresh()
        assertFalse("once nothing writes into it, it goes", slow.exists())
        young.deleteRecursively() // this test's own young folder is removed again: it must not make the next run (or the next test) fail for an hour
    }

    /** MIN-A (the architect): a damaged confirmation file reads as no copy: only Save a copy is offered. */
    @Test fun aDamagedConfirmationFileMeansNoCopyAndOnlySaveACopyIsOffered() {
        val (provider, id) = withADraft()
        orphan(id)
        File(ledgerFolder(id), "state").appendText("this line was never written by the app\n")
        app().resetEditLedgers()
        refresh()
        assertTrue(runBlocking { app().home.saveRecoveredCopy(recoveredItem(id)!!, provider.newDocument("damaged-confirmation")) })
        refresh()
        assertTrue("with the confirmation intact, Remove is offered", recoveredItem(id)!!.recovered!!.canRemove)
        val dirs = DocumentDirs.of(app().appRoot, id)
        dirs.confirmedCopyNote.writeText("confirmed=1\nname=")
        refresh()
        val item = recoveredItem(id)!!
        assertFalse("damaged (cut, no header): no copy, only Save a copy", item.recovered!!.canRemove)
        assertNull(item.recovered!!.copyName)
        assertEquals(RemoveResult.NotOffered, runBlocking { app().home.remove(item, confirmed = true) })
        assertTrue(docDir(id).isDirectory)
    }

    /** The reviewer's F-8: the crash points of a recovered entry's Remove. A trusted entry is finished by the next sweep (the ledger was already moved away, the folder carries its note). */
    private fun aRemoveKilledAt(point: String): DocumentId {
        val (_, id) = withADraft()
        orphan(id)
        refresh()
        val item = recoveredItem(id)!!
        app().home.retireHook = { if (it == point) throw Crash("killed at $it") }
        try {
            runBlocking { app().home.remove(item, confirmed = true) }
            error("expected a kill at $point")
        } catch (_: Crash) {
        } finally {
            app().home.retireHook = {}
        }
        return id
    }

    @Test fun aKillAfterTheLedgerMovedLeavesAFolderTheNextSweepFinishes() {
        val id = aRemoveKilledAt("recovered-after-ledger")
        assertTrue("the folder is still in docs/, with its note", docDir(id).isDirectory && RetiredFolder.isNoted(DocumentDirs.of(app().appRoot, id)))
        assertFalse("the ledger is already gone", ledgerFolder(id).exists())
        refresh()
        assertFalse("the next sweep removes it (the user confirmed, and nothing is left to keep)", docDir(id).exists())
        assertTrue(trashIsEmpty())
        assertNull(recoveredItem(id))
    }

    @Test fun aKillRightBeforeTheFoldersMoveLeavesAFolderTheNextSweepFinishes() {
        val id = aRemoveKilledAt("recovered-before-clear")
        assertTrue(docDir(id).isDirectory)
        refresh()
        assertFalse(docDir(id).exists())
        assertTrue(trashIsEmpty())
        assertNull(recoveredItem(id))
    }

    /** An entry the app could not read all of: after the kill it is still a recovered entry, and because the confirmed copy is kept inside the folder, Remove is still offered. */
    @Test fun aKillRightBeforeTheFoldersMoveOfAnEntryWithADamagedSaveNoteLeavesItRemovableAgain() {
        val (provider, id) = withADraft()
        orphan(id)
        val dirs = DocumentDirs.of(app().appRoot, id)
        dirs.save.mkdirs()
        dirs.journalFile.writeText("this is not a save note\n")
        refresh()
        assertTrue(runBlocking { app().home.saveRecoveredCopy(recoveredItem(id)!!, provider.newDocument("kill-copy")) })
        refresh()
        app().home.retireHook = { if (it == "recovered-before-clear") throw Crash("killed before the folder's move") }
        try {
            runBlocking { app().home.remove(recoveredItem(id)!!, confirmed = true) }
            error("expected a kill")
        } catch (_: Crash) {
        } finally {
            app().home.retireHook = {}
        }
        refresh()
        val item = recoveredItem(id)!!
        assertTrue("a damaged save note: the sweep keeps the folder", docDir(id).isDirectory)
        assertTrue("and the confirmed copy was kept with it: Remove is offered again", item.recovered!!.canRemove)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = true) })
        assertFalse(docDir(id).exists())
        assertTrue(trashIsEmpty())
    }

    private fun trashFolder(name: String, journal: Boolean = true, mark: String? = null, tempOnly: Boolean = false): File {
        val dir = File(File(app().appRoot, RetiredFolder.TRASH), name)
        File(dir, "work").mkdirs()
        File(dir, "work/work-s0-1.pdf").writeBytes(plain)
        File(dir, "save").mkdirs()
        // a damaged journal is a file that is not a save note; a leftover temp file counts as a possible save only when it was written to its end (`end=1`) in a format the app does not know:
        // one that was cut is a first write that died, and no save was ever pending (SaveStore.state)
        if (journal) {
            if (tempOnly) File(dir, "save/journal.kv.tmp").writeText("foldmark-kv 1\nformat=9\nend=1\n") else File(dir, "save/journal.kv").writeText("this is not a save note\n")
        }
        if (mark != null) File(dir, "removed-by-user.kv").writeText(mark)
        return dir
    }

    /**
     * Cycle 47 (the reviewer's MIN-1 and NIT): `docs-trash/` keeps a folder that may hold an unfinished save (a journal, a damaged one, or its leftover temp file); only a folder with the intact
     * "removed by the user after a confirmed copy" mark is emptied whatever its doubt; a damaged mark is no mark.
     */
    @Test fun theTrashKeepsAFolderThatMayHoldAnUnfinishedSaveUnlessItCarriesTheIntactMarkOfAConfirmedRemove() {
        val damagedJournalNoMark = trashFolder("a-damaged-journal-and-no-mark")
        val damagedMark = trashFolder("a-damaged-mark", mark = "removedByUser=")
        val tempFileNoMark = trashFolder("a-leftover-temp-file-and-no-mark", tempOnly = true)
        val intactMarkDamagedJournal = trashFolder("an-intact-mark-and-a-damaged-journal", mark = null).also { RetiredFolder.writeRemovedByUserMark(DocumentDirs(it)) }
        val intactMarkTempFile = trashFolder("an-intact-mark-and-a-leftover-temp-file", tempOnly = true).also { RetiredFolder.writeRemovedByUserMark(DocumentDirs(it)) }
        val noDoubt = trashFolder("nothing-in-doubt", journal = false)
        refresh()
        assertTrue("a damaged journal and no mark: kept", damagedJournalNoMark.isDirectory)
        assertTrue("a damaged mark is no mark: kept", damagedMark.isDirectory)
        assertTrue("a leftover temp file and no mark: kept", tempFileNoMark.isDirectory)
        assertFalse("the intact mark lets a folder with a damaged journal go", intactMarkDamagedJournal.exists())
        assertFalse("the intact mark lets a folder with a leftover temp file go", intactMarkTempFile.exists())
        assertFalse("a folder with nothing in doubt goes", noDoubt.exists())
    }

    @Test fun anEntryWithADamagedSaveNoteCanBeRemovedOnlyAfterACopyWasSavedAndReadBack() {
        val (provider, id) = withADraft()
        orphan(id)
        val dirs = DocumentDirs.of(app().appRoot, id)
        dirs.save.mkdirs()
        dirs.journalFile.writeText("this is not a save note\n")
        refresh()
        var item = recoveredItem(id)!!
        assertTrue("a damaged note: a save may be pending, and nobody can say what it was", item.recovered!!.unreadableNotes)
        assertFalse(item.recovered!!.canRemove)
        assertEquals(RemoveResult.NotOffered, runBlocking { app().home.remove(item, confirmed = true) })
        assertTrue(dirs.journalFile.isFile)
        val target = provider.newDocument("way-out-note")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(item, target) })
        assertEquals(1, highlights(provider.bytesOf(target)))
        refresh()
        item = recoveredItem(id)!!
        assertTrue(item.recovered!!.canRemove)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = true) })
        assertFalse(docDir(id).exists())
        assertTrue("docs-trash is emptied, the damaged note with it", trashIsEmpty())
    }

    /** NIT-1: the entry is named by the PDF's own title, else "Recovered document" and its date. */
    @Test fun aRecoveredEntryIsNamedByTheTitleOfItsPdfElseByTheWordsAndItsDate() {
        val (_, id) = openFile()
        orphan(id)
        val work = DocumentDirs.of(app().appRoot, id).work.listFiles().orEmpty().first { it.name.startsWith("work-") }
        work.writeBytes("%PDF-1.4\n1 0 obj\n<< /Title (Sabac lease) >>\nendobj\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        refresh()
        assertEquals("the PDF's title", "Sabac lease", recoveredItem(id)!!.entry.name)
        work.writeBytes("%PDF-1.4\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
        refresh()
        val name = recoveredItem(id)!!.entry.name
        assertTrue("no title: the words and the date: $name", name.startsWith("Recovered document, ") && name.length > "Recovered document, ".length)
    }

    @Test fun aNotedFolderThatAPresentButUnreadableRegistryEntryFileNamesIsKept() {
        val (_, id) = openFile()
        closeSession(forgetIt = true)
        app().resetHome()
        File(File(app().appRoot, "registry"), "${id.value}.kv").writeText("garbage that is not an entry\n")
        writeNote(id)
        refresh()
        assertTrue("an entry file names it, readable or not", docDir(id).isDirectory)
        assertNull("it is not a recovered entry either: something names it", recoveredItem(id))
    }

    @Test fun theOpenDocumentsFolderAndTheRememberedOnesAreNeverRemoved() {
        val (provider, id) = openFile()
        val session = openedSession()
        // the open document, with its registry entry and list entry lost and a note written: still not removed
        app().registry.remove(id)
        writeNote(id)
        refresh()
        assertTrue("the open document's folder stays", docDir(id).isDirectory)
        assertEquals(id, session.id)
        // the remembered one: closed, but the next start would open it again
        closeSession()
        assertEquals(provider.address, app().lastDocuments.load(MAIN_WINDOW))
        app().resetHome()
        refresh()
        assertTrue("the remembered document's folder stays", docDir(id).isDirectory)
        assertNull("and it is not offered as recovered either", recoveredItem(id))
    }

    @Test fun unsavedChangesInARecoveredFolderAreOfferedSavedInACopyAndNamedInTheRemoveQuestion() {
        val (provider, id) = withADraft()
        orphan(id)
        refresh()
        val item = recoveredItem(id)
        assertNotNull("Home offers it", item)
        assertEquals("recovered, with unsaved changes", 1, item!!.recovered!!.unsavedChanges)
        assertEquals(com.tworabbitssoftware.foldmark.feature.home.HomeMarker.RecoveredWithChanges, item.marker)
        val target = provider.newDocument("recovered-copy")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(item, target) })
        assertEquals("the file from Save a copy contains the highlight", 1, highlights(provider.bytesOf(target)))
        assertTrue("the copy deleted nothing", docDir(id).isDirectory)
        assertEquals(1, app().editLedgers.forDocument(id).unsavedCount.value)
        // Remove asks first, and its question names the 1 unsaved change
        assertEquals(RemoveResult.NeedsConfirmation, runBlocking { app().home.remove(item, confirmed = false) })
        assertEquals("the question names the unsaved change", 1, recoveredItem(id)!!.recovered!!.unsavedChanges)
        assertTrue(docDir(id).isDirectory)
    }

    @Test fun aListEntryWithoutARegistryEntryShowsAsTheOrdinaryEntryNotASecondRecoveredOne() {
        val (_, id) = openFile()
        closeSession(forgetIt = true)
        app().registry.remove(id)
        refresh()
        assertEquals("one entry", 1, items().count { it.entry.id == id })
        assertNull("the ordinary one, not a recovered one", items().single { it.entry.id == id }.recovered)
    }

    @Test fun aRecoveredCopyAppliesExactlyTheEntriesAfterItsOwnSeqEvenWithAnUntrustedStateFile() {
        // MIN-2: a copy at seq 1, entries 1 and 2 in the journal, an untrusted state file: the saved copy holds 2 highlights, not 3.
        // (a real save compacts the journal, so the scene is built by hand: the saved bytes of a document with one highlight become the copy at seq 1)
        val (donor, _) = openFile()
        highlightFirstNeedle(openedSession())
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        val oneHighlight = donor.bytes()
        assertEquals(1, highlights(oneHighlight))
        closeSession(forgetIt = true)
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session) // entry 1
        highlightFirstNeedle(session) // entry 2
        assertEquals(listOf(1L, 2L), runBlocking { app().editLedgers.forDocument(id).entriesAfter(0) }.map { it.seq })
        orphan(id)
        File(DocumentDirs.of(app().appRoot, id).work, "work-s1-99.pdf").writeBytes(oneHighlight) // the copy at seq 1 (the newest by its counter)
        File(ledgerFolder(id), "state").appendText("this line was never written by the app\n")
        app().resetEditLedgers()
        refresh()
        val item = recoveredItem(id)
        assertNotNull(item)
        val target = provider.newDocument("min2")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(item!!, target) })
        assertEquals("the copy's own highlight plus entry 2; entry 1 is not drawn twice", 2, highlights(provider.bytesOf(target)))
    }

    @Test fun aRecoveredEntryUsesTheCopyTheTrustedLedgerNamesNotJustTheNewest() {
        val (provider, id) = openFile()
        val session = openedSession()
        highlightFirstNeedle(session)
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        orphan(id)
        // a stray, newer-numbered copy that the ledger does not name (a kill left it): the ledger's own copy is the one
        val dirs = DocumentDirs.of(app().appRoot, id)
        val named = app().editLedgers.forDocument(id).workingCopy()!!
        File(dirs.work, "work-s0-999.pdf").writeBytes(plain)
        refresh()
        val target = provider.newDocument("named")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(recoveredItem(id)!!, target) })
        assertEquals("the ledger's copy (one highlight), not the stray plain one", 1, highlights(provider.bytesOf(target)))
        assertTrue(named.isFile)
    }

    @Test fun removingARecoveredEntryAsksFirstWritesTheNoteFirstAndTheFolderGoesLast() {
        val (_, id) = withADraft()
        orphan(id)
        refresh()
        val item = recoveredItem(id)!!
        val seen = ArrayList<String>()
        var ledgerMovedNotDeleted = false
        app().home.retireHook = { point ->
            seen += point
            val dirs = DocumentDirs.of(app().appRoot, id)
            when (point) {
                "recovered-after-note" -> assertTrue("the note is there before anything else changed", dirs.retiredNote.isFile && ledgerFolder(id).isDirectory)
                "recovered-after-ledger" -> {
                    assertTrue("the folder is still whole while the ledger moves away", dirs.retiredNote.isFile && dirs.work.isDirectory && !ledgerFolder(id).exists())
                    ledgerMovedNotDeleted = File(app().noBackupFilesDir, "edit-ledger-trash").listFiles().orEmpty().isNotEmpty()
                }
                "recovered-before-clear" -> assertTrue("the folder is whole right before its one rename", dirs.work.listFiles().orEmpty().isNotEmpty())
            }
        }
        assertEquals(RemoveResult.NeedsConfirmation, runBlocking { app().home.remove(item, confirmed = false) })
        assertTrue(docDir(id).isDirectory)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = true) })
        assertEquals(listOf("recovered-after-note", "recovered-after-ledger", "recovered-before-clear"), seen)
        assertFalse(docDir(id).exists())
        assertTrue("docs-trash is emptied", trashIsEmpty())
        assertNull(recoveredItem(id))
        assertTrue("the unsaved changes were MOVED to the ledger trash (one rename), not deleted in place", ledgerMovedNotDeleted)
        assertTrue("and the sweep emptied edit-ledger-trash/ with docs-trash/ (the user confirmed the question that named them)", File(app().noBackupFilesDir, "edit-ledger-trash").listFiles().orEmpty().isEmpty())
    }

    /** The reviewer's note on one-doc r3: edit-ledger-trash/ is emptied with docs-trash/ by the sweep (what a kill left in it, too). */
    @Test fun theSweepEmptiesTheLedgerTrashWithDocsTrash() {
        val (_, id) = openFile()
        closeSession(forgetIt = true)
        // a ledger forgotten under rule 4 (nothing to keep) and then a kill before anything else: it sits in edit-ledger-trash/
        assertTrue((app().editLedgers as FileEditLedgers).forget(id))
        val trash = File(app().noBackupFilesDir, "edit-ledger-trash")
        assertTrue("it was moved there", trash.listFiles().orEmpty().isNotEmpty())
        val strayDocs = File(File(app().appRoot, RetiredFolder.TRASH), "stray").also { File(it, "work").mkdirs(); File(it, "work/x.pdf").writeBytes(plain) }
        refresh()
        assertTrue("the ledger trash is empty", trash.listFiles().orEmpty().isEmpty())
        assertFalse("and so is docs-trash", strayDocs.exists())
    }

    @Test fun aKillRightAfterTheRemoveNoteLeavesTheRecoveredEntryWithItsChanges() {
        val (_, id) = withADraft()
        orphan(id)
        refresh()
        val item = recoveredItem(id)!!
        app().home.retireHook = { if (it == "recovered-after-note") throw Crash("killed after the note") }
        try {
            runBlocking { app().home.remove(item, confirmed = true) }
            error("expected a kill")
        } catch (_: Crash) {
        }
        app().home.retireHook = {}
        refresh()
        assertTrue("the folder is there", docDir(id).isDirectory)
        assertEquals("with its unsaved change: a note alone does not remove it", 1, recoveredItem(id)!!.recovered!!.unsavedChanges)
    }

    @Test fun aRecoveredEntryThatIsNowNamedIsNotRemoved() {
        val (_, id) = withADraft()
        orphan(id)
        refresh()
        val item = recoveredItem(id)!!
        // the user opened its file again meanwhile: a registry entry names the folder now
        app().registry.put(com.tworabbitssoftware.foldmark.data.files.RegistryEntry(id, "identity-x", "content://example/document/x", "x.pdf", null, null, 0))
        assertEquals(RemoveResult.Unknown, runBlocking { app().home.remove(item, confirmed = true) })
        assertTrue(docDir(id).isDirectory)
    }

    @Test fun theSweepRunsAtStartUpBeforeTheFirstOpenAndNeverTouchesAFolderThatNothingMayRemove() {
        val (_, keptId) = withADraft()
        orphan(keptId)
        writeNote(keptId) // a note, but an entry after the mark: kept
        val (_, goneId) = openFile()
        orphan(goneId)
        writeNote(goneId)
        runBlocking { app().home.sweepAtStart() }
        assertTrue(app().home.sweepAtStartDone)
        assertFalse("the clean noted folder went", docDir(goneId).exists())
        assertTrue("the one with an entry after its mark stayed", docDir(keptId).isDirectory)
    }
}
