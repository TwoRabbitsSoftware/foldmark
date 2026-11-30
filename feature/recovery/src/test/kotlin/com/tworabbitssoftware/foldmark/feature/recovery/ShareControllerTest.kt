// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.data.save.ShareCopyOutcome
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What SH-05 offers and what each tap does (F-73), without a screen. The temporary copies themselves are tested with the saver (ShareScenarios). */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeSource(
        var original: OriginalShare = OriginalShare.LastSaved,
        var changes: Int = 0,
        var canShareChanges: Boolean = true,
    ) : ShareSource {
        var withChangesOutcome: ShareCopyOutcome = ShareCopyOutcome.Ready
        var originalOutcome: ShareCopyOutcome = ShareCopyOutcome.Ready
        val calls = ArrayList<String>()

        override suspend fun originalShare() = original
        override fun unsavedChanges() = changes
        override fun canShareChanges() = canShareChanges

        override suspend fun withChanges(target: File): ShareCopyOutcome {
            calls += "with-changes"
            if (withChangesOutcome == ShareCopyOutcome.Ready) target.writeText("changes")
            return withChangesOutcome
        }

        override suspend fun original(target: File): ShareCopyOutcome {
            calls += "original"
            if (originalOutcome == ShareCopyOutcome.Ready) target.writeText("original")
            return originalOutcome
        }
    }

    private val launched = ArrayList<Pair<String, String>>() // the text of the copy and the name

    private fun controller(source: FakeSource) = ShareController(
        source = source,
        scope = TestScope(UnconfinedTestDispatcher()),
        fileName = { "Čačak Ćuprija.pdf" },
        newTarget = { File(tmp.newFolder(), it) },
        launch = { file, name -> launched += file.readText() to name },
    )

    @Test fun withNoChangesAndNoPendingSaveTheShareSheetOpensDirectlyWithTheSavedFile() {
        val source = FakeSource()
        val c = controller(source)
        c.open()
        assertEquals(listOf("original" to "Čačak Ćuprija.pdf"), launched)
        assertEquals(ShareState.Hidden, c.state.value)
        assertEquals(listOf("original"), source.calls)
    }

    @Test fun withUnsavedChangesSh05OffersWithChangesAndOriginalAndNothingIsSharedYet() {
        val source = FakeSource(changes = 4)
        val c = controller(source)
        c.open()
        val shown = c.state.value as ShareState.Choosing
        assertEquals(4, shown.changes)
        assertEquals(OriginalShare.LastSaved, shown.original)
        assertFalse(shown.pending)
        assertEquals("Čačak Ćuprija.pdf", shown.fileName)
        assertTrue(launched.isEmpty())
        assertTrue(source.calls.isEmpty())
    }

    @Test fun shareWithChangesSharesTheNewVersionAndShareOriginalTheSavedFile() {
        val source = FakeSource(changes = 2)
        val c = controller(source)
        c.open()
        c.shareWithChanges()
        assertEquals(listOf("changes" to "Čačak Ćuprija.pdf"), launched)
        assertEquals(ShareState.Hidden, c.state.value)
        c.open()
        c.shareOriginal()
        assertEquals("original", launched.last().first)
        assertEquals(listOf("with-changes", "original"), source.calls)
    }

    @Test fun duringAPendingSaveWithAnIntactBackupTheOriginalBecomesTheOldVersion() {
        val source = FakeSource(original = OriginalShare.OldVersion, changes = 3)
        val c = controller(source)
        c.open()
        val shown = c.state.value as ShareState.Choosing
        assertTrue(shown.pending)
        assertEquals(OriginalShare.OldVersion, shown.original)
        c.shareOriginal()
        assertEquals("original", launched.single().first) // the saver gave the backup's copy: the controller only asks for "the original"
    }

    @Test fun duringAPendingSaveWithNoLaterChangesSh05IsStillShownBecauseWithChangesIsTheKeptNewVersion() {
        val source = FakeSource(original = OriginalShare.OldVersion, changes = 0)
        val c = controller(source)
        c.open()
        assertTrue(c.state.value is ShareState.Choosing)
        assertTrue(launched.isEmpty())
    }

    @Test fun duringAPendingSaveWithADamagedBackupTheOldVersionIsUnavailableAndAnAttemptSharesNothing() {
        val source = FakeSource(original = OriginalShare.Unavailable, changes = 1)
        val c = controller(source)
        c.open()
        assertEquals(OriginalShare.Unavailable, (c.state.value as ShareState.Choosing).original)
        c.shareOriginal()
        assertTrue("nothing was asked of the saver, nothing was shared", source.calls.isEmpty() && launched.isEmpty())
        assertTrue("the sheet stays", c.state.value is ShareState.Choosing)
        c.shareWithChanges() // with changes still works
        assertEquals("changes", launched.single().first)
    }

    @Test fun aSavedFileThatCannotBeSharedBecauseASaveMayBePendingIsNeverReplacedByTheFileAtItsPlace() {
        // "no changes" but unavailable original: the sheet is shown (never the direct share), and the only choice that works is with changes
        val source = FakeSource(original = OriginalShare.Unavailable, changes = 0)
        val c = controller(source)
        c.open()
        assertTrue(c.state.value is ShareState.Choosing)
        assertTrue(launched.isEmpty() && source.calls.isEmpty())
    }

    @Test fun aReadOnlyDocumentOffersOnlyItsOriginal() {
        val source = FakeSource(original = OriginalShare.OldVersion, changes = 0, canShareChanges = false)
        val c = controller(source)
        c.open()
        assertFalse((c.state.value as ShareState.Choosing).canShareChanges)
        c.shareWithChanges()
        assertTrue(source.calls.isEmpty() && launched.isEmpty())
        c.shareOriginal() // the old version (or the original) still works
        assertEquals(listOf("original"), source.calls)
        assertEquals("original", launched.single().first)
    }

    @Test fun aCopyThatCannotBeMadeShowsTheReasonAndSharesNothing() {
        val source = FakeSource(changes = 1)
        source.withChangesOutcome = ShareCopyOutcome.Failed(FailReason.NoSpace)
        val c = controller(source)
        c.open()
        c.shareWithChanges()
        assertEquals(ShareState.Failed(FailReason.NoSpace), c.state.value)
        assertTrue(launched.isEmpty())
        c.dismiss()
        assertEquals(ShareState.Hidden, c.state.value)
    }

    @Test fun theOldVersionBecomingUnavailableBetweenTheLookAndTheTapIsSaidNotShared() {
        val source = FakeSource(original = OriginalShare.OldVersion, changes = 1)
        source.originalOutcome = ShareCopyOutcome.OldVersionUnavailable
        val c = controller(source)
        c.open()
        c.shareOriginal()
        assertEquals(ShareState.Failed(null, oldVersionUnavailable = true), c.state.value)
        assertTrue(launched.isEmpty())
    }

    @Test fun closingTheSheetHidesIt() {
        val c = controller(FakeSource(changes = 1))
        c.open()
        c.dismiss()
        assertEquals(ShareState.Hidden, c.state.value)
    }
}
