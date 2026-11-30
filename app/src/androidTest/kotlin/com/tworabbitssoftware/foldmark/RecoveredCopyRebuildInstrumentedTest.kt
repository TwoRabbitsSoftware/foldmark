// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The review's MIN-1 (older than the recovery order, from WO-11): a turn or a fold REBUILDS the Activity while the "Save as" picker of a recovered copy (or D-01 before it) is open. Which copy is pending, its
 * password and the open D-01 question used to live in the screen's `remember`, so the picker's result then did nothing and left the empty file the picker had made. They now live in HomeData (memory only, never in the
 * saved state), so a rebuild keeps them, and a result that finds nothing pending (the process died) or a copy that cannot be written deletes the empty file and says "The copy was not saved".
 */
@RunWith(AndroidJUnit4::class)
class RecoveredCopyRebuildInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(name: String) = context.assets.open("fixtures/$name").use { it.readBytes() }
    private val quad = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() }
            Thread.sleep(100)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** A document with an unsaved change whose folder nothing names any more: Home shows a recovered entry. [protectedFile]: the file has a password. */
    private fun recoveredEntry(protectedFile: Boolean): Pair<DeviceProvider, HomeItem> {
        val provider = DeviceProvider(context, "normal", fixture(if (protectedFile) Fixtures.PASSWORD_USER else Fixtures.PLAIN_TEXT))
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        if (protectedFile) {
            waitUntil("the file asks for its password") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
            compose.blockingWithClock { app().sessions.peek(MAIN_WINDOW)!!.submitPassword(Fixtures.PASSWORD) }
        }
        waitUntil("the document is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        val id: DocumentId = idOf(provider.address)
        compose.blockingWithClock { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        compose.blockingWithClock {
            app().sessions.peek(MAIN_WINDOW)!!.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        app().registry.remove(id)
        app().resetHome()
        compose.blockingWithClock { app().home.refresh() }
        waitUntil("Home lists the recovered entry") { app().home.state.value.items.any { it.entry.id == id && it.recovered != null } }
        return provider to app().home.state.value.items.first { it.entry.id == id && it.recovered != null }
    }

    private fun opensWith(bytes: ByteArray, password: String?): Pair<Boolean, Boolean> {
        com.artifex.mupdf.fitz.Context.init()
        val file = File(app().cacheDir, "m6c-rebuild-check.pdf").also { it.writeBytes(bytes) }
        try {
            val doc = com.artifex.mupdf.fitz.Document.openDocument(file.path)
            try {
                val needs = doc.needsPassword()
                return needs to (!needs || (password != null && doc.authenticatePassword(password)))
            } finally {
                doc.destroy()
            }
        } finally {
            file.delete()
        }
    }

    private fun highlights(bytes: ByteArray) = Regex("/Subtype\\s*/Highlight").findAll(String(bytes, Charsets.ISO_8859_1)).count()

    private fun exists(provider: DeviceProvider, address: String) = try {
        provider.bytesOf(address)
        true
    } catch (_: java.io.FileNotFoundException) {
        false
    }

    // ---------------------------------------------------------------- an unprotected copy

    @Test fun aRebuildWhileTheSaveAsPickerIsUpStillGivesTheCopy() {
        val (provider, item) = recoveredEntry(protectedFile = false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            assertEquals("no password question for an unprotected file: the picker may open", HomeData.Start.Picker, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
            val target = provider.newDocument("after-a-rebuild")
            scenario.recreate() // the turn or the fold, with the picker up: the screen's own state is gone
            compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            assertEquals("the picker's result still finds its copy", HomeData.Finish.Saved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
            assertEquals("and the copy holds the unsaved change", 1, highlights(provider.bytesOf(target)))
        }
    }

    @Test fun aPickerResultWithNothingPendingSaysNotSavedAndDeletesTheEmptyFile() {
        val (provider, _) = recoveredEntry(protectedFile = false)
        val target = provider.newDocument("nothing-pending") // the picker made this empty document, and the process died before its result came
        assertTrue(exists(provider, target))
        assertEquals(HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        assertFalse("the empty file is not left behind", exists(provider, target))
    }

    @Test fun aCopyThatCannotBeWrittenSaysNotSavedAndLeavesNoEmptyFile() {
        val (_, item) = recoveredEntry(protectedFile = false)
        val readOnly = DeviceProvider(context, "readonly", fixture(Fixtures.PLAIN_TEXT)) // the provider refuses every write
        // the picker made an EMPTY document at a provider that refuses every write (newDocument always makes a normal one, so this one is the read-only provider's own file, emptied)
        val target = readOnly.address
        com.tworabbitssoftware.foldmark.testing.fakeprovider.FakeDocs.file(context.filesDir, android.provider.DocumentsContract.getDocumentId(Uri.parse(target))).writeBytes(ByteArray(0))
        compose.blockingWithClock { app().home.holdRecoveredCopyForTest(item, null) }
        assertEquals(HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        assertFalse("the empty file the picker made is deleted", exists(readOnly, target))
    }

    @Test fun aCancelledPickerWritesNothingAndLeavesNothingPending() {
        val (provider, item) = recoveredEntry(protectedFile = false)
        assertEquals(HomeData.Start.Picker, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
        assertEquals(HomeData.Finish.Cancelled, compose.blockingWithClock { app().home.finishRecoveredCopy(null) })
        val late = provider.newDocument("late")
        assertEquals("a result that comes later finds nothing pending", HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(late) })
    }

    @Test fun aFileThatHasContentIsNeverDeletedByTheCleanUp() {
        val (provider, _) = recoveredEntry(protectedFile = false)
        val target = provider.newDocument("has-content")
        provider.bytesOf(target) // exists
        com.tworabbitssoftware.foldmark.testing.fakeprovider.FakeDocs.file(context.filesDir, android.provider.DocumentsContract.getDocumentId(Uri.parse(target))).writeBytes(ByteArray(10) { 1 })
        assertEquals(HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        assertTrue("a file with content is not deleted", exists(provider, target))
    }

    /**
     * The review's MIN-1 of the follow-ups: the picker can return an EXISTING file the person chose to replace, and some cloud providers report size 0 for a file that is not downloaded yet. After a copy that
     * was not written, such a file must STAY, with its bytes: "empty" is what is read from the file, not what the provider says.
     */
    @Test fun aFileThatTheProviderReportsAsEmptyButHasContentIsNeverDeletedAfterACopyThatWasNotWritten() {
        recoveredEntry(protectedFile = false)
        val real = fixture(Fixtures.PLAIN_TEXT)
        val existing = DeviceProvider(context, "size-zero", real) // reports _size = 0 for a file that has content
        assertEquals("the provider does report 0", 0L, app().targetIo.meta(existing.address)?.sizeBytes)
        // 1: nothing is pending (the process died with the picker up)
        assertEquals(HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(existing.address) })
        assertTrue("the person's file is still there", exists(existing, existing.address))
        assertTrue("with its bytes", existing.bytes().contentEquals(real))
        // every path that discards an empty target ends in the same function: called directly, it leaves the file too
        compose.blockingWithClock { app().home.discardEmptyTarget(existing.address) }
        assertTrue("the clean-up itself leaves it", existing.bytes().contentEquals(real))
    }

    @Test fun aPasswordThatNoPickerResultUsedIsDroppedAfterAWhileAndTheResultThenAsksAgain() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        app().home.pendingPasswordMillis = 500
        try {
            assertEquals(HomeData.Start.AskedForPassword, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
            val ask = app().home.recoveredCopyAsk.value!!
            assertEquals(HomeData.Answer.Picker, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, Fixtures.PASSWORD) })
            Thread.sleep(1_500) // the picker's result does not come: the password is dropped from memory
            compose.waitForIdle()
            val target = provider.newDocument("password-expired")
            assertEquals("the copy is still pending but the password is gone: it is asked again", HomeData.Finish.AskedForPassword, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
            val again = app().home.recoveredCopyAsk.value!!
            assertEquals(HomeData.Answer.Saved, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(again, Fixtures.PASSWORD) })
            assertTrue("and the copy opens with the password", opensWith(provider.bytesOf(target), Fixtures.PASSWORD).let { it.first && it.second })
        } finally {
            app().home.pendingPasswordMillis = 10 * 60_000L
        }
    }

    // ---------------------------------------------------------------- a protected copy

    @Test fun aRebuildWhileD01IsOpenKeepsTheQuestionAndAfterTheRightPasswordARebuildWhileThePickerIsUpStillGivesAProtectedCopy() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            assertEquals(HomeData.Start.AskedForPassword, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
            compose.waitUntil(30_000) { exists(OpeningTags.PASSWORD_DIALOG) }
            scenario.recreate() // a rebuild while D-01 is open: the question is HomeData's, so it is still there
            compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            compose.waitUntil(30_000) { exists(OpeningTags.PASSWORD_DIALOG) }
            val ask = app().home.recoveredCopyAsk.value!!
            assertEquals("a wrong password is refused and the question stays", HomeData.Answer.Wrong, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, "wrong") })
            assertTrue(exists(OpeningTags.PASSWORD_DIALOG))
            assertEquals("the right one lets the picker open", HomeData.Answer.Picker, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, Fixtures.PASSWORD) })
            val target = provider.newDocument("protected-after-a-rebuild")
            scenario.recreate() // and a rebuild with the picker up
            compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            assertEquals(HomeData.Finish.Saved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
            val copy = provider.bytesOf(target)
            val (needs, ok) = opensWith(copy, Fixtures.PASSWORD)
            assertTrue("the copy is protected", needs)
            assertTrue("and opens with the password", ok)
            assertFalse("and not without it", opensWith(copy, null).second)
        }
    }

    @Test fun aProtectedCopyWhosePasswordWasLostAsksForItAgainAndThenWritesToTheSameFile() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        val target = provider.newDocument("password-lost")
        compose.blockingWithClock { app().home.holdRecoveredCopyForTest(item, null) } // the entry is remembered but the password is not
        assertEquals(HomeData.Finish.AskedForPassword, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        val ask = app().home.recoveredCopyAsk.value!!
        assertEquals("the question knows the file the picker made", target, ask.target)
        assertEquals(HomeData.Answer.Wrong, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, "wrong") })
        assertEquals("nothing is written meanwhile", 0, provider.bytesOf(target).size)
        assertEquals(HomeData.Answer.Saved, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, Fixtures.PASSWORD) })
        assertTrue("the copy opens with the password", opensWith(provider.bytesOf(target), Fixtures.PASSWORD).let { it.first && it.second })
        assertNull("the question is closed", app().home.recoveredCopyAsk.value)
    }

    @Test fun cancellingD01AfterThePickerWritesNothingAndDeletesTheEmptyFile() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        val target = provider.newDocument("password-cancelled")
        compose.blockingWithClock { app().home.holdRecoveredCopyForTest(item, null) }
        assertEquals(HomeData.Finish.AskedForPassword, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        compose.blockingWithClock { app().home.cancelRecoveredCopyAsk() }
        assertFalse("the empty file the picker made is deleted", exists(provider, target))
        assertNull(app().home.recoveredCopyAsk.value)
    }

    // ---------------------------------------------------------------- the clean-up of the empty-target order (the review's NIT-1 and NIT-2)

    /** NIT-1: the timer that drops the password is stopped when the copy is taken by the picker's result, so nothing keeps the password after the copy is done. */
    @Test fun thePasswordTimerStopsWhenThePickersResultTakesTheCopy() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        assertEquals(HomeData.Start.AskedForPassword, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
        val ask = app().home.recoveredCopyAsk.value!!
        assertEquals(HomeData.Answer.Picker, compose.blockingWithClock { app().home.answerRecoveredCopyPassword(ask, Fixtures.PASSWORD) })
        assertTrue("the timer runs while the picker is up", app().home.passwordTimerRunning)
        val target = provider.newDocument("timer-stops")
        assertEquals(HomeData.Finish.Saved, compose.blockingWithClock { app().home.finishRecoveredCopy(target) })
        assertFalse("the copy is written: no timer is left holding the password", app().home.passwordTimerRunning)
    }

    @Test fun thePasswordTimerStopsWhenThePickerIsCancelled() {
        val (_, item) = recoveredEntry(protectedFile = true)
        compose.blockingWithClock { app().home.startRecoveredCopy(item) }
        compose.blockingWithClock { app().home.answerRecoveredCopyPassword(app().home.recoveredCopyAsk.value!!, Fixtures.PASSWORD) }
        assertTrue(app().home.passwordTimerRunning)
        assertEquals(HomeData.Finish.Cancelled, compose.blockingWithClock { app().home.finishRecoveredCopy(null) })
        assertFalse(app().home.passwordTimerRunning)
    }

    /** Cancelling a question (Cancel or Back) leaves nothing pending, and so no timer: here a copy with a password is pending and a second question is cancelled. */
    @Test fun thePasswordTimerStopsWhenAQuestionIsCancelled() {
        val (provider, item) = recoveredEntry(protectedFile = true)
        compose.blockingWithClock { app().home.startRecoveredCopy(item) }
        compose.blockingWithClock { app().home.answerRecoveredCopyPassword(app().home.recoveredCopyAsk.value!!, Fixtures.PASSWORD) }
        assertTrue(app().home.passwordTimerRunning)
        assertEquals(HomeData.Start.AskedForPassword, compose.blockingWithClock { app().home.startRecoveredCopy(item) })
        compose.blockingWithClock { app().home.cancelRecoveredCopyAsk() }
        assertFalse("nothing is pending, so no timer holds a password", app().home.passwordTimerRunning)
        assertEquals("and the result of a picker finds nothing pending", HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(provider.newDocument("timer-cancel")) })
    }

    /**
     * NIT-2: a provider that does not answer the read of the empty-file check (a cloud file waiting for the network: here the read opening waits 20 s) must not hold the answer. The check gives up after its
     * limit, leaves the file alone (it is not KNOWN to be empty), and "The copy was not saved" comes on time.
     */
    @Test fun aProviderThatStallsTheEmptyFileCheckDoesNotHoldTheAnswerAndItsFileIsLeftAlone() {
        recoveredEntry(protectedFile = false)
        val stalled = DeviceProvider(context, "size-zero-stalls", ByteArray(0)) // reports 0 and really is empty, but the read does not come back for 20 s
        val before = app().home.emptyCheckMillis
        app().home.emptyCheckMillis = 1_000
        try {
            val started = System.nanoTime()
            // nothing is pending (the process died with the picker up): the result is "not saved", and the empty file is looked at
            assertEquals(HomeData.Finish.NotSaved, compose.blockingWithClock { app().home.finishRecoveredCopy(stalled.address) })
            val seconds = (System.nanoTime() - started) / 1_000_000_000.0
            assertTrue("the answer came after about the limit, not after the provider's 20 s: $seconds s", seconds < 10)
            assertTrue("a file that could not be looked at is left alone", exists(stalled, stalled.address))
        } finally {
            app().home.emptyCheckMillis = before
        }
    }
}
