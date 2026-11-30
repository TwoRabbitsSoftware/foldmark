// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private typealias Nav = SystemBarsEnvironment.Nav

private typealias Bars = SystemBarsEnvironment.Bars

/**
 * Spec 04, "System bars and insets" (the architect's M1 MIN-1): every control stays clear of the navigation bar (gesture or 3-button), of a side bar in
 * landscape and of a cutout, and **a real touch reaches it**: semantic clicks do not touch the screen, so a covered control passes them (the Save-button bug).
 *
 * The system is put into 3-button navigation and into landscape by the test (and put back after, also when it fails). The checks are: the control's bounds do not
 * overlap the bars' rectangle (what the window reports for the system bars and the display cutout), and an input event at its centre does what the control does.
 */
@RunWith(AndroidJUnit4::class)
class ControlsClearOfSystemBarsTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, if a test runs 2 minutes (viewer-flakes), and the idle wait bounded: a hang fails in 20 s with the dump (tk-f42c2aa7c944). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private val env = SystemBarsEnvironment()

    private fun shell(command: String): String = env.shell(command)

    private fun waitUntil(what: String, millis: Long = 30_000, condition: () -> Boolean) = env.waitUntil(what, millis, condition)

    private fun setNav(nav: Nav) = env.setNav(nav)

    private fun setLandscape(on: Boolean) = env.setLandscape(on)

    @Before fun setUp() {
        resetApp(compose)
        assumeTrue("the 3-button overlay exists on this image", env.hasThreeButtonOverlay())
        env.begin()
    }

    /** The system goes back to what it was, also when a test failed (the team's rule 2), and the run fails if it did not (navigation mode, rotation, auto-rotate). */
    @After fun tearDown() {
        try {
            env.end()
        } finally {
            resetApp(compose)
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Waits; a timeout carries the semantics tree, so a failed run says what was on the screen. */
    private fun waitFor(timeoutMillis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString(1500) }.getOrDefault("(no tree)")
            throw AssertionError("${e.message}; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} :: ${tree.take(900)}", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun boundsOf(node: SemanticsNodeInteraction): Rect {
        val n = node.fetchSemanticsNode()
        return Rect(
            n.positionOnScreen.x.roundToInt(), n.positionOnScreen.y.roundToInt(),
            (n.positionOnScreen.x + n.size.width).roundToInt(), (n.positionOnScreen.y + n.size.height).roundToInt(),
        )
    }

    private fun bars(scenario: ActivityScenario<MainActivity>): Bars {
        var result: Bars? = null
        scenario.onActivity { activity -> result = env.bars(activity) }
        return result!!
    }

    private fun assertClear(what: String, control: Rect, b: Bars, top: Boolean = false) = env.assertClear(what, control, b, top)

    private fun tap(r: Rect) = env.tap(r)

    private fun pointOnPlain(word: String): Pair<Float, Float> {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "bars-test"))
        val document = Document.openDocument(copy.path)
        try {
            val hit = document.loadPage(0).search(word).first().first()
            return Pair((hit.ul_x + hit.ur_x + hit.ll_x + hit.lr_x) / 4f, (hit.ul_y + hit.ur_y + hit.ll_y + hit.lr_y) / 4f)
        } finally {
            document.destroy()
            copy.delete()
        }
    }

    /** Opens a document, makes one highlight with real touches, and checks every control that appears on the way. */
    private fun everyControlOfTheDocumentScreen(nav: Nav, landscape: Boolean) {
        setNav(nav)
        setLandscape(landscape)
        val plain = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", plain)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            val b = bars(scenario)
            val where = "${nav.name}, ${if (landscape) "landscape" else "portrait"}: "

            // a long press on a word, then the Highlight button (bottom centre): clear of the bars, and a real touch highlights
            val size = compose.blockingWithClock { session.pageSize(0) }
            val (xPt, yPt) = pointOnPlain("Plain")
            // where the word is on the screen NOW: read again for each long press, since a page that is still settling is not where it was a moment ago
            fun wordOnScreen(): Pair<Float, Float> {
                val pageNode = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
                val scale = pageNode.size.width / size.widthPt
                return Pair(pageNode.positionOnScreen.x + xPt * scale, pageNode.positionOnScreen.y + yPt * scale)
            }
            // not waited for: the Compose test clock must tick while the finger is down, or the long press never times out (a blocking shell call stops the clock)
            fun longPress() {
                val (x, y) = wordOnScreen()
                android.util.Log.i("FOLDMARK-TOUCH", "long press at ${x.roundToInt()},${y.roundToInt()}")
                val pressEnds = System.currentTimeMillis() + 1_800
                instrumentation.uiAutomation.executeShellCommand("input swipe ${x.roundToInt()} ${y.roundToInt()} ${x.roundToInt()} ${y.roundToInt()} 1500").close()
                waitFor(8_000) { present(HIGHLIGHT_ACTION) || System.currentTimeMillis() >= pressEnds + 3_000 }
                waitFor { System.currentTimeMillis() >= pressEnds } // the finger is up before the next touch: a tap while it is down would be a second finger
            }
            longPress()
            // the first long press after the system was switched can be lost while the screen is still settling (the sign check's NIT-2): again, at most three more times, each at the place the
            // word has now; every repeat is logged (FOLDMARK-TOUCH). A long press on a word that is already selected only selects it again, so repeating it is safe (viewer-flakes: once in a long
            // suite both of the two tries were lost and the test timed out after 40 s). The long press opens SH-07's menu: its Highlight row is what shows the press took (WO-16).
            var repeats = 0
            while (!present(HIGHLIGHT_ACTION) && repeats < 3) {
                repeats++
                android.util.Log.w("FOLDMARK-TOUCH", "no Highlight row of SH-07's menu after the long press: repeat $repeats of 3")
                TouchRetry.lost("long press for SH-07 menu", 1, "repeat $repeats of 3")
                longPress()
            }
            waitFor { present(HIGHLIGHT_ACTION) }
            val highlight = boundsOf(compose.onNodeWithTag(HIGHLIGHT_ACTION))
            assertClear("$where the Highlight button", highlight, b)
            tap(highlight)
            try {
                waitFor(15_000) { session.edits.unsavedCount.value == 1 }
            } catch (e: AssertionError) {
                throw AssertionError("a real touch at ${highlight.centerX()}, ${highlight.centerY()} did not highlight; the button is still there: ${present(HIGHLIGHT_ACTION)}; unsaved ${session.edits.unsavedCount.value}; $b", e)
            }

            // the Document menu button (top end): clear of a side bar or a cutout, and a real touch opens the menu
            RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
            val menuButton = boundsOf(compose.onNodeWithTag(MenuTags.BUTTON))
            assertClear("$where the Document menu button", menuButton, b, top = true)
            tap(menuButton)
            waitFor { present(MenuTags.MENU) }
            // a row of the menu: clear, and a real touch changes the zoom
            val zoomIn = boundsOf(compose.onNodeWithTag(MenuTags.ZOOM_IN))
            assertClear("$where the Zoom in row", zoomIn, b, top = true)
            val zoomBefore = session.place.value.zoom
            tap(zoomIn)
            waitFor { session.place.value.zoom > zoomBefore + 0.1f }
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { !present(MenuTags.MENU) }

            // a dialog (D-11, placed by the system in its own window; no menu row opens it yet, so the controller does): both buttons clear, and a real touch on
            // Cancel closes it with the change still there
            app().recoveryOf(MAIN_WINDOW)!!.onDiscardTapped()
            waitFor { present(RecoveryTags.button("cancel")) }
            assertClear("$where the dialog's Cancel button", boundsOf(compose.onNodeWithTag(RecoveryTags.button("cancel"))), b, top = true)
            assertClear("$where the dialog's Discard button", boundsOf(compose.onNodeWithTag(RecoveryTags.button("discard"))), b, top = true)
            tap(boundsOf(compose.onNodeWithTag(RecoveryTags.button("cancel"))))
            waitFor { !present(RecoveryTags.button("cancel")) }
            assertEquals("Cancel kept the change", 1, session.edits.unsavedCount.value)

            // the save status line (below the bars) and its Save button: clear of a side bar, and a real touch saves
            waitFor { present(RecoveryTags.SAVE_BUTTON) }
            val save = boundsOf(compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON))
            assertClear("$where the Save button", save, b, top = true)
            val status = boundsOf(compose.onNodeWithTag(RecoveryTags.STATUS))
            assertClear("$where the save status line", status, b, top = true)
            tap(save)
            waitFor(60_000) { provider.bytes().size > plain.size }
            assertEquals("the saved file starts with the old file's bytes", plain.toList(), provider.bytes().copyOf(plain.size).toList())
            waitFor(60_000) { session.edits.unsavedCount.value == 0 } // the save ends (Match, swap) a moment after the copy
        }
    }

    /**
     * A document that opens read-only: it had a saved highlight, then its working copy was lost, so it is reopened on the user's file, unreplayed, read-only (the
     * recipe of IntegrationInstrumentedTest). Returns the provider's address.
     */
    private fun readOnlyDocumentAddress(): String {
        val plain = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", plain)
        val uri = android.net.Uri.parse(provider.address)
        val id = com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.idOf(com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.of(provider.address))
        val ledger = app().editLedgers.forDocument(id)
        app().openDocument(MAIN_WINDOW, uri)
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        val (xPt, yPt) = pointOnPlain("Plain")
        val range = compose.blockingWithClock { session.wordAt(0, xPt, yPt) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
        compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
        val gone = ledger.workingCopy()!!
        compose.blockingWithClock {
            session.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
        assertTrue("the working copy is lost", gone.delete())
        return provider.address
    }

    /**
     * Spec 04, "Notices": a lasting **Read-only** sign stands in the save status line (the real top bar comes later), so the reader always knows why Save and
     * Highlight are not there. It is below the bars and clear of a side bar, TalkBack reads it, and Highlight stays hidden.
     */
    private fun theReadOnlySign(nav: Nav, landscape: Boolean) {
        setNav(nav)
        setLandscape(landscape)
        val address = readOnlyDocumentAddress()
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            assertTrue("the document is read-only", session.readOnly.value)
            val b = bars(scenario)
            val where = "${nav.name}, ${if (landscape) "landscape" else "portrait"}: "
            // the read-only note is up first (and the sign is not: the note says it); a real touch on its OK closes it, and then the lasting sign stays
            waitFor { present(ViewerTags.READ_ONLY) }
            assertTrue("the sign waits for the note to be closed", !present(NavigationTags.READ_ONLY_SIGN))
            val ok = boundsOf(compose.onNodeWithTag(OpeningTags.READ_ONLY_OK))
            assertClear("$where the read-only note's OK", ok, b, top = true)
            tap(ok)
            waitFor { !present(ViewerTags.READ_ONLY) }
            RealTouch.showBarsWhenTheWindowIsShort(compose) // the sign is in the top bar, and landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
            waitFor { present(NavigationTags.READ_ONLY_SIGN) }
            compose.onNodeWithTag(NavigationTags.READ_ONLY_SIGN).assertTextEquals("Read-only")
            compose.onNodeWithTag(NavigationTags.READ_ONLY_SIGN).assertContentDescriptionEquals(
                context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.topbar_read_only_spoken),
            )
            assertClear("$where the Read-only sign", boundsOf(compose.onNodeWithTag(NavigationTags.READ_ONLY_SIGN)), b, top = true)
            assertTrue("no Save button in a read-only document", !present(RecoveryTags.SAVE_BUTTON))
            compose.checkAccessibility() // below Android 14 this does nothing; TalkBack reads the sign as the text node it is
            // a real long press on a word: no Highlight button appears (it is hidden for a read-only document), the sign stays
            val size = compose.blockingWithClock { session.pageSize(0) }
            val (xPt, yPt) = pointOnPlain("Plain")
            val pageNode = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val scale = pageNode.size.width / size.widthPt
            val x = pageNode.positionOnScreen.x + xPt * scale
            val y = pageNode.positionOnScreen.y + yPt * scale
            val pressEnds = System.currentTimeMillis() + 2_500
            instrumentation.uiAutomation.executeShellCommand("input swipe ${x.roundToInt()} ${y.roundToInt()} ${x.roundToInt()} ${y.roundToInt()} 1500").close()
            waitFor { System.currentTimeMillis() >= pressEnds }
            assertTrue("Highlight stays unavailable (the menu's row, if shown, is disabled)", compose.onAllNodesWithTag(HIGHLIGHT_ACTION).fetchSemanticsNodes().all { androidx.compose.ui.semantics.SemanticsProperties.Disabled in it.config })
            assertTrue("and the sign stays", present(NavigationTags.READ_ONLY_SIGN))
        }
    }

    /** A document of four pages, shown by the real Activity in the system state the test has set up. */
    private fun withFourPages(block: (scenario: ActivityScenario<MainActivity>, session: com.tworabbitssoftware.foldmark.core.session.DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 4))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            block(scenario, session)
        }
    }

    /**
     * Spec 04: page text never stays under a bar. With a bar at a side (3-button navigation in landscape) "Fit width" fits the width **inside** the bars, so page 1's
     * drawn right (and left) edge is inside the safe area; the same after Zoom in and Fit width again, each with a real touch.
     */
    private fun fitWidthStaysInsideTheSideBars(nav: Nav) {
        setNav(nav)
        setLandscape(true)
        withFourPages { scenario, session ->
            val b = bars(scenario)
            val where = "${nav.name}, landscape: "
            android.util.Log.i("BARS", "${where}$b named left=${b.namedLeft} right=${b.namedRight}")
            assumeTrue("${where}this window has no side bar (the unfolded fold has its bar at the bottom), so the test would prove nothing here ($b)", b.namedLeft + b.namedRight > 0)
            fun assertFitsInside(moment: String) {
                waitFor { abs(session.place.value.zoom - 1f) < 0.02f }
                val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
                val safe = b.safe()
                assertTrue("$where$moment page 1's right edge ${page.right} is under the bar: the safe area ends at ${safe.right} ($b)", page.right <= safe.right + 1)
                assertTrue("$where$moment page 1's left edge ${page.left} is under the bar: the safe area starts at ${safe.left} ($b)", page.left >= safe.left - 1)
                // Exactly the window's width minus the part of a bar that is inside the window (edge to edge: the safe width; on Android 10 the window is already beside the bar)
                assertTrue("$where$moment page 1 is ${page.width()} px wide ($page), Fit width is the safe width ${safe.width()} px ($b)", abs(page.width() - safe.width()) <= 2)
            }
            assertFitsInside("at the start:")
            RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
            tap(boundsOf(compose.onNodeWithTag(MenuTags.BUTTON)))
            waitFor { present(MenuTags.MENU) }
            tap(boundsOf(compose.onNodeWithTag(MenuTags.ZOOM_IN)))
            waitFor { session.place.value.zoom > 1.1f }
            tap(boundsOf(compose.onNodeWithTag(MenuTags.ZOOM_FIT)))
            assertFitsInside("after Zoom in and Fit width:")
        }
    }

    /**
     * Spec 04: scrolled to the end, the last page's bottom is above the bottom bar (3-button navigation or the gesture bar), so the last words can be read; real swipes
     * scroll, and the test waits until the list has stopped.
     */
    private fun theLastPageEndsAboveTheBottomBar(nav: Nav, landscape: Boolean) {
        setNav(nav)
        setLandscape(landscape)
        withFourPages { scenario, _ ->
            val b = bars(scenario)
            val where = "${nav.name}, ${if (landscape) "landscape" else "portrait"}: "
            val safe = b.safe()
            // not at the middle: the page pill stands at the bottom centre and the scrubber at the end edge, and a swipe that starts on them is theirs, not the list's
            val x = safe.left + (safe.right - safe.left) / 4
            // the list has stopped when the places of all pages in view are the same twice, 900 ms apart (a page that is composed ahead but not placed yet has no real place,
            // so the last page alone cannot tell)
            var last = ""
            var stable = 0
            var rounds = 0
            while (stable < 2) {
                if (++rounds > 80) throw AssertionError("${where}the list never stopped at the end: $last")
                shell("input swipe $x ${safe.bottom - 60} $x ${b.window.top + b.top + 200} 150")
                Thread.sleep(900) // the fling settles
                val now = (0..3).joinToString { i -> if (present(ViewerTags.page(i))) boundsOf(compose.onNodeWithTag(ViewerTags.page(i))).toString() else "-" }
                if (now == last) stable++ else stable = 0
                last = now
            }
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(3)))
            assertTrue("${where}the last page ends at ${page.bottom}, under the bottom bar: the safe area ends at ${safe.bottom} ($b; $last)", page.bottom <= safe.bottom + 2)
            assertTrue("${where}the last page's end is ${page.bottom}, far above the safe bottom ${safe.bottom}: the list stopped too early ($last)", page.bottom >= safe.bottom - 40)
        }
    }

    /**
     * A document with a **pending save**: a Save killed part-way through the copy, then the working copy lost, so it opens read-only with "Not saved: the file may be
     * incomplete" and the Resolve button (the recipe of IntegrationInstrumentedTest). Returns the provider's address.
     */
    private fun pendingSaveAddress(): String {
        val plain = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", plain)
        val uri = android.net.Uri.parse(provider.address)
        val id = com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.idOf(com.tworabbitssoftware.foldmark.data.files.DocumentIdentity.of(provider.address))
        val ledger = app().editLedgers.forDocument(id)
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        app().saveObserver = object : com.tworabbitssoftware.foldmark.data.save.SaveObserver {
            override fun progress(stage: String, done: Long, total: Long) {
                if (armed.get() && stage == "save-copy" && done > 0) throw com.tworabbitssoftware.foldmark.testing.scenarios.Crash("killed in the middle of the copy to the user's file")
            }
        }
        app().openDocument(MAIN_WINDOW, uri)
        waitUntil("the session is open") { app().sessions.peek(MAIN_WINDOW)?.state?.value is com.tworabbitssoftware.foldmark.core.session.SessionState.Open }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        val (xPt, yPt) = pointOnPlain("Plain")
        val range = compose.blockingWithClock { session.wordAt(0, xPt, yPt) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
        armed.set(true)
        try {
            compose.blockingWithClock { app().saverOf(MAIN_WINDOW)!!.save() }
            error("expected a kill")
        } catch (_: com.tworabbitssoftware.foldmark.testing.scenarios.Crash) {
        }
        armed.set(false)
        // the fixture is small, so the whole file went out in the first chunk: make it what a copy that did not finish leaves (neither version, still openable)
        provider.replaceExternally(provider.bytes() + ByteArray(16) { ' '.code.toByte() }, keepTime = true)
        val gone = ledger.workingCopy()!!
        compose.blockingWithClock {
            session.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
        assertTrue("the working copy is lost", gone.delete())
        app().saveObserver = com.tworabbitssoftware.foldmark.data.save.SaveObserver.None
        return provider.address
    }

    /** Taps a control when its bounds are the same twice in a row: a touch while something is still moving (a fling, a dialog opening) can miss it. */
    private fun tapWhenStill(tag: String) {
        var last = boundsOf(compose.onNodeWithTag(tag))
        var rounds = 0
        while (true) {
            Thread.sleep(300)
            val now = boundsOf(compose.onNodeWithTag(tag))
            if (now == last) break
            last = now
            if (++rounds > 20) throw AssertionError("the control $tag never came to rest: $now")
        }
        tap(last)
    }

    /**
     * Spec 04: the Resolve button of the save status line is clear of the bars and a real touch on it opens "The last save did not finish"; its button is clear and a real touch closes it.
     * Since WO-10 (S-01, F-70) a file whose save did not finish shows that dialog AT ONCE, over the document: its button is checked and touched first (closing it
     * leaves the status line), then Resolve brings it back.
     */
    private fun resolveReachesItsDialog(nav: Nav, landscape: Boolean) {
        setNav(nav)
        setLandscape(landscape)
        val address = pendingSaveAddress()
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            // (not `onRoot()`: with the dialog shown at once there are two windows, and the one root it asks for is not there)
            waitFor { present(RecoveryTags.RESOLVE) || present(RecoveryTags.button("close")) }
            val b = bars(scenario)
            val where = "${nav.name}, ${if (landscape) "landscape" else "portrait"}: "
            if (present(RecoveryTags.button("close"))) {
                // the dialog shown at once
                assertClear("$where the pending-save dialog's OK button (shown at once)", boundsOf(compose.onNodeWithTag(RecoveryTags.button("close"))), b, top = true)
                tapWhenStill(RecoveryTags.button("close"))
                waitFor { !present(RecoveryTags.button("close")) }
                waitFor { present(RecoveryTags.RESOLVE) }
            }
            assertClear("$where the Resolve button", boundsOf(compose.onNodeWithTag(RecoveryTags.RESOLVE)), b, top = true)
            tap(boundsOf(compose.onNodeWithTag(RecoveryTags.RESOLVE)))
            waitFor { present(RecoveryTags.button("save-a-copy")) }
            // The buttons are in view without a scroll (INV-1: the way back is never hidden): the first, safe one and the last are inside the dialog's own bounds
            val dialog = boundsOf(compose.onNodeWithTag("d17-read-only"))
            android.util.Log.i("BARS", "${where}dialog $dialog; save-a-copy ${boundsOf(compose.onNodeWithTag(RecoveryTags.button("save-a-copy")))}; close ${boundsOf(compose.onNodeWithTag(RecoveryTags.button("close")))}; window ${b.window}")
            for (id in listOf("save-a-copy", "close")) {
                val button = boundsOf(compose.onNodeWithTag(RecoveryTags.button(id)))
                assertTrue("$where the pending-save dialog's $id button $button is not inside the dialog $dialog: it is below the fold", dialog.contains(button))
                assertClear("$where the pending-save dialog's $id button", button, b, top = true)
            }
            // a real touch on the first button asks for the picker (the test stands in for the Activity's launcher, so no system picker opens)
            val launched = java.util.concurrent.CopyOnWriteArrayList<String>()
            val pickers = app().pickerRequests(MAIN_WINDOW)
            val token = pickers.attach({ launched += it }, {})
            tapWhenStill(RecoveryTags.button("save-a-copy"))
            waitFor { launched.isNotEmpty() }
            pickers.cancelAll()
            pickers.detach(token)
            tapWhenStill(RecoveryTags.button("close"))
            waitFor { !present(RecoveryTags.button("close")) }
            assertTrue("the status line is still there with its Resolve button", present(RecoveryTags.RESOLVE))
        }
    }

    // ---------------------------------------------------------------- the combinations

    @Test fun withThreeButtonNavigationInPortraitEveryControlIsClearAndATouchReachesIt() = everyControlOfTheDocumentScreen(Nav.THREE_BUTTON, landscape = false)

    @Test fun withThreeButtonNavigationInLandscapeEveryControlIsClearAndATouchReachesIt() = everyControlOfTheDocumentScreen(Nav.THREE_BUTTON, landscape = true)

    @Test fun withGestureNavigationInLandscapeEveryControlIsClearAndATouchReachesIt() = everyControlOfTheDocumentScreen(Nav.GESTURE, landscape = true)

    @Test fun aReadOnlyDocumentShowsTheReadOnlySignWithThreeButtonNavigationInPortrait() = theReadOnlySign(Nav.THREE_BUTTON, landscape = false)

    @Test fun aReadOnlyDocumentShowsTheReadOnlySignWithThreeButtonNavigationInLandscape() = theReadOnlySign(Nav.THREE_BUTTON, landscape = true)

    @Test fun withThreeButtonNavigationInLandscapeFitWidthKeepsPageTextOutOfTheSideBar() = fitWidthStaysInsideTheSideBars(Nav.THREE_BUTTON)

    @Test fun withThreeButtonNavigationInPortraitTheLastPageEndsAboveTheBar() = theLastPageEndsAboveTheBottomBar(Nav.THREE_BUTTON, landscape = false)

    @Test fun withGestureNavigationInPortraitTheLastPageEndsAboveTheBar() = theLastPageEndsAboveTheBottomBar(Nav.GESTURE, landscape = false)

    @Test fun withThreeButtonNavigationInLandscapeTheLastPageEndsAboveTheBar() = theLastPageEndsAboveTheBottomBar(Nav.THREE_BUTTON, landscape = true)

    @Test fun withThreeButtonNavigationInPortraitResolveIsClearAndATouchReachesItsDialog() = resolveReachesItsDialog(Nav.THREE_BUTTON, landscape = false)

    @Test fun withThreeButtonNavigationInLandscapeResolveIsClearAndATouchReachesItsDialog() = resolveReachesItsDialog(Nav.THREE_BUTTON, landscape = true)
}
