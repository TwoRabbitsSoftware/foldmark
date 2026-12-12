// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real touch on every tappable control of Home (plan section 5, cycle 36), clear of the bars (04, "System bars and insets"): the entries, "Open a file", each
 * entry's menu and its items, and Find file. The touch goes through the system (`input tap`), with the bars in place, and the emulator is switched to 3-button
 * navigation (and to landscape) and put back afterwards. The viewer's controls are builder-1's, in `build/m2-insets/builder-1`.
 */
@RunWith(AndroidJUnit4::class)
class HomeRealTouchInstrumentedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var current: ActivityScenario<MainActivity>? = null
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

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

    /** Waits for [tag]; when it does not come, leaves a picture of the screen and the tags that are there, so the failure can be seen. */
    private fun waitForTag(tag: String) {
        try {
            compose.waitUntil(20_000) { exists(tag) }
        } catch (e: Throwable) {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val dir = java.io.File(context.getExternalFilesDir("evidence"), "realtouch").also { it.mkdirs() }
            java.io.FileOutputStream(java.io.File(dir, "missing-$tag.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            val tags = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("has a test tag") { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.TestTag) }, useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.TestTag] }
            android.util.Log.e("FOLDMARK-REALTOUCH", "missing $tag; the tags there: $tags; foreground ${RealTouch.foregroundPackage()}")
            throw e
        }
    }

    /**
     * The touch itself is real. A control that is scrolled partly out of the list (landscape is short, and the list keeps its place) is first scrolled into view,
     * as the user would, so that the touch is at a place where the control is drawn; a control that is not in a list needs no scrolling.
     */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /** A file opened once through the app and closed again: it is on Home as a clean entry. */
    private fun listedFile(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val id = idOf(provider.address)
        waitUntil("the file is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(id)?.pageCount == 3 }
        runBlockingClose()
        return provider to id
    }

    private fun runBlockingClose() {
        compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("no document is open") { app().sessions.peek(MAIN_WINDOW) == null }
    }

    private fun waitForHome(idA: DocumentId? = null) {
        compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        compose.waitUntil(30_000) { exists(HomeTags.SCREEN) && (idA == null || exists(HomeTags.row(idA))) }
    }

    private fun waitForThePicker() = waitUntil("a system picker is in front") { RealTouch.foregroundPackage().let { it != null && it != context.packageName } }

    private fun backOutOfThePicker() {
        RealTouch.back()
        waitUntil("the app is in front again") { RealTouch.foregroundPackage() == context.packageName }
        waitForHome()
    }

    private fun openedDocument() = run {
        waitUntil("a document opened") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
        // the document screen is up (a Back before it has its Back handler would end the app, not close the document)
        compose.waitUntil(30_000) { exists(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(0)) }
        waitUntil("the document screen handles Back") { var handled = false; current?.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
        app().sessions.peek(MAIN_WINDOW)!!
    }

    private fun backToHome() {
        RealTouch.back()
        waitUntil("Home is back") { app().sessions.peek(MAIN_WINDOW) == null }
        waitForHome()
    }

    /** Every control of Home, with a real touch, under the given bars. */
    private fun everyControl(threeButton: Boolean, landscape: Boolean) {
        val (_, idA) = listedFile()
        val (gone, idB) = listedFile()
        gone.setGone(true) // B is "Not available": it offers Find file
        app().home.let { compose.blockingWithClock { it.refresh() } }

        RealTouch.withSystemBars(threeButton, landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                waitForHome(idA)
                waitUntil("the list knows that B is gone") { app().home.state.value.items.any { it.entry.id == idB && !it.available } }
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)

                // clear of the bars: the top bar's title (and its Settings and Help when they are there), the entries, each entry's menu button, Open a file. The title is
                // what the top bar's own inset keeps below the status bar and the title bar (NIT-2: removed in a mutation, this fails); an entry's menu button is what the
                // list's side insets keep out from under the side bar in 3-button landscape.
                for (tag in listOf(HomeTags.TITLE, HomeTags.OPEN_SETTINGS, HomeTags.HELP)) if (exists(tag)) RealTouch.assertClear("top bar control $tag", node(tag), safe)
                for ((what, tag) in listOf("entry A" to HomeTags.row(idA), "menu of A" to HomeTags.more(idA), "entry B" to HomeTags.row(idB), "menu of B" to HomeTags.more(idB), "Open a file" to HomeTags.OPEN_FILE)) {
                    RealTouch.assertClear(what, node(tag), safe)
                }
                // and nothing floats over an entry (tk-35fd466e3ad3): on a short window (a 360 dp phone held sideways) the floating "Open a file" lay over an entry's menu, and a tap meant for the
                // menu opened the file picker; there it is a button of the top bar now
                val openFile = node(HomeTags.OPEN_FILE).boundsInWindow
                for ((what, tag) in listOf("menu of A" to HomeTags.more(idA), "menu of B" to HomeTags.more(idB), "entry A" to HomeTags.row(idA), "entry B" to HomeTags.row(idB))) {
                    val under = node(tag).boundsInWindow
                    assertFalse("Open a file $openFile lies over the $what $under", openFile.overlaps(under))
                }

                // Open a file: the system picker comes
                tapForReal(HomeTags.OPEN_FILE)
                waitForThePicker()
                backOutOfThePicker()

                // an entry: it opens
                tapForReal(HomeTags.row(idA))
                assertEquals(idA, openedDocument().id)
                backToHome()

                // an entry's menu and its Open
                tapForReal(HomeTags.more(idA))
                waitForTag(HomeTags.SHEET_OPEN)
                compose.waitForIdle()
                Thread.sleep(600) // the sheet has finished sliding in
                RealTouch.assertClear("Open in the menu", node(HomeTags.SHEET_OPEN), safe)
                RealTouch.assertClear("Remove from list in the menu", node(HomeTags.SHEET_REMOVE), safe)
                tapForReal(HomeTags.SHEET_OPEN)
                assertEquals(idA, openedDocument().id)
                backToHome()

                // Find file, in the menu of the entry that is not available
                tapForReal(HomeTags.more(idB))
                waitForTag(HomeTags.SHEET_FIND)
                compose.waitForIdle()
                Thread.sleep(600)
                RealTouch.assertClear("Find file in the menu", node(HomeTags.SHEET_FIND), safe)
                RealTouch.assertClear("Remove from list in the menu of B", node(HomeTags.SHEET_REMOVE), safe)
                tapForReal(HomeTags.SHEET_FIND)
                waitForThePicker()
                backOutOfThePicker()

                // Remove from list: B goes (a clean entry goes without a question), then A
                tapForReal(HomeTags.more(idB))
                waitForTag(HomeTags.SHEET_REMOVE)
                compose.waitForIdle()
                Thread.sleep(600)
                tapForReal(HomeTags.SHEET_REMOVE)
                waitUntil("B is off the list") { app().home.store.entry(idB) == null }
                compose.waitUntil(20_000) { !exists(HomeTags.row(idB)) }
                tapForReal(HomeTags.more(idA))
                waitForTag(HomeTags.SHEET_REMOVE)
                compose.waitForIdle()
                Thread.sleep(600)
                tapForReal(HomeTags.SHEET_REMOVE)
                waitUntil("A is off the list") { app().home.store.entry(idA) == null }

                // the first-run screen: its Open a file, clear of the bars too
                compose.waitUntil(20_000) { exists(HomeTags.EMPTY) }
                compose.waitForIdle()
                // the first-run screen scrolls (landscape is short): the button is scrolled to, then it must be clear of the bars
                runCatching { compose.onNodeWithTag(HomeTags.OPEN_FILE, useUnmergedTree = true).performScrollTo() }
                compose.waitForIdle()
                RealTouch.assertClear("Open a file on the first-run screen", node(HomeTags.OPEN_FILE), safe)
                tapForReal(HomeTags.OPEN_FILE)
                waitForThePicker()
                backOutOfThePicker()
            }
        }
    }

    @Test fun everyControlOfHomeWorksWithARealTouchWithThreeButtonNavigationInPortrait() = everyControl(threeButton = true, landscape = false)

    @Test fun everyControlOfHomeWorksWithARealTouchWithThreeButtonNavigationInLandscape() = everyControl(threeButton = true, landscape = true)

    @Test fun everyControlOfHomeWorksWithARealTouchWithGestureNavigationInPortrait() = everyControl(threeButton = false, landscape = false)

    // ---------------------------------------------------------------- the refusal of Find file (cycle 38): its OK, with a real touch

    /** An entry whose file is gone, with unsaved changes, and another file that has a document of its own with unsaved changes: Find file onto it is refused. */
    private fun refusalOfFindFile(landscape: Boolean) {
        val (aProvider, idU) = listedFile()
        val (bProvider, idV) = listedFile()
        for (id in listOf(idU, idV)) compose.blockingWithClock { app().editLedgers.forDocument(id).append(com.tworabbitssoftware.foldmark.core.model.EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        aProvider.setGone(true)
        compose.blockingWithClock { app().home.refresh() }
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                waitForHome()
                val item = app().home.state.value.items.first { it.entry.id == idU }
                // what the picker's result does: Find file onto V's file
                assertEquals(FindFileResult.Refused, compose.blockingWithClock { app().home.findFile(MAIN_WINDOW, item, Uri.parse(bProvider.address)) })
                waitForTag(HomeTags.FIND_REFUSED_OK)
                compose.waitForIdle()
                Thread.sleep(500)
                val safe = RealTouch.safeArea(scenario)
                RealTouch.assertClear("OK on the refusal", node(HomeTags.FIND_REFUSED_OK), safe)
                assertTrue(
                    "04's sentence",
                    compose.onAllNodes(androidx.compose.ui.test.hasText("This file already has unsaved changes or an unfinished save in Foldmark. Open it from Home to finish them first."), useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty(),
                )
                tapForReal(HomeTags.FIND_REFUSED_OK)
                compose.waitUntil(20_000) { !exists(HomeTags.FIND_REFUSED_OK) }
                assertFalse(app().home.findRefused.value)
                assertEquals("nothing moved", aProvider.address, app().registry.entry(idU)!!.address)
            }
        }
    }

    @Test fun theRefusalOfFindFileHasAnOkThatARealTouchReachesWithThreeButtonNavigationInPortrait() = refusalOfFindFile(landscape = false)

    @Test fun theRefusalOfFindFileHasAnOkThatARealTouchReachesWithThreeButtonNavigationInLandscape() = refusalOfFindFile(landscape = true)
}
