// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentFormat
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.TextSize
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.store.RecentPrefs
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * WO-28 phase B (F-98), the screens, with the real engine, the app's own open path and **real touch** for what a finger does: a file that is not a PDF is read only for good (the sign at once, no Save; Save a copy keeps the file's bytes, cycle keep-a-copy),
 * the Document menu shows only the rows that apply and a flowing file's Text size row, the text size lays the document out again and is kept, the Office notice comes once for each file, and a window that changes size lays a
 * flowing document out again with the reader's place and each jump-back step kept. What the provider tells the app about the file is replaced (`FoldmarkApp.typeLookup` and `nameLookup`). Sample text is place names.
 */
@RunWith(AndroidJUnit4::class)
class OtherTypesScreensInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private val folder get() = File(context.cacheDir, "other-screens")

    @Before fun setUp() {
        resetApp(compose)
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @After fun tearDown() {
        try {
            if (DeviceKind.mayChange) {
                shell("wm size reset")
                shell("wm density reset")
            }
        } finally {
            resetApp(compose)
            folder.deleteRecursively()
        }
    }

    private fun shell(command: String) = RealTouch.shell(command)

    private fun waitFor(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun textOf(tag: String): String = node(tag).config[SemanticsProperties.Text].joinToString { it.text }

    private var lastAddress: String? = null

    private var lastProvider: DeviceProvider? = null

    private fun sample(asset: String): ByteArray = Fixtures.copyOtherTo(context, asset, folder, asName = "blob").readBytes()

    /** Opens [bytes] in the app's Activity as a provider that said [mime] and [name] would give it, and runs [block] with the open document. */
    private fun withFile(bytes: ByteArray, mime: String?, name: String?, block: (ActivityScenario<MainActivity>, DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes, displayName = name) // the provider gives the file the name the test chose
        lastAddress = provider.address
        lastProvider = provider
        app().typeLookup = { mime }
        app().nameLookup = { name ?: "" }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            block(scenario, session)
        }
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

    // ---------------------------------------------------------------- the read-only screens (steps 3 and 8)

    /** An EPUB: the lasting Read-only sign from the start (there is no note to close), no note about unsaved changes, no Save (Save a copy is in the Document menu: it keeps the file itself). */
    @Test fun anEpubShowsTheReadOnlySignAtOnceAndNoSaveControls() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, session ->
            assertEquals(DocumentFormat.Epub, session.format.value)
            assertEquals(ReadOnlyReason.Format, session.readOnlyReason.value)
            waitFor("the Read-only sign, at once") { present(NavigationTags.READ_ONLY_SIGN) }
            assertEquals("Read-only", textOf(NavigationTags.READ_ONLY_SIGN))
            assertFalse("no note about unsaved changes for another file type", present(ViewerTags.READ_ONLY))
            assertFalse("no Save", present(RecoveryTags.SAVE_BUTTON))
            assertFalse("no save status line", present(RecoveryTags.STATUS))
        }
    }

    /** What is under the app's own folder (the working copies, the journals, the registry): path to a hash of the bytes. */
    private fun appFiles(): Map<String, String> {
        val root = app().appRoot
        val sha = MessageDigest.getInstance("SHA-256")
        return root.walkTopDown().filter { it.isFile }.associate { f -> f.relativeTo(root).path to sha.digest(f.readBytes()).joinToString("") { "%02x".format(it) } }
    }

    private fun pressCtrlD() {
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.D) } }
    }

    /**
     * F-21 on the fixed-page files that are never written (an XPS file, a comic CBZ): the row is there, a real touch bookmarks the page, **the file is byte for byte as it was** and so is everything the app keeps of
     * it, and nothing offers to save. (The spec review's MINOR-10: the read-only proof is on these, not on an e-book, which has no bookmarks in 0.9.3.)
     */
    @Test fun aFixedPageFileHasBookmarksAndIsNeverWrittenByThem() {
        for ((asset, mime, name) in listOf(
            Triple("sample.xps", "application/vnd.ms-xpsdocument", "Sabac.xps"),
            Triple("sample.cbz", "application/vnd.comicbook+zip", "Zabalj.cbz"),
        )) {
            val bytes = sample(asset)
            withFile(bytes, mime, name) { _, session ->
                assertEquals("$name is read-only", ReadOnlyReason.Format, session.readOnlyReason.value)
                compose.waitForIdle()
                Thread.sleep(1_500)
                val before = appFiles()
                openMenu()
                runCatching { compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Bookmark), useUnmergedTree = true).performScrollTo() }
                waitFor("$name: the Bookmark this page row") { present(MenuTags.row(DocumentMenuRowId.Bookmark)) }
                RealTouch.tap(node(MenuTags.row(DocumentMenuRowId.Bookmark)))
                // the page shown is the one bookmarked (a comic can open on its second page: the pill says which)
                waitFor("$name: one bookmark") { app().bookmarks.list(session.id).bookmarks.size == 1 }
                val page = app().bookmarks.list(session.id).bookmarks.single().page
                assertTrue("$name: the bookmark is of the page the pill shows (${node(NavigationTags.PILL).config[SemanticsProperties.ContentDescription].joinToString()})", node(NavigationTags.PILL).config[SemanticsProperties.ContentDescription].joinToString().startsWith("Page ${page + 1} "))
                pressCtrlD() // the page has one now: Ctrl+D removes it
                waitFor("$name: the bookmark to be gone by Ctrl+D") { app().bookmarks.list(session.id).bookmarks.isEmpty() }
                pressCtrlD()
                waitFor("$name: the bookmark to be back by Ctrl+D") { app().bookmarks.list(session.id).bookmarks.map { it.page } == listOf(page) }
                compose.waitForIdle()
                Thread.sleep(1_000)
                assertArrayEquals("$name is byte for byte as it was", bytes, lastProvider!!.bytes())
                assertEquals("$name: what the app keeps of the file is as it was", before, appFiles())
                assertFalse("$name: no Save", present(RecoveryTags.SAVE_BUTTON))
                assertFalse("$name: no save status line", present(RecoveryTags.STATUS))
            }
            resetApp(compose)
        }
    }

    /**
     * F-21 cut 2: every flowing file has no bookmarks in 0.9.3, not only an e-book (11 of the 16 formats): text, Markdown, web, Word, Excel, PowerPoint, Hancom, FB2 and MOBI show no
     * "Bookmark this page" row, and Ctrl+D adds nothing.
     */
    @Test fun noFlowingFileOfAnyKindHasTheBookmarkRowOrCtrlD() {
        for ((asset, mime) in listOf(
            "sample.fb2" to "application/x-fictionbook",
            "sample.mobi" to "application/x-mobipocket-ebook",
            "sample.txt" to "text/plain",
            "sample.md" to "text/markdown",
            "sample.html" to "text/html",
            "sample.docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "sample.xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "sample.pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "sample.hwpx" to "application/vnd.hancom.hwpx",
        )) {
            withFile(sample(asset), mime, "Cacak-$asset") { _, session ->
                pressCtrlD()
                compose.waitForIdle()
                Thread.sleep(500)
                assertTrue("$asset: Ctrl+D adds no bookmark", app().bookmarks.list(session.id).bookmarks.isEmpty())
                openMenu()
                assertTrue("$asset: the menu is the ordinary one (Share)", present(MenuTags.row(DocumentMenuRowId.Share)))
                assertFalse("$asset: no Bookmark this page", present(MenuTags.row(DocumentMenuRowId.Bookmark)))
            }
            resetApp(compose)
        }
    }

    /** The Document menu of a flowing file: Zoom and Text size, Save a copy (it keeps the file's bytes: F-71, F-98, cycle keep-a-copy), Share, Settings, Help. A picture (fixed): Zoom but no Text size. */
    @Test fun theDocumentMenuShowsOnlyTheRowsThatApplyAndTextSizeOnlyForAFlowingFile() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            openMenu()
            assertTrue("Zoom", present(MenuTags.ZOOM_OUT))
            assertTrue("Text size, A-", present(MenuTags.TEXT_SMALLER))
            assertTrue("Text size, A+", present(MenuTags.TEXT_LARGER))
            assertEquals("Text size 100%", textOf(MenuTags.TEXT_ANNOUNCEMENT))
            assertTrue("Share", present(MenuTags.row(DocumentMenuRowId.Share)))
            assertTrue("Settings", present(MenuTags.row(DocumentMenuRowId.Settings)))
            assertTrue("Help", present(MenuTags.row(DocumentMenuRowId.Help)))
            assertTrue("Save a copy keeps the file itself (cycle keep-a-copy)", present(MenuTags.row(DocumentMenuRowId.SaveACopy)))
            assertFalse("no Discard changes", present(MenuTags.row(DocumentMenuRowId.DiscardChanges)))
            assertFalse("no Bookmark this page for an e-book yet (F-21, 0.9.3)", present(MenuTags.row(DocumentMenuRowId.Bookmark)))
            // and no Bookmarks tab: the panel stays as it is, and the button keeps its old name
            RealTouch.back() // closes the menu
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            RealTouch.tap(node(com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags.BUTTON))
            waitFor("the panel") { present(com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags.SHEET) || present(com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags.PANEL) }
            assertEquals("Contents", node(com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags.BUTTON).config[SemanticsProperties.ContentDescription].single())
            assertFalse("no Bookmarks tab for an e-book", present(com.tworabbitssoftware.foldmark.feature.viewer.BookmarkTags.TAB_BOOKMARKS))
            assertFalse("no Contents tab either: the panel is as it was", present(com.tworabbitssoftware.foldmark.feature.viewer.BookmarkTags.TAB_CONTENTS))
        }
        withFile(sample("sample.png"), "image/png", "Cuprija.png") { _, session ->
            assertEquals(DocumentFormat.Image, session.format.value)
            waitFor("the Read-only sign") { present(NavigationTags.READ_ONLY_SIGN) }
            openMenu()
            assertTrue("a picture has Zoom", present(MenuTags.ZOOM_OUT))
            assertFalse("and no Text size", present(MenuTags.TEXT_SMALLER))
            assertTrue("Save a copy keeps the picture itself (cycle keep-a-copy)", present(MenuTags.row(DocumentMenuRowId.SaveACopy)))
            assertTrue("a picture has Bookmark this page (F-21)", present(MenuTags.row(DocumentMenuRowId.Bookmark)))
        }
    }

    /** Share sends the file itself, as it is (the very bytes). Its name keeps the extension of another format: `ShareFolderTest`; the fake provider here names every file "….pdf", so the name is not checked on the phone. */
    @Test fun shareSendsTheFileItself() {
        val epub = sample("sample.epub")
        val shared = sharedBy(epub, "application/epub+zip", "Cacak Cuprija.epub")
        assertTrue("the very bytes of the file", shared.bytes.contentEquals(epub))
        assertTrue("the sheet got a name: ${shared.names}", shared.names.isNotBlank())
        assertEquals("an EPUB is sent as an EPUB", "application/epub+zip", shared.type)
        assertEquals("the copy keeps the file's own name", "Cacak Cuprija.epub", shared.copyName)
    }

    /** **Share's type is what the file was opened as** (MIN-1, cycle 65): an EPUB whose name has no ending and whose provider gave no type is an EPUB (found by its content), and is sent as one, never as a PDF. */
    @Test fun anEpubWithNoEndingInItsNameIsSharedAsAnEpub() {
        val shared = sharedBy(sample("sample.epub"), null, "Cacak Cuprija")
        assertEquals("application/epub+zip", shared.type)
        assertEquals("a name with no ending gets its own, never .pdf", "Cacak Cuprija.epub", shared.copyName)
    }

    /** A file named `.pdf` that is an EPUB is sent as an EPUB: the name does not decide (cycle 65). */
    @Test fun anEpubCalledPdfIsSharedAsAnEpub() {
        val shared = sharedBy(sample("sample.epub"), "application/octet-stream", "Cacak.pdf")
        assertEquals("application/epub+zip", shared.type)
        assertEquals("a name that says pdf on a file that is not one is shared with the file's own ending (lead decision, 2026-11-28)", "Cacak.epub", shared.copyName)
    }

    /** A picture with no ending in its name is sent as the picture type its bytes say (cycle 65 round 2), not as a PDF. */
    @Test fun aPictureWithNoEndingInItsNameIsSharedAsItsOwnType() {
        val shared = sharedBy(sample("sample.png"), null, "Sabac")
        assertEquals("image/png", shared.type)
    }

    /** **A JPEG with no ending in its name is sent as `image/jpeg`** (cycle 65 round 2): MuPDF's own name for every picture is "image", so the first bytes of the file tell which of the eleven types it is. */
    @Test fun aJpegWithNoEndingInItsNameIsSharedAsAJpeg() {
        val bitmap = android.graphics.Bitmap.createBitmap(40, 40, android.graphics.Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.rgb(200, 120, 40)) }
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        val noEnding = sharedBy(jpeg, null, "Cuprija")
        assertEquals("image/jpeg", noEnding.type)
        assertEquals("and its name gets the picture's own ending, never .pdf", "Cuprija.jpg", noEnding.copyName)
        assertEquals("a wrong hint does not decide: the bytes are a JPEG", "image/jpeg", sharedBy(jpeg, "image/png", "Cuprija.png").type)
    }

    /** **An Office file is sent as `application/octet-stream`, never as a PDF and never as a guessed Word type** (cycle 65 round 3): a Word file whose provider calls it `text/html`, named without an ending, is the general Office format, and the provider's type is a wrong one. */
    @Test fun aWordFileCalledTextHtmlWithNoEndingIsSharedAsOctetStream() {
        val shared = sharedBy(sample("sample.docx"), "text/html", "Zabalj")
        assertEquals("application/octet-stream", shared.type)
        assertEquals("no ending is known, so none is given, and never .pdf", "Zabalj", shared.copyName)
        val noType = sharedBy(sample("sample.xlsx"), null, "Ljig")
        assertEquals("application/octet-stream", noType.type)
    }

    private class Shared(val bytes: ByteArray, val names: String, val type: String) {
        /** The name of the temporary copy the share sheet is given (the fake provider names every file "normal~<id>.pdf": the copy's ending is what is checked). */
        val copyName: String get() = names.substringBefore('|')
    }

    /** Opens [bytes] as a provider with [mime] and [name], taps Share in the menu with real touch, and returns what the share sheet would have been given. */
    private fun sharedBy(bytes: ByteArray, mime: String?, name: String?): Shared {
        val shared = mutableListOf<Shared>()
        withFile(bytes, mime, name) { _, _ ->
            val before = app().share.launcher
            app().share.launcher = { file, fileName, type -> shared += Shared(file.readBytes(), file.name + "|" + fileName, type) }
            try {
                openMenu()
                RealTouch.tap(node(MenuTags.row(DocumentMenuRowId.Share)))
                waitFor("the share sheet would open") { shared.isNotEmpty() }
            } finally {
                app().share.launcher = before
            }
        }
        return shared.single()
    }

    /**
     * WO-18's states for the Annotate button are builder-1's (hidden for another file type, cycle 64); WO-28 only checks the screen: **no annotate control on a file that is not a PDF**. It passes with WO-18's fixed head.
     */
    @Test fun anotherFileTypeShowsNoAnnotateControl() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            compose.openTheDocumentMenu()
            assertFalse("no Annotate row in the Document menu", present(ANNOTATE_ROW))
        }
    }

    // ---------------------------------------------------------------- the text size (step 4)

    private fun prefsFile() = File(context.noBackupFilesDir, "home/prefs.kv")

    /** Text size A+ and A-, with real touch: the menu stays open and says the new size, the document is laid out again, and the size is kept after the screen is rebuilt and in the settings file. */
    @Test fun theTextSizeRowChangesTheSizeLaysTheDocumentOutAgainAndIsKept() {
        val epub = longEpubFile(File(folder, "long.epub"), paragraphs = 900)
        withFile(epub.readBytes(), "application/epub+zip", "Cacak.epub") { scenario, session ->
            val em100 = TextSize.emPt(100, context.resources.configuration.fontScale)
            // the document is first laid out at the default and then for this window: the window's layout is the one to start from
            val first = System.currentTimeMillis() + 20_000
            while (session.currentLayout.value == com.tworabbitssoftware.foldmark.core.model.LayoutSpec.DEFAULT && System.currentTimeMillis() < first) {
                runCatching { compose.mainClock.advanceTimeByFrame() }
                Thread.sleep(100)
            }
            waitFor("the layout for this window at 100%", 40_000) { session.currentLayout.value?.let { kotlin.math.abs(it.emPt - em100) < 0.01f } == true }
            Thread.sleep(2_000)
            compose.waitForIdle()
            val before = session.currentLayout.value!!
            val pagesBefore = (session.state.value as SessionState.Open).pageCount
            openMenu()
            RealTouch.tap(node(MenuTags.TEXT_LARGER))
            waitFor("the announcement") { textOf(MenuTags.TEXT_ANNOUNCEMENT) == "Text size 115%" }
            assertTrue("the menu stays open", present(MenuTags.MENU))
            waitFor("the document laid out again at the larger text") { session.currentLayout.value?.let { it.emPt > before.emPt * 1.1f } == true }
            val larger = session.currentLayout.value!!
            assertEquals("the em follows the step: 115% of what 100% was", before.emPt * 1.15f, larger.emPt, 0.05f)
            waitFor("more pages for larger text") { (session.state.value as? SessionState.Open)?.let { it.pageCount > pagesBefore } == true }
            RealTouch.tap(node(MenuTags.TEXT_SMALLER))
            RealTouch.tap(node(MenuTags.TEXT_SMALLER))
            waitFor("90%") { textOf(MenuTags.TEXT_ANNOUNCEMENT) == "Text size 90%" }
            waitFor("kept in the settings file") { RecentPrefs(prefsFile()).textSizePercent == 90 }
            waitFor("the document laid out again at 90%") { session.currentLayout.value?.let { kotlin.math.abs(it.emPt - before.emPt * 0.9f) < 0.05f } == true }
            // the screen is rebuilt (a fold, a rotation): the setting is still there
            scenario.recreate()
            waitFor("the first page again") { present(ViewerTags.page(0)) }
            compose.waitForIdle()
            openMenu()
            assertEquals("Text size 90%", textOf(MenuTags.TEXT_ANNOUNCEMENT))
            assertEquals(90, TextSize.valid(RecentPrefs(prefsFile()).textSizePercent))
        }
    }

    /**
     * **A link keeps its destination and finds it again after a re-layout** (F-98, cycle 66): the link on the first page of an EPUB's chapter 1 to a heading of chapter 3 reports where it goes as the file wrote it, and that
     * destination is on another page in the new layout (larger text: more pages): the engine finds it again, which is what a link followed during a re-layout goes to.
     */
    @Test fun aLinkKeepsItsDestinationAndFindsItAgainInTheNewLayout() {
        val epub = longEpubFile(File(folder, "linked.epub"), paragraphs = 900, withLink = true)
        withFile(epub.readBytes(), "application/epub+zip", "Cacak.epub") { _, session ->
            waitFor("the first layout") { session.currentLayout.value != null }
            val link = compose.blockingWithClock { session.links(0) }.map { it.target }.filterIsInstance<com.tworabbitssoftware.foldmark.engine.api.LinkTarget.InDocument>().firstOrNull()
            assertTrue("the first page has the link", link != null)
            val destination = checkNotNull(link?.destination) { "the link kept no destination" }
            assertTrue("it is the heading's own address: $destination", destination.contains("target"))
            val here = compose.blockingWithClock { session.resolveLink(destination) }
            assertEquals("the destination is found again where the link said it was", link!!.page, here)
            val layout = checkNotNull(session.currentLayout.value)
            compose.blockingWithClock { session.layOut(layout.copy(emPt = layout.emPt * 1.6f)) }
            val there = compose.blockingWithClock { session.resolveLink(destination) }
            assertTrue("found again in the new layout: $there", there != null)
            assertTrue("larger text puts the heading further on: $here -> $there", there!! > here!!)
            assertEquals("an address outside the document is not found", null, compose.blockingWithClock { session.resolveLink("https://example.org/") })
        }
    }

    private fun unavailable(tag: String): Boolean = SemanticsProperties.Disabled in node(tag).config

    private fun reasonOf(tag: String): String? = node(tag).config.let { c -> if (SemanticsProperties.StateDescription in c) c[SemanticsProperties.StateDescription] else null }

    /**
     * **The ends of the range** (MIN-2, cycle 65): at 80% A− is unavailable and says "Smallest text size", at 200% A+ is unavailable and says "Largest text size". The other button, and A− and A+ between the ends, stay available
     * and say nothing about it. A tap on an unavailable button changes nothing.
     */
    @Test fun theTextSizeButtonsAreUnavailableAtTheEndsOfTheRange() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            openMenu()
            assertFalse("A− is available at 100%", unavailable(MenuTags.TEXT_SMALLER))
            assertFalse("A+ is available at 100%", unavailable(MenuTags.TEXT_LARGER))
            assertEquals(null, reasonOf(MenuTags.TEXT_SMALLER))
            for (step in listOf(90, 80)) {
                RealTouch.tap(node(MenuTags.TEXT_SMALLER))
                waitFor("Text size $step%") { textOf(MenuTags.TEXT_ANNOUNCEMENT) == "Text size $step%" }
            }
            waitFor("A− unavailable at 80%") { unavailable(MenuTags.TEXT_SMALLER) }
            assertEquals("Smallest text size", reasonOf(MenuTags.TEXT_SMALLER))
            compose.checkAccessibility() // the unavailable button passes the accessibility checks
            assertFalse("A+ is still available at 80%", unavailable(MenuTags.TEXT_LARGER))
            RealTouch.tap(node(MenuTags.TEXT_SMALLER))
            compose.waitForIdle()
            assertEquals("a tap on the unavailable button changes nothing", "Text size 80%", textOf(MenuTags.TEXT_ANNOUNCEMENT))
            for (step in listOf(90, 100, 115, 130, 150, 175, 200)) {
                RealTouch.tap(node(MenuTags.TEXT_LARGER))
                waitFor("Text size $step%") { textOf(MenuTags.TEXT_ANNOUNCEMENT) == "Text size $step%" }
            }
            waitFor("A+ unavailable at 200%") { unavailable(MenuTags.TEXT_LARGER) }
            assertEquals("Largest text size", reasonOf(MenuTags.TEXT_LARGER))
            compose.checkAccessibility()
            assertFalse("A− is available at 200%", unavailable(MenuTags.TEXT_SMALLER))
            assertEquals(null, reasonOf(MenuTags.TEXT_SMALLER))
            RealTouch.tap(node(MenuTags.TEXT_LARGER))
            compose.waitForIdle()
            assertEquals("Text size 200%", textOf(MenuTags.TEXT_ANNOUNCEMENT))
        }
    }

    /** **Zoom's − and + have the same ends** (cycle 65): + is unavailable at the largest zoom ("Largest zoom"), − at the smallest ("Smallest zoom"), in the same way as A− and A+. */
    @Test fun theZoomButtonsAreUnavailableAtTheEndsOfTheRange() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            openMenu()
            assertFalse("+ is available at the start", unavailable(MenuTags.ZOOM_IN))
            assertEquals(null, reasonOf(MenuTags.ZOOM_IN))
            var last = textOf(MenuTags.ZOOM_ANNOUNCEMENT)
            var taps = 0
            while (!unavailable(MenuTags.ZOOM_IN) && taps < 20) {
                RealTouch.tap(node(MenuTags.ZOOM_IN))
                taps++
                val now = last
                waitFor("the zoom to change from $now") { unavailable(MenuTags.ZOOM_IN) || textOf(MenuTags.ZOOM_ANNOUNCEMENT) != now }
                last = textOf(MenuTags.ZOOM_ANNOUNCEMENT)
            }
            assertTrue("the end was reached in under 20 taps", unavailable(MenuTags.ZOOM_IN))
            assertEquals("Largest zoom", reasonOf(MenuTags.ZOOM_IN))
            assertEquals("the largest zoom is 800%: $last", "800% of fit width", last)
            assertFalse("− is available at the largest zoom", unavailable(MenuTags.ZOOM_OUT))
            taps = 0
            while (!unavailable(MenuTags.ZOOM_OUT) && taps < 20) {
                RealTouch.tap(node(MenuTags.ZOOM_OUT))
                taps++
                val now = last
                waitFor("the zoom to change from $now") { unavailable(MenuTags.ZOOM_OUT) || textOf(MenuTags.ZOOM_ANNOUNCEMENT) != now }
                last = textOf(MenuTags.ZOOM_ANNOUNCEMENT)
            }
            assertTrue("the other end was reached in under 20 taps", unavailable(MenuTags.ZOOM_OUT))
            assertEquals("Smallest zoom", reasonOf(MenuTags.ZOOM_OUT))
            assertFalse("+ is available again", unavailable(MenuTags.ZOOM_IN))
            assertEquals(null, reasonOf(MenuTags.ZOOM_IN))
        }
    }

    // ---------------------------------------------------------------- the Office notice (step 6)

    /** The first time each Office file opens, the approximate-layout notice stands above the pages until OK; it does not come back for that file (not after a rebuild, not at the next open); another Office file has its own. */
    @Test fun theOfficeNoticeComesOnceForEachFile() {
        val docx = sample("sample.docx")
        withFile(docx, "application/octet-stream", "Zabalj") { scenario, session ->
            assertEquals("no extension and a generic type: the general Office", DocumentFormat.Office, session.format.value)
            waitFor("the Office notice") { present(OpeningTags.OFFICE_NOTICE) }
            assertEquals("The layout is approximate: fonts and page breaks may differ from the original.", textOf(OpeningTags.OFFICE_TEXT))
            scenario.recreate() // a rebuilt screen still shows it until it is closed
            waitFor("the notice after a rebuild") { present(OpeningTags.OFFICE_NOTICE) }
            RealTouch.tap(node(OpeningTags.OFFICE_OK))
            waitFor("the notice to go") { !present(OpeningTags.OFFICE_NOTICE) }
            scenario.recreate()
            waitFor("the page again") { present(ViewerTags.page(0)) }
            compose.waitForIdle()
            Thread.sleep(800)
            assertFalse("not again after OK and a rebuild", present(OpeningTags.OFFICE_NOTICE))
            // the same file opened again (a new session): not again
            val address = lastAddress
            compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
            waitFor("home") { app().sessions.peek(MAIN_WINDOW) == null }
            app().openDocument(MAIN_WINDOW, Uri.parse(checkNotNull(address) { "no address kept" }))
            waitFor("the file open again") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            waitFor("the page") { present(ViewerTags.page(0)) }
            Thread.sleep(800)
            assertFalse("not at the next open of the same file", present(OpeningTags.OFFICE_NOTICE))
            // "Reset all settings" (cycle 65): the notice comes again for a file seen before
            app().settings.resetAll()
            compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
            waitFor("home again") { app().sessions.peek(MAIN_WINDOW) == null }
            app().openDocument(MAIN_WINDOW, Uri.parse(checkNotNull(address) { "no address kept" }))
            waitFor("the notice again after Reset all settings") { present(OpeningTags.OFFICE_NOTICE) }
        }
        // a different Office file has its own notice
        withFile(sample("sample.xlsx"), "application/octet-stream", "Ljig") { _, session ->
            assertTrue(session.format.value.isOffice)
            waitFor("the notice of the other file") { present(OpeningTags.OFFICE_NOTICE) }
        }
    }

    /** A file that is not Office never shows the notice. */
    @Test fun anEpubShowsNoOfficeNotice() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            Thread.sleep(1_000)
            assertFalse(present(OpeningTags.OFFICE_NOTICE))
        }
    }

    // ---------------------------------------------------------------- the window changes (step 5)

    private fun words(session: DocumentSession, page: Int): List<String> = compose.blockingWithClock {
        session.pageText(page).blocks.flatMap { b -> b.lines.flatMap { l -> l.words.map { w -> w.text } } }
    }

    /**
     * A window that changes size (here the display's width, as a fold does): once it has settled the document is laid out again at the new page size, **the reader's place is kept** (the page that holds the text that was at
     * the top) **and so is each jump-back step** (the page that holds the text its page started with). Every word of the sample is unique ("w0001"...), so a page is named by its first word.
     */
    @Test fun aWindowThatChangesSizeLaysAFlowingDocumentOutAgainAndKeepsThePlaceAndTheJumpBackSteps() {
        DeviceKind.assumeEmulator("sets the display's size with wm size")
        val epub = longEpubFile(File(folder, "long.epub"), paragraphs = 900)
        withFile(epub.readBytes(), "application/epub+zip", "Cacak.epub") { _, session ->
            // the document is first laid out for this window (the default layout becomes the window's): wait until that is done, so the page numbers below are the ones that stay
            val deadline = System.currentTimeMillis() + 20_000
            while (session.currentLayout.value == com.tworabbitssoftware.foldmark.core.model.LayoutSpec.DEFAULT && System.currentTimeMillis() < deadline) {
                runCatching { compose.mainClock.advanceTimeByFrame() }
                Thread.sleep(100)
            }
            Thread.sleep(2_000)
            compose.waitForIdle()
            val state = app().viewerStates.peek(MAIN_WINDOW)!!
            // two jumps: from page 1 to page 5, then to page 12: the history holds the steps 0 and 4 and the target 11 (each jump is waited for: the next one starts from where the reader is)
            compose.blockingWithClock { state.centerOn(session, 4, 10f, 10f, 20f, 20f) }
            waitFor("the reader on page 5") { session.place.value.page == 4 }
            compose.blockingWithClock { state.centerOn(session, 11, 10f, 10f, 20f, 20f) }
            waitFor("the reader on page 12") { session.place.value.page == 11 }
            Thread.sleep(500)
            val layoutBefore = session.currentLayout.value!!
            val stepWord = words(session, 4).first()
            val placeWord = words(session, 11).first()
            val stepsBefore = state.jumps.pages()
            assertEquals("two steps and the target", 3, stepsBefore.size)
            // the display's width shrinks by a fifth, as when a window is made narrower
            val physical = Regex("""Physical size: (\d+)x(\d+)""").find(shell("wm size"))!!.groupValues.drop(1).map { it.toInt() }
            shell("wm size ${physical[0] * 4 / 5}x${physical[1]}")
            waitFor("the document laid out again for the narrower window", 60_000) { session.currentLayout.value?.let { it.widthPt != layoutBefore.widthPt } == true }
            // the reader's place is moved first and the steps are found after it (each by the words of its page: a few seconds on a slow phone)
            waitFor("the jump-back steps put in", 60_000) { state.jumps.pages().let { it.size == stepsBefore.size && it != stepsBefore } }
            Thread.sleep(1_500)
            compose.waitForIdle()
            val reader = session.place.value.page
            val steps = state.jumps.pages()
            val story = "layout $layoutBefore -> ${session.currentLayout.value}; pages ${(session.state.value as SessionState.Open).pageCount}; the steps were $stepsBefore, now $steps; the reader is on $reader; the words: reader page ${words(session, reader).take(3)}, step ${words(session, steps[1]).take(3)}"
            assertTrue("the page the reader is on holds the text that was at the top: $placeWord; $story", placeWord in words(session, reader))
            assertEquals(3, steps.size)
            assertTrue("the first step's page holds the text its page started with ($stepWord); $story", stepWord in words(session, steps[1]))
            assertTrue("the target holds the text of the page it landed on ($placeWord); $story", placeWord in words(session, steps[2]))
            shell("wm size reset")
        }
    }

    // ---------------------------------------------------------------- D-04 names the type (step 7)

    /** Opens [bytes] as [mime] and [name] and waits for D-04 (the file cannot be read); returns its reason text. */
    private fun cannotOpenText(bytes: ByteArray, mime: String?, name: String?, check: () -> Unit = {}): String {
        val provider = DeviceProvider(context, "normal", bytes)
        app().typeLookup = { mime }
        app().nameLookup = { name ?: "" }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("D-04") { present(OpeningTags.CANNOT_OPEN) && present(OpeningTags.CANNOT_OPEN_REASON) }
            compose.waitForIdle()
            check()
            val text = textOf(OpeningTags.CANNOT_OPEN_REASON)
            RealTouch.tap(node(OpeningTags.CANNOT_OPEN_CLOSE))
            waitFor("D-04 to go") { !present(OpeningTags.CANNOT_OPEN) }
            return text
        }
    }

    /**
     * A real picture of [format] cut in the middle of its pixels: MuPDF opens it (the header is there) and cannot load its page (`DamagedPictureInstrumentedTest` shows what it does with every cut). A PNG cut right after its
     * header, before any pixel, is not such a file: MuPDF draws it blank without an error.
     */
    private fun cutPicture(format: android.graphics.Bitmap.CompressFormat): ByteArray {
        val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        for (y in 0 until 64) for (x in 0 until 64) bitmap.setPixel(x, y, android.graphics.Color.rgb(x * 4, y * 4, (x + y) * 2))
        val whole = java.io.ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
        return whole.copyOf(whole.size / 2)
    }

    /** The words of D-04 for a file that cannot be read: the type named when the app was told it, F-05's words when told it is a PDF, the general words when told nothing; each dialog passes the accessibility checks. */
    @Test fun dFourSaysWhatTheAppWasToldAboutAFileThatCannotBeRead() {
        val words = "Čačak Ćuprija Đurđevdan Šabac Žabalj".toByteArray()
        assertEquals("Foldmark can’t open this EPUB file.", cannotOpenText(words, "application/epub+zip", "Cacak.epub") { compose.checkAccessibility() })
        assertEquals("Foldmark can’t open this ODT file.", cannotOpenText(words, "application/octet-stream", "Ljig.odt"))
        // a picture reads "this picture", not "this Image file" (cycle 65), and a damaged one ends in D-04 (cycle 66): MuPDF opens a picture whose header is fine and fails only when the page is drawn, and the session draws
        // the picture once as it opens. The fixtures are real pictures cut after their header (and a text file with a picture's name).
        assertEquals("a PNG cut in its pixels", "Foldmark can’t open this picture.", cannotOpenText(cutPicture(android.graphics.Bitmap.CompressFormat.PNG), "image/png", "Sabac.png"))
        assertEquals("a JPEG cut in its pixels, sent as image/jpeg with no ending", "Foldmark can’t open this picture.", cannotOpenText(cutPicture(android.graphics.Bitmap.CompressFormat.JPEG), "image/jpeg", "Cuprija"))
        assertEquals("a text file with a picture's name", "Foldmark can’t open this picture.", cannotOpenText(words, null, "Cuprija.jpg"))
        assertEquals("F-05 stays: told it is a PDF", "This file is not a PDF. Nothing in it was changed.", cannotOpenText(words, "application/pdf", "Cuprija.pdf"))
        assertEquals("a .pdf name and a generic type", "This file is not a PDF. Nothing in it was changed.", cannotOpenText(words, "application/octet-stream", "Sabac.pdf"))
        assertEquals("neither a name nor a type: the general words", "Foldmark can’t open this file.", cannotOpenText(words, null, null) { compose.checkAccessibility() })
    }

    // ---------------------------------------------------------------- the Accessibility Test Framework on S-02 with an EPUB (and Office)

    /** The checks (touch targets, contrast, labels) on S-02 with an EPUB (the Read-only sign, the page pill), on its Document menu with the Text size row, and on an Office file with its notice. Run again at 200% text and in the dark by `AccessibilityAuditM7bRealScreensTest`. */
    @Test fun theAccessibilityChecksPassOnS02WithAnEpubItsMenuAndTheOfficeNotice() {
        withFile(sample("sample.epub"), "application/epub+zip", "Cacak.epub") { _, _ ->
            waitFor("the Read-only sign") { present(NavigationTags.READ_ONLY_SIGN) }
            compose.checkAccessibility()
            openMenu()
            compose.checkAccessibility()
        }
        withFile(sample("sample.docx"), "application/octet-stream", "Zabalj") { _, _ ->
            waitFor("the Office notice") { present(OpeningTags.OFFICE_NOTICE) }
            compose.checkAccessibility()
        }
    }
}
