// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.feature.recovery.RecoverForm
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * **A save cut between its mark and its swap, and the document opened fresh from Recent files** (F-72; technical-approach section 4: what the "saved but not swapped" mark covers is in the user's file and is never offered
 * back). No "Recover changes" question, the saved highlight is on the page and Home shows no "Unsaved changes"; with one edit made after the save, the question is about that one only. Sample text is place names.
 */
@RunWith(AndroidJUnit4::class)
class CutSaveInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        app().saveObserver = SaveObserver.None
        resetApp(compose)
    }

    private fun waitFor(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun twoLines() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    private class Cut(val id: DocumentId, val address: String, val provider: DeviceProvider, val saved: PtRect, val later: PtRect)

    /** One highlight on "Cacak", saved, and **the app killed at the saver's [step]**; then the window and what a process holds in memory are gone. */
    private fun cutASave(step: String): Cut {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(stepName: String) {
                if (armed.get() && stepName == step) throw Crash("killed at $stepName")
            }
        }
        val provider = DeviceProvider(context, "normal", twoLines(), displayName = "Cacak Sabac.pdf")
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        val saved = compose.wordRect(session, "Cacak")
        val later = compose.wordRect(session, "Zrenjanin")
        val range = compose.blockingWithClock { session.wordAt(0, saved.centre.x, saved.centre.y) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
        waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
        waitFor("Recent files to know the file") { app().home.store.entry(session.id) != null }
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        app().saveObserver = SaveObserver.None
        assertTrue("the user's file holds the highlight", String(provider.bytesOf(provider.address), Charsets.ISO_8859_1).contains("Highlight"))
        runBlocking {
            session.close()
            app().sessions.release(MAIN_WINDOW)
            app().viewerStates.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        app().resetHomeKeepingItsFiles()
        (app().editLedgers as FileEditLedgers).dropFromMemory()
        return Cut(session.id, provider.address, provider, saved, later)
    }

    /** The tap in Recent files. */
    private fun openFromRecentFiles(cut: Cut): DocumentSession {
        app().openDocument(MAIN_WINDOW, Uri.parse(app().home.store.entry(cut.id)!!.address), openedFromHome = true, documentId = cut.id)
        waitFor("the document to open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun marksAt(session: DocumentSession, at: PtRect) = compose.blockingWithClock { session.annotationsAt(0, at.centre.x, at.centre.y) }.size

    /** No question, the saved highlight on the page, nothing unsaved, editing allowed; and back on Home no "Unsaved changes". */
    private fun assertItIsSimplySaved(cut: Cut, session: DocumentSession) {
        assertFalse("no D-03", session.awaitingAnswer.value)
        assertFalse("no dialog asks", app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Recover)
        assertEquals("the saved highlight shows, once", 1, marksAt(session, cut.saved))
        assertEquals("nothing is unsaved", 0, session.edits.unsavedCount.value)
        assertFalse("editing is allowed", session.readOnly.value)
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("Home's list") { compose.onAllNodesWithText("Cacak Sabac.pdf", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            assertTrue("Home shows no \"Unsaved changes\"", compose.onAllNodesWithText("Unsaved changes", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
            assertFalse(app().home.isUnfinished(cut.id))
        }
    }

    @Test fun killedRightAfterTheMarkAFreshOpenAsksNothing() {
        val cut = cutASave("after-mark")
        val session = openFromRecentFiles(cut)
        assertEquals("the cut swap was finished: the mark is \"saved\"", 1L, session.edits.savedUpToSeq.value)
        assertItIsSimplySaved(cut, session)
    }

    @Test fun killedBeforeTheSwapWithTheJournalGoneAFreshOpenAsksNothing() {
        val cut = cutASave("before-swap")
        val session = openFromRecentFiles(cut)
        assertEquals(1L, session.edits.savedUpToSeq.value)
        assertItIsSimplySaved(cut, session)
    }

    /** The new version that was waiting does not match the mark's checksum: it is not adopted, and the saved change is put back onto the old copy, still without a question. */
    @Test fun aWaitingVersionThatDoesNotMatchIsNotTakenAndTheSavedChangeStillShows() {
        val cut = cutASave("before-swap")
        val working = app().editLedgers.forDocument(cut.id).workingCopy()!!
        val waiting = DocumentDirs.of(app().appRoot, cut.id).work.listFiles()!!.filter { it.canonicalFile != working.canonicalFile && it.name.startsWith("work-s1-") }
        assertEquals("one new version is waiting", 1, waiting.size)
        waiting.single().appendBytes(byteArrayOf(10))
        val session = openFromRecentFiles(cut)
        assertEquals("not taken as saved by a swap", 0L, session.edits.savedUpToSeq.value)
        assertItIsSimplySaved(cut, session)
    }

    private fun oneMoreEditAfterTheSave(cut: Cut) {
        val r = cut.later
        runBlocking { app().editLedgers.forDocument(cut.id).append(EditOp.AddHighlight(0, listOf(Quad(r.left, r.top, r.right, r.top, r.left, r.bottom, r.right, r.bottom)), 0xFFFFFF00.toInt())) }
    }

    /** D-03 asks about the one edit made after the save; the saved one shows already; Restore shows both, each once. */
    private fun assertOnlyTheLaterEditIsAsked(cut: Cut, session: DocumentSession) {
        waitFor("D-03") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Recover }
        assertEquals("one change is asked about", 1, (app().recoveryOf(MAIN_WINDOW)!!.dialog.value as RecoveryDialogState.Recover).changes)
        assertEquals("the saved highlight shows already", 1, marksAt(session, cut.saved))
        assertEquals("the later one waits", 0, marksAt(session, cut.later))
        app().recoveryOf(MAIN_WINDOW)!!.onRestoreChanges()
        waitFor("both") {
            session.state.value is SessionState.Open && !session.awaitingAnswer.value && marksAt(session, cut.later) == 1
        }
        assertEquals("the saved one still once", 1, marksAt(session, cut.saved))
        assertEquals(1, session.edits.unsavedCount.value)
    }

    /**
     * D-03's "Restore as a copy" (the file changed elsewhere) goes straight to the picker, which lets a person confirm overwriting: **onto the document's own file nothing is written**, the reason is said, and D-03 is
     * afterwards as it was, the change still held.
     */
    @Test fun restoreAsACopyOntoTheDocumentsOwnFileWritesNothingAndD03StaysAsItWas() {
        val provider = DeviceProvider(context, "normal", twoLines(), displayName = "Cacak Sabac.pdf")
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val first = app().sessions.peek(MAIN_WINDOW)!!
        val word = compose.wordRect(first, "Cacak").centre
        val range = compose.blockingWithClock { first.wordAt(0, word.x, word.y) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(first, range) }
        waitFor("an unsaved change") { first.edits.unsavedCount.value == 1 }
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        provider.backingFile.appendBytes(byteArrayOf(10)) // another app changed the file
        val changed = provider.bytesOf(provider.address)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("D-03") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Recover }
            val controller = app().recoveryOf(MAIN_WINDOW)!!
            val asked = controller.dialog.value as RecoveryDialogState.Recover
            assertEquals("the changed form: only Restore as a copy", RecoverForm.AsCopy, asked.form)
            // the dialog first: the screen plugs the app's own picker in when it draws, which would take the place of the test's if the test's went in before
            waitFor("its button") { compose.onAllNodesWithTag(RecoveryTags.button("restore-as-copy")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(provider.address) }, launchFind = {})
            try {
                RealTouch.tap(compose.onAllNodesWithTag(RecoveryTags.button("restore-as-copy")).fetchSemanticsNodes().first())
                waitFor("the reason") { controller.dialog.value is RecoveryDialogState.PlaceRefused }
                assertTrue(
                    "it says it is the file you're working on",
                    compose.onAllNodesWithText("This is the file you're working on, or an exact copy of it. Use Save, or pick another name.", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                )
                assertTrue("nothing was written", changed.contentEquals(provider.bytesOf(provider.address)))
                compose.waitForIdle()
                RealTouch.tap(compose.onAllNodesWithTag(RecoveryTags.button("ok")).fetchSemanticsNodes().first())
                waitFor("D-03 as it was") { controller.dialog.value == asked }
                val session = app().sessions.peek(MAIN_WINDOW)!!
                assertTrue("the change is still held", session.awaitingAnswer.value && session.edits.unsavedCount.value == 1)
            } finally {
                pickers.detach(token)
            }
        }
    }

    @Test fun withOneEditAfterTheSaveOnlyThatOneIsAskedAbout() {
        val cut = cutASave("before-swap")
        oneMoreEditAfterTheSave(cut)
        assertOnlyTheLaterEditIsAsked(cut, openFromRecentFiles(cut))
    }

    @Test fun withOneEditAfterTheSaveAndAWaitingVersionThatDoesNotMatchOnlyThatOneIsAskedAbout() {
        val cut = cutASave("before-swap")
        val working = app().editLedgers.forDocument(cut.id).workingCopy()!!
        DocumentDirs.of(app().appRoot, cut.id).work.listFiles()!!.filter { it.canonicalFile != working.canonicalFile && it.name.startsWith("work-s1-") }.single().appendBytes(byteArrayOf(10))
        oneMoreEditAfterTheSave(cut)
        assertOnlyTheLaterEditIsAsked(cut, openFromRecentFiles(cut))
    }
}
