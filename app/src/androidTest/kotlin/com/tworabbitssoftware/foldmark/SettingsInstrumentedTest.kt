// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.Place
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.files.RetiredFolder
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.store.RecentPrefs
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.settings.DraftKind
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * S-06 Settings with the real app, on a phone (WO-13): the two INV-1 rows it owns, **Clear recent files** and **Delete all drafts** (each test is named after its row and its case), the S-06 switch that drives
 * WO-10's "Remember recent files" row, the settings that survive a restart, Reset all settings, and the two reading settings that change what a document does (Remember reading position, the default zoom's stored value).
 * The screen's own words and controls are in [SettingsScreenTest] and in the real-touch test.
 */
@RunWith(AndroidJUnit4::class)
class SettingsInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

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

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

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

    /** A file in its own fake provider, opened through the app (an ordinary open from Home) and left open. */
    private fun openFile(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        return provider to id
    }

    private fun highlightFirstNeedle(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.copyTo(app(), com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures.PLAIN_TEXT, File(app().cacheDir, "settings-test"))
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

    /** A file with one unsaved change (a highlight in its journal), closed again: Home lists it as unsaved. */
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
        highlightFirstNeedle(openedSession())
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

    /** A clean file, opened and closed. */
    private fun cleanFile(): Pair<DeviceProvider, DocumentId> {
        val (provider, id) = openFile()
        closeSession(forgetIt = true)
        return provider to id
    }

    /** Persisted grants as a test sees them: the fake provider cannot be given real ones. */
    private class FakeGrants(initial: List<String>) : PersistedGrants {
        val held = ArrayList(initial)
        val released = ArrayList<String>()
        override fun list(): List<String> = held.toList()
        override fun release(address: String) {
            released += address
            held -= address
        }
        override fun take(address: String): Boolean {
            if (address !in held) held += address
            return true
        }
    }

    private fun docDir(id: DocumentId) = DocumentDirs.of(app().appRoot, id).root

    private fun ledgerFolder(id: DocumentId): File {
        val sha = MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(File(app().noBackupFilesDir, "edit-ledger"), sha)
    }

    // ================================================================ INV-1 row: Clear recent files (S-06)

    @Test fun clearRecentFilesS06CleanEntriesGoAndEntriesWithChangesOrAPendingSaveStayWithTheirGrantsAndTheConfirmationCountIsRight() {
        val (a, _) = cleanFile()
        val (b, idB) = withADraft()
        val (c, idC) = withAPendingSave()
        val (d, _) = cleanFile()
        val grants = FakeGrants(listOf(a.address, b.address, c.address, d.address))
        app().home.persisted = grants
        refresh()
        val bytesOfB = b.bytes()
        val bytesOfC = c.bytes()

        val preview = runBlocking { app().settings.clearPreview() }
        assertEquals("two clean entries would go", 2, preview.clearable)
        assertEquals("the confirmation says two stay: the draft and the pending save", 2, preview.staying)
        assertEquals("a preview changes nothing", 4, app().home.store.entries().size)
        assertTrue(grants.released.isEmpty())

        val outcome = runBlocking { app().settings.clearRecent() }
        assertEquals(2, outcome.removed)
        assertEquals(2, outcome.staying)
        assertFalse(outcome.failed)
        assertEquals("only the unfinished ones are on the list", setOf(idB, idC), app().home.store.entries().map { it.id }.toSet())
        assertEquals("the clean entries' grants were let go", setOf(a.address, d.address), grants.released.toSet())
        assertEquals("the unfinished ones keep theirs (Finish saving and Restore need them)", setOf(b.address, c.address), grants.held.toSet())
        // nothing of the unfinished work was touched
        assertEquals(1, app().editLedgers.forDocument(idB).unsavedCount.value)
        assertTrue("the pending save's journal is still there", DocumentDirs.of(app().appRoot, idC).journalFile.isFile)
        assertArrayEquals("the user's files are as they were", bytesOfB, b.bytes())
        assertArrayEquals(bytesOfC, c.bytes())
        assertEquals("the clean files are not deleted either", plain.size, a.bytes().size)
        assertTrue(a.bytes().isNotEmpty() && d.bytes().isNotEmpty())
        // a restart reads the same list
        assertEquals(setOf(idB, idC), HomeData(app()).store.entries().map { it.id }.toSet())
        assertEquals(WorkState.Unsaved, app().home.state.value.items.single { it.entry.id == idB }.work)
        assertEquals(WorkState.Pending, app().home.state.value.items.single { it.entry.id == idC }.work)
    }

    @Test fun clearRecentFilesS06AFileThatBecameUnfinishedAfterTheQuestionStaysWhateverTheQuestionSaid() {
        val (a, _) = cleanFile()
        val (b, idB) = cleanFile()
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        refresh()
        val preview = runBlocking { app().settings.clearPreview() }
        assertEquals("both are clean at the moment of the question", 2, preview.clearable)
        // between the question and the answer, B got an unsaved change
        runBlocking { app().editLedgers.forDocument(idB).append(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        val outcome = runBlocking { app().settings.clearRecent() }
        assertEquals(1, outcome.removed)
        assertEquals(1, outcome.staying)
        assertEquals(setOf(idB), app().home.store.entries().map { it.id }.toSet())
        assertEquals("B keeps its grant", listOf(b.address), grants.held)
    }

    @Test fun clearRecentFilesS06WithNothingOnTheListChangesNothingAndSaysSo() {
        val preview = runBlocking { app().settings.clearPreview() }
        assertEquals(0, preview.clearable)
        assertEquals(0, preview.staying)
        val outcome = runBlocking { app().settings.clearRecent() }
        assertEquals(0, outcome.removed)
        assertFalse(outcome.failed)
    }

    // ================================================================ INV-1 row: Delete all drafts (S-06)

    @Test fun deleteAllDraftsS06UnsavedDraftsGoAfterTheConfirmationAndAPendingSaveIsListedNeverDeletedAndShowsItsReason() {
        val (a, idA) = withADraft()
        val (b, idB) = withADraft()
        val (c, idC) = withAPendingSave()
        val (_, idD) = cleanFile()
        refresh()
        val bytesOfA = a.bytes()
        val bytesOfC = c.bytes()
        val pendingJournal = DocumentDirs.of(app().appRoot, idC).journalFile
        val pendingJournalBytes = pendingJournal.readBytes()
        val workingCopyOfA = DocumentDirs.of(app().appRoot, idA).root

        val report = runBlocking { app().settings.drafts() }
        assertEquals("the draft files and the pending save are listed, the clean file is not", setOf(idA.value, idB.value, idC.value), report.rows.map { it.id }.toSet())
        assertEquals(DraftKind.Deletable, report.rows.single { it.id == idA.value }.kind)
        assertEquals(DraftKind.Deletable, report.rows.single { it.id == idB.value }.kind)
        assertEquals("the pending save is listed and marked: it is never deleted here", DraftKind.Pending, report.rows.single { it.id == idC.value }.kind)
        assertEquals(2, report.deletableFiles)
        assertTrue("the real total is what the drafts take, not a made-up number", report.deletableBytes > 0 && report.deletableBytes == report.deletable.sumOf { ledgerFolder(DocumentId(it.id)).walkTopDown().filter { f -> f.isFile }.sumOf { f -> f.length() } })
        assertTrue("every row has its file's name", report.rows.all { it.name.isNotBlank() })
        assertEquals("nothing is deleted by looking", 1, app().editLedgers.forDocument(idA).unsavedCount.value)

        val outcome = runBlocking { app().settings.deleteAllDrafts() }
        assertEquals(2, outcome.deleted)
        assertEquals(0, outcome.failed)
        assertEquals("the pending save was kept", 1, outcome.kept)
        assertEquals(0, app().editLedgers.forDocument(idA).unsavedCount.value)
        assertEquals(0, app().editLedgers.forDocument(idB).unsavedCount.value)
        // the pending save is exactly where it was
        assertTrue(pendingJournal.isFile)
        assertArrayEquals(pendingJournalBytes, pendingJournal.readBytes())
        assertEquals(WorkState.Pending, app().home.state.value.items.single { it.entry.id == idC }.work)
        // the safe path: the folders are not deleted in place, the files are not touched, the entries stay (now clean)
        assertTrue("the document's folder is still there", workingCopyOfA.isDirectory)
        assertTrue("and so is its ledger folder", ledgerFolder(idA).isDirectory)
        assertArrayEquals("the user's file is as it was", bytesOfA, a.bytes())
        assertArrayEquals(bytesOfC, c.bytes())
        assertEquals(WorkState.Clean, app().home.state.value.items.single { it.entry.id == idA }.work)
        assertEquals(setOf(idA, idB, idC, idD), app().home.store.entries().map { it.id }.toSet())
        // what the list shows afterwards: only the pending save
        val after = runBlocking { app().settings.drafts() }
        assertEquals(listOf(idC.value), after.rows.map { it.id })
        assertEquals(0, after.deletableFiles)
    }

    @Test fun deleteAllDraftsS06ADocumentThatIsOpenKeepsItsChangesAndIsListedAsOpen() {
        val (_, id) = openFile()
        highlightFirstNeedle(openedSession())
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        val report = runBlocking { app().settings.drafts() }
        assertEquals(DraftKind.OpenNow, report.rows.single { it.id == id.value }.kind)
        val outcome = runBlocking { app().settings.deleteAllDrafts() }
        assertEquals(0, outcome.deleted)
        assertEquals(1, outcome.kept)
        assertEquals("its changes are still there", 1, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun deleteAllDraftsS06AFileThatBecamePendingAfterTheListIsNotDeletedWhateverTheListSaid() {
        val (_, idA) = withADraft()
        refresh()
        val report = runBlocking { app().settings.drafts() }
        assertEquals(DraftKind.Deletable, report.rows.single().kind)
        // after the list was made, a save of that file stopped half way: its journal is on disk
        val dirs = DocumentDirs.of(app().appRoot, idA)
        dirs.journalFile.parentFile?.mkdirs()
        dirs.journalFile.writeText("a save began here")
        val outcome = runBlocking { app().settings.deleteAllDrafts() }
        assertEquals("a file with a journal is never deleted from, even one the app cannot read", 0, outcome.deleted)
        assertEquals(1, outcome.kept)
        assertEquals(1, app().editLedgers.forDocument(idA).unsavedCount.value)
        assertTrue(dirs.journalFile.isFile)
    }

    @Test fun deleteAllDraftsS06ARecoveredDocumentIsListedAndNotDeletedHere() {
        val (_, id) = withADraft()
        app().registry.remove(id) // nothing names the folder any more
        app().resetHome()
        refresh()
        val recovered = app().home.state.value.items.firstOrNull { it.entry.id == id && it.recovered != null }
        assertNotNull("the folder is shown on Home as a recovered document", recovered)
        val report = runBlocking { app().settings.drafts() }
        assertEquals(DraftKind.Recovered, report.rows.single { it.id == id.value }.kind)
        val outcome = runBlocking { app().settings.deleteAllDrafts() }
        assertEquals(0, outcome.deleted)
        assertEquals(1, outcome.kept)
        assertTrue("its folder and its unsaved changes are still there", docDir(id).isDirectory && ledgerFolder(id).isDirectory)
    }

    @Test fun deleteAllDraftsS06WithNoDraftsDeletesNothingAndTheTotalIsZero() {
        cleanFile()
        refresh()
        val report = runBlocking { app().settings.drafts() }
        assertTrue(report.rows.isEmpty())
        assertEquals(0, report.deletableFiles)
        assertEquals(0L, report.deletableBytes)
        val outcome = runBlocking { app().settings.deleteAllDrafts() }
        assertEquals(0, outcome.deleted + outcome.failed + outcome.kept)
    }

    @Test fun deleteAllDraftsS06TheTotalOnTheMainPageFollowsTheDrafts() {
        withADraft()
        withADraft()
        refresh()
        runBlocking { app().settings.refreshDrafts() }
        assertEquals(2, app().settings.state.value.draftFiles)
        assertTrue(app().settings.state.value.draftBytes > 0)
        runBlocking { app().settings.deleteAllDrafts() }
        assertEquals(0, app().settings.state.value.draftFiles)
        assertEquals(0L, app().settings.state.value.draftBytes)
    }

    // ================================================================ the S-06 switch drives WO-10's "Remember recent files" row

    @Test fun theRememberRecentFilesSwitchSetsTheSamePreferenceWO10sRowTestSetsAndHomeShowsOnlyTheUnfinishedWork() {
        val (a, idA) = cleanFile()
        val (b, idB) = withADraft()
        val grants = FakeGrants(listOf(a.address, b.address))
        app().home.persisted = grants
        refresh()
        assertTrue(app().home.state.value.remember)
        assertEquals(setOf(idA, idB), app().home.state.value.items.map { it.entry.id }.toSet())
        // the switch of S-06 (the action behind it), not a direct write of the preference
        app().settings.setRememberRecent(false)
        waitUntil("the preference is off, as WO-10's test sets it") { !app().home.prefs.remember }
        waitUntil("Home shows only the unfinished work") { app().home.state.value.items.map { it.entry.id } == listOf(idB) }
        assertFalse(app().home.state.value.remember)
        assertEquals("the unfinished entry keeps its grant, the ordinary one lost its", listOf(b.address), grants.held)
        assertFalse("the preference of the S-06 switch is the one WO-10's code reads", RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")).remember)
        app().settings.setRememberRecent(true)
        waitUntil("on again") { app().home.prefs.remember }
    }

    // ================================================================ every setting survives a restart; Reset all settings

    @Test fun everySettingIsKeptAfterARestart() {
        app().settings.setRememberPosition(false)
        app().settings.setDefaultZoom(DefaultZoom.FitPage)
        app().settings.setAskBeforeLinks(false)
        app().settings.setSaveAutomatically(true)
        app().settings.setRememberRecent(false)
        app().settings.setColourMode(ColourMode.Dark)
        app().settings.setColourTheme(ColourTheme.Sage)
        // a new start: new objects over the same files
        val restarted = HomeData(app()).prefs
        assertFalse(restarted.rememberPosition)
        assertEquals(DefaultZoom.FitPage, restarted.defaultZoom)
        assertFalse(restarted.askBeforeLinks)
        assertTrue(restarted.saveAutomatically)
        assertFalse(restarted.remember)
        assertEquals(ColourMode.Dark, restarted.colourMode)
        assertEquals(ColourTheme.Sage, restarted.colourTheme)
        // and the screen's state shows them
        waitUntil("the state follows the file") { app().settings.state.value.colourTheme == ColourTheme.Sage && app().settings.state.value.saveAutomatically }
        val shown = app().settings.state.value
        assertEquals(false to DefaultZoom.FitPage, shown.rememberPosition to shown.defaultZoom)
        assertEquals(ColourMode.Dark, shown.colourMode)
    }

    @Test fun resetAllSettingsRestoresTheDefaultsAndTouchesNeitherRecentFilesNorDrafts() {
        val (a, _) = cleanFile()
        val (b, idB) = withADraft()
        refresh()
        app().settings.setRememberPosition(false)
        app().settings.setDefaultZoom(DefaultZoom.FitPage)
        app().settings.setAskBeforeLinks(false)
        app().settings.setSaveAutomatically(true)
        app().settings.setRememberRecent(false)
        app().settings.setColourMode(ColourMode.Light)
        app().settings.setColourTheme(ColourTheme.Ember)
        waitUntil("recent files were dropped by the setting") { app().home.state.value.items.map { it.entry.id } == listOf(idB) }
        app().settings.resetAll()
        val prefs = HomeData(app()).prefs // what a restart reads
        assertTrue(prefs.rememberPosition)
        assertEquals(DefaultZoom.FitWidth, prefs.defaultZoom)
        assertTrue(prefs.askBeforeLinks)
        assertFalse(prefs.saveAutomatically)
        assertTrue(prefs.remember)
        assertEquals(ColourMode.System, prefs.colourMode)
        assertEquals(ColourTheme.Ink, prefs.colourTheme)
        waitUntil("the screen shows the defaults") { app().settings.state.value.colourTheme == ColourTheme.Ink && app().settings.state.value.rememberRecent }
        // nothing else was touched: the draft is still a draft, and its file is as it was
        assertEquals(1, app().editLedgers.forDocument(idB).unsavedCount.value)
        assertEquals(WorkState.Unsaved, app().home.state.value.items.single { it.entry.id == idB }.work)
        assertTrue(a.bytes().isNotEmpty() && b.bytes().isNotEmpty())
    }

    @Test fun aDamagedSettingsFileReadsAsTheDefaultsAndTheNextWriteMendsIt() {
        File(app().noBackupFilesDir, "home").mkdirs()
        File(app().noBackupFilesDir, "home/prefs.kv").writeText("garbage that is not a settings file")
        val prefs = HomeData(app()).prefs
        assertTrue(prefs.remember)
        assertFalse(prefs.saveAutomatically)
        assertEquals(ColourTheme.Ink, prefs.colourTheme)
        prefs.colourTheme = ColourTheme.Plum
        assertEquals(ColourTheme.Plum, RecentPrefs(File(app().noBackupFilesDir, "home/prefs.kv")).colourTheme)
    }

    // ================================================================ Remember reading position (F-16)

    @Test fun rememberReadingPositionOnReopensWhereTheReaderLeftOffAndOffStartsAtThePageOne() {
        val (provider, id) = openFile()
        val first = openedSession()
        first.updatePlace(Place(page = 2, centerX = 0.5f, centerY = 0.4f, zoom = 1f))
        first.saveNote()
        closeSession(forgetIt = true)
        // on: the document opens at page 3
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        assertEquals("on: the document opens where it was left", 2, openedSession().place.value.page)
        closeSession(forgetIt = true)
        // off: it opens at the start, though the note is still there
        app().settings.setRememberPosition(false)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        assertEquals("off: the document opens at its first page", 0, openedSession().place.value.page)
        assertNotNull("the note was not deleted by the setting", app().placeNotes.load(id))
        closeSession(forgetIt = true)
        // but after the app was killed (a restore), the place is put back whatever the setting says: nothing is lost to a kill
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), restoring = true)
        assertEquals("a restore after a kill keeps the place", 2, openedSession().place.value.page)
    }

    @Test fun theDefaultZoomIsKeptAndRead() {
        assertEquals(DefaultZoom.FitWidth, app().home.prefs.defaultZoom)
        app().settings.setDefaultZoom(DefaultZoom.FitPage)
        assertEquals(DefaultZoom.FitPage, app().home.prefs.defaultZoom)
    }
}
