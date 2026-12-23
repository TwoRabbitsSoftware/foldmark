// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.ContentUris
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.data.save.SaveOutcome
import com.tworabbitssoftware.foldmark.data.files.DownloadsStore
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.FileEditLedgers
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.save.FreeSpace
import com.tworabbitssoftware.foldmark.feature.recovery.SaveCopyTags
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.recovery.SavedCopy
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.KeepLineTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.data.save.SaveStore
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * **Save a copy, visible for a file from another app, and for every file type** (F-71, F-98, cycle keep-a-copy; the operator's request of 2026-12-06), with the real engine, the app's own open path, the real media store
 * (Downloads) and **real touch** for what a finger does. A file that came through Open with or a share has no lasting access: it shows the keep line "From *source* · Save a copy"; a file picked on Home does not. Save a copy writes
 * to Downloads (no permission), the copy is read back and becomes the open document in the original's place in Recent files, and "Saved to Downloads as *name*" says so. Sample text is place names.
 */
@RunWith(AndroidJUnit4::class)
class KeepACopyInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val folder get() = File(context.cacheDir, "keep-a-copy")
    private val plain: ByteArray by lazy { Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, folder).readBytes() }

    /** What a test put into Downloads (by address): deleted again at the end, whatever happened. */
    private val made = ArrayList<Uri>()

    @Before fun setUp() {
        resetApp(compose)
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        try {
            for (uri in rowsOf(namePrefix).map { it.uri } + made) runCatching { context.contentResolver.delete(uri, null, null) }
            app().freeSpace = com.tworabbitssoftware.foldmark.data.save.StatFsFreeSpace()
        } finally {
            resetApp(compose)
            folder.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- helpers

    private val namePrefix = "Keep-a-copy Cacak Sabac"

    /** A name no earlier run left a file under in Downloads (place names; the number tells the runs apart). */
    private fun uniqueName(ending: String): String = "$namePrefix ${System.nanoTime()}.$ending"

    private fun waitFor(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun textOf(tag: String): String = node(tag).config[SemanticsProperties.Text].joinToString("") { it.text }

    private fun screenshot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private class Row(val uri: Uri, val name: String, val size: Long)

    /** The files of Downloads whose name starts with [prefix] (the app's own: the media store shows an app its own files). */
    private fun rowsOf(prefix: String): List<Row> {
        val rows = ArrayList<Row>()
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$prefix%"), null,
        )?.use { c ->
            while (c.moveToNext()) rows += Row(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)), c.getString(1), c.getLong(2))
        }
        return rows
    }

    private fun bytesOf(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }

    private fun viewIntent(address: String, mime: String) = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(Uri.parse(address), mime)

    /**
     * Opens [bytes] in the Activity as a file that **came through Open with** (an arrival: the grant is temporary) named [name] by the provider, and runs [block] once its first page and the page pill show.
     */
    private fun arrival(bytes: ByteArray, name: String, mime: String = "application/pdf", block: (ActivityScenario<MainActivity>, DocumentSession, DeviceProvider) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes, displayName = name)
        app().typeLookup = { mime }
        app().nameLookup = { name }
        ActivityScenario.launch<MainActivity>(viewIntent(provider.address, mime)).use { scenario ->
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            block(scenario, session, provider)
        }
    }

    private fun registryEntry(id: DocumentId) = app().registry.entry(id)!!

    /** The copy has taken the document's place when the same document's entry names Downloads and no longer says "from another app", and the message has been said. */
    private fun waitForTheCopyToBeTheDocument(id: DocumentId) = waitFor("the copy to be the open document", 90_000) {
        present(KeepLineTags.SAVED_MESSAGE) && app().registry.entry(id)?.let { !it.arrival && DownloadsStore.isDownloadsAddress(it.address) } == true &&
            app().sessions.peek(MAIN_WINDOW)?.let { it.id == id && it.state.value is SessionState.Open } == true
    }

    private fun closeTheDocument() {
        runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        waitFor("the window to have no document") { app().sessions.peek(MAIN_WINDOW) == null }
    }

    private fun description(tag: String) = node(tag).config[SemanticsProperties.ContentDescription].single()

    private fun bottomOf(tag: String) = node(tag).let { it.positionOnScreen.y + it.size.height }

    // ---------------------------------------------------------------- the keep line

    /** "Given a PDF opened through Open with from an app that gives no lasting grant, then the keep line shows; given a PDF opened from Foldmark's own picker, then it doesn't." */
    @Test fun aFileFromAnotherAppShowsTheKeepLineAndAFileFromTheOwnPickerDoesNot() {
        arrival(plain, uniqueName("pdf")) { _, session, _ ->
            assertTrue("it is an arrival", app().registry.entry(session.id)!!.arrival)
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            assertTrue("the line says where the file is from", textOf(KeepLineTags.TEXT).startsWith("From "))
            // TalkBack: the line is read "From <source>", its button "Save a copy to this phone", its close "Hide this line"
            assertEquals("Save a copy to this phone", node(KeepLineTags.SAVE).config[SemanticsProperties.ContentDescription].single())
            assertEquals("Hide this line", description(KeepLineTags.CLOSE))
            assertTrue(node(KeepLineTags.TEXT).config[SemanticsProperties.ContentDescription].single().startsWith("From "))
            val line = node(KeepLineTags.LINE)
            val small = 48f * context.resources.displayMetrics.density - 1f
            assertTrue("the button is at least 48 dp high (${node(KeepLineTags.SAVE).size})", node(KeepLineTags.SAVE).size.height >= small)
            assertTrue("the close is a 48 dp target", node(KeepLineTags.CLOSE).size.height >= small && node(KeepLineTags.CLOSE).size.width >= small)
            screenshot("keep-line-arrival")
            assertTrue("the line is under the status bar, in the window", line.positionOnScreen.y > 0f)
        }
        resetApp(compose)
        // a file picked on Home has a grant that is kept: no keep line
        val provider = DeviceProvider(context, "normal", plain, displayName = uniqueName("pdf"))
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            assertFalse("a file from the own picker has no keep line", present(KeepLineTags.LINE))
        }
    }

    /** The second case of the line's acceptance test: a share (`ACTION_SEND`) is a file from another app too. */
    @Test fun aSharedFileShowsTheKeepLine() {
        val provider = DeviceProvider(context, "normal", plain, displayName = uniqueName("pdf"))
        val send = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, Uri.parse(provider.address))
        ActivityScenario.launch<MainActivity>(send).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            assertTrue(app().registry.entry(app().sessions.peek(MAIN_WINDOW)!!.id)!!.arrival)
        }
    }

    /** The same file picked later with Foldmark's own picker is no longer "from another app": no keep line, also at the same address. */
    @Test fun pickingTheSameFileWithTheOwnPickerClearsTheKeepLine() {
        var id: DocumentId? = null
        var address = ""
        arrival(plain, uniqueName("pdf")) { _, session, provider ->
            id = session.id
            address = provider.address
            waitFor("the keep line") { present(KeepLineTags.LINE) }
        }
        closeTheDocument()
        openPicked(app(), MAIN_WINDOW, Uri.parse(address)) // what the picker's answer does
        waitFor("the file to open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        assertEquals("the same document", id, app().sessions.peek(MAIN_WINDOW)!!.id)
        assertFalse("picked: not from another app any more", registryEntry(id!!).arrival)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            assertFalse("no keep line", present(KeepLineTags.LINE))
        }
    }

    /** "Given an arrival file that MuPDF repaired (the repaired hint) and the keep line, then both show, the line under the hint, and the page list starts below both." */
    @Test fun aRepairedFileFromAnotherAppShowsTheHintAndTheLineUnderItWithThePagesBelowBoth() {
        val broken = Fixtures.copyTo(app(), Fixtures.BROKEN_XREF, folder).readBytes()
        arrival(broken, uniqueName("pdf")) { _, session, _ ->
            waitFor("the repaired hint") { present(OpeningTags.REPAIRED_NOTICE) }
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            compose.waitForIdle()
            screenshot("keep-line-under-the-repaired-hint")
            assertTrue("the line (${node(KeepLineTags.LINE).positionOnScreen.y}) is under the hint (${bottomOf(OpeningTags.REPAIRED_NOTICE)})", node(KeepLineTags.LINE).positionOnScreen.y >= bottomOf(OpeningTags.REPAIRED_NOTICE) - 1)
            assertTrue("page 1 (${node(ViewerTags.page(0)).positionOnScreen.y}) starts below the line (${bottomOf(KeepLineTags.LINE)})", node(ViewerTags.page(0)).positionOnScreen.y >= bottomOf(KeepLineTags.LINE) - 1)
            // the copy of a damaged file is the repaired version, not the damaged bytes (the run script's qpdf check reads the evidence file)
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(session.id)
            val copy = bytesOf(Uri.parse(registryEntry(session.id).address))
            assertTrue("rewritten, not the damaged bytes", sha256(copy) != sha256(broken))
            File(File(context.getExternalFilesDir("evidence"), "keep-a-copy").also { it.mkdirs() }, "copy-of-a-damaged-file.pdf").writeBytes(copy)
            waitFor("the copy is no longer a repaired file") { !session.wasRepaired.value }
        }
    }

    /** "Given an arrival file whose earlier changes are held back, then neither the keep line nor the Document menu's Save a copy row shows." (A change, then the working copy is lost.) */
    @Test fun aFileWhoseEarlierChangesAreHeldBackShowsNeitherTheLineNorTheMenuRow() {
        var id: DocumentId? = null
        var intent: Intent? = null
        arrival(twoLines(), uniqueName("pdf")) { _, session, provider ->
            id = session.id
            intent = viewIntent(provider.address, "application/pdf")
            highlightWords(session, "Cacak")
            waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
        }
        closeTheDocument()
        assertTrue("the working copy is lost", app().editLedgers.forDocument(id!!).workingCopy()?.delete() == true)
        ActivityScenario.launch<MainActivity>(intent!!).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("held back") { session.readOnlyReason.value == ReadOnlyReason.HeldBack }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            assertTrue("it is still a file from another app", registryEntry(session.id).arrival)
            assertFalse("no keep line", present(KeepLineTags.LINE))
            openMenu()
            assertFalse("no Save a copy row", present(MenuTags.row(DocumentMenuRowId.SaveACopy)))
        }
    }

    /**
     * In the normal layout a long app name is cut with an ellipsis on its one row, beside the button. At a large font size, where one row can't hold the line, it takes two rows (03, the keep line's layout):
     * the name is then shown whole, never cut, with the button and the close button under it, both reachable.
     */
    @Test fun aLongAppNameIsCutOnItsOneRow() {
        val normal = app().providerNameLookup
        // longer than one row of any of the team's windows, the unfolded fold's included
        val appName = "Cacak Cuprija Djurdjevdan Sabac Zabalj Zrenjanin Kraljevo Valjevo ".repeat(5).trim()
        app().providerNameLookup = { appName }
        try {
            arrival(plain, uniqueName("pdf")) { scenario, _, _ ->
                waitFor("the line") { present(KeepLineTags.LINE) }
                compose.waitForIdle()
                val text = node(KeepLineTags.TEXT)
                val button = node(KeepLineTags.SAVE)
                val oneRow = button.positionOnScreen.y < text.positionOnScreen.y + text.size.height && button.positionOnScreen.x >= text.positionOnScreen.x + text.size.width - 1
                if (context.resources.configuration.fontScale <= 1f) assertTrue("one row: the button stands beside the words", oneRow)
                val layout = textLayoutOf(KeepLineTags.TEXT)
                if (oneRow) {
                    assertEquals(1, layout.lineCount)
                    assertTrue("the long name ends in an ellipsis", layout.isLineEllipsized(0))
                } else {
                    assertTrue("the whole name is in the line", layout.layoutInput.text.text.endsWith(appName))
                    assertFalse("no line of it is cut", layout.didOverflowHeight || (0 until layout.lineCount).any { layout.isLineEllipsized(it) })
                    assertTrue("the button stands under the words", button.positionOnScreen.y >= text.positionOnScreen.y + text.size.height - 1)
                    val safe = RealTouch.safeArea(scenario)
                    RealTouch.assertClear("Save a copy", button, safe)
                    RealTouch.assertClear("the line's close button", node(KeepLineTags.CLOSE), safe)
                }
                screenshot("keep-line-long-name")
            }
        } finally {
            app().providerNameLookup = normal
        }
    }

    private fun textLayoutOf(tag: String): androidx.compose.ui.text.TextLayoutResult {
        val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    /** The close button closes the line for this document. */
    @Test fun theKeepLineCanBeClosed() {
        arrival(plain, uniqueName("pdf")) { _, _, _ ->
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            RealTouch.tap(node(KeepLineTags.CLOSE))
            waitFor("the line to go") { !present(KeepLineTags.LINE) }
        }
    }

    // ---------------------------------------------------------------- the copy

    /**
     * "Given the keep line on `pdf-phone-360`, when its Save a copy is tapped with a **real touch** and Save is chosen, then the file is in Downloads, 'Saved to Downloads as *name*' shows, the line goes, and the viewer shows the
     * copy." The file had no change, so the copy is **the file itself**: the same bytes. It takes the original's place in Recent files.
     */
    @Test fun aRealTouchOnTheKeepLinesButtonSavesTheFileToDownloadsAndTheCopyBecomesTheDocument() {
        val name = uniqueName("pdf")
        arrival(plain, name) { _, session, _ ->
            val originalId = session.id
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            RealTouch.tap(node(KeepLineTags.SAVE))
            waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
            assertEquals("Saves to Downloads", textOf(SaveCopyTags.SAVES_TO))
            assertEquals("the file's own name is offered", name, node(SaveCopyTags.NAME).config[SemanticsProperties.EditableText].text)
            screenshot("save-copy-sheet")
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitFor("Saved to Downloads as the name", 90_000) { present(KeepLineTags.SAVED_MESSAGE) }
            assertEquals("Saved to Downloads as $name", textOf(KeepLineTags.SAVED_MESSAGE))
            val rows = rowsOf(name)
            assertEquals("one file in Downloads", 1, rows.size)
            assertEquals("the copy is the file itself, byte for byte", sha256(plain), sha256(bytesOf(rows.single().uri)))
            // the copy is the open document: the document's own entry moved to it (the way Find file moves one), so Recent files has the copy where the original was
            waitForTheCopyToBeTheDocument(originalId)
            assertEquals("the copy's name", name, registryEntry(originalId).displayName)
            waitFor("the keep line to go") { !present(KeepLineTags.LINE) }
            waitFor("Recent files to show the copy") { app().home.store.entry(originalId)?.let { it.source == "Downloads" && !it.arrival && DownloadsStore.isDownloadsAddress(it.address) } == true }
            assertEquals("one entry for it", 1, app().home.store.entries().count { it.name == name })
            screenshot("saved-to-downloads")
        }
    }

    /**
     * The reader's next step: the same attachment is tapped again in the other app. It is its own document again (with the keep line), and **the saved copy keeps its entry in Recent files**; the copy's entry then opens the copy,
     * and an open of the original still finds the original.
     */
    @Test fun openingTheOriginalAgainAfterACopyGivesItsOwnDocumentAndTheCopyStaysInRecentFiles() {
        val name = uniqueName("pdf")
        var copyId: DocumentId? = null
        var original = ""
        arrival(plain, name) { _, session, provider ->
            copyId = session.id
            original = provider.address
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(session.id)
        }
        closeTheDocument()
        val copyAddress = registryEntry(copyId!!).address
        var againId: DocumentId? = null
        ActivityScenario.launch<MainActivity>(viewIntent(original, "application/pdf")).use {
            waitFor("the original to open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            againId = app().sessions.peek(MAIN_WINDOW)!!.id
            assertTrue("a document of its own", againId != copyId)
            assertEquals(original, registryEntry(againId!!).address)
            waitFor("its keep line") { present(KeepLineTags.LINE) }
            waitFor("both in Recent files") { app().home.store.entry(againId!!) != null && app().home.store.entry(copyId!!) != null }
        }
        assertEquals("the copy's entry still names the copy", copyAddress, app().home.store.entry(copyId!!)!!.address)
        closeTheDocument()
        app().openDocument(MAIN_WINDOW, Uri.parse(copyAddress), openedFromHome = true, documentId = copyId)
        waitFor("the copy to open") { app().sessions.peek(MAIN_WINDOW)?.let { it.id == copyId && it.state.value is SessionState.Open } == true }
        assertEquals(copyAddress, registryEntry(copyId!!).address)
        closeTheDocument()
        assertEquals("an open of the original still finds the original's document", againId, app().registry.idFor(original))
    }

    /**
     * F-21: **the copy that becomes the open document has the same bookmarks, and the original, opened again, keeps its own.** The open document keeps its id, so its bookmarks stay with it; the original gets
     * the same list under the id it has when opened again. A copy that is only written (a save is pending) changes nothing: tested by the store's own unit tests and by the `becomesOpenDocument` rule.
     */
    @Test fun theCopyHasTheBookmarksAndTheOriginalOpenedAgainKeepsItsOwn() {
        val name = uniqueName("pdf")
        var copyId: DocumentId? = null
        var original = ""
        arrival(plain, name) { _, session, provider ->
            copyId = session.id
            original = provider.address
            app().bookmarks.add(session.id, 0, 1)
            app().bookmarks.rename(session.id, 0, "Čačak Ćuprija")
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(session.id)
            val kept = app().bookmarks.list(session.id).bookmarks
            assertEquals("the copy has the bookmarks", listOf("Čačak Ćuprija"), kept.map { it.name })
        }
        closeTheDocument()
        ActivityScenario.launch<MainActivity>(viewIntent(original, "application/pdf")).use {
            waitFor("the original to open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            val againId = app().sessions.peek(MAIN_WINDOW)!!.id
            assertTrue("a document of its own", againId != copyId)
            assertEquals("the original keeps its own bookmarks", listOf("Čačak Ćuprija"), app().bookmarks.list(againId).bookmarks.map { it.name })
        }
        assertEquals("and the copy still has its own", listOf("Čačak Ćuprija"), app().bookmarks.list(copyId!!).bookmarks.map { it.name })
        closeTheDocument()
    }

    /**
     * F-21 (the review's MINOR-1): **Save a copy over a file that another clean document names never hands bookmarks on**: the old bookmarks point into the old content. That document has bookmarks, the
     * one being copied has none. Afterwards the copy has none, and the other document's are gone too (also from Settings' count). Through the real path (the picker's Change, then `relocateChecked(forCopy)`).
     */
    @Test fun aCopySavedOverAnotherDocumentsFileGetsNoBookmarksAndTheOtherDocumentsAreGone() {
        val target = DeviceProvider(context, "normal", twoLines(), displayName = uniqueName("pdf"))
        app().openDocument(MAIN_WINDOW, Uri.parse(target.address), openedFromHome = true)
        waitFor("the other document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val targetId = app().sessions.peek(MAIN_WINDOW)!!.id
        app().bookmarks.add(targetId, 0, 1)
        closeTheDocument()
        assertEquals(com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(1, 1), app().bookmarks.totals())
        arrival(plain, uniqueName("pdf")) { _, session, _ ->
            assertTrue("the copied document has none", app().bookmarks.list(session.id).bookmarks.isEmpty())
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(target.address) }, launchFind = {})
            try {
                openTheSheetFromTheLine()
                RealTouch.tap(node(SaveCopyTags.CHANGE))
                waitFor("the document to be the picked copy", 90_000) { app().registry.entry(session.id)?.let { it.address == target.address && !it.arrival } == true }
                waitFor("the other document to be retired") { app().registry.entry(targetId) == null }
                assertTrue("the copy has no bookmarks: the old ones point into the old content", app().bookmarks.list(session.id).bookmarks.isEmpty())
                assertTrue("the other document's bookmarks are gone", app().bookmarks.list(targetId).bookmarks.isEmpty())
                assertEquals("and Settings does not count them", com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(0, 0), app().bookmarks.totals())
            } finally {
                pickers.detach(token)
            }
        }
    }

    /**
     * "Given a copy saved to Downloads, when it is changed and saved, then the changes are in that file, no D-05 shows, and Recent files shows 'Downloads'." Saved twice (the second Save meets the file the first one left, with no
     * "changed elsewhere"), then closed and opened again from Recent files.
     */
    @Test fun aCopyInDownloadsIsChangedAndSavedIntoThatFile() {
        arrival(twoLines(), uniqueName("pdf")) { _, session, _ ->
            val id = session.id
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(id)
            val file = Uri.parse(registryEntry(id).address)
            for ((count, word) in listOf("Cacak", "Cuprija").withIndex()) {
                highlightWords(session, word)
                waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
                val outcome = compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
                assertEquals("Save ${count + 1} writes into the copy", SaveOutcome.Saved, outcome)
                assertEquals("the change is in that file", count + 1, highlightCount(bytesOf(file)))
                waitFor("nothing unsaved") { session.edits.unsavedCount.value == 0 }
            }
            assertEquals("still one file in Downloads", 1, rowsOf(namePrefix).size)
            assertTrue("no D-05", app().recoveryOf(MAIN_WINDOW)!!.dialog.value is RecoveryDialogState.None)
            assertEquals("Downloads", app().home.store.entry(id)!!.source)
            closeTheDocument()
            app().openDocument(MAIN_WINDOW, file, openedFromHome = true, documentId = id)
            waitFor("the copy to open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            val again = app().sessions.peek(MAIN_WINDOW)!!
            assertEquals(0, again.edits.unsavedCount.value)
            assertEquals("Downloads", app().home.store.entry(id)!!.source)
            highlightWords(again, "Djurdjevdan")
            assertEquals(SaveOutcome.Saved, compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() })
            assertEquals(3, highlightCount(bytesOf(file)))
        }
    }

    /** D-05 (Save on a file from another app) offers Save a copy, and it **opens the same sheet** as the keep line and the menu row: Downloads by default, with Change. There is one way to save a copy. */
    @Test fun saveACopyInD05OpensTheSameSheet() {
        arrival(twoLines(), uniqueName("pdf")) { _, session, _ ->
            val id = session.id
            highlightWords(session, "Cacak")
            waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
            app().recoveryOf(MAIN_WINDOW)!!.onSave() // the tap on Save
            waitFor("D-05") { present(RecoveryTags.button("save-a-copy")) }
            compose.waitForIdle()
            RealTouch.tap(node(RecoveryTags.button("save-a-copy")))
            waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
            compose.waitForIdle()
            assertEquals("Saves to Downloads", textOf(SaveCopyTags.SAVES_TO))
            assertTrue("with Change", present(SaveCopyTags.CHANGE))
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(id)
            assertEquals("the change is in the copy", 1, highlightCount(bytesOf(Uri.parse(registryEntry(id).address))))
            assertEquals(0, session.edits.unsavedCount.value)
        }
    }

    // ---------------------------------------------------------------- a kill during the move to the copy (review rq-cf86c8344dbc, MAJOR-1)

    private class Killed(val id: DocumentId, val copy: String, val provider: DeviceProvider, val original: ByteArray, val at: androidx.compose.ui.geometry.Offset)

    /**
     * A file from another app with one highlight, saved as a copy in Downloads, and **the app killed while the document moves to it**: [arm] sets the kill up (a hook that throws), [step] the saver's step to die at, if that is where.
     * Afterwards the window has nothing, as after the process died.
     */
    private fun killDuringTheMove(step: String? = null, arm: () -> Unit = {}): Killed {
        val name = uniqueName("pdf")
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(stepName: String) {
                if (armed.get() && stepName == step) throw Crash("killed at $stepName")
            }
        }
        val original = twoLines()
        val provider = DeviceProvider(context, "normal", original, displayName = name)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), arrival = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val first = app().sessions.peek(MAIN_WINDOW)!!
        val id = first.id
        val at = compose.wordRect(first, "Cacak").centre
        highlightWords(first, "Cacak")
        waitFor("an unsaved change") { first.edits.unsavedCount.value == 1 }
        waitFor("Recent files to know the file") { app().home.store.entry(id) != null }
        val copy = app().downloads.create(name, "application/pdf")
        made += Uri.parse(copy)
        assertEquals(SaveOutcome.CopySaved, compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.saveACopy(copy, mayBecomeTheFile = true) })
        app().downloads.publish(copy)
        armed.set(true)
        arm()
        try {
            compose.blockingWithClock { app().afterCopySaved(MAIN_WINDOW, id, SavedCopy(copy, name, inDownloads = true, becomesOpenDocument = true)) }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        app().saveObserver = SaveObserver.None
        app().afterRetireHook = {}
        runBlocking {
            first.close()
            app().sessions.release(MAIN_WINDOW)
            app().viewerStates.release(MAIN_WINDOW)
        }
        // what a new process would hold: Recent files and the ledgers are read from their files again (the registry keeps nothing in memory)
        app().resetHomeKeepingItsFiles()
        (app().editLedgers as FileEditLedgers).dropFromMemory()
        return Killed(id, copy, provider, original, at)
    }

    /** The document that is open now: the same one, the only one of either file, showing the highlight, and **nothing was written into the other app's file**, not even by a Save. */
    private fun assertNothingIsLostOrWritten(killed: Killed) {
        waitFor("the document to open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        assertEquals("the same document", killed.id, session.id)
        val addresses = setOf(killed.provider.address, killed.copy)
        assertEquals("one document of the two files", listOf(killed.id), app().registry.ids().filter { registryEntry(it).address in addresses })
        assertEquals("one entry in Recent files", listOf(killed.id), app().home.store.entries().filter { it.address in addresses }.map { it.id })
        waitFor("the highlight to show") { compose.blockingWithClock { session.annotationsAt(0, killed.at.x, killed.at.y) }.isNotEmpty() }
        assertTrue("it is still treated as another app's file until the move is over", registryEntry(killed.id).arrival)
        val outcome = compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
        assertTrue("Save offers a copy and writes nothing ($outcome)", outcome is SaveOutcome.NeedsSaveACopy)
        assertEquals("nothing was written to the other app's file", sha256(killed.original), sha256(killed.provider.bytesOf(killed.provider.address)))
    }

    /** What a restart does: the document the window had is opened again from the remembered address. */
    private fun restart() = app().restoreDocument(MAIN_WINDOW)

    /** Killed right after the address moved (step 1): Recent files and the restart note still name the other app's file, which finds the same document, as after a cut-off Find file. */
    @Test fun aKillRightAfterTheAddressMovedLeavesTheDocumentWithItsChange() {
        val killed = killDuringTheMove(arm = { app().afterRetireHook = { throw Crash("killed after the address moved") } })
        restart()
        assertNothingIsLostOrWritten(killed)
    }

    /** Killed after Recent files and the restart note followed, before anything of the take-over: both open the copy's document with the change still unsaved. */
    @Test fun aKillBeforeTheCopyIsTakenOverOpensTheSameDocumentAtTheCopy() {
        val killed = killDuringTheMove(step = "copy-address-moved")
        assertEquals("the restart note names the copy", killed.copy, app().lastDocuments.load(MAIN_WINDOW))
        assertEquals("Recent files names the copy", killed.copy, app().home.store.entry(killed.id)!!.address)
        restart()
        assertNothingIsLostOrWritten(killed)
        assertEquals(killed.copy, registryEntry(killed.id).address)
    }

    /**
     * Killed inside the take-over, and **the person's next step is the same attachment, tapped again** in the other app: it opens as a document of its own, without the change, and the document with the change stays in Recent files
     * at the copy and shows it when opened from there (review rq-30eddf19892f, MINOR-A).
     */
    @Test fun aKillInsideTheTakeOverThenTheAttachmentAgainIsADocumentOfItsOwn() {
        val killed = killDuringTheMove(step = "copy-marked")
        app().openDocument(MAIN_WINDOW, Uri.parse(killed.provider.address), arrival = true)
        waitFor("the attachment to open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
        val attachment = app().sessions.peek(MAIN_WINDOW)!!
        assertTrue("a document of its own", attachment.id != killed.id)
        assertTrue("the attachment as it was sent", compose.blockingWithClock { attachment.annotationsAt(0, killed.at.x, killed.at.y) }.isEmpty())
        waitFor("both in Recent files") { app().home.store.entry(attachment.id) != null }
        assertEquals("the document with the change still names the copy", killed.copy, app().home.store.entry(killed.id)!!.address)
        closeTheDocument()
        app().openDocument(MAIN_WINDOW, Uri.parse(killed.copy), openedFromHome = true, documentId = killed.id) // the tap in Recent files
        // what the copy holds is saved: no "Recover changes" question, the highlight is simply there
        waitFor("the copy to open") { app().sessions.peek(MAIN_WINDOW)?.let { it.id == killed.id && it.state.value is SessionState.Open } == true }
        waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
        val again = app().sessions.peek(MAIN_WINDOW)!!
        assertFalse("no D-03", again.awaitingAnswer.value)
        waitFor("its highlight") { compose.blockingWithClock { again.annotationsAt(0, killed.at.x, killed.at.y) }.isNotEmpty() }
        assertEquals("nothing is unsaved", 0, again.edits.unsavedCount.value)
        assertFalse("Home has nothing unfinished for it", app().home.isUnfinished(killed.id))
        assertEquals("the other app's file is untouched", sha256(killed.original), sha256(killed.provider.bytesOf(killed.provider.address)))
    }

    /** D-03's Discard after a kill before the take-over (the document is at its copy and still "from another app"): the copy's pages show at once, not the unedited ones. */
    @Test fun discardAfterAKillBeforeTheTakeOverShowsTheCopysPages() {
        val killed = killDuringTheMove(step = "copy-address-moved")
        app().openDocument(MAIN_WINDOW, Uri.parse(killed.copy), openedFromHome = true, documentId = killed.id) // the tap in Recent files: a fresh open asks about the change
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("D-03") { present(RecoveryTags.button("discard")) }
            compose.waitForIdle()
            RealTouch.tap(node(RecoveryTags.button("discard")))
            waitFor("the copy's own pages, with the highlight") {
                val session = app().sessions.peek(MAIN_WINDOW)
                session != null && session.state.value is SessionState.Open && app().openSettledOf(MAIN_WINDOW).value &&
                    compose.blockingWithClock { session.annotationsAt(0, killed.at.x, killed.at.y) }.isNotEmpty()
            }
        }
    }

    /** Killed **inside the take-over**, after the change was marked saved and before the document was read from the copy: the restart and Recent files both show the change. */
    @Test fun aKillInsideTheTakeOverOpensTheCopyWithItsChange() {
        val killed = killDuringTheMove(step = "copy-marked")
        assertEquals("Recent files names the copy", killed.copy, app().home.store.entry(killed.id)!!.address)
        restart()
        assertNothingIsLostOrWritten(killed)
        closeTheDocument()
        app().openDocument(MAIN_WINDOW, Uri.parse(app().home.store.entry(killed.id)!!.address), openedFromHome = true, documentId = killed.id) // the tap in Recent files
        assertNothingIsLostOrWritten(killed)
        assertEquals(killed.copy, registryEntry(killed.id).address)
    }

    // ---------------------------------------------------------------- the other tests of the eleven lines

    /** The Save a copy sheet's controls (taps are real): the line's button opens it, [chosen] is what the name field holds when Save is touched. */
    private fun openTheSheetFromTheLine() {
        waitFor("the keep line") { present(KeepLineTags.LINE) }
        RealTouch.tap(node(KeepLineTags.SAVE))
        waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
        compose.waitForIdle()
    }

    private fun highlightWords(session: DocumentSession, vararg words: String) {
        for (word in words) {
            val at = compose.wordRect(session, word).centre
            val range = compose.blockingWithClock { session.wordAt(0, at.x, at.y) }!!
            compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
        }
    }

    private fun twoLines() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    private fun highlightCount(bytes: ByteArray) = Regex("/Subtype\\s*/Highlight").findAll(String(bytes, Charsets.ISO_8859_1)).count()

    /**
     * "Given a PDF with 3 unsaved changes from another app, when it is saved as a copy, then the copy holds the changes and passes `qpdf --check`." The copy is kept in the run's evidence folder for the run script's PDF checks.
     * The changes are in the copy, which is the document now: nothing counts as unsaved.
     */
    @Test fun aPdfWithThreeChangesIsSavedAsACopyThatHoldsThemAndPassesQpdf() {
        val name = uniqueName("pdf")
        arrival(twoLines(), name) { _, session, _ ->
            val originalId = session.id
            highlightWords(session, "Cacak", "Cuprija", "Djurdjevdan")
            waitFor("3 unsaved changes") { session.edits.unsavedCount.value == 3 }
            openTheSheetFromTheLine()
            val shown = node(SaveCopyTags.NAME).config[SemanticsProperties.EditableText].text
            assertTrue("with changes the default name is F-71's: \"$shown\"", shown.endsWith(" (copy).pdf"))
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitFor("the message", 90_000) { present(KeepLineTags.SAVED_MESSAGE) }
            assertTrue(textOf(KeepLineTags.SAVED_MESSAGE).startsWith("Saved to Downloads as "))
            val rows = rowsOf(namePrefix)
            assertEquals("one file in Downloads", 1, rows.size)
            val bytes = bytesOf(rows.single().uri)
            assertEquals("the copy holds the 3 changes", 3, highlightCount(bytes))
            File(File(context.getExternalFilesDir("evidence"), "keep-a-copy").also { it.mkdirs() }, "three-changes.pdf").writeBytes(bytes)
            waitForTheCopyToBeTheDocument(originalId)
            assertEquals("the changes are in the copy: nothing is unsaved", 0, session.edits.unsavedCount.value)
            waitFor("Recent files to show the copy") { app().home.store.entry(originalId)?.source == "Downloads" }
        }
    }

    /** "Given a DOCX (or a JPEG) from another app, when it is saved as a copy, then the copy in Downloads is byte for byte the received file (the same SHA-256), with the same name and type, and it opens read only." */
    private fun anotherTypeIsCopiedByteForByte(asset: String, ending: String, mime: String) {
        val name = uniqueName(ending)
        val received = Fixtures.copyOtherTo(context, asset, folder, asName = "blob").readBytes()
        arrival(received, name, mime) { _, session, _ ->
            val originalId = session.id
            openTheSheetFromTheLine()
            assertEquals("a file that is not a PDF keeps its own name", name, node(SaveCopyTags.NAME).config[SemanticsProperties.EditableText].text)
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitFor("the message", 90_000) { present(KeepLineTags.SAVED_MESSAGE) }
            assertEquals("Saved to Downloads as $name", textOf(KeepLineTags.SAVED_MESSAGE))
            val row = rowsOf(name).single()
            assertEquals("the copy is the received file, byte for byte (the same SHA-256)", sha256(received), sha256(bytesOf(row.uri)))
            // the same type: what the media store says it is
            val type = context.contentResolver.getType(row.uri)
            assertTrue("the copy's type is the received file's ($type, not a PDF)", type != null && type != "application/pdf")
            waitForTheCopyToBeTheDocument(originalId)
            assertTrue("it is read only for good", session.readOnly.value)
            waitFor("a copy has lasting access: no keep line") { !present(KeepLineTags.LINE) }
        }
    }

    @Test fun aDocxFromAnotherAppIsSavedAsACopyByteForByte() = anotherTypeIsCopiedByteForByte("sample.docx", "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")

    @Test fun aJpegFromAnotherAppIsSavedAsACopyByteForByte() = anotherTypeIsCopiedByteForByte("sample.jpg", "jpg", "image/jpeg")

    /** "Given Change, when the picker is cancelled, then nothing is written and the line stays." */
    @Test fun whenChangeIsCancelledNothingIsWrittenAndTheLineStays() {
        val name = uniqueName("pdf")
        arrival(plain, name) { _, session, _ ->
            val pickers = app().pickerRequests(MAIN_WINDOW)
            var asked = 0
            val token = pickers.attach(launchCopy = { _ -> asked++; pickers.deliverCopy(null) }, launchFind = {})
            try {
                openTheSheetFromTheLine()
                RealTouch.tap(node(SaveCopyTags.CHANGE))
                waitFor("the picker to be asked") { asked == 1 }
                compose.waitForIdle()
                assertTrue("the sheet stays", present(SaveCopyTags.SHEET))
                assertTrue("nothing was written", rowsOf(namePrefix).isEmpty())
                RealTouch.tap(node(SaveCopyTags.CANCEL))
                waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
                assertTrue("the keep line stays", present(KeepLineTags.LINE))
                assertEquals("the open document is the same", session.id, app().sessions.peek(MAIN_WINDOW)!!.id)
                assertTrue("still no keep-less copy: the registry still says it came from another app", app().registry.entry(session.id)!!.arrival)
            } finally {
                pickers.detach(token)
            }
        }
    }

    /** Change picks a place: the copy is written there at once, and "Saved as *name*" (the picker does not say where). */
    @Test fun changeWritesTheCopyToThePlaceThePickerGaveAndSaysSavedAs() {
        val name = uniqueName("pdf")
        arrival(plain, name) { _, session, provider ->
            val target = provider.newDocument("Zabalj chosen")
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(target) }, launchFind = {})
            try {
                openTheSheetFromTheLine()
                RealTouch.tap(node(SaveCopyTags.CHANGE))
                waitFor("the message", 90_000) { present(KeepLineTags.SAVED_MESSAGE) }
                assertTrue(textOf(KeepLineTags.SAVED_MESSAGE).startsWith("Saved as "))
                assertEquals("the copy is at the place the picker gave", sha256(plain), sha256(provider.bytesOf(target)))
                assertTrue("nothing went to Downloads", rowsOf(namePrefix).isEmpty())
                waitFor("the document to be the picked copy") { app().registry.entry(session.id)?.let { it.address == target && !it.arrival } == true }
                waitFor("Recent files to name the picked copy") { app().home.store.entry(session.id)?.address == target }
                waitFor("the keep line to go") { !present(KeepLineTags.LINE) }
            } finally {
                pickers.detach(token)
            }
        }
    }

    /** Change picks a file that **another document with unsaved changes** uses (the system picker lets a person confirm overwriting): nothing is written there, and the sheet says why. */
    @Test fun changeOntoAFileThatAnotherDocumentWithUnsavedChangesUsesWritesNothing() {
        val other = DeviceProvider(context, "normal", twoLines(), displayName = uniqueName("pdf"))
        app().openDocument(MAIN_WINDOW, Uri.parse(other.address), openedFromHome = true)
        waitFor("the other document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val otherSession = app().sessions.peek(MAIN_WINDOW)!!
        highlightWords(otherSession, "Cacak")
        waitFor("its unsaved change") { otherSession.edits.unsavedCount.value == 1 }
        closeTheDocument()
        val before = sha256(other.bytesOf(other.address))
        arrival(plain, uniqueName("pdf")) { _, session, provider ->
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(other.address) }, launchFind = {})
            try {
                openTheSheetFromTheLine()
                RealTouch.tap(node(SaveCopyTags.CHANGE))
                waitFor("the sheet to say why") { present(SaveCopyTags.PROBLEM) }
                assertTrue(
                    "it says the file is in use",
                    compose.onAllNodesWithText("This file is in use by another document with unsaved changes. Pick another name.", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                )
                assertEquals("nothing was written to the other document's file", before, sha256(other.bytesOf(other.address)))
                assertEquals("this document did not move", provider.address, registryEntry(session.id).address)
                assertTrue(registryEntry(session.id).arrival)
                assertEquals("the other document keeps its change", 1, app().editLedgers.forDocument(otherSession.id).unsavedCount.value)
                RealTouch.tap(node(SaveCopyTags.CANCEL))
                waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
            } finally {
                pickers.detach(token)
            }
        }
    }

    private val ownFileWords = "This is the file you're working on, or an exact copy of it. Use Save, or pick another name."

    private fun saysOwnFile() = compose.onAllNodesWithText(ownFileWords, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** Change picks **the document's own file** (the picker lets a person confirm overwriting), by its own address or as another provider names it: nothing is written, and the sheet says why. */
    @Test fun changeOntoTheDocumentsOwnFileWritesNothing() {
        val name = uniqueName("pdf")
        val own = DeviceProvider(context, "normal", twoLines(), displayName = name)
        val sameFileElsewhere = DeviceProvider(context, "normal", twoLines(), displayName = name)
        app().openDocument(MAIN_WINDOW, Uri.parse(own.address), openedFromHome = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        highlightWords(session, "Cacak")
        waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val pickers = app().pickerRequests(MAIN_WINDOW)
            var picked = own.address
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(picked) }, launchFind = {})
            try {
                for ((address, file) in listOf(own.address to own, sameFileElsewhere.address to sameFileElsewhere)) {
                    picked = address
                    app().recoveryOf(MAIN_WINDOW)!!.onSaveACopy()
                    waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
                    compose.waitForIdle()
                    RealTouch.tap(node(SaveCopyTags.CHANGE))
                    waitFor("the sheet to say why") { present(SaveCopyTags.PROBLEM) }
                    assertTrue("it says it is the file you're working on", saysOwnFile())
                    assertEquals("nothing was written", sha256(twoLines()), sha256(file.bytesOf(address)))
                    assertEquals("the change is still unsaved", 1, session.edits.unsavedCount.value)
                    RealTouch.tap(node(SaveCopyTags.CANCEL))
                    waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
                }
            } finally {
                pickers.detach(token)
            }
        }
    }

    /** The same while a save is pending: D-17's "save the new version as a copy" goes straight to the picker, and the pending save's own target is refused; the journal and the file stay as they were. */
    @Test fun d17sSaveAsCopyOntoThePendingSavesTargetWritesNothing() {
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(stepName: String) {
                if (armed.get() && stepName == "after-journal") throw Crash("killed after the journal")
            }
        }
        val provider = DeviceProvider(context, "normal", twoLines(), displayName = uniqueName("pdf"))
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val first = app().sessions.peek(MAIN_WINDOW)!!
        val id = first.id
        highlightWords(first, "Cacak")
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        app().saveObserver = SaveObserver.None
        runBlocking {
            first.close()
            app().sessions.release(MAIN_WINDOW)
            app().viewerStates.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        val before = sha256(provider.bytesOf(provider.address))
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("D-17") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach(launchCopy = { _ -> pickers.deliverCopy(provider.address) }, launchFind = {})
            try {
                app().recoveryOf(MAIN_WINDOW)!!.onSaveNewVersionAsCopy()
                waitFor("the reason") { present(RecoveryTags.button("ok")) && saysOwnFile() }
                assertEquals("nothing was written to the pending save's target", before, sha256(provider.bytesOf(provider.address)))
                assertTrue("the save is still pending", SaveStore(DocumentDirs.of(app().appRoot, id)).mayBePending())
                compose.waitForIdle()
                RealTouch.tap(node(RecoveryTags.button("ok")))
                waitFor("D-17 again") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
            } finally {
                pickers.detach(token)
            }
        }
    }

    /** Only Foldmark's **own** files of Downloads are written into: a file another app made there is not, even when it can be read. */
    @Test fun anotherAppsFileInDownloadsIsNotWritable() {
        val name = uniqueName("pdf")
        val own = app().downloads.create(name, "application/pdf")
        made += Uri.parse(own)
        context.contentResolver.openOutputStream(Uri.parse(own))!!.use { it.write(plain) } // the media store drops an entry that is published without a file
        app().downloads.publish(own)
        assertTrue("Foldmark's own file is writable", app().targetIo.meta(own)?.supportsWrite == true)
        // the shell makes a file there: its maker is com.android.shell, and the app may see it only while it borrows the shell's permissions. (No spaces in the name: this shell call cannot quote.)
        val others = "Keep-a-copy-other-app-${System.nanoTime()}.pdf"
        val said = RealTouch.shell("content insert --uri content://media/external/downloads --bind _display_name:s:$others --bind mime_type:s:application/pdf")
        instrumentation.uiAutomation.adoptShellPermissionIdentity()
        try {
            val row = rowsOf(others).singleOrNull() ?: throw AssertionError("the shell made no file in Downloads (it said: '$said')")
            made += row.uri
            val meta = app().targetIo.meta(row.uri.toString())
            assertTrue("the file is seen", meta != null)
            assertFalse("another app's file is not writable", meta!!.supportsWrite)
            context.contentResolver.delete(row.uri, null, null)
        } finally {
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    /** "Given a full disk (a test hook), then 'Not enough space to save' shows and the open document is unchanged." With changes, "Your changes are safe on this phone." too. */
    @Test fun aFullDiskSaysNotEnoughSpaceAndTheDocumentIsUnchanged() {
        val name = uniqueName("pdf")
        app().freeSpace = FreeSpace { 0L } // the saver takes it when the document opens
        arrival(twoLines(), name) { _, session, _ ->
            highlightWords(session, "Cacak")
            waitFor("an unsaved change") { session.edits.unsavedCount.value == 1 }
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitFor("the problem", 60_000) { present(SaveCopyTags.PROBLEM) }
            assertTrue("it says \"Not enough space to save\"", compose.onAllNodesWithText("Not enough space to save", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue("a PDF with changes is told they are safe", present(SaveCopyTags.PROBLEM_SAFE))
            assertEquals("Your changes are safe on this phone.", textOf(SaveCopyTags.PROBLEM_SAFE))
            screenshot("save-copy-no-space")
            assertTrue("nothing was left in Downloads", rowsOf(namePrefix).isEmpty())
            assertEquals("the open document is as it was", session.id, app().sessions.peek(MAIN_WINDOW)!!.id)
            assertEquals("its change is kept", 1, session.edits.unsavedCount.value)
            RealTouch.tap(node(SaveCopyTags.CANCEL))
            waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
            assertTrue("the keep line stays", present(KeepLineTags.LINE))
        }
    }

    /**
     * "Given a file saved as a copy, when the other app's grant has ended (the test provider revokes it) and the app is restarted, then Recent files reopens the copy from Downloads." The provider is made to refuse the
     * original; the window is closed (the document leaves, Recent files stays) and the copy's entry is opened the way Home does it.
     */
    @Test fun afterTheOtherAppsGrantEndsRecentFilesReopensTheCopyFromDownloads() {
        val name = uniqueName("pdf")
        arrival(plain, name) { _, session, provider ->
            val originalId = session.id
            openTheSheetFromTheLine()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitForTheCopyToBeTheDocument(originalId)
            val copyId = originalId
            waitFor("Recent files to name the copy") { app().home.store.entry(copyId)?.source == "Downloads" }
            provider.setGone(true) // the other app's grant ends: its file can no longer be reached
            runBlocking { app().closeDocument(MAIN_WINDOW).join() }
            waitFor("the window to have no document") { app().sessions.peek(MAIN_WINDOW) == null }
            val entry = app().home.store.entry(copyId)!!
            assertTrue("the copy's place is Downloads, not the other app", DownloadsStore.isDownloadsAddress(entry.address))
            assertTrue("nothing in Recent files refers to the other app's file any more", app().home.store.entries().none { it.address == provider.address })
            app().openDocument(MAIN_WINDOW, Uri.parse(entry.address), openedFromHome = true, documentId = entry.id)
            waitFor("the copy to open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            assertEquals(copyId, app().sessions.peek(MAIN_WINDOW)!!.id)
        }
    }

    /**
     * The keep line shows again when Recent files reopens a file that came from another app, **as long as no copy was saved** (the lead's decision): the file's entry kept "came from another app" through the reopen.
     */
    @Test fun reopeningAFileFromAnotherAppFromRecentFilesShowsTheKeepLineAgain() {
        val name = uniqueName("pdf")
        arrival(plain, name) { _, session, _ ->
            val id = session.id
            waitFor("the keep line") { present(KeepLineTags.LINE) }
            waitFor("Recent files to know the file") { app().home.store.entry(id)?.pageCount == 3 }
            runBlocking { app().closeDocument(MAIN_WINDOW).join() }
            waitFor("the window to have no document") { app().sessions.peek(MAIN_WINDOW) == null }
            // the way Home opens an entry: no arrival flag, the entry's own document
            app().openDocument(MAIN_WINDOW, Uri.parse(app().home.store.entry(id)!!.address), openedFromHome = true, documentId = id)
            waitFor("the file to open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            assertTrue("it still came from another app", app().registry.entry(id)!!.arrival)
            waitFor("the keep line again") { present(KeepLineTags.LINE) }
        }
    }

    /** SH-04's Save a copy is a row for EVERY document: a PDF from Foldmark's own picker, and a file that is not a PDF. */
    @Test fun theDocumentMenuOffersSaveACopyForEveryDocument() {
        val provider = DeviceProvider(context, "normal", plain, displayName = uniqueName("pdf"))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            assertFalse("a file from the own picker has no keep line", present(KeepLineTags.LINE))
            openMenu()
            assertTrue("the Save a copy row is there for a PDF", present(MenuTags.row(DocumentMenuRowId.SaveACopy)))
            RealTouch.tap(node(MenuTags.row(DocumentMenuRowId.SaveACopy)))
            waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
            RealTouch.tap(node(SaveCopyTags.CANCEL))
            waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
        }
        resetApp(compose)
        val docx = Fixtures.copyOtherTo(context, "sample.docx", folder, asName = "blob").readBytes()
        val other = DeviceProvider(context, "normal", docx, displayName = uniqueName("docx"))
        app().typeLookup = { "application/vnd.openxmlformats-officedocument.wordprocessingml.document" }
        app().nameLookup = { "Sabac.docx" }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, other.address)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            openMenu()
            assertTrue("the Save a copy row is there for a file that is not a PDF", present(MenuTags.row(DocumentMenuRowId.SaveACopy)))
        }
    }

    // ---------------------------------------------------------------- the Document menu with Save a copy and Page colours (SH-04 "scrolls if long")

    @Test fun everyRowOfTheDocumentMenuIsReachedUpright() = everyMenuRowIsReached(landscape = false, fontScale = 1f)

    @Test fun everyRowOfTheDocumentMenuIsReachedSideways() = everyMenuRowIsReached(landscape = true, fontScale = 1f)

    @Test fun everyRowOfTheDocumentMenuIsReachedUprightAtTwoHundredPercentText() = everyMenuRowIsReached(landscape = false, fontScale = 2f)

    @Test fun everyRowOfTheDocumentMenuIsReachedSidewaysAtTwoHundredPercentText() = everyMenuRowIsReached(landscape = true, fontScale = 2f)

    /**
     * A PDF from another app, so the menu has Save a copy, Share, the Zoom row, Page colours, Settings and Help: **every one can be scrolled wholly into the menu, clear of the system bars**, and a real touch on the first row
     * (Save a copy) and on the last (Help) does what it says. The text size is the phone's own (a popup does not take a size the test provides around it).
     */
    private fun everyMenuRowIsReached(landscape: Boolean, fontScale: Float) {
        DeviceKind.assumeEmulator("sets the phone's font size and holds the screen's rotation")
        val before = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale $fontScale")
            RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
                arrival(plain, uniqueName("pdf")) { scenario, _, _ ->
                    RealTouch.awaitOrientation(scenario)
                    awaitFontScale(scenario, fontScale)
                    RealTouch.showBarsWhenTheWindowIsShort(compose)
                    openMenu()
                    val safe = RealTouch.safeArea(scenario, belowTitleBar = false)
                    val rows = listOf(MenuTags.row(DocumentMenuRowId.SaveACopy), MenuTags.row(DocumentMenuRowId.Share), MenuTags.ZOOM_OUT, MenuTags.ZOOM_FIT, MenuTags.ZOOM_IN) +
                        PageColors.entries.map { MenuTags.pageColors(it) } + listOf(MenuTags.row(DocumentMenuRowId.Settings), MenuTags.row(DocumentMenuRowId.Help))
                    for (tag in rows) {
                        scrollTo(tag)
                        val row = node(tag)
                        assertTrue("$tag is wholly inside the menu after scrolling to it (${row.boundsInRoot.height} of ${row.size.height} px)", row.boundsInRoot.height >= row.size.height - 1)
                        RealTouch.assertClear(tag, row, safe)
                    }
                    screenshot("menu-${if (landscape) "sideways" else "upright"}-${(fontScale * 100).toInt()}-end")
                    scrollTo(rows.first())
                    screenshot("menu-${if (landscape) "sideways" else "upright"}-${(fontScale * 100).toInt()}-start")
                    RealTouch.tap(node(rows.first()))
                    waitFor("a real touch on Save a copy opens the sheet") { present(SaveCopyTags.SHEET) }
                    compose.waitForIdle()
                    scrollTo(SaveCopyTags.CANCEL)
                    RealTouch.tap(node(SaveCopyTags.CANCEL))
                    waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
                    RealTouch.showBarsWhenTheWindowIsShort(compose)
                    openMenu()
                    scrollTo(rows.last())
                    RealTouch.tap(node(rows.last()))
                    waitFor("a real touch on Help opens Help") { app().help.shown }
                }
            }
        } finally {
            if (before == "null" || before.isEmpty()) RealTouch.shell("settings delete system font_scale") else RealTouch.shell("settings put system font_scale $before")
        }
    }

    /** The phone's text size reaches the running Activity a moment after it is set (and a test before may still be putting its own back): wait until the Activity has it. */
    private fun awaitFontScale(scenario: ActivityScenario<MainActivity>, wanted: Float) {
        waitFor("the Activity to have the text size $wanted") {
            var scale = 0f
            scenario.onActivity { scale = it.resources.configuration.fontScale }
            kotlin.math.abs(scale - wanted) < 0.01f
        }
        compose.waitForIdle()
    }

    /** Scrolls the control into view where its container scrolls (a menu or a sheet that is short enough does not). */
    private fun scrollTo(tag: String) {
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
    }

    private fun openMenu() {
        waitFor("the menu button") { present(MenuTags.BUTTON) }
        compose.waitForIdle()
        for (attempt in 1..3) {
            RealTouch.tap(node(MenuTags.BUTTON))
            val end = System.currentTimeMillis() + 5_000
            while (!present(MenuTags.MENU) && System.currentTimeMillis() < end) {
                runCatching { compose.mainClock.advanceTimeByFrame() }
                Thread.sleep(100)
            }
            if (present(MenuTags.MENU)) break
        }
        waitFor("the Document menu") { present(MenuTags.MENU) }
        compose.waitForIdle()
    }

    /**
     * "Given a pending save (D-17's state), when Save a copy is used, then only the new file is written, and the marker, the backup and the journal stay (INV-1)." A Save killed right after its journal was written; the file is
     * opened again, D-17 shows, and Save a copy goes through the sheet: the copy holds the new version, nothing of the pending save is deleted, and the document stays open.
     */
    @Test fun duringAPendingSaveOnlyTheNewFileIsWrittenAndTheMarkerTheBackupAndTheJournalStay() {
        val name = uniqueName("pdf")
        val armed = AtomicBoolean(false)
        app().saveObserver = object : SaveObserver {
            override fun step(stepName: String) {
                if (armed.get() && stepName == "after-journal") throw Crash("killed after the journal")
            }
        }
        val provider = DeviceProvider(context, "normal", twoLines(), displayName = name)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        val first = app().sessions.peek(MAIN_WINDOW)!!
        val id = first.id
        highlightWords(first, "Cacak")
        armed.set(true)
        try {
            runBlocking { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        app().saveObserver = SaveObserver.None
        runBlocking {
            first.close()
            app().sessions.release(MAIN_WINDOW)
            app().viewerStates.release(MAIN_WINDOW)
        }
        app().lastDocuments.clear(MAIN_WINDOW)
        val dirs = DocumentDirs.of(app().appRoot, id)
        assertTrue("the save is pending", SaveStore(dirs).mayBePending())
        val before = dirs.root.walkTopDown().filter { it.isFile }.associate { it.path to it.length() }
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address), openedFromHome = true)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use {
            waitFor("the document to be open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            waitFor("D-17") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Pending }
            val controller = app().recoveryOf(MAIN_WINDOW)!!
            controller.onSaveACopy()
            waitFor("the Save a copy sheet") { present(SaveCopyTags.SHEET) }
            compose.waitForIdle()
            RealTouch.tap(node(SaveCopyTags.SAVE))
            waitFor("the message", 90_000) { present(KeepLineTags.SAVED_MESSAGE) }
            assertTrue(textOf(KeepLineTags.SAVED_MESSAGE).startsWith("Saved to Downloads as "))
            val rows = rowsOf(namePrefix)
            assertEquals("only the new file was written", 1, rows.size)
            assertEquals("the copy holds the new version (the pending change)", 1, highlightCount(bytesOf(rows.single().uri)))
            assertEquals("the document stays open: a pending save is not left", id, app().sessions.peek(MAIN_WINDOW)!!.id)
            assertTrue("the save is still pending", SaveStore(dirs).mayBePending())
            val after = dirs.root.walkTopDown().filter { it.isFile }.associate { it.path to it.length() }
            assertTrue("no file of the pending save was deleted: $before -> $after", before.keys.all { it in after.keys || it.contains("copy-") })
            assertEquals("the original's entry stays in Recent files", true, app().home.store.entry(id) != null)
        }
    }

    /**
     * "Given `pdf-phone-360` held sideways (360 dp tall), then the line shows with the bars and its button can be reached with one tap after a tap on the page; nothing covers the page pill." Under 480 dp tall the bars are off while reading
     * (06): the line is not shown then; a tap on the page brings the bars and the line. The line is clear of the status bar and of the pill, and a real touch on its button opens the sheet.
     */
    @Test fun sidewaysAtThreeHundredSixtyDpTallTheLineShowsWithTheBarsAndItsButtonIsReachedAfterATapOnThePage() {
        DeviceKind.assumeEmulator("holds the screen's rotation")
        RealTouch.withSystemBars(threeButton = false, landscape = true) {
            arrival(plain, uniqueName("pdf")) { scenario, _, _ ->
                RealTouch.awaitOrientation(scenario) // the display turns before the Activity is launched, and an Activity launched right after can still be upright
                var heightDp = 0
                scenario.onActivity { heightDp = it.resources.configuration.screenHeightDp }
                org.junit.Assume.assumeTrue("this test is for a window under 480 dp tall (this one is $heightDp dp)", heightDp in 1..479)
                compose.waitForIdle()
                assertFalse("under 480 dp tall the bars are off while reading, and the line with them", present(KeepLineTags.LINE))
                // one real tap on the page (the middle of the window) brings the bars, and the line with them
                var tapX = 0
                var tapY = 0
                scenario.onActivity { tapX = it.window.decorView.width / 2; tapY = it.window.decorView.height / 2 }
                RealTouch.shell("input tap $tapX $tapY")
                waitFor("the line, with the bars") { present(KeepLineTags.LINE) }
                compose.waitForIdle()
                screenshot("keep-line-sideways-360")
                val line = node(KeepLineTags.LINE)
                var statusBarEnd = 0
                scenario.onActivity { statusBarEnd = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0 }
                assertTrue("the line starts at ${line.positionOnScreen.y}, under the status bar that ends at $statusBarEnd", line.positionOnScreen.y >= statusBarEnd)
                val pill = node(NavigationTags.PILL)
                val lineBottom = line.positionOnScreen.y + line.size.height
                assertTrue("the line ($lineBottom) does not cover the page pill (${pill.positionOnScreen.y})", lineBottom <= pill.positionOnScreen.y)
                val button = node(KeepLineTags.SAVE)
                assertTrue("the button is inside the line", button.positionOnScreen.x >= line.positionOnScreen.x && button.positionOnScreen.x + button.size.width <= line.positionOnScreen.x + line.size.width + 1)
                RealTouch.tap(button)
                waitFor("the sheet") { present(SaveCopyTags.SHEET) }
                compose.waitForIdle()
                screenshot("save-copy-sheet-sideways-360")
                RealTouch.tap(node(SaveCopyTags.CANCEL))
                waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
            }
        }
    }

    /** Annotate mode in a window under 480 dp tall has no top bar (06 rule 6), and so no keep line (the lead's decision): the line is there while reading with the bars, and gone in annotate mode. */
    @Test fun sidewaysInAnnotateModeThereIsNoKeepLine() {
        DeviceKind.assumeEmulator("holds the screen's rotation")
        RealTouch.withSystemBars(threeButton = false, landscape = true) {
            arrival(plain, uniqueName("pdf")) { scenario, session, _ ->
                RealTouch.awaitOrientation(scenario)
                var heightDp = 0
                scenario.onActivity { heightDp = it.resources.configuration.screenHeightDp }
                org.junit.Assume.assumeTrue("this test is for a window under 480 dp tall (this one is $heightDp dp)", heightDp in 1..479)
                RealTouch.showBarsWhenTheWindowIsShort(compose)
                waitFor("the line, while reading with the bars") { present(KeepLineTags.LINE) }
                compose.enterAnnotateModeThroughTheMenu()
                waitFor("annotate mode") { var active = false; instrumentation.runOnMainSync { active = app().annotateOf(MAIN_WINDOW, session).active.value }; active }
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(1_000)
                compose.waitForIdle()
                screenshot("annotate-sideways-360-no-keep-line")
                assertFalse("no keep line in annotate mode in a short window", present(KeepLineTags.LINE))
            }
        }
    }

    /** At 200 % font size on a 360 dp phone: the line's words wrap and nothing is cut, its button and its close stay 48 dp targets inside the line, and the sheet fits (its Save and Cancel reachable). */
    @Test fun atTwoHundredPercentTextTheLineAndTheSheetFitAndKeepTheirTargets() {
        DeviceKind.assumeEmulator("sets the phone's font size to 200 % (put back only in a finally)")
        val before = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            arrival(plain, uniqueName("pdf")) { scenario, _, _ ->
                awaitFontScale(scenario, 2f)
                waitFor("the line") { present(KeepLineTags.LINE) }
                compose.waitForIdle()
                screenshot("keep-line-200-percent")
                val line = node(KeepLineTags.LINE)
                val width = context.resources.displayMetrics.widthPixels
                assertTrue("the line is inside the window", line.positionOnScreen.x >= 0f && line.positionOnScreen.x + line.size.width <= width + 1)
                val small = 48f * context.resources.displayMetrics.density - 1f
                for (tag in listOf(KeepLineTags.SAVE, KeepLineTags.CLOSE)) {
                    val n = node(tag)
                    assertTrue("$tag is a 48 dp target (${n.size})", n.size.height >= small && n.size.width >= small)
                    assertTrue("$tag is inside the line", n.positionOnScreen.x >= line.positionOnScreen.x - 1 && n.positionOnScreen.x + n.size.width <= line.positionOnScreen.x + line.size.width + 1)
                }
                // on a narrow phone one row cannot hold the words, the button and the close at this size: two rows, the button and the close under the words
                val widthDp = (width / context.resources.displayMetrics.density).toInt()
                if (widthDp <= 360) {
                    assertTrue("two rows: the button (${node(KeepLineTags.SAVE).positionOnScreen.y}) is under the words (${bottomOf(KeepLineTags.TEXT)})", node(KeepLineTags.SAVE).positionOnScreen.y >= bottomOf(KeepLineTags.TEXT) - 1)
                }
                val height = line.size.height
                compose.mainClock.advanceTimeBy(2_000)
                compose.waitForIdle()
                assertEquals("the line's height does not change while it shows", height, node(KeepLineTags.LINE).size.height)
                // the text is whole: its layout has no ellipsis and does not overflow
                val layout = textLayoutOf(KeepLineTags.TEXT)
                assertFalse("the words are not cut (${layout.layoutInput.text.text})", (0 until layout.lineCount).any { layout.isLineEllipsized(it) } || layout.didOverflowHeight)
                RealTouch.tap(node(KeepLineTags.SAVE))
                waitFor("the sheet") { present(SaveCopyTags.SHEET) }
                compose.waitForIdle()
                screenshot("save-copy-sheet-200-percent")
                // the sheet scrolls: its Save is reachable at this size
                compose.onNodeWithTag(SaveCopyTags.SAVE).performScrollTo()
                val save = node(SaveCopyTags.SAVE)
                assertTrue("Save is a 48 dp target (${save.size})", save.size.height >= small)
                RealTouch.tap(node(SaveCopyTags.CANCEL))
                waitFor("the sheet to go") { !present(SaveCopyTags.SHEET) }
            }
        } finally {
            if (before == "null" || before.isEmpty()) RealTouch.shell("settings delete system font_scale") else RealTouch.shell("settings put system font_scale $before")
        }
    }

    /** The manifest: no new permission (OD-33). The app asks for nothing a copy to Downloads would need, and not the internet. */
    @Test fun theMergedManifestHasNoNewPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        val asked = (info.requestedPermissions ?: emptyArray()).toList()
        val forbidden = listOf("android.permission.WRITE_EXTERNAL_STORAGE", "android.permission.READ_EXTERNAL_STORAGE", "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.INTERNET", "android.permission.READ_MEDIA_IMAGES")
        assertTrue("the app asks for none of $forbidden (it asks for $asked)", asked.none { it in forbidden })
    }
}
