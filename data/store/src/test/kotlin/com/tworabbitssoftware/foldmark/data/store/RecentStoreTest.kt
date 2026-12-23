// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Home's recent list and the three INV-1 rows it owns (technical-approach section 5, audit table): Remove from list, the 50-entry limit, and "Remember recent
 * files" turned off. Each test is named after its row.
 */
class RecentStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val states = HashMap<DocumentId, WorkState>()
    private val released = ArrayList<String>()
    private val discarded = ArrayList<DocumentId>()
    private var discardWorks = true
    private var now = 1_000L

    private fun store(limit: Int = MAX_RECENT, file: File = File(tmp.root, "recent.kv")) = RecentStore(
        file = file,
        grants = GrantKeeper { released += it },
        work = WorkProbe { states[it] ?: WorkState.Clean },
        drafts = DraftKeeper { id -> if (discardWorks) { discarded += id; states[id] = WorkState.Clean; true } else false },
        clock = { now++ },
        limit = limit,
    )

    private fun id(n: Int) = DocumentId("doc-$n")
    private fun entry(n: Int, name: String = "Cačak $n.pdf") = RecentEntry(id(n), "content://example/document/$n", name, "Downloads", 0L, page = 3, pageCount = 12)
    private fun RecentStore.names() = entries().map { it.id.value }

    // ---------------------------------------------------------------- the list itself (F-03)

    @Test fun filesOpenedInTheOrderABCAreListedNewestFirst() {
        val s = store()
        s.record(entry(1)); s.record(entry(2)); s.record(entry(3))
        assertEquals(listOf("doc-3", "doc-2", "doc-1"), s.names())
        s.record(entry(1)) // opened again: it moves to the top, once
        assertEquals(listOf("doc-1", "doc-3", "doc-2"), s.names())
    }

    @Test fun theListSurvivesANewObjectOverTheSameFileWithEveryFieldAndADamagedFileIsAnEmptyList() {
        val s = store()
        s.record(entry(1).copy(source = null, page = -1, pageCount = 0, openFailed = true, passwordProtected = true, arrival = true))
        s.record(entry(2, name = "Čačak Ćuprija Đurđevdan Šabac Žabalj.pdf"))
        val again = store().entries()
        assertEquals(s.entries(), again)
        assertTrue(again.last().openFailed && again.last().passwordProtected && again.last().arrival)
        assertNull(again.last().source)
        File(tmp.root, "recent.kv").writeText("not our file\n")
        assertEquals(emptyList<RecentEntry>(), store().entries())
    }

    @Test fun updateChangesAnEntryInPlaceWithoutMovingIt() {
        val s = store()
        s.record(entry(1)); s.record(entry(2))
        assertTrue(s.update(id(1)) { it.copy(page = 7) })
        assertEquals(listOf("doc-2", "doc-1"), s.names())
        assertEquals(7, s.entry(id(1))!!.page)
        assertFalse(s.update(id(99)) { it })
    }

    @Test fun addBackPutsAnEntryWhereItsOwnTimeBelongsAndKeepsThatTime() {
        val s = store()
        s.record(entry(1)); s.record(entry(2)); s.record(entry(3)) // times 1000, 1001, 1002
        s.addBack(entry(4).copy(lastOpenedMillis = 1_001L)) // as old as doc-2, newer than doc-1: it goes after doc-2, before doc-1
        assertEquals(listOf("doc-3", "doc-2", "doc-4", "doc-1"), s.names())
        assertEquals(1_001L, s.entry(id(4))!!.lastOpenedMillis)
        s.addBack(entry(5).copy(lastOpenedMillis = 0L)) // no time known: the end, not the top
        assertEquals("doc-5", s.names().last())
        s.addBack(entry(6).copy(lastOpenedMillis = 5_000L))
        assertEquals("doc-6", s.names().first())
        assertEquals(s.entries(), store().entries()) // and it was written
    }

    @Test fun addBackNeverDropsAnythingEvenPastTheLimitAndLeavesAnExistingEntryAlone() {
        val s = store(limit = 2)
        s.record(entry(1)); s.record(entry(2))
        s.addBack(entry(3).copy(lastOpenedMillis = 1L))
        assertEquals(3, s.entries().size)
        assertTrue(released.isEmpty())
        s.addBack(entry(1).copy(name = "other.pdf"))
        assertEquals("Cačak 1.pdf", s.entry(id(1))!!.name)
        assertEquals(3, s.entries().size)
    }

    @Test fun aListThatCannotBeWrittenIsLeftAsItWasAndNoGrantIsReleased() {
        val s = store()
        s.record(entry(1))
        val blocked = File(tmp.root, "blocked").also { it.mkdirs(); File(it, "recent.kv.tmp").mkdirs() } // a folder where the temporary file must go
        val broken = RecentStore(File(blocked, "recent.kv"), GrantKeeper { released += it }, WorkProbe { WorkState.Clean }, DraftKeeper { true })
        val failure = runCatching { broken.record(entry(2)) }.exceptionOrNull()
        assertTrue("$failure", failure is IOException)
        assertEquals("in memory it is as it was", emptyList<RecentEntry>(), broken.entries())
        assertEquals(emptyList<String>(), released)
    }

    // ---------------------------------------------------------------- INV-1 row: Remove from list (SH-11)

    @Test fun removeFromListCleanTheEntryAndItsGrantGo() {
        val s = store()
        s.record(entry(1)); s.record(entry(2))
        assertEquals(RemoveResult.Removed, s.remove(id(1)))
        assertEquals(listOf("doc-2"), s.names())
        assertEquals("the grant of that entry was released", listOf(entry(1).address), released)
        assertEquals("and the list on disk agrees", listOf("doc-2"), store().names())
        assertEquals(emptyList<DocumentId>(), discarded)
    }

    @Test fun removeFromListUnsavedItAsksFirstThenTheDraftGoes() {
        val s = store()
        s.record(entry(1))
        states[id(1)] = WorkState.Unsaved
        assertEquals("it asks first", RemoveResult.NeedsConfirmation, s.remove(id(1)))
        assertEquals("nothing changed while it asked", listOf("doc-1"), s.names())
        assertTrue(released.isEmpty() && discarded.isEmpty())
        assertEquals(RemoveResult.Removed, s.remove(id(1), confirmed = true))
        assertEquals("the draft went with it", listOf(id(1)), discarded)
        assertEquals(emptyList<String>(), s.names())
        assertEquals(listOf(entry(1).address), released)
    }

    @Test fun removeFromListUnsavedWhoseDraftCannotBeDiscardedKeepsTheEntryAndItsGrant() {
        val s = store()
        s.record(entry(1))
        states[id(1)] = WorkState.Unsaved
        discardWorks = false
        assertEquals(RemoveResult.Failed, s.remove(id(1), confirmed = true))
        assertEquals(listOf("doc-1"), s.names())
        assertTrue("the grant stays: the changes still need it", released.isEmpty())
    }

    @Test fun removeFromListPendingIsNotOfferedAndNothingChanges() {
        val s = store()
        s.record(entry(1))
        states[id(1)] = WorkState.Pending
        assertEquals(RemoveResult.NotOffered, s.remove(id(1)))
        assertEquals("even when the user already confirmed", RemoveResult.NotOffered, s.remove(id(1), confirmed = true))
        assertEquals(listOf("doc-1"), s.names())
        assertTrue(released.isEmpty() && discarded.isEmpty())
    }

    @Test fun removeFromListLooksAtTheStateAtTheMomentOfTheActionNotWhenTheSheetOpened() {
        val s = store()
        s.record(entry(1))
        states[id(1)] = WorkState.Unsaved
        assertEquals(RemoveResult.NeedsConfirmation, s.remove(id(1)))
        states[id(1)] = WorkState.Pending // a save was started and cut off while the question was on the screen
        assertEquals("a confirmed Remove still finds the pending save", RemoveResult.NotOffered, s.remove(id(1), confirmed = true))
        assertEquals(listOf("doc-1"), s.names())
        assertTrue(discarded.isEmpty())
    }

    @Test fun removeFromListAPendingEntryThatIsAlsoUnsavedCountsAsPending() {
        val s = store()
        s.record(entry(1))
        states[id(1)] = WorkState.Pending // pending beats unsaved in the probe; the list never splits the two
        assertEquals(RemoveResult.NotOffered, s.remove(id(1), confirmed = true))
        assertEquals(RemoveResult.Unknown, s.remove(id(42)))
    }

    // ---------------------------------------------------------------- INV-1 row: the 50-entry list limit (F-03)

    @Test fun theFiftyEntryLimitThe51stFileDropsTheOldestCleanEntryAndReleasesItsGrant() {
        val s = store()
        for (n in 1..50) s.record(entry(n))
        assertEquals(50, s.entries().size)
        assertTrue(released.isEmpty())
        s.record(entry(51))
        assertEquals(50, s.entries().size)
        assertFalse("the oldest is gone", s.names().contains("doc-1"))
        assertEquals("doc-51", s.names().first())
        assertEquals("and only its grant was released", listOf(entry(1).address), released)
    }

    @Test fun theFiftyEntryLimitAnEntryWithUnsavedChangesOrAPendingSaveNeverDropsOff() {
        val s = store()
        for (n in 1..50) s.record(entry(n))
        states[id(1)] = WorkState.Unsaved // the oldest two are unfinished
        states[id(2)] = WorkState.Pending
        s.record(entry(51))
        assertTrue("the oldest unsaved entry is still there", s.names().contains("doc-1"))
        assertTrue("the pending one too", s.names().contains("doc-2"))
        assertFalse("the oldest CLEAN entry went instead", s.names().contains("doc-3"))
        assertEquals(listOf(entry(3).address), released)
        assertEquals(50, s.entries().size)
    }

    @Test fun theFiftyEntryLimitWhenEveryEntryIsUnfinishedTheListGrowsAndNothingIsReleased() {
        val s = store()
        for (n in 1..50) { s.record(entry(n)); states[id(n)] = if (n % 2 == 0) WorkState.Pending else WorkState.Unsaved }
        s.record(entry(51))
        assertEquals("nothing was dropped", 51, s.entries().size)
        assertTrue(released.isEmpty())
    }

    @Test fun theFiftyEntryLimitTheNewestEntryIsNeverTheOneThatDrops() {
        val s = store(limit = 2)
        s.record(entry(1)); s.record(entry(2)); s.record(entry(3))
        assertEquals(listOf("doc-3", "doc-2"), s.names())
        assertEquals(listOf(entry(1).address), released)
    }

    // ---------------------------------------------------------------- INV-1 row: "Remember recent files" turned off (S-06)

    @Test fun rememberRecentFilesOffHomeShowsOnlyTheUnfinishedWork() {
        val s = store()
        for (n in 1..4) s.record(entry(n))
        states[id(2)] = WorkState.Unsaved
        states[id(3)] = WorkState.Pending
        assertEquals(listOf("doc-4", "doc-3", "doc-2", "doc-1"), s.visible(remember = true).map { it.id.value })
        assertEquals("only the unfinished ones, newest first", listOf("doc-3", "doc-2"), s.visible(remember = false).map { it.id.value })
    }

    @Test fun rememberRecentFilesOffTheUnfinishedEntriesKeepTheirGrantsAndTheOrdinaryOnesLoseTheirs() {
        val s = store()
        for (n in 1..4) s.record(entry(n))
        states[id(2)] = WorkState.Unsaved
        states[id(3)] = WorkState.Pending
        assertEquals(2, s.purgeOrdinary())
        assertEquals(listOf("doc-3", "doc-2"), s.names())
        assertEquals("only the ordinary entries' grants went", setOf(entry(1).address, entry(4).address), released.toSet())
        assertEquals("and the unfinished ones are still on disk", listOf("doc-3", "doc-2"), store().names())
        assertEquals("a second purge has nothing to do", 0, s.purgeOrdinary())
    }

    @Test fun rememberRecentFilesTheSettingIsOnByDefaultAndIsKeptInItsOwnFile() {
        val prefs = RecentPrefs(File(tmp.root, "prefs.kv"))
        assertTrue(prefs.remember)
        prefs.remember = false
        assertFalse(RecentPrefs(File(tmp.root, "prefs.kv")).remember)
        prefs.remember = true
        assertTrue(RecentPrefs(File(tmp.root, "prefs.kv")).remember)
    }

    // ---------------------------------------------------------------- INV-1 row: Clear recent files (S-06)

    @Test fun clearRecentFilesCleanEntriesGoWithTheirGrants() {
        val s = store()
        s.record(entry(1)); s.record(entry(2)); s.record(entry(3))
        val result = s.clearRecent()
        assertEquals(setOf("doc-1", "doc-2", "doc-3"), result.removed.map { it.id.value }.toSet())
        assertEquals(0, result.staying)
        assertTrue(s.entries().isEmpty())
        assertEquals("every grant went with its entry", setOf("content://example/document/1", "content://example/document/2", "content://example/document/3"), released.toSet())
        assertTrue("and the empty list is what a restart reads", store().entries().isEmpty())
    }

    @Test fun clearRecentFilesEntriesWithUnsavedChangesOrAPendingSaveStayWithTheirGrants() {
        val s = store()
        for (n in 1..5) s.record(entry(n))
        states[id(2)] = WorkState.Unsaved
        states[id(4)] = WorkState.Pending
        val result = s.clearRecent()
        assertEquals(setOf("doc-1", "doc-3", "doc-5"), result.removed.map { it.id.value }.toSet())
        assertEquals("the two unfinished ones stay, and the result says so", 2, result.staying)
        assertEquals(setOf("doc-4", "doc-2"), s.names().toSet())
        assertEquals("only the clean entries' grants were released: the unfinished ones keep theirs", setOf("content://example/document/1", "content://example/document/3", "content://example/document/5"), released.toSet())
        assertEquals("and a restart reads the same list", setOf("doc-4", "doc-2"), store().names().toSet())
    }

    @Test fun clearRecentFilesTheConfirmationCountsExactlyWhatStaysAndTheActionLooksAtTheStateWhenItRuns() {
        val s = store()
        for (n in 1..4) s.record(entry(n))
        states[id(1)] = WorkState.Unsaved
        val preview = s.clearPreview()
        assertEquals("three would go", 3, preview.removed.size)
        assertEquals("one would stay: this is the number the confirmation says", 1, preview.staying)
        assertEquals("a preview changes nothing", 4, s.entries().size)
        assertTrue(released.isEmpty())
        // between the question and the answer a file got a pending save: it stays, whatever the question said
        states[id(3)] = WorkState.Pending
        val result = s.clearRecent()
        assertEquals(setOf("doc-2", "doc-4"), result.removed.map { it.id.value }.toSet())
        assertEquals(2, result.staying)
        assertEquals(setOf("doc-3", "doc-1"), s.names().toSet())
    }

    @Test fun clearRecentFilesALostWriteChangesNothingAndReleasesNoGrant() {
        val file = File(tmp.root, "recent.kv")
        val s = store(file = file)
        s.record(entry(1)); s.record(entry(2))
        released.clear()
        // the list file cannot be replaced: a folder stands where its temporary file goes
        File(tmp.root, "recent.kv.tmp").mkdirs()
        File(tmp.root, "recent.kv.tmp/block").writeText("x")
        try {
            s.clearRecent()
            org.junit.Assert.fail("expected the write to fail")
        } catch (_: IOException) {
            // as asked
        }
        assertEquals("the list in memory is as it was", 2, s.entries().size)
        assertTrue("no grant was released", released.isEmpty())
    }

    // ---------------------------------------------------------------- the settings (S-06, F-80)

    @Test fun everySettingHasItsDefaultAndASavedValueSurvivesARestart() {
        val file = File(tmp.root, "prefs.kv")
        val prefs = RecentPrefs(file)
        assertTrue(prefs.remember); assertFalse(prefs.saveAutomatically); assertTrue(prefs.rememberPosition); assertTrue(prefs.askBeforeLinks)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitWidth, prefs.defaultZoom)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourMode.System, prefs.colourMode)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourTheme.Ink, prefs.colourTheme)
        prefs.remember = false; prefs.saveAutomatically = true; prefs.rememberPosition = false; prefs.askBeforeLinks = false
        prefs.defaultZoom = com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitPage
        prefs.colourMode = com.tworabbitssoftware.foldmark.core.model.ColourMode.Dark
        prefs.colourTheme = com.tworabbitssoftware.foldmark.core.model.ColourTheme.Plum
        val restarted = RecentPrefs(file) // what the next start reads
        assertFalse(restarted.remember); assertTrue(restarted.saveAutomatically); assertFalse(restarted.rememberPosition); assertFalse(restarted.askBeforeLinks)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitPage, restarted.defaultZoom)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourMode.Dark, restarted.colourMode)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourTheme.Plum, restarted.colourTheme)
    }

    /** F-24 (0.9.3): "Volume keys turn pages" is off by default (also for a damaged value), kept after a restart, and off again after "Reset all settings". */
    @Test fun volumeKeysAreOffByDefaultKeptAfterARestartAndOffAfterAReset() {
        val file = File(tmp.root, "prefs.kv")
        val prefs = RecentPrefs(file)
        assertFalse("off by default", prefs.volumeKeys)
        prefs.volumeKeys = true
        assertTrue("a restart reads it back", RecentPrefs(file).volumeKeys)
        prefs.resetAll()
        assertFalse("Reset all settings turns it off", prefs.volumeKeys)
        assertFalse(RecentPrefs(file).volumeKeys)
        file.writeText("volume_keys=yes please\n")
        assertFalse("anything but an explicit true reads as off", RecentPrefs(file).volumeKeys)
        file.writeText("volume_keys=TRUE\n")
        assertFalse("only the exact word true turns it on", RecentPrefs(file).volumeKeys)
    }

    /** F-99: "Keep screen on while reading" is off by default (also for a damaged value), kept after a restart, and off again after "Reset all settings". */
    @Test fun keepScreenOnIsOffByDefaultKeptAfterARestartAndOffAfterAReset() {
        val file = File(tmp.root, "prefs.kv")
        val prefs = RecentPrefs(file)
        assertFalse("off by default", prefs.keepScreenOn)
        prefs.keepScreenOn = true
        assertTrue("a restart reads it back", RecentPrefs(file).keepScreenOn)
        prefs.resetAll()
        assertFalse("Reset all settings turns it off", prefs.keepScreenOn)
        assertFalse(RecentPrefs(file).keepScreenOn)
        file.writeText("keep_screen_on=yes please\n")
        assertFalse("anything but an explicit true reads as off", RecentPrefs(file).keepScreenOn)
    }

    /** F-43, 10 Settings, 09 Privacy: the author name is blank by default, kept after a restart with our letters, one line, and made blank again by "Reset all settings". */
    @Test fun theAuthorNameIsBlankByDefaultKeptAfterARestartAndBlankAfterAReset() {
        val file = File(tmp.root, "prefs.kv")
        val prefs = RecentPrefs(file)
        assertEquals("", prefs.authorName)
        prefs.authorName = "Šabac Studio"
        assertEquals("Šabac Studio", prefs.authorName)
        assertEquals("a restart reads it back, with its letters", "Šabac Studio", RecentPrefs(file).authorName)
        prefs.authorName = "  Čačak\nŽabalj  "
        assertEquals("one line, trimmed", "Čačak Žabalj", RecentPrefs(file).authorName)
        prefs.authorName = "   "
        assertEquals("only spaces is blank", "", RecentPrefs(file).authorName)
        prefs.authorName = "Ćuprija"
        prefs.resetAll()
        assertEquals("Reset all settings makes it blank", "", prefs.authorName)
        assertEquals("", RecentPrefs(file).authorName)
    }

    @Test fun resetAllSettingsBringsEveryDefaultBackAndMovesTheVersion() {
        val prefs = RecentPrefs(File(tmp.root, "prefs.kv"))
        prefs.remember = false; prefs.saveAutomatically = true; prefs.rememberPosition = false; prefs.askBeforeLinks = false
        prefs.defaultZoom = com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitPage
        prefs.colourMode = com.tworabbitssoftware.foldmark.core.model.ColourMode.Light
        prefs.colourTheme = com.tworabbitssoftware.foldmark.core.model.ColourTheme.Ember
        val before = prefs.version.value
        prefs.resetAll()
        assertTrue(prefs.version.value > before)
        for (p in listOf(prefs, RecentPrefs(File(tmp.root, "prefs.kv")))) {
            assertTrue(p.remember); assertFalse(p.saveAutomatically); assertTrue(p.rememberPosition); assertTrue(p.askBeforeLinks)
            assertEquals(com.tworabbitssoftware.foldmark.core.model.DefaultZoom.FitWidth, p.defaultZoom)
            assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourMode.System, p.colourMode)
            assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourTheme.Ink, p.colourTheme)
        }
    }

    /** The review's NIT-1: the tap on a link asks from memory. It is "ask" until the file was read, follows a write at once, and does not read the file again by itself. */
    @Test fun theAskBeforeLinksValueForATapIsKeptInMemoryAndFollowsEveryChange() {
        val file = File(tmp.root, "prefs.kv")
        RecentPrefs(file).also { it.askBeforeLinks = false }
        val prefs = RecentPrefs(file) // a new start: the file says "do not ask"
        assertTrue("the safe side until the file was read", prefs.askBeforeLinksNow)
        prefs.reloadCache()
        assertFalse("after the first read it is what the file says", prefs.askBeforeLinksNow)
        prefs.askBeforeLinks = true
        assertTrue("a change applies at once", prefs.askBeforeLinksNow)
        prefs.askBeforeLinks = false
        assertFalse(prefs.askBeforeLinksNow)
        file.delete()
        assertFalse("a tap reads no file: the file is gone and the value is still the one in memory", prefs.askBeforeLinksNow)
        prefs.reloadCache()
        assertTrue("a file that cannot be read means ask, once it is read again", prefs.askBeforeLinksNow)
        prefs.askBeforeLinks = false
        prefs.resetAll()
        assertTrue("reset: the default is ask", prefs.askBeforeLinksNow)
    }

    @Test fun aDamagedOrUnknownSettingReadsAsItsDefault() {
        val file = File(tmp.root, "prefs.kv")
        file.writeText("this is not a settings file")
        val prefs = RecentPrefs(file)
        assertTrue(prefs.remember); assertFalse(prefs.saveAutomatically)
        assertEquals(com.tworabbitssoftware.foldmark.core.model.ColourTheme.Ink, prefs.colourTheme)
        prefs.colourTheme = com.tworabbitssoftware.foldmark.core.model.ColourTheme.Sage
        val kv = file.readText().replace("colour_theme=sage", "colour_theme=chartreuse")
        file.writeText(kv)
        assertEquals("a theme nobody knows is Ink", com.tworabbitssoftware.foldmark.core.model.ColourTheme.Ink, RecentPrefs(file).colourTheme)
    }

    // ---------------------------------------------------------------- the source label (F-03)

    @Test fun theSourceIsTheProvidersNameOrOpenedFromAnotherApp() {
        assertEquals("Downloads", SourceLabels.of("content://com.android.providers.downloads.documents/document/msf%3A12", arrival = false))
        assertEquals("Drive", SourceLabels.of("content://com.google.android.apps.docs.storage/document/acc%3D1", arrival = false))
        assertNull("an unknown provider", SourceLabels.of("content://com.example.cloud/document/1", arrival = false))
        assertEquals("an unknown provider that knows its own name", "Zabalj Cloud", SourceLabels.of("content://com.example.cloud/document/1", arrival = false) { "Zabalj Cloud" })
        assertNull("Open with and share: always another app's file", SourceLabels.of("content://com.android.providers.downloads.documents/document/1", arrival = true))
        assertNull("not a content address", SourceLabels.of("file:///sdcard/Cacak.pdf", arrival = false))
    }
}
