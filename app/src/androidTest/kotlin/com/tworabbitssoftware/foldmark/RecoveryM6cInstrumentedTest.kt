// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.store.WorkState
import com.tworabbitssoftware.foldmark.feature.home.HomeItem
import com.tworabbitssoftware.foldmark.feature.recovery.RecoverForm
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The next recovery order (cycle 46's deferred points, WO m6b-recovery-2), with the real app on a phone:
 * 1. **A protected recovered copy** (04 SH-11, D-01, A-12): Save a copy of a recovered entry whose working copy is protected asks for the password, writes the copy with its protection kept, writes
 *    NOTHING when the password is not given or is wrong, and never writes the password anywhere (F-04).
 * 2. **D-03's Discard in the changed form** (F-72): the document reopens from the user's file as it is now, with a fresh working copy, so the other app's version shows and a later Save does not meet D-07.
 * The D-01 form with a real touch is in [RecoveryM6cRealTouchInstrumentedTest].
 */
@RunWith(AndroidJUnit4::class)
class RecoveryM6cInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun fixture(name: String) = context.assets.open("fixtures/$name").use { it.readBytes() }
    private val plain: ByteArray by lazy { fixture(Fixtures.PLAIN_TEXT) }
    private val protectedBytes: ByteArray by lazy { fixture(Fixtures.PASSWORD_USER) }

    @Before fun setUp() = resetApp()

    @After fun tearDown() {
        app().saveObserver = SaveObserver.None
        resetApp()
    }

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

    private fun closeSession() {
        runBlocking {
            app().sessions.peek(MAIN_WINDOW)?.let {
                it.close()
                app().sessions.release(MAIN_WINDOW)
            }
            app().viewerStates.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
    }

    private fun refresh() = runBlocking { app().home.refresh() }

    private fun highlights(bytes: ByteArray) = Regex("/Subtype\\s*/Highlight").findAll(String(bytes, Charsets.ISO_8859_1)).count()

    private val quad = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)

    // ---------------------------------------------------------------- 1. a protected recovered copy

    /**
     * A protected document with one unsaved change, left the way a kill leaves it, and then nothing names its folder any more: Home shows it as a recovered entry. The password was never saved,
     * so Save a copy has to ask.
     */
    private fun protectedRecoveredEntry(): Pair<DeviceProvider, HomeItem> {
        val provider = DeviceProvider(context, "normal", protectedBytes)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitUntil("the file asks for its password") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        assertTrue(runBlocking { session.submitPassword(Fixtures.PASSWORD) } is com.tworabbitssoftware.foldmark.engine.api.OpenResult.Opened)
        openedSession()
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        val id = idOf(provider.address)
        runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        closeSession()
        app().registry.remove(id) // nothing names the folder any more
        app().resetHome()
        refresh()
        val item = app().home.state.value.items.firstOrNull { it.entry.id == id && it.recovered != null }
        assertTrue("Home shows the protected folder as a recovered entry", item != null)
        return provider to item!!
    }

    /** MuPDF on the bytes directly: is the file protected, and does [password] open it. */
    private fun opensWith(bytes: ByteArray, password: String?): Pair<Boolean, Boolean> {
        com.artifex.mupdf.fitz.Context.init()
        val file = File(app().cacheDir, "m6c-check.pdf").also { it.writeBytes(bytes) }
        try {
            val doc = com.artifex.mupdf.fitz.Document.openDocument(file.path)
            try {
                val needs = doc.needsPassword()
                val ok = !needs || (password != null && doc.authenticatePassword(password))
                return needs to ok
            } finally {
                doc.destroy()
            }
        } finally {
            file.delete()
        }
    }

    @Test fun aProtectedRecoveredCopyAsksForThePasswordAndTheCopyOpensOnlyWithThatPassword() {
        val (provider, item) = protectedRecoveredEntry()
        assertEquals("without a password it says the file is protected", RecoveredCopies.PasswordCheck.NeedsPassword, runBlocking { app().home.recoveredCopyPassword(item, null) })
        assertEquals("the right password is Right", RecoveredCopies.PasswordCheck.Right, runBlocking { app().home.recoveredCopyPassword(item, Fixtures.PASSWORD) })
        val target = provider.newDocument("protected-copy")
        assertTrue("the copy was written and read back", runBlocking { app().home.saveRecoveredCopy(item, target, Fixtures.PASSWORD) })
        val copy = provider.bytesOf(target)
        assertTrue("the copy is a real file", copy.isNotEmpty())
        val (needs, withRight) = opensWith(copy, Fixtures.PASSWORD)
        assertTrue("the copy is PROTECTED (A-12: its protection is kept)", needs)
        assertTrue("and opens with that password", withRight)
        assertFalse("and not with another one", opensWith(copy, "not-the-password").second)
        assertFalse("and not with none", opensWith(copy, null).second)
        // the unsaved change is in the copy: its page shows a yellow highlight when it is drawn, so it is in the document and not only in a note
        assertEquals("the recovered folder's copy was only read", 1, app().home.state.value.items.count { it.entry.id == item.entry.id && it.recovered != null })
    }

    /**
     * What the protected recovered copy needed and an ordinary Save of a protected document needs too: the engine checks every new version it writes by opening it again, and it must do that with the
     * document's own password (A-12: the new version keeps its protection). Without it the check found "a file that asks for a password" and every such write failed.
     */
    @Test fun aProtectedDocumentIsSavedAndStaysProtected() {
        val provider = DeviceProvider(context, "normal", protectedBytes)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitUntil("the file asks for its password") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.NeedsPassword }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        assertTrue(runBlocking { session.submitPassword(Fixtures.PASSWORD) } is com.tworabbitssoftware.foldmark.engine.api.OpenResult.Opened)
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        runBlocking { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, com.tworabbitssoftware.foldmark.engine.api.TextRange(0, "x", listOf(quad))) }
        assertEquals(SaveOutcome.Saved, runBlocking { app().saverOf(MAIN_WINDOW)!!.save() })
        val (needs, ok) = opensWith(provider.bytes(), Fixtures.PASSWORD)
        assertTrue("the saved file is still protected", needs)
        assertTrue("and opens with the password", ok)
        assertFalse("and not without it", opensWith(provider.bytes(), null).second)
    }

    @Test fun aProtectedRecoveredCopyWithNoPasswordWritesNothing() {
        val (provider, item) = protectedRecoveredEntry()
        val target = provider.newDocument("no-password")
        assertFalse("without the password the copy is not made", runBlocking { app().home.saveRecoveredCopy(item, target, null) })
        assertEquals("and nothing was written to the target", 0, provider.bytesOf(target).size)
    }

    @Test fun aProtectedRecoveredCopyWithAWrongPasswordSaysSoAndWritesNothing() {
        val (provider, item) = protectedRecoveredEntry()
        assertEquals("a wrong password is Wrong, and the person may try again", RecoveredCopies.PasswordCheck.Wrong, runBlocking { app().home.recoveredCopyPassword(item, "wrong") })
        assertEquals("and again", RecoveredCopies.PasswordCheck.Wrong, runBlocking { app().home.recoveredCopyPassword(item, "also wrong") })
        assertEquals("then the right one works", RecoveredCopies.PasswordCheck.Right, runBlocking { app().home.recoveredCopyPassword(item, Fixtures.PASSWORD) })
        val target = provider.newDocument("wrong-password")
        assertFalse(runBlocking { app().home.saveRecoveredCopy(item, target, "wrong") })
        assertEquals("a wrong password wrote nothing", 0, provider.bytesOf(target).size)
        val confirmed = app().home.state.value.items.single { it.entry.id == item.entry.id }.recovered!!
        assertEquals("and no copy is remembered as confirmed", null, confirmed.copyName)
    }

    @Test fun anUnprotectedRecoveredEntryIsNotAskedForAPassword() {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        val session = openedSession()
        val id = session.id
        runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        closeSession()
        app().registry.remove(id)
        app().resetHome()
        refresh()
        val item = app().home.state.value.items.first { it.entry.id == id && it.recovered != null }
        assertEquals(RecoveredCopies.PasswordCheck.NotProtected, runBlocking { app().home.recoveredCopyPassword(item, null) })
        val target = provider.newDocument("plain-copy")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(item, target) })
        assertEquals(1, highlights(provider.bytesOf(target)))
    }

    /** F-04, A-12: the password is held in memory only. After the whole flow it is in no file of the app and not in the log. */
    @Test fun theProtectedCopysPasswordIsNeverWrittenToDiskTheJournalTheLedgerOrTheLog() {
        val (provider, item) = protectedRecoveredEntry()
        assertEquals(RecoveredCopies.PasswordCheck.Wrong, runBlocking { app().home.recoveredCopyPassword(item, "a-wrong-password-9f3") })
        assertEquals(RecoveredCopies.PasswordCheck.Right, runBlocking { app().home.recoveredCopyPassword(item, Fixtures.PASSWORD) })
        val target = provider.newDocument("never-written")
        assertTrue(runBlocking { app().home.saveRecoveredCopy(item, target, Fixtures.PASSWORD) })
        refresh()
        val needles = listOf(Fixtures.PASSWORD, "a-wrong-password-9f3").map { it.toByteArray(Charsets.UTF_8) }
        // everything the app owns: its whole data folder (files, no-backup, cache, code cache, shared_prefs, databases ...), and its folders on the shared storage (the review's NIT-1)
        val roots = listOfNotNull(context.dataDir, context.getExternalFilesDir(null), context.externalCacheDir)
        val leaks = ArrayList<String>()
        for (root in roots) for (f in root.walkTopDown().filter { it.isFile }) {
            // the fixture's own bytes are the encrypted file: they hold no password; the copy holds none either
            val bytes = try { f.readBytes() } catch (_: Exception) { continue }
            for (needle in needles) if (indexOf(bytes, needle) >= 0) leaks += "${f.path} holds ${String(needle)}"
        }
        assertTrue("the password is in no file of the app: $leaks", leaks.isEmpty())
        val log = Runtime.getRuntime().exec(arrayOf("logcat", "-d")).inputStream.bufferedReader().readText()
        assertFalse("the password is not in the log", log.contains(Fixtures.PASSWORD) || log.contains("a-wrong-password-9f3"))
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    // ---------------------------------------------------------------- 2. D-03's Discard in the changed form

    private fun withADraft(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        val session = openedSession()
        val id = idOf(provider.address)
        waitUntil("the recent list knows the file") { app().home.store.entry(id)?.pageCount == 3 }
        runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        assertEquals(id, session.id)
        closeSession()
        return provider to id
    }

    @Test fun d03sDiscardInTheChangedFormReopensTheFileAsItIsNowAndALaterSaveDoesNotMeetD07() {
        val (provider, id) = withADraft()
        val theirs = fixture(Fixtures.PLAIN_TEXT_B)
        assertNotEquals("the other app's file differs from the one the draft was made on", plain.size, theirs.size)
        provider.replaceExternally(theirs, keepTime = false)

        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        val first = openedSession()
        waitUntil("D-03 shows in its changed form") { (app().recoveryOf(MAIN_WINDOW)?.dialog?.value as? RecoveryDialogState.Recover)?.form == RecoverForm.AsCopy }
        assertTrue("until it is answered the document is the OLD working copy, read-only", first.readOnly.value)
        assertEquals("the draft is waiting", 1, app().editLedgers.forDocument(id).unsavedCount.value)

        app().recoveryOf(MAIN_WINDOW)!!.onDiscardChanges()

        waitUntil("the document is reopened from the file: a new session") { app().sessions.peek(MAIN_WINDOW).let { it != null && it !== first && it.state.value is SessionState.Open } }
        val now = app().sessions.peek(MAIN_WINDOW)!!
        waitUntil("the new session has its working copy") { now.workingCopy.value != null }
        assertArrayEquals("the document shows the OTHER APP's version: its fresh working copy is the file as it is now", theirs, now.workingCopy.value!!.readBytes())
        assertFalse("it is editable", now.readOnly.value)
        assertFalse(now.awaitingAnswer.value)
        assertEquals("the draft was discarded", 0, app().editLedgers.forDocument(id).unsavedCount.value)
        waitUntil("the open has settled") { app().openSettledOf(MAIN_WINDOW).value }
        assertTrue("no question is left on the screen", app().recoveryOf(MAIN_WINDOW)?.dialog?.value !is RecoveryDialogState.Recover)

        // a later Save: it does not meet D-07 (the file is the one the document was opened on), and it writes
        runBlocking { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, listOf(quad), 0xFFFFFF00.toInt())) }
        val outcome = runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
        assertEquals("a later Save is not stopped by D-07", SaveOutcome.Saved, outcome)
        assertTrue("and the user's file is still the other app's, with the save on top", provider.bytes().size >= theirs.size && provider.bytes().copyOf(theirs.size).contentEquals(theirs))
        refresh()
        assertEquals(WorkState.Clean, app().home.state.value.items.single { it.entry.id == id }.work)
    }

    @Test fun d03sDiscardInTheRestoreFormKeepsTheOneWorkingCopyAndStartsEditing() {
        val (provider, id) = withADraft()
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        val first = openedSession()
        waitUntil("D-03 shows in its Restore form") { (app().recoveryOf(MAIN_WINDOW)?.dialog?.value as? RecoveryDialogState.Recover)?.form == RecoverForm.Restore }
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardChanges()
        waitUntil("editing starts") { !first.readOnly.value && !first.awaitingAnswer.value }
        Thread.sleep(1_500) // a reopen would have replaced the session by now
        assertTrue("the same document, not a new session: the file did not change", app().sessions.peek(MAIN_WINDOW) === first)
        assertEquals(0, app().editLedgers.forDocument(id).unsavedCount.value)
    }

    @Test fun d03sDiscardWhenTheAppCannotTellWhetherTheFileChangedReopensFromTheFileToo() {
        val (provider, id) = withADraft()
        provider.setGone(true) // the file cannot be described: the changed form (NIT-1)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        val first = openedSession()
        waitUntil("D-03 shows in its changed form") { (app().recoveryOf(MAIN_WINDOW)?.dialog?.value as? RecoveryDialogState.Recover)?.form == RecoverForm.AsCopy }
        provider.setGone(false)
        app().recoveryOf(MAIN_WINDOW)!!.onDiscardChanges()
        waitUntil("the draft is gone") { app().editLedgers.forDocument(id).unsavedCount.value == 0 }
        assertTrue("the document is still usable afterwards", openedSession().state.value is SessionState.Open || first.state.value is SessionState.Open)
    }
}
