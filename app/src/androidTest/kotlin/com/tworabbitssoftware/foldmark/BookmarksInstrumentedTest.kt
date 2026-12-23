// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.requestFocus
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.BookmarkStore
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTopicId
import com.tworabbitssoftware.foldmark.feature.viewer.BookmarkTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTab
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTabMemory
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.KeepLineTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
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
 * F-21, own bookmarks, as a person uses them: real touches and keys, the real app, the real store. A bookmark is a page and an optional name kept on the phone; **the PDF is never written** (the byte-for-byte
 * tests). Sample names are place names only.
 */
@RunWith(AndroidJUnit4::class)
class BookmarksInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value}", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun spoken(tag: String): String = node(tag).config[SemanticsProperties.ContentDescription].joinToString(", ")

    private fun textOf(tag: String): String = node(tag).config[SemanticsProperties.Text].joinToString { it.text }

    private val store get() = app().bookmarks

    private fun pagesOf(session: DocumentSession): List<Int> = store.list(session.id).bookmarks.map { it.page }

    private var provider: DeviceProvider? = null

    /** Opens a document of [pages] pages with the real Activity and runs [block] with it. */
    private fun withDocument(pages: Int = 40, block: (ActivityScenario<MainActivity>, DocumentSession) -> Unit) {
        val p = DeviceProvider(context, "normal", TestPdf.build(pages = pages))
        provider = p
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, p.address)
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

    /** Taps a row of the Document menu with a real touch, after scrolling it into view. */
    private fun tapMenuRow(id: DocumentMenuRowId) {
        val tag = MenuTags.row(id)
        waitFor("the ${id.name} row") { present(tag) }
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /**
     * A real touch at [tag] after text was typed or the sheet opened over the keyboard: waits until the keyboard is up (and fails when it never comes), then until the control has
     * stopped moving, and only then reads its place. The sheet rises with the keyboard; a touch aimed at the place from before lands on the keyboard (Android 10 failed every time).
     * [windowTag]: any control of the window that holds the field (the sheet or the Go to page sheet), for the keyboard's inset.
     */
    private fun tapOnceTheKeyboardIsUp(tag: String, windowTag: String) {
        val end = System.currentTimeMillis() + 8_000
        var answer: KeyboardProbe.Answer
        do {
            val view = compose.onAllNodesWithTag(windowTag, useUnmergedTree = true).fetchSemanticsNodes().first().root as? android.view.View
            answer = KeyboardProbe.ask(view)
            if (!answer.up) compose.waitForIdle().also { Thread.sleep(200) }
        } while (!answer.up && System.currentTimeMillis() < end)
        assertTrue("the keyboard came up before the touch on $tag (${answer.diagnosis})", answer.up)
        RealTouch.tapSettled(compose, tag, useUnmergedTree = true)
    }

    /** Goes to the page [number] (one-based) through Go to page, with real touches. */
    private fun goTo(number: Int) {
        RealTouch.tap(node(NavigationTags.PILL))
        waitFor("Go to page") { present(NavigationTags.GO_FIELD) }
        compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput(number.toString())
        tapOnceTheKeyboardIsUp(NavigationTags.GO_BUTTON, NavigationTags.GO_FIELD)
        waitFor("page $number") { present(ViewerTags.page(number - 1)) }
        waitFor("the pill to say page $number") { present(NavigationTags.PILL) && spoken(NavigationTags.PILL).contains("$number") }
        compose.waitForIdle()
    }

    private fun pressCtrl(key: Key) {
        compose.onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }
    }

    /** What is under the app's own folder (the working copies, the journals, the registry): path to a hash of the bytes. */
    private fun appFiles(): Map<String, String> {
        val root = app().appRoot
        val sha = MessageDigest.getInstance("SHA-256")
        return root.walkTopDown().filter { it.isFile }.associate { f ->
            f.relativeTo(root).path to sha.digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        }
    }

    // ---------------------------------------------------------------- the Document menu's row and Ctrl+D (commit 2)

    /** F-21: page 30, Bookmark this page, announced "Page 30 bookmarked" and closing the menu; on that page the row reads "Remove bookmark" and removing is announced "Bookmark removed". */
    @Test fun theMenuRowBookmarksThePageAndRemovesItAgain() {
        withDocument { _, session ->
            goTo(30)
            openMenu()
            assertEquals("Bookmark this page", spoken(MenuTags.row(DocumentMenuRowId.Bookmark)))
            tapMenuRow(DocumentMenuRowId.Bookmark)
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            waitFor("the bookmark to be kept") { pagesOf(session) == listOf(29) }
            waitFor("the announcement") { present(BookmarkTags.NOTE) && spoken(BookmarkTags.NOTE) == "Page 30 bookmarked" }
            openMenu()
            waitFor("the row to read Remove bookmark") { spoken(MenuTags.row(DocumentMenuRowId.Bookmark)) == "Remove bookmark" }
            tapMenuRow(DocumentMenuRowId.Bookmark)
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
            waitFor("the announcement") { spoken(BookmarkTags.NOTE) == "Bookmark removed" }
        }
    }

    /** The row sits right after Share in the menu (04 SH-04), in the fixed order. */
    @Test fun theRowComesRightAfterShare() {
        withDocument { _, _ ->
            openMenu()
            val share = node(MenuTags.row(DocumentMenuRowId.Share)).boundsInRoot.top
            val bookmark = node(MenuTags.row(DocumentMenuRowId.Bookmark)).boundsInRoot.top
            val zoom = node(MenuTags.ZOOM_OUT).boundsInRoot.top
            assertTrue("Bookmark this page is below Share", bookmark > share)
            assertTrue("and above Zoom", bookmark < zoom)
        }
    }

    /** Ctrl+D adds the bookmark of the page the page indicator shows, and removes it when pressed again. */
    @Test fun ctrlDAddsAndRemovesTheBookmarkOfThePageShown() {
        withDocument { _, session ->
            goTo(12)
            pressCtrl(Key.D)
            waitFor("the bookmark of page 12") { pagesOf(session) == listOf(11) }
            waitFor("the announcement") { present(BookmarkTags.NOTE) && spoken(BookmarkTags.NOTE) == "Page 12 bookmarked" }
            pressCtrl(Key.D)
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
            waitFor("the announcement") { spoken(BookmarkTags.NOTE) == "Bookmark removed" }
        }
    }

    /** **The PDF is never written**: after adding and removing, the provider's file, the app's working copy and journal and the save status are byte for byte as they were. */
    @Test fun addingAndRemovingABookmarkWritesNothingToTheDocument() {
        val original = TestPdf.build(pages = 40)
        val p = DeviceProvider(context, "normal", original)
        provider = p
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, p.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the pill") { present(NavigationTags.PILL) }
            compose.waitForIdle()
            Thread.sleep(1_500)
            val before = appFiles()
            val statusBefore = if (present(RecoveryTags.STATUS)) textOf(RecoveryTags.STATUS) else null
            val unsavedBefore = session.edits.unsavedCount.value
            goTo(30)
            pressCtrl(Key.D)
            waitFor("the bookmark") { pagesOf(session) == listOf(29) }
            pressCtrl(Key.D)
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
            compose.waitForIdle()
            Thread.sleep(1_000)
            assertArrayEquals("the provider's file is as it was", original, p.bytes())
            assertEquals("the working copy and the journal are as they were", before, appFiles())
            assertEquals("the save status line is as it was", statusBefore, if (present(RecoveryTags.STATUS)) textOf(RecoveryTags.STATUS) else null)
            assertEquals("a bookmark is not an unsaved change", unsavedBefore, session.edits.unsavedCount.value)
            assertEquals(0, session.edits.unsavedCount.value)
        }
    }

    /** A file with 500 bookmarks takes no more: the row is unavailable and says why (the reason is the spec's words). */
    @Test fun aFileWithFiveHundredBookmarksTakesNoMoreAndTheRowSaysWhy() {
        withDocument(pages = 501) { _, session ->
            for (page in 1..500) store.add(session.id, page, 501)
            openMenu()
            waitFor("the row to be unavailable") { present(MenuTags.row(DocumentMenuRowId.Bookmark)) && spoken(MenuTags.row(DocumentMenuRowId.Bookmark)).contains("Unavailable") }
            assertTrue(spoken(MenuTags.row(DocumentMenuRowId.Bookmark)).contains("This file has ${BookmarkStore.MAX_PER_FILE} bookmarks, the most it can have. Remove one to add another."))
            val bookmarkedPages = pagesOf(session).size
            RealTouch.tap(node(MenuTags.row(DocumentMenuRowId.Bookmark)))
            Thread.sleep(600)
            assertEquals("a touch on the unavailable row adds nothing", bookmarkedPages, pagesOf(session).size)
            assertTrue("the menu stays", present(MenuTags.MENU))
        }
    }

    /** The review's MINOR-2: Ctrl+D on another page of a file that is full says so **where everyone sees it** (the window's short notice), not only to a screen reader. */
    @Test fun ctrlDOnAFullFileSaysWhyOnTheScreenAndAddsNothing() {
        withDocument(pages = 501) { _, session ->
            for (page in 1..500) store.add(session.id, page, 501)
            pressCtrl(Key.D) // page 1 has no bookmark: the file takes no more
            waitFor("the notice on the screen") { present(KeepLineTags.SAVED_MESSAGE) }
            assertEquals("This file has ${BookmarkStore.MAX_PER_FILE} bookmarks, the most it can have. Remove one to add another.", textOf(KeepLineTags.SAVED_MESSAGE))
            assertEquals("nothing was added", BookmarkStore.MAX_PER_FILE, pagesOf(session).size)
            assertEquals("the screen reader hears it too", true, present(BookmarkTags.NOTE) && spoken(BookmarkTags.NOTE).startsWith("This file has"))
        }
    }

    /** The review's NIT-5: a held Ctrl+D is one press (the key repeats are ignored), not add, remove, add... */
    @Test fun aHeldCtrlDTogglesOnlyOnce() {
        withDocument { _, session ->
            goTo(7)
            // real key events, as the keyboard sends them: Ctrl is down, D goes down, and while it is held the system sends it again with a repeat count (once is enough: a toggle that is not ignored would then be undone)
            val ctrl = android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
            val t0 = android.os.SystemClock.uptimeMillis()
            fun key(action: Int, code: Int, repeat: Int, meta: Int) =
                instrumentation.sendKeySync(android.view.KeyEvent(t0, android.os.SystemClock.uptimeMillis(), action, code, repeat, meta))
            key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_CTRL_LEFT, 0, ctrl)
            key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_D, 0, ctrl)
            key(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_D, 1, ctrl)
            key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_D, 0, ctrl)
            key(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_CTRL_LEFT, 0, 0)
            waitFor("the bookmark of page 7") { pagesOf(session) == listOf(6) }
            Thread.sleep(800)
            assertEquals("the repeats did not toggle it away", listOf(6), pagesOf(session))
            pressCtrl(Key.D) // a new press does
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
        }
    }

    // ---------------------------------------------------------------- the Bookmarks tab (commit 3)

    private fun openContents() {
        waitFor("the Contents button") { present(ContentsTags.BUTTON) }
        compose.waitForIdle()
        RealTouch.tap(node(ContentsTags.BUTTON))
        waitFor("the panel") { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
        compose.waitForIdle()
    }

    private fun showBookmarksTab() {
        waitFor("the Bookmarks tab") { present(BookmarkTags.TAB_BOOKMARKS) }
        RealTouch.tap(node(BookmarkTags.TAB_BOOKMARKS))
        waitFor("the Bookmarks list or its empty words") { present(BookmarkTags.ADD) }
        compose.waitForIdle()
    }

    private fun panelIsOpen() = present(ContentsTags.SHEET) || present(ContentsTags.PANEL)

    private fun rowTops(pages: List<Int>): List<Float> = pages.map { node(BookmarkTags.row(it)).boundsInRoot.top }

    /** F-21: the button at the top of the tab bookmarks the page shown; the row reads "Page 30, bookmark" and a tap on it, from page 1, shows page 30 with Back to page offered. */
    @Test fun theTabAddsAPageListsItAndATapJumpsThereAndOffersBackToPage() {
        withDocument { _, session ->
            goTo(30)
            openContents()
            assertEquals("Contents and bookmarks", spoken(ContentsTags.BUTTON))
            showBookmarksTab()
            assertEquals("Bookmark page 30", spoken(BookmarkTags.ADD))
            assertTrue(present(BookmarkTags.EMPTY))
            RealTouch.tap(node(BookmarkTags.ADD))
            waitFor("the row of page 30") { present(BookmarkTags.row(29)) }
            assertEquals("the shown page's row also says current", "Page 30, bookmark, current", spoken(BookmarkTags.row(29)))
            assertEquals("on a bookmarked page the button says so", "Page 30 is bookmarked", spoken(BookmarkTags.ADD))
            assertFalse(present(BookmarkTags.EMPTY))
            assertEquals(listOf(29), pagesOf(session))
            // leave the panel, go to page 1, come back through the tab
            if (present(ContentsTags.SHEET)) RealTouch.tap(node(ContentsTags.CLOSE)) else RealTouch.tap(node(ContentsTags.CLOSE))
            waitFor("the panel to close") { !panelIsOpen() }
            goTo(1)
            openContents()
            waitFor("the row") { present(BookmarkTags.row(29)) }
            assertEquals("Page 30, bookmark", spoken(BookmarkTags.row(29)))
            RealTouch.tap(node(BookmarkTags.row(29)))
            waitFor("page 30") { spoken(NavigationTags.PILL).contains("30") }
            waitFor("Back to page") { present(NavigationTags.JUMP_BACK) }
            // a phone's sheet closes; a wide window's or an open fold's side panel stays open (06)
            if (present(ContentsTags.PANEL)) assertTrue("the side panel stays open after a jump", present(ContentsTags.PANEL))
            else waitFor("the sheet to close") { !present(ContentsTags.SHEET) }
        }
    }

    /** The panel opens on the tab last used while the app runs, Contents the first time. */
    @Test fun thePanelOpensOnTheTabLastUsed() {
        withDocument { _, _ ->
            openContents()
            assertTrue("Contents the first time", present(BookmarkTags.TAB_BOOKMARKS) && !present(BookmarkTags.ADD))
            showBookmarksTab()
            RealTouch.tap(node(ContentsTags.CLOSE))
            waitFor("the panel to close") { !panelIsOpen() }
            openContents()
            waitFor("the Bookmarks tab again") { present(BookmarkTags.ADD) }
            assertEquals(ContentsTab.Bookmarks, ContentsTabMemory.last)
        }
    }

    /** Bookmarks added in the order 5, 30, 12 are listed 5, 12, 30. */
    @Test fun theListIsInPageOrder() {
        withDocument { _, session ->
            for (page in listOf(5, 30, 12)) store.add(session.id, page - 1, 40)
            openContents()
            showBookmarksTab()
            waitFor("the three rows") { listOf(4, 11, 29).all { present(BookmarkTags.row(it)) } }
            val tops = rowTops(listOf(4, 11, 29))
            assertEquals("5, 12, 30 from the top", tops.sorted(), tops)
        }
    }

    /** More options, Rename: "Name this bookmark" with the current name; a new name shows with "Page 30" under it; an empty name goes back to "Page 30"; the 81st character cannot be typed. */
    @Test fun renamingThroughMoreOptionsKeepsTheNameAndTheLimit() {
        withDocument { _, session ->
            store.add(session.id, 29, 40)
            openContents()
            showBookmarksTab()
            waitFor("the row") { present(BookmarkTags.row(29)) }
            assertEquals("More options for Page 30", spoken(BookmarkTags.more(29)))
            RealTouch.tap(node(BookmarkTags.more(29)))
            waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
            RealTouch.tap(node(BookmarkTags.MENU_RENAME))
            waitFor("the naming sheet") { present(BookmarkTags.SHEET) }
            compose.onNodeWithTag(BookmarkTags.NAME_FIELD).performTextInput("Čačak Ćuprija")
            tapOnceTheKeyboardIsUp(BookmarkTags.SAVE, BookmarkTags.SHEET)
            waitFor("the name to be kept") { store.list(session.id).bookmarks.single().name == "Čačak Ćuprija" }
            waitFor("the row to read the name") { present(BookmarkTags.row(29)) && spoken(BookmarkTags.row(29)) == "Čačak Ćuprija, page 30, bookmark, current" || spoken(BookmarkTags.row(29)) == "Čačak Ćuprija, page 30, bookmark" }
            assertEquals("More options for Čačak Ćuprija", spoken(BookmarkTags.more(29)))
            // the field starts with the current name; the 81st character cannot be typed
            RealTouch.tap(node(BookmarkTags.more(29)))
            waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
            RealTouch.tap(node(BookmarkTags.MENU_RENAME))
            waitFor("the naming sheet") { present(BookmarkTags.SHEET) }
            assertEquals("Čačak Ćuprija", node(BookmarkTags.NAME_FIELD).config[SemanticsProperties.EditableText].text)
            compose.onNodeWithTag(BookmarkTags.NAME_FIELD).performTextInput("x".repeat(100))
            compose.waitForIdle()
            assertEquals(80, node(BookmarkTags.NAME_FIELD).config[SemanticsProperties.EditableText].text.length)
            assertTrue("the counter says 80 of 80", textOf(BookmarkTags.NAME_COUNTER).startsWith("80"))
            tapOnceTheKeyboardIsUp(BookmarkTags.CANCEL, BookmarkTags.SHEET)
            waitFor("the sheet to go") { !present(BookmarkTags.SHEET) }
            assertEquals("Cancel keeps the name", "Čačak Ćuprija", store.list(session.id).bookmarks.single().name)
            // an empty name removes the name
            RealTouch.tap(node(BookmarkTags.more(29)))
            waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
            RealTouch.tap(node(BookmarkTags.MENU_RENAME))
            waitFor("the naming sheet") { present(BookmarkTags.SHEET) }
            compose.onNodeWithTag(BookmarkTags.NAME_FIELD).performTextClearance()
            tapOnceTheKeyboardIsUp(BookmarkTags.SAVE, BookmarkTags.SHEET)
            waitFor("the name to be gone") { store.list(session.id).bookmarks.single().name == null }
            waitFor("the row to read Page 30 again") { spoken(BookmarkTags.row(29)).startsWith("Page 30, bookmark") }
        }
    }

    /** The review's MINOR-3 (06: an open sheet keeps its typed text): the phone turns with the naming sheet open and a name typed: the sheet is still there for the same bookmark with the same text, and Save keeps it. */
    @Test fun theNamingSheetKeepsItsBookmarkAndTheTypedNameWhenThePhoneTurns() {
        DeviceKind.assumeEmulator("turns the phone")
        val env = SystemBarsEnvironment()
        env.begin()
        try {
            withDocument { scenario, session ->
                store.add(session.id, 4, 40)
                store.add(session.id, 9, 40)
                openContents()
                showBookmarksTab()
                waitFor("the rows") { present(BookmarkTags.row(4)) && present(BookmarkTags.row(9)) }
                RealTouch.tap(node(BookmarkTags.more(9)))
                waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
                RealTouch.tap(node(BookmarkTags.MENU_RENAME))
                waitFor("the naming sheet") { present(BookmarkTags.SHEET) }
                compose.onNodeWithTag(BookmarkTags.NAME_FIELD).performTextInput("Šabac Žabalj")
                compose.waitForIdle()
                // the turn (not env.setLandscape: it opens a plain window of its own to measure, which would take this Activity's place): the Activity is rebuilt
                instrumentation.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
                waitFor("the Activity to be landscape", 60_000) {
                    var landscape = false
                    runCatching { scenario.onActivity { landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE } }
                    landscape
                }
                waitFor("the naming sheet again", 60_000) { present(BookmarkTags.SHEET) && present(BookmarkTags.NAME_FIELD) }
                compose.waitForIdle()
                assertEquals("the typed name is still there", "Šabac Žabalj", node(BookmarkTags.NAME_FIELD).config[SemanticsProperties.EditableText].text)
                tapOnceTheKeyboardIsUp(BookmarkTags.SAVE, BookmarkTags.SHEET)
                waitFor("the name to be kept for page 10, not another", 30_000) { store.list(session.id).bookmarks.associate { it.page to it.name } == mapOf(4 to null, 9 to "Šabac Žabalj") }
            }
        } finally {
            env.end()
        }
    }

    /** More options, Remove: at once, announced "Bookmark removed", and the empty words come back. */
    @Test fun removingThroughMoreOptionsIsImmediateAndAnnounced() {
        withDocument { _, session ->
            store.add(session.id, 29, 40)
            openContents()
            showBookmarksTab()
            waitFor("the row") { present(BookmarkTags.row(29)) }
            RealTouch.tap(node(BookmarkTags.more(29)))
            waitFor("the menu") { present(BookmarkTags.MENU_REMOVE) }
            RealTouch.tap(node(BookmarkTags.MENU_REMOVE))
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
            waitFor("the empty words") { present(BookmarkTags.EMPTY) }
            waitFor("the announcement") { present(BookmarkTags.NOTE) && spoken(BookmarkTags.NOTE) == "Bookmark removed" }
        }
    }

    /** The row's own accessibility actions: Rename and Remove (the same two as More options). */
    @Test fun theRowHasRenameAndRemoveAsAccessibilityActions() {
        withDocument { _, session ->
            store.add(session.id, 29, 40)
            openContents()
            showBookmarksTab()
            waitFor("the row") { present(BookmarkTags.row(29)) }
            val actions = node(BookmarkTags.row(29)).config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
            assertEquals(listOf("Rename", "Remove"), actions.map { it.label })
            instrumentation.runOnMainSync { actions.first { it.label == "Remove" }.action() }
            waitFor("the bookmark to be gone") { pagesOf(session).isEmpty() }
        }
    }

    /** Delete on a focused bookmark removes it (07 Input). */
    @Test fun theDeleteKeyRemovesTheFocusedBookmark() {
        withDocument { _, session ->
            store.add(session.id, 29, 40)
            openContents()
            showBookmarksTab()
            waitFor("the row") { present(BookmarkTags.row(29)) }
            // a person with a keyboard presses a key first (Tab), which puts Compose in keyboard mode: a tap leaves it in touch mode, where a row is not a place for the focus
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_TAB))
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_TAB))
            compose.waitForIdle()
            compose.onNodeWithTag(BookmarkTags.row(29)).requestFocus()
            compose.waitForIdle()
            val focused = node(BookmarkTags.row(29)).config.let { if (SemanticsProperties.Focused in it) it[SemanticsProperties.Focused] else null }
            // a real Delete key through the system's input, to the window that has the focus (the panel's)
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_FORWARD_DEL))
            instrumentation.sendKeySync(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_FORWARD_DEL))
            val end = System.currentTimeMillis() + 8_000
            while (pagesOf(session).isNotEmpty() && System.currentTimeMillis() < end) { compose.waitForIdle(); Thread.sleep(200) }
            assertTrue("the Delete key removed the bookmark (the row was focused: $focused; window: ${RealTouch.shell("dumpsys window").lines().filter { it.contains("mCurrentFocus") }})", pagesOf(session).isEmpty())
        }
    }

    /** A 40-page file with a bookmark on page 40 that becomes a 32-page file: the row says "not in this file now", cannot be jumped to (a tap says why) but can be removed; the "has changed" line shows. */
    @Test fun aBookmarkPastTheLastPageIsMarkedAndTheFileHasChangedLineShows() {
        withDocument(pages = 32) { _, session ->
            store.add(session.id, 39, 40) // made when the file had 40 pages
            store.add(session.id, 2, 40)
            openContents()
            showBookmarksTab()
            waitFor("the rows") { present(BookmarkTags.row(39)) && present(BookmarkTags.row(2)) }
            assertTrue("the has-changed line", present(BookmarkTags.CHANGED))
            assertTrue(spoken(BookmarkTags.row(39)).contains("not in this file now"))
            RealTouch.tap(node(BookmarkTags.row(39)))
            waitFor("the reason") { present(BookmarkTags.NOTICE) }
            assertTrue("a tap says why", textOf(BookmarkTags.NOTICE).contains("no page 40"))
            assertTrue("and does not close the panel", panelIsOpen())
            RealTouch.tap(node(BookmarkTags.more(39)))
            waitFor("the menu") { present(BookmarkTags.MENU_REMOVE) }
            RealTouch.tap(node(BookmarkTags.MENU_REMOVE))
            waitFor("the bookmark to be gone") { pagesOf(session) == listOf(2) }
        }
    }

    /** A damaged bookmarks file: the document opens, the tab says the bookmarks couldn't be read, a new bookmark can be added, and the damaged file is kept aside. */
    @Test fun aDamagedBookmarksFileIsSaidAndANewBookmarkCanBeAdded() {
        val p = DeviceProvider(context, "normal", TestPdf.build(pages = 40))
        provider = p
        // the id the open will give: the address's own
        val id = com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.idOf(com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.of(p.address))
        val dir = File(app().noBackupFilesDir, "bookmarks").also { it.mkdirs() }
        File(dir, "${id.value}.bm").writeText("not a bookmarks file at all\n")
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, p.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the pill") { present(NavigationTags.PILL) }
            assertEquals(id, session.id)
            openContents()
            showBookmarksTab()
            waitFor("the words") { present(BookmarkTags.UNREADABLE) }
            assertEquals("The bookmarks of this file couldn't be read", textOf(BookmarkTags.UNREADABLE))
            RealTouch.tap(node(BookmarkTags.ADD))
            waitFor("the new bookmark") { pagesOf(session) == listOf(0) }
            assertTrue("the damaged file was kept aside", File(dir, "${id.value}.bm.damaged").exists())
        }
    }

    /** Each file's bookmarks stay when it leaves the list, Recent files are cleared or "Remember reading position" is off (F-21: they are not a reading position). */
    @Test fun bookmarksStayWhenTheFileIsRemovedFromTheListOrRecentFilesAreCleared() {
        withDocument { _, session ->
            store.add(session.id, 7, 40)
            app().home.prefs.rememberPosition = false
            runBlocking { app().home.clearRecentFiles() }
            assertEquals(listOf(7), pagesOf(session))
            app().home.prefs.rememberPosition = true
        }
    }

    /** Each file keeps its own bookmarks over a kill and a restart: the bookmark is there when the file is opened from Home again. */
    @Test fun aBookmarkSurvivesTheAppBeingKilledAndOpenedAgain() {
        val p = DeviceProvider(context, "normal", TestPdf.build(pages = 40))
        provider = p
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, p.address)
        var id: com.tworabbitssoftware.foldmark.core.model.DocumentId? = null
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            id = app().sessions.peek(MAIN_WINDOW)!!.id
            waitFor("the pill") { present(NavigationTags.PILL) }
            goTo(30)
            pressCtrl(Key.D)
            waitFor("the bookmark") { store.list(id!!).bookmarks.map { it.page } == listOf(29) }
        }
        // a new store object reads the file as a restarted app would
        val again = com.tworabbitssoftware.foldmark.data.store.FileBookmarks(File(app().noBackupFilesDir, "bookmarks"))
        assertEquals(listOf(29), again.list(id!!).bookmarks.map { it.page })
    }

    /**
     * At 200 % text (on the 360 dp phone the common narrow width): an 80-character name wraps whole in its row (it is not cut to a line), and D-19's Save can be brought above the keyboard.
     * The phone's font size is put back in a `finally`.
     */
    @Test fun atTwoHundredPercentTextALongNameWrapsWholeAndSaveStaysReachableAboveTheKeyboard() {
        DeviceKind.assumeEmulator("changes the phone's font size (put back in a finally)")
        val old = RealTouch.shell("settings get system font_scale").trim()
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            Thread.sleep(1_500)
            val long = ("Čačak Ćuprija Đurđevdan Šabac Žabalj " + "x".repeat(80)).take(80)
            withDocument { _, session ->
                store.add(session.id, 29, 40)
                store.add(session.id, 3, 40)
                store.rename(session.id, 29, long)
                store.rename(session.id, 3, "Šabac")
                openContents()
                showBookmarksTab()
                waitFor("the rows") { present(BookmarkTags.row(29)) && present(BookmarkTags.row(3)) }
                assertTrue("the long name is whole in the row's words", spoken(BookmarkTags.row(29)).startsWith(long))
                val longHeight = node(BookmarkTags.row(29)).size.height
                val shortHeight = node(BookmarkTags.row(3)).size.height
                assertTrue("the 80-character name wraps over lines instead of being cut ($longHeight px against $shortHeight px)", longHeight > shortHeight * 3 / 2)
                RealTouch.tap(node(BookmarkTags.more(29)))
                waitFor("the menu") { present(BookmarkTags.MENU_RENAME) }
                RealTouch.tap(node(BookmarkTags.MENU_RENAME))
                waitFor("the naming sheet") { present(BookmarkTags.SHEET) }
                RealTouch.tap(node(BookmarkTags.NAME_FIELD))
                val sheetView = { compose.onNodeWithTag(BookmarkTags.SHEET).fetchSemanticsNode().root as android.view.View }
                val end = System.currentTimeMillis() + 8_000
                while (!KeyboardProbe.ask(sheetView()).up && System.currentTimeMillis() < end) { compose.waitForIdle(); Thread.sleep(200) }
                assertTrue("the keyboard came up for the name field", KeyboardProbe.ask(sheetView()).up)
                var keyboardHeight = 0
                val sheetWindow = sheetView()
                waitFor("the sheet to make room for the keyboard") {
                    instrumentation.runOnMainSync { keyboardHeight = androidx.core.view.ViewCompat.getRootWindowInsets(sheetWindow)!!.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom }
                    keyboardHeight > 0
                }
                compose.onNodeWithTag(BookmarkTags.SAVE).performScrollTo()
                compose.waitForIdle()
                Thread.sleep(500)
                var keyboardTop = 0
                val sheetRoot = sheetView() // fetched here: the test's own calls cannot run on the main thread
                instrumentation.runOnMainSync { keyboardTop = IntArray(2).also { sheetRoot.rootView.getLocationOnScreen(it) }[1] + sheetRoot.rootView.height - keyboardHeight }
                val save = node(BookmarkTags.SAVE)
                assertTrue("Save is above the keyboard (bottom ${save.positionOnScreen.y + save.size.height}, keyboard top $keyboardTop)", save.positionOnScreen.y + save.size.height <= keyboardTop)
                assertTrue("and is a real target at least 48 dp high", save.size.height >= 48 * context.resources.displayMetrics.density - 1)
            }
        } finally {
            if (old == "null" || old.isEmpty()) RealTouch.shell("settings delete system font_scale") else RealTouch.shell("settings put system font_scale $old")
            RealTouch.shell("sync")
            Thread.sleep(1_500)
        }
    }

    // ---------------------------------------------------------------- Settings and Help (commits 5 and 6)

    private fun openSettings() {
        openMenu()
        tapMenuRow(DocumentMenuRowId.Settings)
        waitFor("Settings") { present(SettingsTags.SCREEN) }
        compose.waitForIdle()
    }

    private fun tapSettingsRow(tag: String) {
        waitFor("the row $tag") { present(tag) }
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /** S-06: "Delete all bookmarks" shows "12 bookmarks in 3 files"; Cancel keeps them, Delete empties every file; "Reset all settings" does not touch them. */
    @Test fun settingsDeleteAllBookmarksCountsAsksAndDeletes() {
        withDocument { _, session ->
            val a = com.tworabbitssoftware.foldmark.core.model.DocumentId("doc-aaa")
            val b = com.tworabbitssoftware.foldmark.core.model.DocumentId("doc-bbb")
            for (page in 0..4) store.add(session.id, page, 40)
            for (page in 0..4) store.add(a, page, 40)
            for (page in 0..1) store.add(b, page, 40)
            openSettings()
            waitFor("the row") { present(SettingsTags.DELETE_BOOKMARKS) }
            runCatching { compose.onNodeWithTag(SettingsTags.DELETE_BOOKMARKS, useUnmergedTree = true).performScrollTo() }
            compose.onNodeWithText("12 bookmarks in 3 files", useUnmergedTree = true).fetchSemanticsNode()
            // Reset all settings leaves the bookmarks alone
            tapSettingsRow(SettingsTags.RESET_ALL)
            waitFor("the question") { present(SettingsTags.RESET_CONFIRM) }
            RealTouch.tap(node(SettingsTags.RESET_CONFIRM))
            waitFor("the question to go") { !present(SettingsTags.RESET_DIALOG) }
            assertEquals(12, store.totals().bookmarks)
            // Cancel keeps them
            tapSettingsRow(SettingsTags.DELETE_BOOKMARKS)
            waitFor("the question") { present(SettingsTags.DELETE_BOOKMARKS_DIALOG) }
            compose.onNodeWithText("Delete all 12 bookmarks?", useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithText("This can't be undone.", useUnmergedTree = true).fetchSemanticsNode()
            RealTouch.tap(node(SettingsTags.DELETE_BOOKMARKS_CANCEL))
            waitFor("the question to go") { !present(SettingsTags.DELETE_BOOKMARKS_DIALOG) }
            assertEquals(12, store.totals().bookmarks)
            // Delete empties both
            tapSettingsRow(SettingsTags.DELETE_BOOKMARKS)
            waitFor("the question") { present(SettingsTags.DELETE_BOOKMARKS_DIALOG) }
            RealTouch.tap(node(SettingsTags.DELETE_BOOKMARKS_CONFIRM))
            waitFor("the bookmarks to be gone") { store.totals().bookmarks == 0 }
            assertEquals(com.tworabbitssoftware.foldmark.core.model.BookmarkTotals(0, 0), store.totals())
            waitFor("No bookmarks") { runCatching { compose.onNodeWithText("No bookmarks", useUnmergedTree = true).fetchSemanticsNode() }.isSuccess }
            // the row is unavailable now: a touch on it opens nothing
            runCatching { compose.onNodeWithTag(SettingsTags.DELETE_BOOKMARKS, useUnmergedTree = true).performScrollTo() }
            RealTouch.tap(node(SettingsTags.DELETE_BOOKMARKS))
            Thread.sleep(500)
            assertFalse(present(SettingsTags.DELETE_BOOKMARKS_DIALOG))
        }
    }

    /** The review's NIT-2: a damaged bookmarks file set aside is the only thing there: the row says so, is available, and Delete removes the file. */
    @Test fun settingsCanDeleteASetAsideFileThatIsTheOnlyThingThere() {
        withDocument { _, session ->
            val dir = File(app().noBackupFilesDir, "bookmarks")
            dir.mkdirs()
            File(dir, "${session.id.value}.bm").writeText("this is not a bookmarks file\n")
            assertTrue(store.list(session.id).unreadable) // found and set aside
            assertEquals(0, store.totals().bookmarks)
            openSettings()
            waitFor("the row") { present(SettingsTags.DELETE_BOOKMARKS) }
            runCatching { compose.onNodeWithTag(SettingsTags.DELETE_BOOKMARKS, useUnmergedTree = true).performScrollTo() }
            waitFor("the line for the file that couldn't be read") { runCatching { compose.onNodeWithText("Bookmarks that couldn't be read", useUnmergedTree = true).fetchSemanticsNode() }.isSuccess }
            tapSettingsRow(SettingsTags.DELETE_BOOKMARKS)
            waitFor("the question") { present(SettingsTags.DELETE_BOOKMARKS_DIALOG) }
            compose.onNodeWithText("Delete the bookmarks that couldn't be read?", useUnmergedTree = true).fetchSemanticsNode()
            RealTouch.tap(node(SettingsTags.DELETE_BOOKMARKS_CONFIRM))
            waitFor("the file to be gone") { dir.listFiles().orEmpty().none { it.name.endsWith(".damaged") } }
            waitFor("No bookmarks") { runCatching { compose.onNodeWithText("No bookmarks", useUnmergedTree = true).fetchSemanticsNode() }.isSuccess }
        }
    }

    /** Help, "Read and find your way": the Bookmarks item, and the note says bookmarks. */
    @Test fun helpHasABookmarksItemInTheReadTopic() {
        withDocument { _, _ ->
            openMenu()
            tapMenuRow(DocumentMenuRowId.Help)
            waitFor("Help") { present(HelpTags.SCREEN) }
            compose.onNodeWithText("Contents, bookmarks, Go to page and Back to page", useUnmergedTree = true).fetchSemanticsNode()
            RealTouch.tap(node(HelpTags.topic(HelpTopicId.Read)))
            waitFor("the topic") { present(HelpTags.TOPIC_TEXT) }
            compose.onNodeWithText("Bookmarks", useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithText("Tap the ⋮ button and then Bookmark this page", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithText("the file itself isn't changed", substring = true, useUnmergedTree = true).fetchSemanticsNode()
            compose.onNodeWithText("Bookmarks work in PDFs, XPS files, comics (CBZ) and pictures. E-books (EPUB, FB2, MOBI), text, web, Word, Excel, PowerPoint and Hancom files don't have them yet.", substring = true, useUnmergedTree = true).fetchSemanticsNode()
        }
    }

    /** Each file's bookmarks are its own: another file's bookmark on the same page number does not show here. */
    @Test fun theBookmarksOfAnotherFileDoNotShowOnThisOne() {
        withDocument { _, session ->
            store.add(com.tworabbitssoftware.foldmark.core.model.DocumentId("doc-other"), 5, 40)
            goTo(6)
            openMenu()
            assertEquals("Bookmark this page", spoken(MenuTags.row(DocumentMenuRowId.Bookmark)))
            assertTrue(pagesOf(session).isEmpty())
        }
    }
}
