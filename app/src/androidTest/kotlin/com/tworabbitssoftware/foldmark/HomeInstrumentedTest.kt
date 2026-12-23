// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.RetiredFolder
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.store.RecentEntry
import com.tworabbitssoftware.foldmark.data.store.RemoveResult
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Home with the REAL app underneath (WO-10): the recent list follows what is opened, and the three INV-1 rows it owns (technical-approach section 5) work against
 * the real journals, ledgers and registry: Remove from list, the 50-entry limit, and "Remember recent files" turned off with D-17 on opening.
 */
@RunWith(AndroidJUnit4::class)
class HomeInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    @Before fun setUp() = resetApp()

    @After fun tearDown() = resetApp()

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(50)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun openedSession() = run {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun closeSession() = runBlocking {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private fun refresh() = runBlocking { app().home.refresh() }

    /** A file in its own fake provider, opened through the app. Returns its id once the recent list knows it. */
    private fun openFile(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        return provider to id
    }

    /** One edit in the file's journal: the file now has unsaved changes. */
    private fun makeUnsaved(id: DocumentId) = runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }

    // ---------------------------------------------------------------- the list follows what is opened (F-03, F-16)

    @Test fun anOpenedFileIsListedWithItsNameItsPageCountAndAFirstPagePicture() {
        val (provider, id) = openFile()
        refresh()
        val item = app().home.state.value.items.single()
        assertEquals(id, item.entry.id)
        assertEquals(3, item.entry.pageCount)
        assertTrue(item.entry.name.isNotBlank())
        assertEquals(WorkState.Clean, item.work)
        assertTrue(item.available)
        waitUntil("the first-page picture is made") { runBlocking { app().home.thumbnail(id) } != null }
        assertEquals(provider.address, item.entry.address)
    }

    @Test fun filesOpenedInTheOrderABCAreListedCBA() {
        val ids = (1..3).map {
            closeSession()
            openFile().second
        }
        refresh()
        assertEquals(ids.reversed(), app().home.state.value.items.map { it.entry.id })
    }

    @Test fun closingTheDocumentGoesBackToHomeAndKeepsThePlaceAndTheEntry() {
        val (_, id) = openFile()
        app().closeDocument(MAIN_WINDOW)
        waitUntil("the window has no document") { app().sessions.peek(MAIN_WINDOW) == null }
        assertNull(app().lastDocuments.load(MAIN_WINDOW))
        refresh()
        assertEquals(listOf(id), app().home.state.value.items.map { it.entry.id })
    }

    /**
     * The review NIT-2 of the Home follow-ups: the watcher that keeps the list right follows a session only while it lives. After the close it is complete; one that went on collecting
     * for ever held the closed session, and a late record could add an entry after the app was reset.
     */
    @Test fun theWatcherOfADocumentEndsWhenItsSessionIsClosed() {
        val before = app().home.activeWatchers
        openFile()
        waitUntil("the open document has a watcher") { app().home.activeWatchers > before }
        closeSession()
        waitUntil("the closed session's watcher has ended") { app().home.activeWatchers == before }
        assertEquals("no watcher is left for a closed session", before, app().home.activeWatchers)
    }

    // ---------------------------------------------------------------- INV-1 row: Remove from list (SH-11)

    @Test fun removeFromListCleanTheEntryGoes() {
        val (_, id) = openFile()
        closeSession()
        refresh()
        val item = app().home.state.value.items.single()
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = false) })
        assertNull(app().home.store.entry(id))
        assertTrue(app().home.state.value.items.isEmpty())
    }

    @Test fun removeFromListUnsavedItAsksThenTheDraftGoes() {
        val (_, id) = openFile()
        closeSession()
        makeUnsaved(id)
        refresh()
        val item = app().home.state.value.items.single()
        assertEquals(WorkState.Unsaved, item.work)
        assertEquals(RemoveResult.NeedsConfirmation, runBlocking { app().home.remove(item, confirmed = false) })
        assertNotNull(app().home.store.entry(id))
        assertEquals("the draft is still there while it asks", 1, app().editLedgers.forDocument(id).unsavedCount.value)
        assertEquals(RemoveResult.Removed, runBlocking { app().home.remove(item, confirmed = true) })
        assertNull(app().home.store.entry(id))
        assertEquals("the draft went with it", 0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun removeFromListPendingIsNotOfferedAndNothingChanges() {
        val (_, id) = openFileWithAPendingSave()
        refresh()
        val item = app().home.state.value.items.single { it.entry.id == id }
        assertEquals(WorkState.Pending, item.work)
        assertTrue(item.removeNotOffered)
        assertEquals(RemoveResult.NotOffered, runBlocking { app().home.remove(item, confirmed = true) })
        assertNotNull(app().home.store.entry(id))
        assertTrue("the save journal is untouched", com.tworabbitssoftware.foldmark.data.save.SaveStore(com.tworabbitssoftware.foldmark.data.files.DocumentDirs.of(app().appRoot, id)).mayBePending())
    }

    // ---------------------------------------------------------------- INV-1 row: the 50-entry list limit (F-03)

    @Test fun theFiftyEntryLimitTheOldestCleanEntryDropsAndAFileWithUnsavedChangesNeverDoes() {
        val store = app().home.store
        fun entry(n: Int) = RecentEntry(DocumentId("limit-$n"), "content://example/document/limit-$n", "Čačak $n.pdf", "Downloads", 0L)
        makeUnsaved(DocumentId("limit-1")) // the oldest entry has unsaved changes in the real ledger
        for (n in 1..50) store.record(entry(n))
        store.record(entry(51))
        val ids = store.entries().map { it.id.value }
        assertEquals(50, ids.size)
        assertTrue("the oldest entry has unsaved changes: it stays", "limit-1" in ids)
        assertFalse("the oldest CLEAN entry went instead", "limit-2" in ids)
        assertEquals("limit-51", ids.first())
        // the unsaved one is still on the list after yet another file
        store.record(entry(52))
        assertTrue("limit-1" in store.entries().map { it.id.value })
        assertEquals(50, store.entries().size)
    }

    // ---------------------------------------------------------------- INV-1 row: "Remember recent files" turned off (S-06)

    @Test fun rememberRecentFilesOffHomeShowsOnlyTheUnfinishedWorkAndOpeningItShowsD17() {
        val (_, cleanId) = openFile()
        closeSession()
        val (provider, pendingId) = openFileWithAPendingSave()
        app().home.prefs.remember = false // this order's tests set the preference directly, without WO-13's screen
        refresh()
        val state = app().home.state.value
        assertFalse(state.remember)
        assertEquals("only the unfinished work is listed", listOf(pendingId), state.items.map { it.entry.id })
        assertNull("the ordinary entry is not kept", app().home.store.entry(cleanId))
        assertNotNull("the unfinished entry keeps its place in the list", app().home.store.entry(pendingId))

        // opening it shows D-17 (the save did not finish), not a plain document
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        waitUntil("D-17 shows") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        assertTrue((app().recoveryOf(MAIN_WINDOW)!!.dialog.value as RecoveryDialogState.Pending).info.state.name.isNotEmpty())
    }

    @Test fun anUnfinishedFileThatTheListFileLostIsListedAgainWithTheSettingOff() {
        val (_, id) = openFile()
        closeSession()
        makeUnsaved(id)
        // the list file is lost (or was never written): the app's own registry still knows the document
        app().resetHome()
        app().home.prefs.remember = false
        refresh()
        assertEquals("INV-1: unfinished work is never hidden", listOf(id), app().home.state.value.items.map { it.entry.id })
    }

    // ---------------------------------------------------------------- Find file (SH-11, F-03), round 2

    /** Persisted grants as a test sees them: the fake provider cannot be given real ones. [released] is every address the app let go of. */
    private class FakeGrants(initial: List<String>) : PersistedGrants {
        val held = ArrayList(initial)
        val released = ArrayList<String>()

        override fun list(): List<String> = held.toList()

        override fun release(address: String) {
            released += address
            held -= address
        }

        val taken = ArrayList<String>()

        override fun take(address: String): Boolean {
            taken += address
            if (address !in held) held += address
            return true
        }

        /** When each grant was taken; a grant not named here was taken long ago. */
        val since = HashMap<String, Long>()

        override fun takenAt(address: String): Long = since[address] ?: 0L
    }

    private fun items() = app().home.state.value.items

    @Test fun findFileOnTheSameFileKeepsItsGrantAndItsEntry() {
        val (provider, id) = openFile()
        closeSession()
        provider.setGone(true)
        refresh()
        val item = items().single()
        assertFalse("the file is gone: Not available", item.available)
        provider.setGone(false) // the user found it again and picks the very same file
        val grants = FakeGrants(listOf(provider.address))
        app().home.persisted = grants
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(provider.address)) }
        openedSession()
        waitUntil("the entry is on Home") { app().home.store.entry(id) != null }
        refresh()
        assertEquals(listOf(id), items().map { it.entry.id })
        assertFalse("the grant of the file just picked is not released", provider.address in grants.released)
        assertTrue(provider.address in grants.held)
    }

    @Test fun findFileOnADifferentFileRemovesTheOldCleanEntryAndReleasesItsGrant() {
        val (provider, id) = openFile()
        closeSession()
        provider.setGone(true)
        refresh()
        val item = items().single()
        val other = DeviceProvider(context, "normal", plain)
        val grants = FakeGrants(listOf(provider.address, other.address))
        app().home.persisted = grants
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(other.address)) }
        openedSession()
        waitUntil("the picked file is listed") { app().home.store.entry(idOf(other.address)) != null }
        assertNull("the old, clean entry is gone", app().home.store.entry(id))
        assertEquals(listOf(provider.address), grants.released)
    }

    @Test fun findFileOnAnUnsavedEntryKeepsItsEditsAtTheNewAddress() {
        val (a, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession()
        a.setGone(true)
        refresh()
        val item = items().single()
        assertEquals(WorkState.Unsaved, item.work)
        assertFalse(item.available)
        val b = DeviceProvider(context, "normal", plain) // the same file, found at another place
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(b.address)) }
        val session = openedSession()
        assertEquals("the same document, not a new one", id, session.id)
        assertEquals("the highlight is back on that document", 1, session.edits.unsavedCount.value)
        assertEquals(b.address, app().registry.entry(id)!!.address)
        refresh()
        assertEquals("one entry, no second one", listOf(id), items().map { it.entry.id })
        assertEquals(b.address, items().single().entry.address)
        assertEquals(WorkState.Unsaved, items().single().work)
        assertTrue(items().single().available)
        assertEquals("the lost file's grant goes, the new one stays", listOf(a.address), grants.released)
    }

    @Test fun findFileOnAPendingEntryMovesTheSaveToTheNewAddress() {
        val (a, id) = openFileWithAPendingSave()
        a.setGone(true)
        refresh()
        val item = items().single()
        assertEquals(WorkState.Pending, item.work)
        assertFalse(item.available)
        val b = DeviceProvider(context, "normal", plain)
        app().home.persisted = FakeGrants(listOf(a.address, b.address))
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(b.address)) }
        val session = openedSession()
        assertEquals(id, session.id)
        val info = runBlocking { app().saverOf(MAIN_WINDOW)!!.inspectPending() }
        assertNotNull("the save is still pending, and it is the same one", info)
        assertFalse("its file is reachable now, at the new address", info!!.notAvailable)
        assertEquals(b.address, app().registry.entry(id)!!.address)
        refresh()
        assertEquals(listOf(id), items().map { it.entry.id })
    }

    // ---------------------------------------------------------------- an open by address finds the document a relocation moved there (the reviewer's MAJ-1)

    private fun containsHighlight(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1).contains("Highlight")

    @Test fun afterFindFileOnAnUnsavedEntryClosingAndOpeningItFromHomeAgainIsTheSameDocumentWithItsEdits() {
        val (a, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession()
        a.setGone(true)
        refresh()
        val item = items().single()
        val b = DeviceProvider(context, "normal", plain)
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(b.address)) }
        assertEquals(id, openedSession().id)
        closeSession()
        refresh()
        val entry = items().single().entry
        assertEquals(b.address, entry.address)
        // what Home's Open does: open the entry's address
        app().openDocument(MAIN_WINDOW, Uri.parse(entry.address)).let { runBlocking { it.join() } }
        val reopened = openedSession()
        assertEquals("the same document, not a new one", id, reopened.id)
        assertEquals("with its edits", 1, reopened.edits.unsavedCount.value)
        assertEquals("no second document was made", listOf(id), app().registry.ids())
        assertEquals("and no second entry on Home", listOf(id), app().home.store.entries().map { it.id })
    }

    @Test fun afterFindFileOnAPendingEntryOpeningItFromHomeAgainShowsD17AndFinishSavingWritesToTheNewAddress() {
        val (a, id) = openFileWithAPendingSave()
        a.setGone(true)
        refresh()
        val item = items().single()
        assertEquals(WorkState.Pending, item.work)
        val b = DeviceProvider(context, "normal", plain)
        runBlocking { app().home.findFile(MAIN_WINDOW, item, Uri.parse(b.address)) }
        assertEquals(id, openedSession().id)
        closeSession()
        refresh()
        val entry = items().single().entry
        assertEquals(b.address, entry.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(entry.address)).let { runBlocking { it.join() } }
        assertEquals("the same document", id, openedSession().id)
        waitUntil("D-17 shows: the save did not finish") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        assertEquals(listOf(id), app().registry.ids())
        // Finish saving goes to the new address, not to the lost file
        app().recoveryOf(MAIN_WINDOW)!!.onFinishSaving()
        waitUntil("the new version is in the file at the new address") { containsHighlight(b.bytes()) }
        assertFalse("nothing was written to the lost file's place", containsHighlight(a.bytes()))
    }

    @Test fun d17sOwnFindFilePathAlsoKeepsTheDocumentWhenItsNewAddressIsOpenedAgain() {
        // D-17's "Find file" calls FoldmarkApp.relocate (it does not go through Home): the same reopen must find the document
        val (a, id) = openFileWithAPendingSave()
        a.setGone(true)
        app().openDocument(MAIN_WINDOW, Uri.parse(a.address)).let { runBlocking { it.join() } }
        openedSession()
        waitUntil("D-17 shows") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        val b = DeviceProvider(context, "normal", plain)
        assertTrue("the move was made", runBlocking { app().relocate(MAIN_WINDOW, Uri.parse(b.address)) })
        closeSession()
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("the same document, not a new one", id, openedSession().id)
        waitUntil("D-17 shows again at the new address") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        assertEquals(listOf(id), app().registry.ids())
    }

    @Test fun afterFindFileAnOpenWhoseWorkingCopyIsMissingIsTheMovedDocumentsOwnCaseAndMakesNoNewCopyUnderItsEdits() {
        // the ledger of the MOVED document decides (its copy is missing), not the empty ledger a new id from the address would have: no new seq-0 copy may be
        // recorded under its edits (a new copy would make the next open replay every edit onto a file that already holds some)
        val (a, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession()
        a.setGone(true)
        refresh()
        val b = DeviceProvider(context, "normal", plain)
        runBlocking { app().home.findFile(MAIN_WINDOW, items().single(), Uri.parse(b.address)) }
        openedSession()
        closeSession()
        val copy = File(app().registry.entry(id)!!.workingCopy!!)
        assertTrue(copy.delete())
        val filesBefore = DocumentDirs.of(app().appRoot, id).work.listFiles().orEmpty().map { it.name }
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        val session = openedSession()
        assertEquals("the moved document's own ledger decides", id, session.id)
        assertTrue("read-only: the picked file is the wrong base for its edits", session.readOnly.value)
        assertEquals("no new working copy was made under its edits", filesBefore, DocumentDirs.of(app().appRoot, id).work.listFiles().orEmpty().map { it.name })
        assertEquals("its edits are still counted", 1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    // ---------------------------------------------------------------- one document per file at Find file (cycle 38, F-03)

    /** A file with a document of its own that has unsaved changes (one highlight), closed again. */
    private fun fileWithUnsavedChanges(): Pair<DeviceProvider, DocumentId> {
        val (provider, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        closeSession()
        return provider to id
    }

    private fun openByDocument(id: DocumentId, address: String): com.tworabbitssoftware.foldmark.core.session.DocumentSession {
        closeSession()
        app().openDocument(MAIN_WINDOW, Uri.parse(address), documentId = id).let { runBlocking { it.join() } }
        return openedSession()
    }

    /** Both documents are exactly as they were: their entries, their addresses, their edits, and each opens its own document. */
    private fun assertBothStayAsTheyWere(idU: DocumentId, addressU: String, idV: DocumentId, addressV: String, grants: FakeGrants) {
        assertEquals(addressU, app().registry.entry(idU)!!.address)
        assertEquals(addressV, app().registry.entry(idV)!!.address)
        // the entries of the list are exactly the two; when one more is there, the failure NAMES it (its address and the name it shows), not only a set difference
        val extra = app().home.store.entries().filter { it.id != idU && it.id != idV }
        assertTrue("an entry nobody expected is on the list: " + extra.joinToString { "${it.id.value} (address ${it.address}, shown as \"${it.name}\")" }, extra.isEmpty())
        assertEquals(setOf(idU, idV), app().home.store.entries().map { it.id }.toSet())
        assertTrue("no access was let go", grants.released.isEmpty())
        assertEquals("both keep their edits", 1, app().editLedgers.forDocument(idU).unsavedCount.value)
        assertEquals(addressU, app().home.store.entry(idU)!!.address)
        assertEquals(addressV, app().home.store.entry(idV)!!.address)
        // each entry opens ITS document
        val u = openByDocument(idU, addressU)
        assertEquals(idU, u.id)
        assertEquals(1, u.edits.unsavedCount.value)
        val v = openByDocument(idV, addressV)
        assertEquals(idV, v.id)
    }

    @Test fun findFileOntoAFileWhoseOwnDocumentHasUnsavedChangesIsRefusedAndBothDocumentsStayAsTheyWere() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idV) = fileWithUnsavedChanges()
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertEquals(FindFileResult.Refused, runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) })
        assertTrue("Home says why", app().home.findRefused.value)
        assertNull("nothing was opened", app().sessions.peek(MAIN_WINDOW))
        assertBothStayAsTheyWere(idU, a.address, idV, b.address, grants)
    }

    @Test fun findFileOntoAFileWhoseOwnDocumentHasAPendingSaveIsRefusedAndBothDocumentsStayAsTheyWere() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idV) = openFileWithAPendingSave()
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        assertEquals(WorkState.Pending, items().single { it.entry.id == idV }.work)
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertEquals(FindFileResult.Refused, runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) })
        assertNull("nothing was opened", app().sessions.peek(MAIN_WINDOW))
        assertEquals(a.address, app().registry.entry(idU)!!.address)
        assertEquals(b.address, app().registry.entry(idV)!!.address)
        assertTrue(grants.released.isEmpty())
        assertTrue("its pending save is exactly where it was", DocumentDirs.of(app().appRoot, idV).journalFile.isFile)
        assertEquals(1, app().editLedgers.forDocument(idU).unsavedCount.value)
    }

    @Test fun d17sFindFileIsRefusedTheSameWayAndNothingMoves() {
        // a pending save whose file is gone, moved onto a file that has a document with unsaved changes: relocate refuses before it writes anything
        val (a, idU) = openFileWithAPendingSave()
        val (b, idV) = fileWithUnsavedChanges()
        a.setGone(true)
        app().openDocument(MAIN_WINDOW, Uri.parse(a.address), documentId = idU).let { runBlocking { it.join() } }
        openedSession()
        waitUntil("D-17 shows") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        val journalBefore = DocumentDirs.of(app().appRoot, idU).journalFile.readBytes()
        assertEquals(RelocateOutcome.Refused, runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) })
        assertFalse(runBlocking { app().relocate(MAIN_WINDOW, Uri.parse(b.address)) })
        assertEquals(a.address, app().registry.entry(idU)!!.address)
        assertEquals(b.address, app().registry.entry(idV)!!.address)
        assertArrayEquals("its pending save was not touched", journalBefore, DocumentDirs.of(app().appRoot, idU).journalFile.readBytes())
        assertEquals(1, app().editLedgers.forDocument(idV).unsavedCount.value)
    }

    @Test fun findFileOntoAFileWhoseOwnDocumentIsCleanRetiresThatDocumentAndTheMovedOneTakesTheFile() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idC) = openFile() // clean, on Home
        closeSession()
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertEquals(FindFileResult.Done, runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) })
        assertEquals("the moved document is the one that opened", idU, openedSession().id)
        assertNull("the clean document's Home entry is gone", app().home.store.entry(idC))
        assertNull("and its registry entry", app().registry.entry(idC))
        assertFalse("its grant is NOT let go: the moved document uses the same address (cycle 40)", b.address in grants.released)
        assertTrue("and it is held", b.address in grants.held)
        assertTrue("the lost file's grant was let go", a.address in grants.released)
        refresh()
        assertEquals("one entry is left", listOf(idU), items().map { it.entry.id })
        assertEquals(b.address, items().single().entry.address)
        assertEquals(WorkState.Unsaved, items().single().work)
        assertEquals(1, openedSession().edits.unsavedCount.value)
        // opening the file gives the moved document, with its edit
        closeSession()
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals(idU, openedSession().id)
        assertEquals(1, openedSession().edits.unsavedCount.value)
        assertEquals(listOf(idU), app().registry.ids())
    }

    @Test fun aCleanDocumentThatIsOnlyInTheRegistryIsRetiredAndTheMovedDocumentKeepsTheGrantOfTheFile() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idC) = openFile()
        closeSession()
        app().home.store.remove(idC) // off the list already: only its registry entry is left
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertEquals(FindFileResult.Done, runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) })
        assertNull(app().registry.entry(idC))
        assertFalse("its grant stays: the moved document uses the same address (cycle 40), whether or not a list entry named it", b.address in grants.released)
        assertTrue(b.address in grants.held)
        assertEquals(idU, openedSession().id)
    }

    // ---------------------------------------------------------------- cycle 40: a late refusal, the kept grant, a clean entry, a ledger-only document

    /** The reviewer's MIN-1: the other document becomes unfinished after Home's first look. The refusal at the moment of the move is the same refusal. */
    @Test fun aRefusalAtTheMomentOfTheMoveIsTheSameRefusalAndNothingOpensOrMoves() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idV) = openFile() // clean when Home looks first
        closeSession()
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        // between Home's first look and the move, an unsaved change appears in the other document
        app().home.afterFindFilePreCheck = { makeUnsaved(idV) }
        val result = try {
            runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) }
        } finally {
            app().home.afterFindFilePreCheck = {}
        }
        assertEquals(FindFileResult.Refused, result)
        assertTrue("Home says why", app().home.findRefused.value)
        assertNull("nothing is left open: the document that was opened for the move is closed again, the other one never opens", app().sessions.peek(MAIN_WINDOW))
        assertEquals("nothing moved", a.address, app().registry.entry(idU)!!.address)
        assertEquals(b.address, app().registry.entry(idV)!!.address)
        assertTrue("no access was let go", grants.released.isEmpty())
        assertEquals(1, app().editLedgers.forDocument(idU).unsavedCount.value)
        assertEquals(1, app().editLedgers.forDocument(idV).unsavedCount.value)
    }

    /** The reviewer's MIN-2, the architect's LOW-1: a kill right after the retirement leaves the moved document its access. */
    @Test fun aKillRightAfterTheRetirementLeavesTheMovedDocumentItsAccessToTheFile() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idC) = openFile()
        closeSession()
        a.setGone(true)
        refresh()
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        openByDocument(idU, a.address)
        app().afterRetireHook = { throw Crash("killed right after the retirement") }
        try {
            runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) }
            fail("expected the kill")
        } catch (_: Crash) {
        } finally {
            app().afterRetireHook = {}
        }
        assertNull("the clean document is retired", app().registry.entry(idC))
        assertEquals("the moved document names the file", b.address, app().registry.entry(idU)!!.address)
        assertTrue("and its access is held at this moment", b.address in grants.held)
        assertFalse("it was never let go", b.address in grants.released)
        closeSession()
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("an open of the file gives the moved document", idU, openedSession().id)
    }

    /** The architect's NIT-1, the lead's decision (cycle 40): an entry with nothing unfinished moves nothing, and is never refused. */
    @Test fun findFileOnACleanEntryMovesNothingAndIsNeverRefusedEvenWhenThePickedFilesDocumentHasUnsavedWork() {
        val (a, idC) = openFile() // a clean entry
        closeSession()
        val (b, idV) = fileWithUnsavedChanges() // the picked file's own document has unsaved work
        a.setGone(true)
        refresh()
        val itemC = items().single { it.entry.id == idC }
        assertEquals(WorkState.Clean, itemC.work)
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertEquals(FindFileResult.Done, runBlocking { app().home.findFile(MAIN_WINDOW, itemC, Uri.parse(b.address)) })
        assertFalse("never refused", app().home.findRefused.value)
        assertEquals("the picked file's own document opened, as an ordinary open", idV, openedSession().id)
        assertEquals("with its unsaved work", 1, openedSession().edits.unsavedCount.value)
        assertNull("the old entry is dropped", app().home.store.entry(idC))
        assertEquals("and nothing was moved: its registry entry still names its own file", a.address, app().registry.entry(idC)?.address)
        assertEquals(b.address, app().registry.entry(idV)!!.address)
    }

    /** The reviewer's NIT-2: the file's own document counts when its ledger holds edits, even if its registry entry is lost. */
    @Test fun aDocumentWhoseLedgerHoldsEditsCountsEvenWhenItsRegistryEntryIsLost() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idV) = fileWithUnsavedChanges()
        app().registry.remove(idV) // the registry entry is lost; the ledger and the working copy are still there
        a.setGone(true)
        refresh()
        val itemU = items().single { it.entry.id == idU }
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        assertTrue("the file's own document is unfinished by its ledger", app().home.isUnfinished(idV))
        assertEquals(FindFileResult.Refused, runBlocking { app().home.findFile(MAIN_WINDOW, itemU, Uri.parse(b.address)) })
        assertTrue(app().home.findRefused.value)
        assertNull("nothing was opened", app().sessions.peek(MAIN_WINDOW))
        assertEquals("nothing moved", a.address, app().registry.entry(idU)!!.address)
        assertEquals(1, app().editLedgers.forDocument(idV).unsavedCount.value)
        assertTrue("no access was let go", grants.released.isEmpty())
    }

    // ---------------------------------------------------------------- cycles 41 and 42: the retirement's note first, the folder cleared last

    private fun notedFolderOf(id: DocumentId) = DocumentDirs.of(app().appRoot, id)

    /**
     * A clean document C at B is retired by Find file moving U (unsaved, its own file A gone) onto B; the retirement is killed at [stage] ("after-note",
     * "after-entries" or "before-clear"). Nothing is remembered. Returns B, U and C, with U's session closed.
     */
    private fun retirementKilledAt(stage: String): Triple<DeviceProvider, DocumentId, DocumentId> {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idC) = openFile() // clean, on Home
        closeSession()
        a.setGone(true)
        refresh()
        app().home.persisted = FakeGrants(listOf(a.address, b.address))
        openByDocument(idU, a.address)
        app().home.retireHook = { reached -> if (reached == stage) throw Crash("killed at $reached") }
        try {
            runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) }
            fail("expected the kill at $stage")
        } catch (_: Crash) {
        } finally {
            app().home.retireHook = {}
        }
        closeSession()
        app().lastDocuments.clear(MAIN_WINDOW) // nothing is remembered
        return Triple(b, idU, idC)
    }

    /** After the start and a Home refresh: no stray entry for the file, and the moved document opens with its file and its edit. */
    private fun assertHomeIsRightAndTheMovedDocumentOpens(b: DeviceProvider, idU: DocumentId, idC: DocumentId) {
        refresh()
        assertNull("no registry entry for the retired document", app().registry.entry(idC))
        assertNull("no Home entry for it", app().home.store.entry(idC))
        // (the moved document's list entry follows its registry entry only when Find file finishes; after a kill it may still name the lost file: only the id counts here)
        assertEquals("Home shows one entry: the moved document's, and none for the retired one", listOf(idU), items().map { it.entry.id })
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("the moved document opens with its file", idU, openedSession().id)
        assertEquals("with its edit", 1, openedSession().edits.unsavedCount.value)
    }

    @Test fun aKillAfterTheNoteIsPutRightByTheNextRefreshAndTheRetirementIsCompleted() {
        val (b, idU, idC) = retirementKilledAt("after-note")
        assertTrue("the note is in the folder", RetiredFolder.isNoted(notedFolderOf(idC)))
        assertNotNull("its registry entry is still there", app().registry.entry(idC))
        assertHomeIsRightAndTheMovedDocumentOpens(b, idU, idC)
        assertFalse("the folder was cleared out of docs/", notedFolderOf(idC).root.exists())
        assertFalse("and WO-11's sweep emptied docs-trash/ in the same refresh", File(File(app().appRoot, RetiredFolder.TRASH), idC.value).exists())
    }

    @Test fun aKillAfterTheEntriesLeavesANotedFolderThatNothingNamesAndNoStrayEntryOnHome() {
        val (b, idU, idC) = retirementKilledAt("after-entries")
        assertNull("the registry entry is gone", app().registry.entry(idC))
        assertTrue("the folder carries the note, so the sweep may remove it and nothing else can", RetiredFolder.isNoted(notedFolderOf(idC)))
        assertHomeIsRightAndTheMovedDocumentOpens(b, idU, idC)
        assertFalse("WO-11's sweep removed the noted folder at that refresh (nothing names it, nothing is unfinished)", notedFolderOf(idC).root.exists())
    }

    @Test fun aKillInTheMiddleOfTheClearingLeavesANotedFolderAndNoStrayEntryOnHome() {
        val (b, idU, idC) = retirementKilledAt("before-clear")
        assertTrue(RetiredFolder.isNoted(notedFolderOf(idC)))
        assertNull(app().registry.entry(idC))
        assertHomeIsRightAndTheMovedDocumentOpens(b, idU, idC)
        assertFalse("WO-11's sweep removed the noted folder at that refresh", notedFolderOf(idC).root.exists())
    }

    @Test fun anOpenThatReachesANotedFolderClearsItFirstAndStartsFresh() {
        val (b, idU, idC) = retirementKilledAt("before-clear")
        val stale = notedFolderOf(idC).work.listFiles().orEmpty().map { it.name }
        assertTrue("the retired document's old working copy is still in the noted folder", stale.isNotEmpty())
        // the moved document leaves the file again, so an open of the file gives the retired document's id
        val entryU = app().registry.entry(idU)!!
        app().registry.put(entryU.copy(address = "content://com.example.docs/document/elsewhere-${idU.value}"))
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("the file's own document", idC, openedSession().id)
        assertFalse("fresh: not read-only", openedSession().readOnly.value)
        assertFalse("the note is gone: a fresh folder", RetiredFolder.isNoted(notedFolderOf(idC)))
        assertTrue("the old folder is in docs-trash/", File(File(app().appRoot, RetiredFolder.TRASH), idC.value).isDirectory)
        assertEquals("one new working copy, not the old one", 1, notedFolderOf(idC).work.listFiles().orEmpty().size)
    }

    /** The reviewer's MIN-1 (cycle 42): a note in a folder a registry entry still names is removed by the next refresh when the document stays. */
    @Test fun aNoteInAFolderThatARegistryEntryStillNamesIsRemovedByTheNextRefreshWhenTheDocumentIsRememberedAndThenEdited() {
        val (b, idU, idC) = retirementKilledAt("after-note")
        app().lastDocuments.save(MAIN_WINDOW, b.address) // the remembered document: the repair leaves it alone
        refresh()
        assertFalse("the repair did not retire the remembered document, so the note is removed", RetiredFolder.isNoted(notedFolderOf(idC)))
        assertNotNull(app().registry.entry(idC))
        assertNotNull(app().home.store.entry(idC))
        // it is edited: it must stay for good, and a later refresh does not take it
        makeUnsaved(idC)
        refresh()
        assertFalse(RetiredFolder.isNoted(notedFolderOf(idC)))
        assertNotNull(app().registry.entry(idC))
        assertEquals(WorkState.Unsaved, items().single { it.entry.id == idC }.work)
        assertEquals(WorkState.Unsaved, items().single { it.entry.id == idU }.work)
    }

    // ---------------------------------------------------------------- one-doc round 3: the retired document's edit ledger goes with its folder (the reviewer's MAJ-1)

    private fun ledgerFolderOf(id: DocumentId): File {
        val name = java.security.MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(File(app().noBackupFilesDir, "edit-ledger"), name)
    }

    private fun ledgerTrashHolds(id: DocumentId) = File(app().noBackupFilesDir, "edit-ledger-trash").listFiles().orEmpty().any { it.name.startsWith(ledgerFolderOf(id).name) }

    /** A document edited and SAVED once, closed: clean, but its ledger holds marks and names its working copy. Returns its file and id. */
    private fun savedOnceDocument(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        waitUntil("listed") { app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(session)
        waitUntil("one unsaved change") { session.edits.unsavedCount.value == 1 }
        runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
        waitUntil("saved") { session.edits.unsavedCount.value == 0 }
        // closed the way Back closes it: the window forgets the document, and so does the "remembered last document" (a remembered document is never cleared by a retirement)
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("closed") { app().sessions.peek(MAIN_WINDOW) == null }
        return provider to id
    }

    /** The reviewer's probe: saved once, retired, its file opened again: it opens FRESH, not read-only. */
    @Test fun aRetiredDocumentThatWasSavedOnceOpensFreshAgainAndNotReadOnly() {
        val (provider, id) = savedOnceDocument()
        assertTrue("its ledger folder is there", ledgerFolderOf(id).isDirectory)
        var movedNotDeleted = false
        app().home.retireHook = { reached -> if (reached == "after-ledger") movedNotDeleted = ledgerTrashHolds(id) && !ledgerFolderOf(id).exists() }
        runBlocking { app().home.retireClean(id) }
        app().home.retireHook = {}
        assertNull("retired: no registry entry", app().registry.entry(id))
        assertFalse("its ledger is gone from edit-ledger/", ledgerFolderOf(id).exists())
        assertTrue("it was MOVED to edit-ledger-trash/ (one rename), not deleted in place", movedNotDeleted)
        assertFalse("and WO-11's sweep emptied edit-ledger-trash/ with docs-trash/ in the same refresh", ledgerTrashHolds(id))
        app().lastDocuments.clear(MAIN_WINDOW)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address)).let { runBlocking { it.join() } }
        val again = openedSession()
        assertEquals(id, again.id)
        assertFalse("it opens fresh, not read-only (a leftover ledger would name a working copy that is gone)", again.readOnly.value)
        assertEquals("no entry", 0, again.edits.unsavedCount.value)
        assertEquals("a new working copy", 1, DocumentDirs.of(app().appRoot, id).work.listFiles().orEmpty().size)
    }

    /** F-21 (the review's NIT-7b): a retired document takes its bookmarks with it, so Settings does not count what nobody can reach; another document's bookmarks stay. */
    @Test fun aRetiredDocumentTakesItsBookmarksWithIt() {
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        openedSession()
        waitUntil("listed") { app().home.store.entry(id)?.pageCount == 3 }
        app().bookmarks.add(id, 1, 3)
        app().bookmarks.add(DocumentId("doc-somebody-else"), 0, 5)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(2, 2), app().bookmarks.totals())
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("closed") { app().sessions.peek(MAIN_WINDOW) == null }
        app().lastDocuments.clear(MAIN_WINDOW)
        runBlocking { app().home.retireClean(id) }
        assertNull("retired: no registry entry", app().registry.entry(id))
        assertTrue("its bookmarks went with it", app().bookmarks.list(id).bookmarks.isEmpty())
        assertEquals("the other document's stay", com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(1, 1), app().bookmarks.totals())
    }

    /** F-21 (the review's NIT-3, Find file): a retired document hands its bookmarks to the document that keeps the file when that has none. */
    @Test fun aRetiredDocumentHandsItsBookmarksToTheDocumentThatKeepsTheFile() {
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        openedSession()
        waitUntil("listed") { app().home.store.entry(id)?.pageCount == 3 }
        app().bookmarks.add(id, 1, 3)
        val keeper = DocumentId("doc-the-one-that-keeps-the-file")
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("closed") { app().sessions.peek(MAIN_WINDOW) == null }
        app().lastDocuments.clear(MAIN_WINDOW)
        runBlocking { app().home.retireClean(id, giveBookmarksTo = keeper) }
        assertEquals(listOf(1), app().bookmarks.list(keeper).bookmarks.map { it.page })
        assertTrue(app().bookmarks.list(id).bookmarks.isEmpty())
        assertEquals(com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(1, 1), app().bookmarks.totals())
    }

    /**
     * F-21 (the review's MINOR-1, item 2): Find file onto a file that another clean document names, through `relocateChecked` (not a copy): the document that keeps the file has no bookmarks and gets the
     * retired document's; Settings' count is the same, not doubled. (Save a copy over a file hands none on: `KeepACopyInstrumentedTest`.)
     */
    @Test fun findFileOntoAnotherDocumentsFileGivesTheDocumentThatKeepsItTheRetiredOnesBookmarks() {
        val (b, idB) = openFile()
        app().bookmarks.add(idB, 1, 3)
        closeSession()
        val (a, idA) = openFile()
        assertTrue("the document that moves has none", app().bookmarks.list(idA).bookmarks.isEmpty())
        assertEquals(RelocateOutcome.Moved, runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) })
        assertEquals("it gets the retired one's", listOf(1), app().bookmarks.list(idA).bookmarks.map { it.page })
        assertTrue("the retired one has none", app().bookmarks.list(idB).bookmarks.isEmpty())
        assertEquals(com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(1, 1), app().bookmarks.totals())
    }

    /** A kill between the ledger's move and the folder's: the folder is noted, its ledger is gone; the next open finishes the clearing and starts fresh. */
    @Test fun aKillBetweenTheLedgersMoveAndTheFoldersMoveIsFinishedCleanlyByTheNextOpen() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idC) = savedOnceDocument()
        a.setGone(true)
        refresh()
        openByDocument(idU, a.address)
        app().home.retireHook = { reached -> if (reached == "after-ledger") throw Crash("killed between the ledger's move and the folder's") }
        try {
            runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) }
            fail("expected the kill")
        } catch (_: Crash) {
        } finally {
            app().home.retireHook = {}
        }
        closeSession()
        app().lastDocuments.clear(MAIN_WINDOW)
        assertNull(app().registry.entry(idC))
        assertFalse("the ledger is already gone", ledgerFolderOf(idC).exists())
        assertTrue("the folder is noted and still there", RetiredFolder.isNoted(notedFolderOf(idC)))
        refresh()
        assertEquals("Home shows no stray entry", listOf(idU), items().map { it.entry.id })
        // the moved document leaves the file: an open of the file gives the retired id again
        val entryU = app().registry.entry(idU)!!
        app().registry.put(entryU.copy(address = "content://com.example.docs/document/elsewhere-${idU.value}"))
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        val again = openedSession()
        assertEquals(idC, again.id)
        assertFalse("fresh, not read-only", again.readOnly.value)
        assertFalse("the note is gone", RetiredFolder.isNoted(notedFolderOf(idC)))
        assertEquals(1, notedFolderOf(idC).work.listFiles().orEmpty().size)
    }

    /** Rule 4: a ledger that holds unsaved changes is never forgotten, and its folder stays. */
    @Test fun aLedgerWithUnsavedChangesIsNeverForgottenByTheClearing() {
        val (a, idU) = fileWithUnsavedChanges()
        assertFalse("nothing is forgotten while there is an entry after the latest mark", (app().editLedgers as com.tworabbitssoftware.foldmark.core.session.FileEditLedgers).forget(idU))
        assertTrue("its ledger folder is still there", ledgerFolderOf(idU).isDirectory)
        assertEquals(1, app().editLedgers.forDocument(idU).unsavedCount.value)
        assertNotNull(a)
    }

    // ---------------------------------------------------------------- the repair's two nits

    /** NIT-1: two MOVED documents, both clean: all but the one an open would choose (movedTo's pick) are retired. */
    @Test fun whenTwoMovedDocumentsAreBothCleanOnlyTheOneAnOpenWouldChooseKeepsTheFile() {
        val (_, id1) = openFile().also { closeSession() }
        val (_, id2) = openFile().also { closeSession() }
        val shared = "content://com.example.docs/document/shared-by-two-moved-documents"
        for (id in listOf(id1, id2)) app().registry.put(app().registry.entry(id)!!.copy(address = shared))
        app().lastDocuments.clear(MAIN_WINDOW)
        val pick = app().registry.movedTo(shared)!!
        val other = if (pick == id1) id2 else id1
        assertEquals("both are the file's documents", setOf(id1, id2), app().registry.documentsFor(shared).toSet())
        refresh()
        assertNotNull("the one an open would choose keeps the file", app().registry.entry(pick))
        assertNull("the other one is retired", app().registry.entry(other))
        assertNull(app().home.store.entry(other))
    }

    /** NIT-2: the duplicate a kill leaves because a pending save's JOURNAL names the file (the entry still names the old place) is seen by the repair. */
    @Test fun aDuplicateWhoseJournalNamesTheFileIsSeenByTheRepair() {
        val (a, idU) = openFileWithAPendingSave()
        a.setGone(true)
        val (b, idV) = openFile() // the file's own document, clean
        closeSession()
        openByDocument(idU, a.address)
        app().relocateHook = { throw Crash("killed between the pending save's journal and the registry entry") }
        try {
            runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) }
            fail("expected the kill")
        } catch (_: Crash) {
        } finally {
            app().relocateHook = {}
        }
        closeSession()
        app().lastDocuments.clear(MAIN_WINDOW)
        assertEquals("U's entry still names the old place", a.address, app().registry.entry(idU)!!.address)
        assertEquals("but its journal names B, so U is a document of B too", setOf(idV, idU), app().registry.documentsFor(b.address).toSet())
        refresh()
        assertNull("the clean one is retired", app().registry.entry(idV))
        assertNotNull("the document with the pending save stays", app().registry.entry(idU))
        assertTrue("and keeps its pending save", DocumentDirs.of(app().appRoot, idU).journalFile.isFile)
    }

    // ---------------------------------------------------------------- the repair of two documents naming one file (cycle 40 (b)): at the next Home refresh

    /** A kill between Find file's two writes leaves U's registry entry naming B, which V also has: two documents name one file. Returns B, U and V (no session open, nothing remembered). */
    private fun twoDocumentsNameOneFile(uUnsaved: Boolean, vUnsaved: Boolean): Triple<DeviceProvider, DocumentId, DocumentId> {
        val (a, idU) = if (uUnsaved) fileWithUnsavedChanges() else openFile().also { closeSession() }
        val (b, idV) = if (vUnsaved) fileWithUnsavedChanges() else openFile().also { closeSession() }
        app().registry.put(app().registry.entry(idU)!!.copy(address = b.address)) // U's entry already names B
        app().lastDocuments.clear(MAIN_WINDOW)
        assertEquals("the file's own document is V's", idV, DocumentIdentity.idOf(DocumentIdentity.of(b.address)))
        return Triple(b, idU, idV)
    }

    @Test fun aCleanDuplicateIsRetiredAtTheNextRefreshAndTheMovedDocumentKeepsTheFile() {
        val (b, idU, idV) = twoDocumentsNameOneFile(uUnsaved = true, vUnsaved = false)
        refresh()
        assertNull("the clean one is retired: no registry entry", app().registry.entry(idV))
        assertNull("no Home entry", app().home.store.entry(idV))
        assertFalse("its folder is out of docs/", DocumentDirs.of(app().appRoot, idV).root.exists())
        assertNotNull("the moved document stays", app().registry.entry(idU))
        assertEquals(b.address, app().registry.entry(idU)!!.address)
        assertEquals(1, app().editLedgers.forDocument(idU).unsavedCount.value)
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("an open of the file gives the moved document", idU, openedSession().id)
    }

    @Test fun whenBothAreCleanTheFilesOwnDocumentIsRetiredAndTheMovedOneKeepsTheFile() {
        val (_, idU, idV) = twoDocumentsNameOneFile(uUnsaved = false, vUnsaved = false)
        refresh()
        assertNull("the file's own document goes", app().registry.entry(idV))
        assertNull(app().home.store.entry(idV))
        assertNotNull("the moved one keeps the file", app().registry.entry(idU))
    }

    @Test fun whenBothHaveUnfinishedWorkNothingIsRetiredAndBothStayOnHome() {
        val (_, idU, idV) = twoDocumentsNameOneFile(uUnsaved = true, vUnsaved = true)
        refresh()
        for (id in listOf(idU, idV)) {
            assertNotNull("$id keeps its registry entry", app().registry.entry(id))
            assertNotNull("and its Home entry", app().home.store.entry(id))
            assertEquals("and its edit", 1, app().editLedgers.forDocument(id).unsavedCount.value)
            assertTrue("and its folder", DocumentDirs.of(app().appRoot, id).root.exists())
        }
        assertEquals(setOf(idU, idV), items().map { it.entry.id }.toSet())
    }

    /** The repair never retires the remembered document (the one the next start would open), nor the one open in a window; it waits until it is neither. */
    @Test fun theRememberedDocumentIsNeverRetiredByTheRepair() {
        val (b, idU, idV) = twoDocumentsNameOneFile(uUnsaved = true, vUnsaved = false)
        app().lastDocuments.save(MAIN_WINDOW, b.address) // the remembered document: B's address gives V as the file's own document
        refresh()
        assertNotNull("the remembered clean document stays", app().registry.entry(idV))
        assertNotNull(app().home.store.entry(idV))
        assertNotNull(app().registry.entry(idU))
        // the next start no longer remembers it: the repair retires it at the next refresh
        app().lastDocuments.clear(MAIN_WINDOW)
        refresh()
        assertNull("once it is neither remembered nor open, it is retired", app().registry.entry(idV))
    }

    @Test fun aDocumentOpenInAWindowIsNeverRetiredByTheRepair() {
        val (b, idU, idV) = twoDocumentsNameOneFile(uUnsaved = true, vUnsaved = false)
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address), documentId = idV).let { runBlocking { it.join() } }
        assertEquals(idV, openedSession().id)
        app().lastDocuments.clear(MAIN_WINDOW) // only the open window protects it now
        refresh()
        assertNotNull("the open document stays", app().registry.entry(idV))
        assertNotNull(app().registry.entry(idU))
        closeSession()
        app().lastDocuments.clear(MAIN_WINDOW)
        refresh()
        assertNull("closed and not remembered: retired", app().registry.entry(idV))
    }

    @Test fun anEntryOpensItsOwnDocumentNotWhateverItsAddressGives() {
        val (a, idU) = fileWithUnsavedChanges()
        val (b, idV) = openFile() // a clean document of its own at B
        closeSession()
        // the state a kill between Find file's writes can leave: U's registry entry already names B, which V also has
        val entryU = app().registry.entry(idU)!!
        app().registry.put(entryU.copy(address = b.address))
        assertEquals("an open of the address finds the moved document", idU, app().registry.idFor(b.address))
        assertEquals("but V's own entry opens V", idV, openByDocument(idV, b.address).id)
        assertEquals("and U's opens U, with its edit", idU, openByDocument(idU, b.address).id)
        assertEquals(1, openedSession().edits.unsavedCount.value)
    }

    @Test fun aKillBetweenRelocatesTwoWritesStillLetsAnOpenOfTheNewAddressFindTheDocument() {
        val (a, id) = openFileWithAPendingSave()
        a.setGone(true)
        app().openDocument(MAIN_WINDOW, Uri.parse(a.address), documentId = id).let { runBlocking { it.join() } }
        openedSession()
        waitUntil("D-17 shows") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        val b = DeviceProvider(context, "normal", plain)
        app().relocateHook = { throw Crash("killed between the pending save's journal and the registry entry") }
        try {
            runBlocking { app().relocateChecked(MAIN_WINDOW, Uri.parse(b.address)) }
            fail("expected the kill")
        } catch (_: Crash) {
        } finally {
            app().relocateHook = {}
        }
        // the journal already names B, the registry entry still names A
        assertEquals(b.address, com.tworabbitssoftware.foldmark.data.save.SaveStore(DocumentDirs.of(app().appRoot, id)).readJournal()!!.targetUri)
        assertEquals(a.address, app().registry.entry(id)!!.address)
        closeSession()
        assertEquals("an open of the new address finds the document", id, app().registry.idFor(b.address))
        app().openDocument(MAIN_WINDOW, Uri.parse(b.address)).let { runBlocking { it.join() } }
        assertEquals("the same document, not a new one", id, openedSession().id)
        waitUntil("D-17 shows again at the new address") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
        assertEquals(listOf(id), app().registry.ids())
    }

    // ---------------------------------------------------------------- the sweep of stray grants: what it must not release (the reviewer's NIT-1, NIT-2, LOW-2)

    @Test fun theSweepDoesNotReleaseAGrantTakenSinceTheAppStartedEvenBeforeTheListNamesIt() {
        val newOne = "content://example/document/picked-just-now"
        val oldOne = "content://example/document/forgotten-long-ago"
        val grants = FakeGrants(listOf(oldOne, newOne))
        grants.since[oldOne] = 1_000L
        grants.since[newOne] = 90_000L
        app().home.persisted = grants
        app().home.startedMillis = 50_000L // the app started at 50 000; the second grant was taken after that, while the first refresh was still running
        refresh()
        assertEquals("a grant from before the start that nothing names is let go", listOf(oldOne), grants.released)
        assertEquals("a grant taken since the start stays", listOf(newOne), grants.held)
    }

    @Test fun whenTheListCannotBeWrittenTheRegistryAloneKeepsTheGrantOfAnUnfinishedFile() {
        // the reviewer's NIT-2: on a full disk the recovery cannot put the unfinished file back on the list, and then only the registry guard keeps its grant
        val (provider, id) = openFile()
        closeSession()
        makeUnsaved(id)
        app().lastDocuments.clear(MAIN_WINDOW) // the remembered last document would keep its grant too, and hide what this test is about
        app().resetHome() // the list is lost: the next start has an empty one
        val folder = File(app().noBackupFilesDir, "home").also { it.mkdirs() }
        assertTrue(folder.setWritable(false))
        try {
            val stray = "content://example/document/stray"
            val grants = FakeGrants(listOf(provider.address, stray))
            app().home.persisted = grants
            refresh()
            assertNull("the list could not be written: the unfinished file is not on it", app().home.store.entry(id))
            assertEquals(listOf(stray), grants.released)
            assertTrue("its grant is kept: Open and Finish saving need it", provider.address in grants.held)
        } finally {
            folder.setWritable(true)
        }
    }

    @Test fun theSweepKeepsTheAddressOfAPendingSavesJournalEvenWhenTheRegistryEntryAndTheListEntryAreBothLost() {
        val (provider, id) = openFileWithAPendingSave()
        assertTrue(File(app().appRoot, "registry/${id.value}.kv").delete()) // the registry entry is lost too
        app().lastDocuments.clear(MAIN_WINDOW) // the remembered last document would keep its grant too
        app().resetHome() // and the list
        val stray = "content://example/document/stray"
        val grants = FakeGrants(listOf(provider.address, stray))
        app().home.persisted = grants
        refresh()
        assertEquals(listOf(stray), grants.released)
        assertTrue("the address Finish saving writes to is kept", provider.address in grants.held)
    }

    // ---------------------------------------------------------------- grants a lost list file would leak (F-03)

    @Test fun aLostListFileDoesNotLeakTheGrantsOfCleanEntriesButKeepsTheOneAnUnfinishedFileNeeds() {
        val clean = (1..3).map {
            closeSession()
            openFile().first.address
        }
        closeSession()
        val (pendingProvider, pendingId) = openFileWithAPendingSave()
        app().lastDocuments.clear(MAIN_WINDOW)
        val grants = FakeGrants(clean + pendingProvider.address)
        // the list file is lost: the next start has an empty list
        app().resetHome()
        app().home.persisted = grants
        refresh()
        assertEquals("the three clean grants are let go", clean.toSet(), grants.released.toSet())
        assertEquals("the grant of the unfinished file stays", listOf(pendingProvider.address), grants.held)
        assertEquals("the unfinished file is on the list again", listOf(pendingId), items().map { it.entry.id })
        // once per run: a second look does not release anything more
        refresh()
        assertEquals(3, grants.released.size)
    }

    @Test fun aListThatIsThereKeepsEveryGrantItNamesAndOnlyLetsGoOfStrangers() {
        val a = openFile().first.address
        closeSession()
        val b = openFile().first.address
        closeSession()
        val stranger = "content://example/document/not-ours"
        val grants = FakeGrants(listOf(a, b, stranger))
        val start = HomeData(app()) // a new start over the same list file
        start.persisted = grants
        runBlocking { start.refresh() }
        assertEquals(listOf(stranger), grants.released)
        assertEquals(listOf(a, b), grants.held)
    }

    // ---------------------------------------------------------------- Back from a document (04 S-02 "Leaves")

    private fun viewIntent(address: String) = android.content.Intent(android.content.Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
        .setDataAndType(Uri.parse(address), "application/pdf")

    @Test fun backFromADocumentThatCameFromAnotherAppReturnsToThatAppNotToHome() {
        val provider = DeviceProvider(context, "normal", plain)
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(viewIntent(provider.address)).use { scenario ->
            val session = openedSession()
            assertTrue("it is an arrival", app().registry.entry(session.id)!!.arrival)
            // without this a Back before the document screen has its handler would end the Activity by itself and the test would pass for the wrong reason
            waitUntil("the document screen handles Back") { var handled = false; scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitUntil("the app's screen ends, so the sender comes back") { scenario.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
            assertNull("the document is closed", app().sessions.peek(MAIN_WINDOW)?.takeIf { it.state.value is SessionState.Open })
        }
    }

    @Test fun backFromADocumentOpenedFromHomeShowsHomeAndStaysInTheApp() {
        val provider = DeviceProvider(context, "normal", plain)
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java)).use { scenario ->
            app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
            openedSession()
            // the document screen has put its Back handler in place (it follows the session a moment later): a Back before that would end the Activity
            waitUntil("the document screen handles Back") { var handled = false; scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitUntil("the window has no document") { app().sessions.peek(MAIN_WINDOW) == null }
            Thread.sleep(500)
            assertTrue("the app is still there, on Home", scenario.state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
        }
    }

    /**
     * The Home follow-ups' review NIT-4: how THIS open started decides where Back goes, not the file's history. A file that first arrived from another app, was later opened from Home and then
     * restored after the app's process died (Android closed it in the background) goes Back to Home, and does not end the Activity as an arrival would.
     */
    @Test fun aFileThatArrivedFromAnotherAppThenOpenedFromHomeAndRestoredAfterAProcessDeathGoesBackToHome() {
        val provider = DeviceProvider(context, "normal", plain)
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(viewIntent(provider.address)).use { scenario ->
            val arrived = openedSession()
            val id = arrived.id
            assertTrue("it first arrived from another app", app().registry.entry(id)!!.arrival)
            waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
            runBlocking { app().closeDocument(MAIN_WINDOW).join() } // back to Home (the Activity is not ended: nothing here asked for the arrival's way back)
            waitUntil("the window has no document") { app().sessions.peek(MAIN_WINDOW) == null }
            // later: opened from Home
            app().openDocument(MAIN_WINDOW, Uri.parse(app().home.store.entry(id)!!.address), openedFromHome = true, documentId = id)
            val fromHome = openedSession()
            assertFalse("this open came from Home", app().isOpenedFromAnotherApp(MAIN_WINDOW))
            // the process dies: no session is left, the remembered address and "from Home" stay
            runBlocking {
                fromHome.close()
                app().sessions.release(MAIN_WINDOW)
            }
            scenario.recreate()
            waitUntil("the restored document is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            assertFalse("the restored open is still an open from Home, not from the other app", app().isOpenedFromAnotherApp(MAIN_WINDOW))
            waitUntil("the document screen handles Back") { var handled = false; scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitUntil("the window has no document") { app().sessions.peek(MAIN_WINDOW) == null }
            Thread.sleep(500)
            assertTrue("Back went to Home: the app is still there", scenario.state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
        }
    }

    private fun highlightFirstNeedle(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(app(), com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT, java.io.File(app().cacheDir, "home-test"))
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

    /**
     * A file with a pending save: a Save killed right after its journal was written (the copy never started). Opening it again shows D-17; Home marks it
     * "The last save did not finish".
     */
    private fun openFileWithAPendingSave(): Pair<DeviceProvider, DocumentId> {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(name: String) {
                if (armed.get() && name == "after-journal") throw Crash("killed after the journal")
            }
        }
        val provider = DeviceProvider(context, "normal", plain)
        val id = idOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val session = openedSession()
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(session) // a real edit, so that the Save has something to write
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        check(session.id == id)
        closeSession()
        return provider to id
    }
}
