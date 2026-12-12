// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.SaveObserver
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.recovery.ShareTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.testing.scenarios.Crash
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Real touch on every control of Share (plan section 5, cycle 36), clear of the bars (04, "System bars and insets"): the SH-04 Share row, SH-05's choices (Share
 * with changes, Share original or the old version, the unavailable form, Close), and Home's Share with its dialog. The touch goes through the system
 * (`input tap`), with 3-button navigation on, in portrait and in landscape; the emulator is put back afterwards. The temporary copies the app hands to Android's
 * share sheet are recorded instead of opening the chooser ([AppShare.launcher]).
 */
@RunWith(AndroidJUnit4::class)
class ShareRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }
    private val shared = CopyOnWriteArrayList<ByteArray>()
    private lateinit var defaultLauncher: (File, String, String) -> Unit
    private var current: ActivityScenario<MainActivity>? = null

    @Before fun setUp() {
        resetApp(compose)
        defaultLauncher = app().share.launcher
        app().share.launcher = { file, _, _ -> shared += file.readBytes() }
        File(app().cacheDir, AppShare.SHARE_DIR).deleteRecursively()
    }

    @After fun tearDown() {
        app().share.launcher = defaultLauncher
        File(app().cacheDir, AppShare.SHARE_DIR).deleteRecursively()
        resetApp(compose)
    }

    // ---------------------------------------------------------------- small helpers

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the screen's coroutines run only while the test moves the Compose clock
            Thread.sleep(100)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    /** The touch is real; a control partly out of a scrolling area (a sheet in landscape) is first scrolled into view, as the user would. */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        // a list only composes what is near the screen (landscape is short): a row that is not there yet is scrolled to, as the user would
        if (!exists(tag)) runCatching { compose.onAllNodes(androidx.compose.ui.test.hasScrollAction()).onFirst().performScrollToNode(androidx.compose.ui.test.hasTestTag(tag)) }
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    private fun waitForTag(tag: String) {
        try {
            compose.waitUntil(20_000) { exists(tag) }
        } catch (e: Throwable) {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val dir = File(context.getExternalFilesDir("evidence"), "realtouch").also { it.mkdirs() }
            java.io.FileOutputStream(File(dir, "missing-$tag.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            throw e
        }
    }

    private fun settle() {
        compose.waitForIdle()
        Thread.sleep(700) // a sheet has finished sliding in
        compose.waitForIdle()
    }

    private fun openedSession(): DocumentSession {
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        return app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun closeSession() = compose.blockingWithClock {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    private fun highlightFirstNeedle(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "share-realtouch-test"))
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
        val range = compose.blockingWithClock { session.wordAt(0, x, y) }
        assertNotNull(range)
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range!!) }
    }

    /** A file with a pending save (a Save killed right after its journal was written), closed again when this returns; its entry is on Home. */
    private fun fileWithAPendingSave(): Pair<DeviceProvider, DocumentId> {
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
        highlightFirstNeedle(session)
        armed.set(true)
        try {
            compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            fail("expected a kill")
        } catch (_: Crash) {
        }
        armed.set(false)
        closeSession()
        return provider to id
    }

    private fun damageTheBackup(id: DocumentId) {
        val backup = DocumentDirs.of(app().appRoot, id).backupFile
        backup.writeBytes(backup.readBytes().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() })
    }

    private fun containsHighlight(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1).contains("Highlight")

    /**
     * The SH-04 row, with a real touch: the document menu button, then the Share row. SH-05 (or the direct share) follows.
     *
     * In portrait and in landscape (3-button navigation, where the viewer's menu button is clear of the side bar since insets round 2): the same path, and the Share
     * row must be clear of the bars too.
     */
    private fun tapShareInTheMenu() {
        RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
        waitForTag(MenuTags.BUTTON)
        tapForReal(MenuTags.BUTTON)
        waitForTag(MenuTags.row(DocumentMenuRowId.Share))
        settle()
        // The menu is a popup, a window of its own drawn OVER the framework's title bar (in landscape it is taller than the room below the bar and its upper rows lie
        // over it): its rows are checked against the real bars only (status, navigation, sides, cutout), and the touch below shows they are reached.
        val popupSafe = RealTouch.safeArea(current!!, belowTitleBar = false)
        RealTouch.assertClear("the Share row of the document menu", node(MenuTags.row(DocumentMenuRowId.Share)), popupSafe)
        tapForReal(MenuTags.row(DocumentMenuRowId.Share))
    }

    private fun openSh05() = tapShareInTheMenu()

    private fun waitForTheDocumentScreen() {
        compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        waitForTag(ViewerTags.page(0))
        waitUntil("the document screen handles Back") { var handled = false; current?.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
    }

    // ---------------------------------------------------------------- SH-04's Share row and SH-05, unsaved changes

    private fun sh05WithUnsavedChanges(landscape: Boolean) {
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                waitForTheDocumentScreen()
                val session = openedSession()
                highlightFirstNeedle(session)
                waitUntil("the highlight is an unsaved change") { session.edits.unsavedCount.value == 1 }
                val safe = RealTouch.safeArea(scenario)

                // the row opens SH-05; its choices and Close are clear of the bars
                openSh05()
                waitForTag(ShareTags.WITH_CHANGES)
                settle()
                RealTouch.assertClear("Share with changes", node(ShareTags.WITH_CHANGES), safe)
                RealTouch.assertClear("Share original", node(ShareTags.ORIGINAL), safe)
                RealTouch.assertClear("Close in SH-05", node(ShareTags.CLOSE), safe)
                assertTrue("nothing is shared before a choice", shared.isEmpty())

                // Close: the sheet goes
                tapForReal(ShareTags.CLOSE)
                compose.waitUntil(20_000) { !exists(ShareTags.SHEET) }

                // Share original: the file as last saved
                openSh05()
                waitForTag(ShareTags.ORIGINAL)
                settle()
                tapForReal(ShareTags.ORIGINAL)
                waitUntil("the original is shared") { shared.isNotEmpty() }
                assertArrayEquals(plain, shared.single())
                compose.waitUntil(20_000) { !exists(ShareTags.SHEET) }

                // Share with changes: the copy with the highlight
                shared.clear()
                openSh05()
                waitForTag(ShareTags.WITH_CHANGES)
                settle()
                tapForReal(ShareTags.WITH_CHANGES)
                waitUntil("the copy with the changes is shared") { shared.isNotEmpty() }
                assertTrue(containsHighlight(shared.single()))
                assertFalse(containsHighlight(plain))
            }
        }
    }

    @Test fun sh05AndItsRowWorkWithARealTouchWithThreeButtonNavigationInPortrait() = sh05WithUnsavedChanges(landscape = false)

    @Test fun sh05AndItsRowWorkWithARealTouchWithThreeButtonNavigationInLandscape() = sh05WithUnsavedChanges(landscape = true)

    // ---------------------------------------------------------------- SH-05 during a pending save: the old version, and the unavailable form

    private fun sh05WhileASaveIsPending(landscape: Boolean, backupIntact: Boolean) {
        val (provider, id) = fileWithAPendingSave()
        if (!backupIntact) damageTheBackup(id)
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java)).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
                openedSession()
                waitUntil("D-17 is shown over the document") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState.Pending }
                app().recoveryOf(MAIN_WINDOW)!!.dismiss() // D-17 is not what this test is about (its own tests tap it)
                waitForTheDocumentScreen()
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)

                openSh05()
                waitForTag(ShareTags.WITH_CHANGES)
                settle()
                RealTouch.assertClear("Share with changes (pending)", node(ShareTags.WITH_CHANGES), safe)
                if (backupIntact) {
                    RealTouch.assertClear("Share the old version", node(ShareTags.ORIGINAL), safe)
                    tapForReal(ShareTags.ORIGINAL)
                    waitUntil("the old version is shared") { shared.isNotEmpty() }
                    assertArrayEquals("the old version, from the backup", plain, shared.single())
                } else {
                    // unavailable, with its reason: clear of the bars, and a real touch on it does nothing
                    RealTouch.assertClear("Share the old version (unavailable)", node(ShareTags.ORIGINAL_UNAVAILABLE), safe)
                    compose.onNodeWithTag(ShareTags.DETAIL + "-" + ShareTags.ORIGINAL_UNAVAILABLE, useUnmergedTree = true)
                        .assertTextEquals("The file may be incomplete. Share with changes, or finish saving first.")
                    tapForReal(ShareTags.ORIGINAL_UNAVAILABLE)
                    Thread.sleep(1_000)
                    assertTrue("nothing was shared by touching an unavailable choice", shared.isEmpty())
                    tapForReal(ShareTags.WITH_CHANGES)
                    waitUntil("the complete new version is shared") { shared.isNotEmpty() }
                    assertTrue(containsHighlight(shared.single()))
                }
            }
        }
    }

    @Test fun sh05DuringAPendingSaveSharesTheOldVersionWithARealTouchInPortrait() = sh05WhileASaveIsPending(landscape = false, backupIntact = true)

    @Test fun sh05DuringAPendingSaveSharesTheOldVersionWithARealTouchInLandscape() = sh05WhileASaveIsPending(landscape = true, backupIntact = true)

    @Test fun sh05WithADamagedBackupShowsTheOldVersionUnavailableAndATouchOnItDoesNothingInLandscape() = sh05WhileASaveIsPending(landscape = true, backupIntact = false)

    @Test fun sh05WithADamagedBackupShowsTheOldVersionUnavailableAndATouchOnItDoesNothingInPortrait() = sh05WhileASaveIsPending(landscape = false, backupIntact = false)

    // ---------------------------------------------------------------- Home's Share (SH-11) and its dialog

    private fun homeShare(landscape: Boolean) {
        // a clean file (A) and a file with a pending save whose backup is damaged (P), both on Home
        val clean = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(clean.address))
        val idA = idOf(clean.address)
        waitUntil("A is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(idA)?.pageCount == 3 }
        closeSession()
        val (_, idP) = fileWithAPendingSave()
        damageTheBackup(idP)
        compose.blockingWithClock { app().home.refresh() }
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch<MainActivity>(android.content.Intent(context, MainActivity::class.java)).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                compose.waitUntil(30_000) { exists(HomeTags.SCREEN) && exists(HomeTags.row(idP)) } // the newest entry is the first; the other is scrolled to when it is needed
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)

                // the clean file: its menu, then Share the saved file
                tapForReal(HomeTags.more(idA))
                waitForTag(HomeTags.SHEET_SHARE)
                settle()
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_SHARE, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                RealTouch.assertClear("Share in the menu of A", node(HomeTags.SHEET_SHARE), safe)
                tapForReal(HomeTags.SHEET_SHARE)
                waitUntil("the saved file is shared") { shared.isNotEmpty() }
                assertArrayEquals(plain, shared.single())
                compose.waitUntil(20_000) { !exists(HomeTags.SHEET) }

                // the pending file with a damaged backup: Share the old version says why it cannot
                shared.clear()
                tapForReal(HomeTags.more(idP))
                waitForTag(HomeTags.SHEET_SHARE)
                settle()
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_SHARE, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                RealTouch.assertClear("Share the old version in the menu of P", node(HomeTags.SHEET_SHARE), safe)
                tapForReal(HomeTags.SHEET_SHARE)
                waitForTag(HomeTags.SHARE_PROBLEM_OK)
                settle()
                RealTouch.assertClear("OK in the share dialog", node(HomeTags.SHARE_PROBLEM_OK), safe)
                assertTrue(
                    "04's sentence",
                    compose.onAllNodes(androidx.compose.ui.test.hasText("The file may be incomplete, because a save did not finish. Open the file to share it with changes, or to finish saving first."), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty(),
                )
                assertTrue("nothing was shared", shared.isEmpty())
                tapForReal(HomeTags.SHARE_PROBLEM_OK)
                compose.waitUntil(20_000) { !exists(HomeTags.SHARE_PROBLEM_OK) }
            }
        }
    }

    @Test fun homesShareAndItsDialogWorkWithARealTouchWithThreeButtonNavigationInPortrait() = homeShare(landscape = false)

    @Test fun homesShareAndItsDialogWorkWithARealTouchWithThreeButtonNavigationInLandscape() = homeShare(landscape = true)
}
