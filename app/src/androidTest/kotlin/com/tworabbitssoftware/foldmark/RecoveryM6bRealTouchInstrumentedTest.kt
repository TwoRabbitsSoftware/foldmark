// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.data.save.AutoSaver
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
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
 * Real touch on every new control of WO-11, clear of the bars (04, "System bars and insets"), with 3-button navigation, in portrait and in landscape (the Activity really in
 * landscape: [RealTouch.safeArea] waits for it): D-03's Restore, Discard and Cancel; the 30-day warning's Open it and OK; a recovered entry's Save a copy and Remove with its question.
 * The touch goes through the system (`input tap`), and the emulator's settings are put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class RecoveryM6bRealTouchInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(420)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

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

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun waitForTag(tag: String) {
        try {
            compose.waitUntil(30_000) { exists(tag) }
        } catch (e: Throwable) {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val dir = File(context.getExternalFilesDir("evidence"), "realtouch").also { it.mkdirs() }
            java.io.FileOutputStream(File(dir, "missing-$tag.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.util.Log.e("FOLDMARK-REALTOUCH", "missing $tag; foreground ${RealTouch.foregroundPackage()}")
            throw e
        }
    }

    /** The control is scrolled into view when it is in a list, then touched for real; a dialog or a sheet that is still sliding in is given a moment to stop. */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        bringIntoView(tag)
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /** A row of the list that is below the fold is not composed (landscape is short): the list is scrolled to it first, as the user would. */
    private fun bringIntoView(tag: String) {
        if (!exists(tag)) runCatching { compose.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToNode(androidx.compose.ui.test.hasTestTag(tag)) }
        compose.waitForIdle()
    }

    private fun stillThen(tag: String) {
        waitForTag(tag)
        compose.waitForIdle()
        Thread.sleep(700)
    }

    private fun highlightFirstNeedle(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "m6b-realtouch"))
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
        val range = compose.blockingWithClock { session.wordAt(0, x, y) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
    }

    /** A file with one real unsaved highlight, closed again (what a kill leaves). */
    private fun draft(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val id = idOf(provider.address)
        waitUntil("the file is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(app().sessions.peek(MAIN_WINDOW)!!)
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("no document is open") { app().sessions.peek(MAIN_WINDOW) == null }
        return provider to id
    }

    private fun ledgerFolder(id: DocumentId): File {
        val sha = MessageDigest.getInstance("SHA-256").digest(id.value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return File(File(app().noBackupFilesDir, "edit-ledger"), sha)
    }

    private fun waitForHome(id: DocumentId? = null) {
        compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        compose.waitUntil(30_000) { exists(HomeTags.SCREEN) && (id == null || exists(HomeTags.row(id))) }
    }

    private fun waitForThePicker() = waitUntil("a system picker is in front") { RealTouch.foregroundPackage().let { it != null && it != context.packageName } }

    private fun backOutOfThePicker() {
        RealTouch.back()
        waitUntil("the app is in front again") { RealTouch.foregroundPackage() == context.packageName }
        waitForHome()
    }

    private fun closeTheDocument() {
        compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("no document is open") { app().sessions.peek(MAIN_WINDOW) == null }
        waitForHome()
    }

    private fun d03Shown() = waitForTag(RecoveryTags.button("discard"))

    private fun everyNewControl(landscape: Boolean) {
        // an old draft (its warning shows), and a recovered entry with an unsaved change (nothing names its folder)
        val (_, oldId) = draft()
        val (_, recoveredId) = draft()
        compose.blockingWithClock { app().registry.remove(recoveredId) }
        app().lastDocuments.clear(MAIN_WINDOW)
        app().resetHome()
        // the old draft is back on the list (the registry knows it), and aged 31 days
        val then = System.currentTimeMillis() - 31L * 24 * 60 * 60 * 1000
        ledgerFolder(oldId).walkTopDown().forEach { it.setLastModified(then) }
        compose.blockingWithClock { app().home.refresh() }
        assertEquals("the warning is made for the old draft", listOf(oldId), app().home.state.value.warnings.map { it.item.entry.id })

        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitForHome()
                waitForTag(HomeTags.warning(oldId))
                val safe = RealTouch.safeArea(scenario) // waits until the Activity really is in the orientation asked for
                var isLandscape = false
                scenario.onActivity { isLandscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
                assertEquals("the Activity is really in ${if (landscape) "landscape" else "portrait"}", landscape, isLandscape)
                compose.waitForIdle()

                // ---- the 30-day warning: clear of the bars, and its Open it opens the document, where D-03 asks
                for ((what, tag) in listOf("OK on the warning" to HomeTags.warningOk(oldId), "Open it on the warning" to HomeTags.warningOpen(oldId), "the recovered entry" to HomeTags.row(recoveredId))) {
                    bringIntoView(tag)
                    runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
                    compose.waitForIdle()
                    RealTouch.assertClear(what, node(tag), safe)
                }
                tapForReal(HomeTags.warningOpen(oldId))
                waitUntil("the document opened") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
                d03Shown()

                // ---- D-03: every button clear of the bars; Cancel keeps the draft and opens nothing
                stillThen(RecoveryTags.button("cancel"))
                for (id in listOf("restore", "discard", "cancel")) RealTouch.assertClear("D-03's $id button", node(RecoveryTags.button(id)), safe)
                RealTouch.tap(node(RecoveryTags.button("cancel")))
                waitUntil("Cancel closed the document") { app().sessions.peek(MAIN_WINDOW) == null }
                waitForHome()
                assertEquals("the draft is kept", 1, app().editLedgers.forDocument(oldId).unsavedCount.value)

                // ---- D-03 again: Restore puts the change back, then editing starts
                tapForReal(HomeTags.row(oldId))
                d03Shown()
                stillThen(RecoveryTags.button("restore"))
                RealTouch.tap(node(RecoveryTags.button("restore")))
                val session = app().sessions.peek(MAIN_WINDOW)!!
                waitUntil("Restore ended the question") { !session.awaitingAnswer.value && !session.readOnly.value && session.state.value is SessionState.Open }
                assertEquals("the restored change is an unsaved change", 1, session.edits.unsavedCount.value)
                closeTheDocument()

                // ---- the warning's OK (the card is still there: the draft is still old)
                waitForTag(HomeTags.warning(oldId))
                tapForReal(HomeTags.warningOk(oldId))
                compose.waitUntil(20_000) { !exists(HomeTags.warning(oldId)) }
                assertEquals("OK does not touch the draft", 1, app().editLedgers.forDocument(oldId).unsavedCount.value)

                // ---- D-03 once more: Discard drops the draft, then editing starts
                tapForReal(HomeTags.row(oldId))
                d03Shown()
                stillThen(RecoveryTags.button("discard"))
                RealTouch.tap(node(RecoveryTags.button("discard")))
                val again = app().sessions.peek(MAIN_WINDOW)!!
                waitUntil("Discard ended the question") { !again.awaitingAnswer.value && !again.readOnly.value && again.state.value is SessionState.Open }
                assertEquals("the draft is gone", 0, app().editLedgers.forDocument(oldId).unsavedCount.value)
                closeTheDocument()

                // ---- the recovered entry: its row opens its actions; Save a copy asks for a place; Remove asks first
                tapForReal(HomeTags.row(recoveredId))
                stillThen(HomeTags.SHEET_SAVE_COPY)
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                RealTouch.assertClear("Save a copy in the menu of the recovered entry", node(HomeTags.SHEET_SAVE_COPY), safe)
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_REMOVE, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                RealTouch.assertClear("Remove in the menu of the recovered entry", node(HomeTags.SHEET_REMOVE), safe)
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_SAVE_COPY, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                tapForReal(HomeTags.SHEET_SAVE_COPY)
                waitForThePicker()
                backOutOfThePicker()

                tapForReal(HomeTags.row(recoveredId))
                stillThen(HomeTags.SHEET_REMOVE)
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_REMOVE, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                tapForReal(HomeTags.SHEET_REMOVE)
                waitForTag(HomeTags.CONFIRM_REMOVE)
                compose.waitForIdle()
                Thread.sleep(500)
                RealTouch.assertClear("the Remove question's Cancel", node(HomeTags.CONFIRM_CANCEL), safe)
                RealTouch.assertClear("the Remove question's Remove", node(HomeTags.CONFIRM_REMOVE), safe)
                assertTrue("the question names the 1 unsaved change", compose.onAllNodes(androidx.compose.ui.test.hasText("1 unsaved change", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                tapForReal(HomeTags.CONFIRM_CANCEL)
                compose.waitUntil(20_000) { !exists(HomeTags.CONFIRM_REMOVE) }
                assertTrue("Cancel removed nothing", DocumentDirs.of(app().appRoot, recoveredId).root.isDirectory)

                tapForReal(HomeTags.row(recoveredId))
                stillThen(HomeTags.SHEET_REMOVE)
                runCatching { compose.onNodeWithTag(HomeTags.SHEET_REMOVE, useUnmergedTree = true).performScrollTo() } // a short window (a 360 dp phone held sideways) has the sheet's lower actions below the screen until it scrolls (tk-35fd466e3ad3)
                compose.waitForIdle()
                tapForReal(HomeTags.SHEET_REMOVE)
                waitForTag(HomeTags.CONFIRM_REMOVE)
                compose.waitForIdle()
                Thread.sleep(500)
                tapForReal(HomeTags.CONFIRM_REMOVE)
                waitUntil("the recovered entry is gone") { !DocumentDirs.of(app().appRoot, recoveredId).root.exists() }
                compose.waitUntil(20_000) { !exists(HomeTags.row(recoveredId)) }
                assertFalse(app().home.state.value.items.any { it.entry.id == recoveredId })
            }
        }
    }

    /**
     * WO-11 with WO-5's top bar: with "Save automatically" on, leaving through the TOP BAR's Back (a real touch) saves the unsaved change first and goes to Home, with no D-02
     * question; the bar's Back is clear of the bars. (The setting is switched on after the change was made, so it is the leaving that saves, not the timer.)
     */
    private fun theTopBarsBackSavesAutomaticallyWhenLeaving(landscape: Boolean) {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val id = idOf(provider.address)
        waitUntil("the file is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(app().sessions.peek(MAIN_WINDOW)!!)
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        val before = provider.bytes()
        app().home.prefs.saveAutomatically = true
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            app().lastDocuments.save(MAIN_WINDOW, provider.address) // the window's document, as the Activity shows it
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // a window still in portrait has its bars, and would lose them when it turns
                RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
                waitForTag(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR_BACK)
                val safe = RealTouch.safeArea(scenario, belowTitleBar = false)
                compose.waitForIdle()
                RealTouch.assertClear("the top bar's Back", node(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR_BACK), safe)
                RealTouch.tap(node(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR_BACK))
                waitUntil("Home is back") { app().sessions.peek(MAIN_WINDOW) == null }
                waitForHome()
                assertTrue("the leaving saved the change into the user's file", String(provider.bytes(), Charsets.ISO_8859_1).contains("Highlight") && !provider.bytes().contentEquals(before))
                assertEquals("nothing is left unsaved", 0, app().editLedgers.forDocument(id).unsavedCount.value)
                assertFalse("no D-02 question was asked", exists(com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags.button("keep-editing")))
            }
        }
    }

    @Test fun theTopBarsBackSavesAutomaticallyWhenLeavingWithThreeButtonNavigationInPortrait() = theTopBarsBackSavesAutomaticallyWhenLeaving(landscape = false)

    @Test fun theTopBarsBackSavesAutomaticallyWhenLeavingWithThreeButtonNavigationInLandscape() = theTopBarsBackSavesAutomaticallyWhenLeaving(landscape = true)

    /**
     * The reviewer's F-5 and F-8: with "Save automatically" on, a REBUILD of the Activity (what a rotation or a fold does; here `recreate()`, because a physical turn left the scenario without its Activity) writes nothing; leaving through `onStop` (the Activity goes to the background)
     * saves. The change is made while the setting is off, so neither the timer nor anything else has saved it before.
     */
    @Test fun aRotationWithSaveAutomaticallyOnWritesNothingButLeavingThroughOnStopSavesTheChange() {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val id = idOf(provider.address)
        waitUntil("the file is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(id)?.pageCount == 3 }
        highlightFirstNeedle(app().sessions.peek(MAIN_WINDOW)!!)
        waitUntil("the highlight is an unsaved change") { app().editLedgers.forDocument(id).unsavedCount.value == 1 }
        val before = provider.bytes()
        // The timer of the change is already running (it counts from the change, whatever the setting says) and reads the setting when it ends: let it end with the setting OFF, so it does nothing;
        // switched on at once, the timer itself would save the change a moment later and the test would blame the rebuild (found in the r5e run)
        Thread.sleep(AutoSaver.QUIET_MILLIS + 1_500)
        assertTrue("the timer did nothing while the setting was off", before.contentEquals(provider.bytes()))
        app().home.prefs.saveAutomatically = true
        RealTouch.withSystemBars(threeButton = true, landscape = false) {
            app().lastDocuments.save(MAIN_WINDOW, provider.address)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitForTag(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR_BACK)
                // the Activity is rebuilt, which is what a rotation or a fold does to it (recreate() goes the same way: isChangingConfigurations is true in onStop)
                scenario.recreate()
                waitForTag(com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags.TOP_BAR_BACK)
                compose.waitForIdle()
                Thread.sleep(6_000) // longer than the timer's quiet time and than a save
                assertTrue("a rebuild of the Activity wrote nothing", before.contentEquals(provider.bytes()))
                assertEquals("and the change is still unsaved", 1, app().editLedgers.forDocument(id).unsavedCount.value)
                // leaving through onStop: the Home key sends the app to the background (a real onStop that is not a rebuild)
                RealTouch.shell("input keyevent KEYCODE_HOME")
                waitUntil("onStop saved the change") { String(provider.bytes(), Charsets.ISO_8859_1).contains("Highlight") && app().editLedgers.forDocument(id).unsavedCount.value == 0 }
            }
        }
    }

    @Test fun everyNewControlOfWO11WorksWithARealTouchWithThreeButtonNavigationInPortrait() = everyNewControl(landscape = false)

    @Test fun everyNewControlOfWO11WorksWithARealTouchWithThreeButtonNavigationInLandscape() = everyNewControl(landscape = true)
}
