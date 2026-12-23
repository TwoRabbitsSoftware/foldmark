// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.tworabbitssoftware.foldmark.feature.forms.FormTags
import com.tworabbitssoftware.foldmark.feature.forms.FormsController
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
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

    /**
     * The Document menu is a list that scrolls when the window is short (a phone held sideways, under 480 dp): a row can be laid out inside the window and still be below the part of the menu that
     * is shown, and a touch there lands on the page behind the menu. A person drags the menu with a finger until the row is in view. This does that, with real swipes (the same system input as
     * a finger), until the row is whole inside the menu's visible part, and returns the row's bounds then. It fails when the row never gets there.
     */
    private fun scrollMenuTo(where: String, tag: String): Rect {
        var last = ""
        for (attempt in 0..8) {
            val menu = boundsOf(compose.onNodeWithTag(MenuTags.MENU))
            val row = boundsOf(compose.onNodeWithTag(tag))
            last = "the menu shows $menu, the row $tag is at $row"
            if (menu.contains(row)) return row
            val x = menu.left + menu.width() / 2
            val near = (menu.height() * 0.2f).roundToInt()
            val below = row.bottom > menu.bottom
            val from = if (below) menu.bottom - near else menu.top + near
            val to = if (below) menu.top + near else menu.bottom - near
            shell("input swipe $x $from $x $to 400")
            compose.waitForIdle()
            Thread.sleep(700) // a drag that ends with some speed carries on a little
        }
        throw AssertionError("${where}the finger could not bring $tag into the visible part of the menu: $last")
    }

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
            // the menu of a short window scrolls: Zoom in is brought into view with a finger, as a person does, and must then be inside the part of the menu that is shown
            val zoomIn = scrollMenuTo(where, MenuTags.ZOOM_IN)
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
            // the note itself, not only its OK, is clear of the status bar (narrow-360, finding G: in landscape its text ran across the clock)
            assertClear("$where the read-only note", boundsOf(compose.onNodeWithTag(ViewerTags.READ_ONLY)), b, top = true)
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
            tap(scrollMenuTo(where, MenuTags.ZOOM_IN)) // the menu of a short window scrolls: a finger brings the row into view first
            waitFor { session.place.value.zoom > 1.1f }
            tap(scrollMenuTo(where, MenuTags.ZOOM_FIT))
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
                // it starts 200 px above the safe bottom: from 60 px, on the 360 dp phone with gesture navigation, the swipe was the system's own Home gesture (recents took the focus, narrow-360)
                shell("input swipe $x ${safe.bottom - 200} $x ${b.window.top + b.top + 200} 150")
                Thread.sleep(900) // the fling settles
                val now = (0..3).joinToString { i -> if (present(ViewerTags.page(i))) boundsOf(compose.onNodeWithTag(ViewerTags.page(i))).toString() else "-" }
                if (now == last) stable++ else stable = 0
                last = now
            }
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(3)))
            // the list ends the page pill's room above the safe bottom, so the last page scrolls clear of the pill (ee0d0682, the reviewer's NIT-1 of rq-decb7d907422; the viewer's pagePillRoom): its
            // 12 dp margin, its height (48 dp, or the 24 sp of its text at a large font size when that is more) and 8 dp. This test had kept the end at the safe bottom (narrow-360, the last-page tests).
            val metrics = context.resources.displayMetrics
            val pillRoom = ((12f + 8f) * metrics.density + maxOf(48f * metrics.density, android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 24f, metrics))).roundToInt()
            // the bars as they are NOW, with the list at rest: the app laid its end out from the bars of this moment, not of the one before the swipes (on `pdf-pixelfold` the launcher, which draws the
            // taskbar, crashes and comes back, so the bar comes and goes: the page ended where it does with no bar, 158 px under the end worked out from the bar read at the start; tk-df2c6995ee0e)
            val atRest = bars(scenario)
            val safeAtRest = atRest.safe()
            val reads = if (atRest.toString() == b.toString()) "$atRest" else "with the list at rest: $atRest; before the swipes: $b"
            val end = safeAtRest.bottom - pillRoom
            assertTrue("${where}the last page ends at ${page.bottom}, under the page pill's room: the safe area ends at ${safeAtRest.bottom}, the pill's room ($pillRoom px) at $end ($reads; $last)", page.bottom <= end + 2)
            assertTrue("${where}the last page's end is ${page.bottom}, far above the page pill's room at $end (the safe bottom ${safeAtRest.bottom} less $pillRoom px): the list stopped too early ($reads; $last)", page.bottom >= end - 40)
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

    /**
     * Android 10 held sideways opened a Document menu that is taller than the window from the very top of the screen, with its first row under the status bar (tk-0572897195e6; builder-1's
     * lesson). The menu of a changed document (the tallest there is on a PDF) stays inside the area clear of the bars, and so does each of its rows once scrolled into view; the same for
     * "More tools" of annotate mode's slim strip.
     */
    private fun theTallMenusStayClearOfTheBars(nav: Nav) {
        setNav(nav)
        setLandscape(true)
        val plain = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", plain)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            val (xPt, yPt) = pointOnPlain("Plain")
            val range = compose.blockingWithClock { session.wordAt(0, xPt, yPt) }!!
            compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
            waitFor { session.edits.unsavedCount.value == 1 }
            val b = bars(scenario)
            val where = "${nav.name}, landscape: "
            RealTouch.showBarsWhenTheWindowIsShort(compose)
            tap(boundsOf(compose.onNodeWithTag(MenuTags.BUTTON)))
            waitFor { present(MenuTags.MENU) }
            Thread.sleep(500) // the menu has finished growing
            saveScreenshot("tall-document-menu-sideways")
            assertClear("$where the Document menu", boundsOf(compose.onNodeWithTag(MenuTags.MENU)), b, top = true)
            val rows = listOf(MenuTags.ZOOM_IN) + com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.entries.map { MenuTags.row(it) }.filter { present(it) }
            assertTrue("$where the menu of a changed document has rows beside Zoom: $rows", rows.size >= 4)
            for (tag in rows) {
                // brought into view with a finger, as a person does (not by a semantic scroll), and then whole inside the part of the menu that is shown, and clear of the bars
                val row = scrollMenuTo(where, tag)
                assertClear("$where the menu's $tag", row, b, top = true)
            }
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { !present(MenuTags.MENU) }
            // annotate mode in a short window: the slim strip's "More tools" is a menu of its own
            RealTouch.showBarsWhenTheWindowIsShort(compose)
            compose.enterAnnotateModeThroughTheMenu(real = true)
            // which annotate mode comes is the window's size: under 480 dp tall the slim strip, whose "More tools" is a menu of its own; a taller window (the unfolded fold, held sideways too) gets the rail beside
            // the page, which holds every tool itself and has no such menu (tk-dbb78c7a2a9d: this test waited for "More tools" there and failed)
            waitFor { present(AnnotateTags.MORE_TOOLS) || present(AnnotateTags.RAIL) }
            if (present(AnnotateTags.RAIL)) {
                assertEveryToolOfTheRailIsClear(where, b)
                return@use
            }
            tap(boundsOf(compose.onNodeWithTag(AnnotateTags.MORE_TOOLS)))
            waitFor { present(AnnotateTags.MORE_PANEL) }
            Thread.sleep(500)
            saveScreenshot("more-tools-sideways")
            assertClear("$where More tools", boundsOf(compose.onNodeWithTag(AnnotateTags.MORE_PANEL)), b, top = true)
            // and it is a panel one can use, not a sliver clear of the bars: every tool in it, brought into view, is whole
            val tools = compose.onAllNodes(hasAnyAncestor(hasTestTag(AnnotateTags.MORE_PANEL)) and hasClickAction())
            val count = tools.fetchSemanticsNodes().size
            assertTrue("$where More tools lists the tools in two columns: $count", count > 4)
            for (i in 0 until count) {
                tools[i].performScrollTo()
                compose.waitForIdle()
                val tool = tools[i].fetchSemanticsNode()
                assertTrue("$where tool ${i + 1} of More tools is whole: ${tool.size.height} px of it, ${tool.boundsInRoot.height} px in view", tool.boundsInRoot.height >= tool.size.height - 1)
            }
        }
    }

    /** Annotate mode's rail of tools (a window 480 dp tall or more): each tool in it is whole and clear of the bars. */
    private fun assertEveryToolOfTheRailIsClear(where: String, b: Bars) {
        Thread.sleep(500)
        saveScreenshot("annotate-rail-sideways")
        val tools = compose.onAllNodes(hasAnyAncestor(hasTestTag(AnnotateTags.RAIL)) and hasClickAction())
        val count = tools.fetchSemanticsNodes().size
        assertTrue("$where the rail holds the tools: $count", count > 4)
        for (i in 0 until count) {
            val tool = tools[i].fetchSemanticsNode()
            assertTrue("$where tool ${i + 1} of the rail is whole: ${tool.size.height} px of it, ${tool.boundsInRoot.height} px in view", tool.boundsInRoot.height >= tool.size.height - 1)
            assertClear("$where tool ${i + 1} of the rail", boundsOf(tools[i]), b, top = true)
        }
    }

    /** The zoom once it has stopped changing (three looks, 250 ms apart, the same). */
    private fun settledZoom(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession): Float {
        var last = -1f
        var same = 0
        val end = System.currentTimeMillis() + 10_000
        while (same < 3 && System.currentTimeMillis() < end) {
            val now = session.place.value.zoom
            same = if (abs(now - last) < 0.001f) same + 1 else 0
            last = now
            Thread.sleep(250)
        }
        return last
    }

    /**
     * What a person meets with the Document menu on a phone held sideways, with a change made (the tallest menu a PDF has): the menu is longer than the window, so it scrolls. The test records, in the log and in
     * screenshots, which rows are inside the part of the menu that is shown when it opens; then drags the menu with a finger to Zoom in, Fit width, Zoom out and the last row, each of which must come whole into
     * view and clear of the bars; and Zoom in, Fit width and Zoom out must each do their work with a real touch once in view. (0.9.3: the "Bookmark this page" row made the menu longer, and the Zoom row
     * began below the part that is shown; a test that tapped where the row would be, without scrolling, changed no zoom.)
     */
    private fun aPersonCanScrollTheSidewaysMenuToEveryRow(nav: Nav) {
        setNav(nav)
        setLandscape(true)
        val plain = context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() }
        val provider = DeviceProvider(context, "normal", plain)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            val (xPt, yPt) = pointOnPlain("Plain")
            val range = compose.blockingWithClock { session.wordAt(0, xPt, yPt) }!!
            compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
            waitFor { session.edits.unsavedCount.value == 1 }
            val b = bars(scenario)
            val where = "${nav.name}, landscape: "
            val tag = nav.name.lowercase()
            RealTouch.showBarsWhenTheWindowIsShort(compose)
            tap(boundsOf(compose.onNodeWithTag(MenuTags.BUTTON)))
            waitFor { present(MenuTags.MENU) }
            Thread.sleep(500)
            // every row there is, in the order they are laid out (the order of the menu from top to bottom)
            val all = (listOf(MenuTags.ZOOM_OUT, MenuTags.ZOOM_FIT, MenuTags.ZOOM_IN) +
                com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId.entries.map { MenuTags.row(it) }.filter { present(it) }).distinct()
                .sortedBy { boundsOf(compose.onNodeWithTag(it)).top }
            val menu0 = boundsOf(compose.onNodeWithTag(MenuTags.MENU))
            val seen = all.joinToString("; ") { t -> val r = boundsOf(compose.onNodeWithTag(t)); "$t $r ${if (menu0.contains(r)) "in view" else "NOT in view"}" }
            android.util.Log.i("MENU-SIDEWAYS", "$where the menu shows $menu0; window ${b.window}; rows: $seen")
            saveScreenshot("menu-sideways-$tag-1-opened")
            assertTrue("$where the menu has its rows: $all", all.size >= 6)
            // the first row is in view when the menu opens
            assertTrue("$where the first row ${all.first()} is in view when the menu opens ($seen)", menu0.contains(boundsOf(compose.onNodeWithTag(all.first()))))

            val zoomIn = scrollMenuTo(where, MenuTags.ZOOM_IN)
            assertClear("$where Zoom in", zoomIn, b, top = true)
            saveScreenshot("menu-sideways-$tag-2-zoom-in-in-view")
            val z0 = session.place.value.zoom
            tap(zoomIn)
            waitFor { session.place.value.zoom > z0 + 0.1f }
            val z1 = settledZoom(session) // a zoom step glides: the next one starts from where the first ended
            tap(scrollMenuTo(where, MenuTags.ZOOM_IN)) // a second step, so that Zoom out and Fit width both have somewhere to go
            waitFor { session.place.value.zoom > z1 + 0.1f }
            val z2 = settledZoom(session)
            val zOut = scrollMenuTo(where, MenuTags.ZOOM_OUT)
            assertClear("$where Zoom out", zOut, b, top = true)
            tap(zOut)
            waitFor { session.place.value.zoom < z2 - 0.1f }
            val z3 = settledZoom(session)
            val fit = scrollMenuTo(where, MenuTags.ZOOM_FIT)
            assertClear("$where Fit width", fit, b, top = true)
            tap(fit)
            waitFor { abs(session.place.value.zoom - z3) > 0.02f }

            val last = all.last()
            val lastRow = scrollMenuTo(where, last)
            assertClear("$where the last row $last", lastRow, b, top = true)
            Thread.sleep(300)
            saveScreenshot("menu-sideways-$tag-3-last-row-in-view")
            // and the menu really ends there: another drag up moves nothing
            val before = boundsOf(compose.onNodeWithTag(last))
            shell("input swipe ${menu0.centerX()} ${menu0.bottom - 40} ${menu0.centerX()} ${menu0.top + 40} 300")
            compose.waitForIdle()
            Thread.sleep(700)
            assertEquals("$where the last row $last is at the end of the menu", before, boundsOf(compose.onNodeWithTag(last)))
            android.util.Log.i("MENU-SIDEWAYS", "$where last row $last, the end of the menu: $before; menu ${boundsOf(compose.onNodeWithTag(MenuTags.MENU))}")
            instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_BACK").close()
            waitFor { !present(MenuTags.MENU) }
        }
    }

    // ---------------------------------------------------------------- the combinations

    @Test fun withGestureNavigationInLandscapeTheTallMenusStayClearOfTheBars() = theTallMenusStayClearOfTheBars(Nav.GESTURE)

    @Test fun withGestureNavigationInLandscapeAPersonCanScrollTheMenuToEveryRow() = aPersonCanScrollTheSidewaysMenuToEveryRow(Nav.GESTURE)

    @Test fun withThreeButtonNavigationInLandscapeAPersonCanScrollTheMenuToEveryRow() = aPersonCanScrollTheSidewaysMenuToEveryRow(Nav.THREE_BUTTON)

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

    /**
     * tk-120f394a87b6 (found on the realme in Test Lab, day 8): the form bar (F-50: Previous, Next, Done) with no keyboard (a check box, a choice) stood at the very bottom of the window, under 3-button
     * navigation's bar: Next lay under Back (a tap on Next pressed Back and closed the bar) and Done took nothing. Every emulator run was in gesture navigation, where that strip takes touches. Here the bar, the
     * check box's button and the choice list are clear of the bars, and **a real touch on Next and on Done does what they do**.
     */
    @Test fun withThreeButtonNavigationInPortraitTheFormBarIsClearAndARealTouchReachesNextAndDone() {
        setNav(Nav.THREE_BUTTON)
        setLandscape(false)
        ActivityScenario.launch<MainActivity>(openIntent(Fixtures.FORM_FIELDS)).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            fun forms(): FormsController {
                var found: FormsController? = null
                instrumentation.runOnMainSync { found = app().formsOf(MAIN_WINDOW, session).controller }
                return found!!
            }
            waitFor { forms().loaded }
            Thread.sleep(1_000)
            compose.waitForIdle()
            val b = bars(scenario)
            val where = "THREE_BUTTON, portrait: "

            /** Waits until [what] has stopped moving (the keyboard of a text field slides in, the page area gives way to it: a tap at the old place would miss), then returns where it is. */
            fun settled(what: () -> Rect): Rect {
                var last: Rect? = null
                var since = android.os.SystemClock.uptimeMillis()
                var now = Rect()
                waitFor {
                    now = what()
                    val at = android.os.SystemClock.uptimeMillis()
                    if (now != last) { last = Rect(now); since = at }
                    at - since >= 500
                }
                return now
            }
            fun boundsOfTag(tag: String) = settled { boundsOf(compose.onNodeWithTag(tag)) }
            fun tapTheCheckBox() {
                val f = forms().fieldsOf(0).first { it.id.value == "agree" }
                var point = Offset.Zero
                settled {
                    point = compose.screenPointOf(session, 0, (f.rect.left + f.rect.right) / 2f, (f.rect.top + f.rect.bottom) / 2f)
                    Rect(point.x.roundToInt(), point.y.roundToInt(), point.x.roundToInt(), point.y.roundToInt())
                }
                shell("input tap ${point.x.roundToInt()} ${point.y.roundToInt()}")
            }

            // the check box: no keyboard, so the bar stands at the bottom of the window; the bar's buttons and the check box's own button are clear of the navigation bar
            tapTheCheckBox()
            waitFor { present(FormTags.BAR) }
            for ((tag, name) in listOf(FormTags.PREVIOUS to "Previous", FormTags.NEXT to "Next", FormTags.DONE to "Done", FormTags.CHECK to "the check box's button")) {
                assertClear("$where the form bar's $name", boundsOfTag(tag), b)
            }
            // the page pill's stack stands above the bar (the bar's top edge is what the viewer lifts it over), not under it
            if (present(NavigationTags.PILL)) {
                val pill = boundsOfTag(NavigationTags.PILL)
                val bar = boundsOfTag(FormTags.BAR)
                assertTrue("$where the page pill $pill stands above the form bar $bar", pill.bottom <= bar.top)
            }
            // a real touch on Done: the bar goes and the form hint takes its place
            tap(boundsOfTag(FormTags.DONE))
            try {
                waitFor(15_000) { !present(FormTags.BAR) && present(FormTags.HINT) }
            } catch (e: AssertionError) {
                throw AssertionError("a real touch on Done (${boundsOfTag(FormTags.DONE)}) did not close the form bar; $b", e)
            }

            // again: a real touch on Next, from the check box to the colour (a choice): its list opens, and its own buttons are clear too
            tapTheCheckBox()
            waitFor { present(FormTags.BAR) }
            tap(boundsOfTag(FormTags.NEXT))
            try {
                waitFor(15_000) { present(FormTags.SHEET) }
            } catch (e: AssertionError) {
                throw AssertionError("a real touch on Next did not open the choice list (pressed Back instead?); the bar is still there: ${present(FormTags.BAR)}; $b", e)
            }
            assertClear("$where the choice list", boundsOfTag(FormTags.SHEET), b)
            assertClear("$where the choice list's Done", boundsOfTag(FormTags.SHEET_DONE), b)
            tap(boundsOfTag(FormTags.SHEET_DONE))
            waitFor(15_000) { !present(FormTags.SHEET) }
        }
    }

    /**
     * Narrow-360, finding G: a file whose save did not finish opens read-only with the pending-save dialog over it and the read-only note ("Earlier unsaved changes can't be shown on this file.") behind
     * it. The note is clear of the status bar **from its first frame**: when the file opens in landscape (the next test), and when the phone turns while the note is up (the Activity is rebuilt; in
     * landscape the bars are off while reading, a window under 480 dp tall). The viewer read the status bar's height as 0 in a new window's first frame (Compose's own insets come after it), and that
     * frame drew the note under the clock.
     *
     * **The screen's clock is driven by hand** (round 2, MIN-1; the pattern of F-43's 6 s test): from before the turn (or the launch) the rule does not advance it by itself; the test reads the note's
     * place on the main thread from the Activity's own Compose root, then advances ONE frame, with a little real time for the engine, and again, until the note has been seen for [NOTE_FRAMES]
     * frames. So the note's very first frame is read, whatever the phone's speed (a test that froze the clock instead saw only the frame before the document on the slower fold).
     */
    @Test fun withThreeButtonNavigationTheReadOnlyNoteIsClearOfTheStatusBarAfterATurnToLandscape() {
        setNav(Nav.THREE_BUTTON)
        setLandscape(false)
        val address = pendingSaveAddress()
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            // the status bar is as tall in both orientations on these phones; read now, as the turned Activity is not asked anything while it is being set up
            val statusBarEnd = bars(scenario).top
            // in portrait the top bar is up and the note is below it (the open itself is checked in landscape, the next test); the note is waited for as the other tests do
            waitFor { present(ViewerTags.READ_ONLY) }
            assertClear("THREE_BUTTON, portrait: the read-only note", boundsOf(compose.onNodeWithTag(ViewerTags.READ_ONLY)), bars(scenario), top = true)
            compose.mainClock.autoAdvance = false
            try {
                // the phone turns while the note and the dialog are up (the Activity is rebuilt)
                instrumentation.uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
                val turnEnd = System.currentTimeMillis() + 20_000
                while (!isLandscape()) {
                    if (System.currentTimeMillis() > turnEnd) throw AssertionError("the phone did not turn to landscape")
                    Thread.sleep(10)
                }
                assertTheNoteStaysClear("turned to landscape", statusBarEnd, landscapeOnly = true)
            } finally {
                compose.mainClock.autoAdvance = true
            }
        }
    }

    /** Narrow-360, finding G (see above): opened in landscape, the note is clear of the status bar from its first frame; the clock is driven by hand from before the launch. */
    @Test fun withThreeButtonNavigationTheReadOnlyNoteIsClearOfTheStatusBarFromTheOpenInLandscape() {
        setNav(Nav.THREE_BUTTON)
        setLandscape(true)
        val address = pendingSaveAddress()
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)
        compose.mainClock.autoAdvance = false
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                try {
                    env.awaitOrientation(scenario)
                    assertTheNoteStaysClear("landscape, from the open", bars(scenario).top, landscapeOnly = true)
                } finally {
                    compose.mainClock.autoAdvance = true
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun isLandscape(): Boolean {
        val display = instrumentation.targetContext.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
        return display.rotation == android.view.Surface.ROTATION_90 || display.rotation == android.view.Surface.ROTATION_270
    }

    /**
     * With the screen's clock driven by hand (the caller has set `autoAdvance = false`): reads the top of the read-only note on the screen, on the main thread, from the Activity's own Compose root (no
     * call of the rule, which would move the clock), then advances one frame (and gives the engine 16 ms of real time), and again: from the note's first frame on for [NOTE_FRAMES] frames (3 s of the
     * screen's clock). Until the note is first seen it is also read for 50 ms of real time between two frames, and no frame is advanced before the screen exists (a rebuilt Activity draws its
     * first frame by itself). None of the note's tops may be above the
     * status bar's end. A note never seen within 90 s of real time fails with what was on the screen; it does not hang. With [landscapeOnly]
     * only an Activity in landscape counts (the portrait one being rebuilt after a turn is not this screen).
     */
    private fun assertTheNoteStaysClear(where: String, statusBarEnd: Int, landscapeOnly: Boolean) {
        var lastLook = ""
        var screenThere = false
        fun noteTop(): Int? {
            var top: Int? = null
            instrumentation.runOnMainSync {
                lastLook = runCatching {
                    val all = androidx.test.runner.lifecycle.Stage.entries.associateWith { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it).map { a -> a.javaClass.simpleName } }.filterValues { it.isNotEmpty() }
                    "activities $all"
                }.getOrElse { "the look failed: $it" }
                val stages = listOf(androidx.test.runner.lifecycle.Stage.RESUMED, androidx.test.runner.lifecycle.Stage.STARTED, androidx.test.runner.lifecycle.Stage.PAUSED, androidx.test.runner.lifecycle.Stage.CREATED)
                val activities = stages.flatMap { androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }.filterIsInstance<MainActivity>()
                    .filter { !landscapeOnly || it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
                fun roots(v: android.view.View): List<androidx.compose.ui.platform.ViewRootForTest> =
                    (if (v is androidx.compose.ui.platform.ViewRootForTest) listOf(v) else emptyList()) +
                        (if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList())
                for (activity in activities) for (root in roots(activity.window.decorView)) {
                    screenThere = true
                    val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    lastLook += "; a root with ${nodes.size} nodes"
                    val node = nodes.firstOrNull {
                        it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag) == ViewerTags.READ_ONLY
                    } ?: continue
                    top = node.positionOnScreen.y.roundToInt()
                }
            }
            return top
        }
        val tops = ArrayList<Int>()
        var frames = 0
        var firstAt = -1
        val giveUp = System.currentTimeMillis() + 90_000
        while (tops.size < NOTE_FRAMES) {
            // until the note is first seen, it is read for 50 ms of real time between two frames, and no frame is advanced at all before the screen (a landscape MainActivity with its Compose root)
            // exists: a rebuilt Activity draws its first frame on its own (the window's first pass, not the rule's clock), and that frame must be read before a frame of the clock replaces it
            val readUntil = System.currentTimeMillis() + (if (tops.isEmpty()) 50 else 0)
            do {
                runCatching { noteTop() }.onFailure { lastLook += "; the read failed: $it" }.getOrNull()?.let { tops += it }
                if (tops.isEmpty()) Thread.sleep(5)
            } while (tops.isEmpty() && (System.currentTimeMillis() < readUntil || !screenThere) && System.currentTimeMillis() < giveUp)
            if (tops.isNotEmpty() && firstAt < 0) firstAt = frames
            if (tops.isEmpty() && System.currentTimeMillis() > giveUp) {
                throw AssertionError("$where: the read-only note was not seen in 90 s ($frames frames of the screen's clock; the last look: $lastLook)")
            }
            runCatching { compose.mainClock.advanceTimeByFrame() }.onFailure { lastLook += "; a frame failed: $it" }
            frames++
            Thread.sleep(16) // real time for the engine (another process) and the window
        }
        android.util.Log.i("BARS", "G, $where: the note in ${tops.size} frames, first seen after $firstAt frames of the clock, tops ${tops.distinct()}; the status bar ends at $statusBarEnd")
        assertTrue("$where: the read-only note starts at ${tops.min()}, under the status bar, which ends at $statusBarEnd (the tops in frame order: ${tops.distinct()}; its first frame ${tops.first()})", tops.min() >= statusBarEnd)
    }

    @Test fun withThreeButtonNavigationInLandscapeResolveIsClearAndATouchReachesItsDialog() = resolveReachesItsDialog(Nav.THREE_BUTTON, landscape = true)

    private companion object {
        /** How many frames of the screen's clock the read-only note is read for, from its first one (3 s). */
        const val NOTE_FRAMES = 180
    }
}
