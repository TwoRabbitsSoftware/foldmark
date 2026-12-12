// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.LinkKind
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.LinkTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestLink
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToInt

private typealias LinkNav = SystemBarsEnvironment.Nav

/**
 * WO-6 M2c: SH-01 Contents (F-14) and links (F-15, D-06). Real PDFs with a real outline and real link annotations go through the real engine; the touches are real
 * (an input event through the system) and the Back is the system's. **Nothing is ever opened in another app**: the link opener of the window's viewer state is a recorder.
 */
@RunWith(AndroidJUnit4::class)
class ContentsAndLinksInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, if a test runs 2 minutes (viewer-flakes), and the idle wait bounded: a hang fails in 20 s with the dump (tk-f42c2aa7c944). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

    /** Every address a tap asked to open in another app (D-06's Open, or a web link with the setting off). */
    private val opened = CopyOnWriteArrayList<Pair<String, LinkKind>>()

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
        opened.clear()
    }

    @After fun tearDown() {
        try {
            env.end()
        } finally {
            resetApp(compose)
        }
    }

    // ---------------------------------------------------------------- the documents

    private val webUri = "https://www.example.com/tenant-portal/terms"
    private val web = TestLink(0, floatArrayOf(60f, 90f, 300f, 120f), uri = webUri)
    private val mail = TestLink(0, floatArrayOf(60f, 150f, 300f, 180f), uri = "mailto:lease@example.org")
    private val phone = TestLink(0, floatArrayOf(60f, 210f, 300f, 240f), uri = "tel:+38132000000")
    private val unsupported = TestLink(0, floatArrayOf(60f, 270f, 300f, 300f), uri = "file:///sdcard/Download/secret.pdf")
    private val internal = TestLink(0, floatArrayOf(60f, 330f, 300f, 360f), toPage = 39)

    /** A three-level outline: Part A (page 1) > Chapter 1 (page 3) > Section 1.1 (page 7); Part B (page 21); Rent and payment (page 31) > Deposit (page 32). */
    private val outline = listOf(
        TestOutline("Part A", 0, listOf(TestOutline("Chapter 1", 2, listOf(TestOutline("Section 1.1", 6))))),
        TestOutline("Part B", 20),
        TestOutline("Rent and payment", 30, listOf(TestOutline("Deposit", 31))),
    )

    private fun pdf(withOutline: Boolean = true, links: List<TestLink> = listOf(web, mail, phone, unsupported, internal), pages: Int = 60) =
        TestPdf.build(pages = pages, outline = if (withOutline) outline else emptyList(), links = links)

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String = "the condition", timeoutMillis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} place=${app().sessions.peek(MAIN_WINDOW)?.place?.value}", e)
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

    private fun shell(command: String): String = env.shell(command)

    private fun settledBounds(tag: String): Rect {
        var last = boundsOf(compose.onNodeWithTag(tag))
        repeat(40) {
            Thread.sleep(250)
            compose.waitForIdle()
            val now = boundsOf(compose.onNodeWithTag(tag))
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun tap(tag: String) = env.tap(settledBounds(tag))

    private fun assertShownWithHeight(what: String, tag: String) {
        val b = boundsOf(compose.onNodeWithTag(tag))
        assertTrue("$what isn't shown: it has no height ($b)", b.height() > 0 && b.width() > 0)
        try {
            compose.onNodeWithTag(tag).assertIsDisplayed()
        } catch (e: AssertionError) {
            throw AssertionError("$what isn't shown ($b): ${e.message}", e)
        }
    }

    private fun screenshot(name: String) {
        val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    private fun viewerState(): ViewerState = app().viewerStates.peek(MAIN_WINDOW)!!

    private fun withDocument(
        bytes: ByteArray,
        nav: LinkNav = LinkNav.GESTURE,
        landscape: Boolean = false,
        block: (scenario: ActivityScenario<MainActivity>, session: DocumentSession) -> Unit,
    ) {
        env.setNav(nav)
        env.setLandscape(landscape)
        val provider = DeviceProvider(context, "normal", bytes)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the page size") { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            waitFor("the pill") { present(NavigationTags.PILL) }
            // nothing is ever opened in another app by a test: the recorder takes what would have been opened
            viewerState().linkOpener = { uri, kind ->
                opened += uri to kind
                true
            }
            block(scenario, session)
        }
    }

    /** A real touch on the middle of [link] on page 1, found from where the page is on the screen. */
    private fun tapLink(link: TestLink) {
        val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(link.page)))
        val x = page.left + (link.rect[0] + link.rect[2]) / 2f * page.width() / 595f
        val y = page.top + (link.rect[1] + link.rect[3]) / 2f * page.height() / 842f
        env.tap(Rect(x.roundToInt() - 1, y.roundToInt() - 1, x.roundToInt() + 1, y.roundToInt() + 1))
    }

    /**
     * A press of a **mouse's back button**, as Android delivers it: the pointer event with the back button down (over the page), and the Back key Android makes from the
     * button (a key from a mouse, here sent with `input mouse keyevent`), then the release.
     */
    private fun mouseBackButton() {
        val page = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
        val x = page.centerX().toFloat()
        val y = (page.top + page.height() / 2).toFloat()
        val ui = instrumentation.uiAutomation
        val start = android.os.SystemClock.uptimeMillis()
        fun event(action: Int, buttons: Int): android.view.MotionEvent {
            val properties = arrayOf(android.view.MotionEvent.PointerProperties().also { it.id = 0; it.toolType = android.view.MotionEvent.TOOL_TYPE_MOUSE })
            val coords = arrayOf(android.view.MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.pressure = 1f; it.size = 1f })
            return android.view.MotionEvent.obtain(
                start, android.os.SystemClock.uptimeMillis(), action, 1, properties, coords, 0, buttons, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0,
            )
        }
        val back = android.view.MotionEvent.BUTTON_BACK
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_DOWN, back), true)
        shell("input mouse keyevent KEYCODE_BACK")
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_UP, 0), true)
    }

    private fun closed() = app().sessions.peek(MAIN_WINDOW)?.state?.value.let { it == null || it is SessionState.Closed }

    private fun openContents() {
        tap(ContentsTags.BUTTON)
        waitFor("Contents") { present(ContentsTags.SHEET) || present(ContentsTags.PANEL) }
        waitFor("the contents to load") { !present(ContentsTags.LOADING) }
    }

    // ---------------------------------------------------------------- SH-01 Contents (F-14)

    /** F-14: "Given a three-level outline, when the user taps a third-level entry, then the view jumps there, and the jump-back control returns to the previous position." */
    @Test fun aThirdLevelEntryJumpsThereAndTheJumpBackControlReturns() {
        assumeTrue("a sheet (Compact window)", isCompactWindow())
        withDocument(pdf()) { _, session ->
            openContents()
            screenshot("10-contents-sheet")
            assertShownWithHeight("the first entry", ContentsTags.entry("0"))
            // folded entries: the third level is there from the start
            assertTrue("Section 1.1 is listed", present(ContentsTags.entry("0/0/0")))
            tap(ContentsTags.entry("0/0/0"))
            waitFor("page 7") { session.place.value.page == 6 }
            waitFor("the sheet to close after a jump (Compact)") { !present(ContentsTags.SHEET) }
            waitFor("the jump-back control") { present(NavigationTags.JUMP_BACK) }
            assertEquals("Back to page 1", compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first())
            tap(NavigationTags.JUMP_BACK)
            waitFor("page 1 again") { session.place.value.page == 0 }
        }
    }

    @Test fun aFileWithNoOutlineSaysSo() {
        withDocument(pdf(withOutline = false)) { _, _ ->
            openContents()
            waitFor("the empty note") { present(ContentsTags.EMPTY) }
            compose.onNodeWithText("No contents list in this document").assertIsDisplayed()
            screenshot("11-contents-empty")
        }
    }

    @Test fun theEntryTheReaderIsInIsMarkedYouAreHere() {
        assumeTrue("a sheet (Compact window)", isCompactWindow())
        withDocument(pdf()) { _, session ->
            // go to page 33 (inside "Rent and payment"; "Deposit" starts on page 32): that is the entry the reader is in
            // the keyboard's own Go action, not a touch on the Go button: the keyboard slides up as the number is typed and moves the sheet, so a touch aimed at the bounds the button had a moment
            // before can land on nothing (the "page 33" timeout of viewer-flakes); this test is about the entry the reader is in, not about the button
            TouchRetry.until(compose, "the page pill", touch = {
                val b = settledBounds(NavigationTags.PILL)
                env.tap(b)
                "at ${b.centerX()},${b.centerY()}"
            }, effect = { present(NavigationTags.GO_FIELD) })
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("33")
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performImeAction()
            waitFor("page 33") { session.place.value.page == 32 }
            waitFor("the Go to page sheet to close") { !present(NavigationTags.GO_FIELD) }
            openContents()
            val here = compose.onAllNodesWithTag(ContentsTags.YOU_ARE_HERE, useUnmergedTree = true).fetchSemanticsNodes()
            val tags = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("has a contents tag") {
                SemanticsProperties.TestTag in it.config && it.config[SemanticsProperties.TestTag].startsWith("contents-")
            }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
            assertEquals("exactly one entry is marked (place ${session.place.value}; contents tags on screen: $tags)", 1, here.size)
            val deposit = boundsOf(compose.onNodeWithTag(ContentsTags.entry("2/0")))
            val marker = boundsOf(compose.onNodeWithTag(ContentsTags.YOU_ARE_HERE, useUnmergedTree = true))
            assertTrue("the mark is on the row of Deposit ($marker in $deposit)", marker.centerY() in deposit.top..deposit.bottom)
        }
    }

    @Test fun anEntryWithEntriesBelowItCanBeFoldedAndOpened() {
        withDocument(pdf()) { _, _ ->
            openContents()
            tap(ContentsTags.toggle("0"))
            waitFor("the entries below Part A to go") { !present(ContentsTags.entry("0/0")) }
            assertTrue("Part B is still there", present(ContentsTags.entry("1")))
            tap(ContentsTags.toggle("0"))
            waitFor("the entries below Part A to come back") { present(ContentsTags.entry("0/0")) }
        }
    }

    // ---------------------------------------------------------------- links (F-15, D-06)

    /** F-15: "Given a web link, then D-06 shows the full address before anything opens." Cancel (the default) stays put. */
    @Test fun aWebLinkShowsTheFullAddressAndCancelStaysPut() {
        withDocument(pdf()) { _, session ->
            val before = session.place.value
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            screenshot("12-link-dialog")
            compose.onNodeWithTag(LinkTags.ADDRESS).assertIsDisplayed()
            assertEquals("the full address", webUri, addressOfDialog())
            compose.onNodeWithText("Open this link?").assertIsDisplayed()
            assertTrue("nothing opened before the answer", opened.isEmpty())
            // Cancel is the default: it has the focus
            tap(LinkTags.CANCEL)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            Thread.sleep(500)
            assertTrue("Cancel opened nothing", opened.isEmpty())
            assertEquals("the reader stayed where they were", before.page, session.place.value.page)
            assertTrue("and the bars did not turn off (the tap was the link's)", present(NavigationTags.TOP_BAR))
        }
    }

    /** D-06: a tap outside the dialog means Cancel (the safe choice): nothing opens. */
    /** F-11 (free panning): a tap on a link still opens its question on a page wider than the window (a tap does not move past the touch slop, so the free pan does not take it). */
    @Test fun aWebLinkStillOpensItsDialogOnAZoomedPage() {
        withDocument(pdf()) { _, session ->
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(web.page)))
            val x = page.left + (web.rect[0] + web.rect[2]) / 2f * page.width() / 595f
            val y = page.top + (web.rect[1] + web.rect[3]) / 2f * page.height() / 842f
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            // zoomed in by a double tap a little below the link (so that the link is not tapped), which keeps that point where it is: the link stays in the window
            compose.onNodeWithTag(ViewerTags.LIST).performTouchInput { doubleClick(androidx.compose.ui.geometry.Offset(x - list.left, y + 80f - list.top)) }
            waitFor("the page to be zoomed in") { session.place.value.zoom > 2.3f }
            Thread.sleep(1_000)
            val now = boundsOf(compose.onNodeWithTag(ViewerTags.page(web.page)))
            assertTrue("the page is wider than the window now (${now.width()} against ${list.width()} px)", now.width() > list.width() + 100)
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            assertEquals("the full address", webUri, addressOfDialog())
            tap(LinkTags.CANCEL)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
        }
    }

    @Test fun aTapOutsideTheLinkDialogMeansCancel() {
        withDocument(pdf()) { _, session ->
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            val dialog = boundsOf(compose.onNodeWithTag(LinkTags.DIALOG))
            // on the dimmed page, well clear of the dialog
            val x = dialog.centerX()
            val y = maxOf(dialog.top / 2, 120)
            env.tap(Rect(x - 1, y - 1, x + 1, y + 1))
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            assertTrue("a tap outside opened nothing", opened.isEmpty())
            assertEquals(0, session.place.value.page)
            assertTrue("the document is still open", !closed())
        }
    }

    @Test fun openHandsTheWebLinkToAnotherAppAndNothingElseHappens() {
        withDocument(pdf()) { _, session ->
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            tap(LinkTags.OPEN)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            assertEquals(listOf(webUri to LinkKind.Web), opened.toList())
            assertEquals(0, session.place.value.page)
        }
    }

    @Test fun systemBackOnTheLinkDialogMeansCancel() {
        withDocument(pdf()) { _, session ->
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            shell("input keyevent KEYCODE_BACK")
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            assertTrue(opened.isEmpty())
            assertTrue("the document is still open", session.state.value is SessionState.Open && !closed())
        }
    }

    @Test fun mailAndPhoneLinksAskFirstToo() {
        withDocument(pdf()) { _, _ ->
            tapLink(mail)
            waitFor("D-06 for mail") { present(LinkTags.DIALOG) }
            assertEquals("mailto:lease@example.org", addressOfDialog())
            tap(LinkTags.CANCEL)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            tapLink(phone)
            waitFor("D-06 for the phone") { present(LinkTags.DIALOG) }
            assertEquals("tel:+38132000000", addressOfDialog())
            tap(LinkTags.OPEN)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            assertEquals(listOf("tel:+38132000000" to LinkKind.Phone), opened.toList())
        }
    }

    /**
     * The S-06 row "Ask before opening web links" is the stored setting (`home.prefs.askBeforeLinks`, what the Settings switch writes): D-06 reads it when a link is tapped. On
     * (the default) a web link asks; off, it opens at once; on again, it asks again. Mail and phone ask whatever it says.
     */
    @Test fun theWebLinksSwitchInSettingsChangesWhatATapOnAWebLinkDoes() {
        val prefs = app().home.prefs
        withDocument(pdf()) { _, _ ->
            try {
                assertTrue("on by default", prefs.askBeforeLinks)
                tapLink(web)
                waitFor("D-06 for the web link") { present(LinkTags.DIALOG) }
                assertEquals(webUri, addressOfDialog())
                assertTrue("nothing opened while it asks", opened.isEmpty())
                tap(LinkTags.CANCEL)
                waitFor("the dialog to go") { !present(LinkTags.DIALOG) }

                prefs.askBeforeLinks = false // what the switch does
                tapLink(web)
                waitFor("the link to be handed over") { opened.isNotEmpty() }
                assertTrue("no dialog", !present(LinkTags.DIALOG))
                assertEquals(listOf(webUri to LinkKind.Web), opened.toList())
                // mail still asks
                tapLink(mail)
                waitFor("D-06 for mail") { present(LinkTags.DIALOG) }
                tap(LinkTags.CANCEL)
                waitFor("the dialog to go") { !present(LinkTags.DIALOG) }

                prefs.askBeforeLinks = true
                tapLink(web)
                waitFor("D-06 for the web link again") { present(LinkTags.DIALOG) }
                assertEquals("nothing more was opened", 1, opened.size)
                tap(LinkTags.CANCEL)
            } finally {
                prefs.askBeforeLinks = true
            }
        }
    }

    /**
     * The review's NIT-1 (of the ask-before-links wiring): the tap does not read the settings file on the main thread, it asks the value the store keeps in memory. Proof: the setting is turned off, then the
     * file is deleted behind the store's back; a tap that read the file would find none (which means "ask") and show D-06, while the value in memory says "open at once".
     */
    @Test fun aTapOnAWebLinkTakesTheSettingFromMemoryAndReadsNoFile() {
        val prefs = app().home.prefs
        val file = File(app().noBackupFilesDir, "home/prefs.kv")
        withDocument(pdf()) { _, _ ->
            try {
                val reloads = prefs.cacheReloads
                prefs.askBeforeLinks = false
                waitFor("the store to have read its file again after the change (it does, off the main thread)") { prefs.cacheReloads > reloads }
                assertTrue("the file holds the setting", file.exists())
                assertTrue("the file is gone", file.delete())
                tapLink(web)
                waitFor("the link to be handed over without a question") { opened.isNotEmpty() }
                assertTrue("no dialog: the tap did not read the (missing) file", !present(LinkTags.DIALOG))
            } finally {
                prefs.askBeforeLinks = true
            }
        }
    }

    /** F-15: a link type that would launch a file is ignored with the message. */
    @Test fun anUnsupportedLinkShowsTheMessageAndOpensNothing() {
        withDocument(pdf()) { _, session ->
            tapLink(unsupported)
            waitFor("the notice") { present(LinkTags.NOTICE) }
            compose.onNodeWithText("This link type is not supported for your safety.").assertIsDisplayed()
            screenshot("13-link-unsupported")
            assertTrue("no dialog", !present(LinkTags.DIALOG))
            assertTrue("nothing opened", opened.isEmpty())
            assertEquals(0, session.place.value.page)
            // it goes by itself
            waitFor("the notice to go", 15_000) { !present(LinkTags.NOTICE) }
        }
    }

    /** F-15: "Given a link to page 40, when tapped, then the view jumps to page 40, and the jump-back control offers 'Back to page' followed by the number of the page the user left." */
    @Test fun anInternalLinkJumpsAndOffersTheWayBack() {
        withDocument(pdf()) { _, session ->
            tapLink(internal)
            waitFor("page 40") { session.place.value.page == 39 }
            waitFor("the jump-back control") { present(NavigationTags.JUMP_BACK) }
            assertEquals("Back to page 1", compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].first())
            assertTrue("no dialog for an internal link", !present(LinkTags.DIALOG))
            tap(NavigationTags.JUMP_BACK)
            waitFor("page 1 again") { session.place.value.page == 0 }
        }
    }

    @Test fun aTapOnThePageAwayFromAnyLinkStillTurnsTheBarsOffAndOn() {
        withDocument(pdf()) { _, _ ->
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
            val x = page.centerX()
            val y = page.top + page.height() / 2
            env.tap(Rect(x - 1, y - 1, x + 1, y + 1))
            waitFor("the bar to go") { !present(NavigationTags.TOP_BAR) }
            env.tap(Rect(x - 1, y - 1, x + 1, y + 1))
            waitFor("the bar to come back") { present(NavigationTags.TOP_BAR) }
        }
    }

    /** A page with no links at all: MuPDF's getLinks() returns null for it (A1), and a tap on it is an ordinary tap, not a crash. */
    @Test fun aTapOnAPageThatHasNoLinksAtAllIsAnOrdinaryTap() {
        withDocument(pdf(links = emptyList())) { _, session ->
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
            val x = page.centerX()
            val y = page.top + page.height() / 3
            env.tap(Rect(x - 1, y - 1, x + 1, y + 1))
            waitFor("the bar to go") { !present(NavigationTags.TOP_BAR) }
            assertTrue("the document is still open", session.state.value is SessionState.Open && !closed())
            env.tap(Rect(x - 1, y - 1, x + 1, y + 1))
            waitFor("the bar to come back") { present(NavigationTags.TOP_BAR) }
        }
    }

    /**
     * The reviewer's probe for links (the review of the scrubber fix, MAJ-1). The page's gesture block starts at the first touch on the page and lived on with the handlers of that touch, which
     * close over the page width of that moment: after a touch at one zoom, a tap at another mapped the finger to the wrong point of the page and opened the wrong link (or none). Two touches
     * on the page (the bars go off and on), a zoom of 1.5625, then a tap on the middle of the web link: the web link's question comes, not the decoy's that lies where the old zoom would have looked.
     */
    @Test fun aLinkTapAfterATouchOnThePageAndAZoomOpensTheLinkUnderTheFinger() {
        // two tall links (almost the whole height of the page, so the test does not depend on the size of the screen): the target at x 200 to 400 points, and the decoy at x 430 to 520, where
        // the stale handler would look for a tap on the target's middle (x 300 points x 1.5625 = 469)
        val target = TestLink(0, floatArrayOf(200f, 40f, 400f, 800f), uri = webUri)
        val decoy = TestLink(0, floatArrayOf(430f, 0f, 520f, 842f), uri = "mailto:lease@example.org")
        withDocument(pdf(links = listOf(target, decoy))) { _, session ->
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(0)))
            // two real touches on the page, in its left margin (no link there): the bars go off and come back
            val away = Rect(page.left + page.width() / 20 - 1, list.centerY() - 1, page.left + page.width() / 20 + 1, list.centerY() + 1)
            env.tap(away)
            waitFor("the bar to go") { !present(NavigationTags.TOP_BAR) }
            Thread.sleep(700) // not a double tap
            env.tap(away)
            waitFor("the bar to come back") { present(NavigationTags.TOP_BAR) }
            // zoom in twice from the Document menu, and close the menu
            tap(MenuTags.BUTTON)
            waitFor("the menu") { present(MenuTags.MENU) }
            tap(MenuTags.ZOOM_IN)
            tap(MenuTags.ZOOM_IN)
            waitFor("the zoom of 1.5625") { kotlin.math.abs(session.place.value.zoom - 1.5625f) < 0.06f }
            shell("input keyevent KEYCODE_BACK")
            waitFor("the menu to close") { !present(MenuTags.MENU) }
            val zoomed = settledBounds(ViewerTags.page(0))
            val listNow = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            val x = zoomed.left + 300f / 595f * zoomed.width()
            val y = listNow.centerY().toFloat()
            assertTrue("the middle of the web link is on the screen at this zoom: ($x, $y) in $listNow", x > listNow.left && x < listNow.right)
            val pointY = (y - zoomed.top) / zoomed.height() * 842f
            assertTrue("and the point is on the target link, not above or below it: y=$pointY points", pointY in 60f..780f)
            env.tap(Rect(x.roundToInt() - 1, y.roundToInt() - 1, x.roundToInt() + 1, y.roundToInt() + 1))
            waitFor("D-06") { present(LinkTags.DIALOG) }
            assertEquals("the link under the finger, not the one the old zoom would have found", webUri, addressOfDialog())
        }
    }

    // ---------------------------------------------------------------- the mouse back button (F-12, 07)

    @Test fun theMouseBackButtonIsTheJumpBackControlWhileAJumpCanBeUndoneAndSystemBackOtherwise() {
        withDocument(pdf()) { _, session ->
            tapLink(internal)
            waitFor("page 40") { session.place.value.page == 39 }
            waitFor("the jump-back control") { present(NavigationTags.JUMP_BACK) }
            // 1: a jump can be undone: the button goes back, the document stays open
            mouseBackButton()
            waitFor("page 1 again") { session.place.value.page == 0 }
            assertTrue("the document is still open", !closed())
            waitFor("the control to go with its last step") { !present(NavigationTags.JUMP_BACK) }
            // 2: nothing to undo: the button is system Back, and the document closes
            mouseBackButton()
            waitFor("the document to close") { closed() }
        }
    }

    // ---------------------------------------------------------------- Contents beside the page (Medium and Expanded: pdf-fold unfolded)

    @Test fun onAWideWindowContentsIsASidePanelThatStaysOpenAfterAJumpAndBackClosesIt() {
        assumeTrue("a side panel (a window 600 dp wide and 480 dp high)", !isCompactWindow())
        withDocument(pdf()) { _, session ->
            // in the middle of the document, where the pages above and below let the place be kept (the first page's top cannot move)
            compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(30f) }
            waitFor("page 30") { session.place.value.page == 29 }
            Thread.sleep(1_000)
            val before = session.place.value
            tap(ContentsTags.BUTTON)
            waitFor("the side panel") { present(ContentsTags.PANEL) }
            waitFor("the contents to load") { !present(ContentsTags.LOADING) }
            assertTrue("a panel, not a sheet", !present(ContentsTags.SHEET))
            screenshot("14-contents-panel")
            // the page area is narrower and the reader is where they were
            val panel = boundsOf(compose.onNodeWithTag(ContentsTags.PANEL))
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            assertTrue("the pages start beside the panel (panel $panel, pages $list)", list.left >= panel.right - 2)
            Thread.sleep(800)
            assertEquals(before.page, session.place.value.page)
            assertTrue("the same place on the page (${before.centerY} before, ${session.place.value.centerY} after)", abs(session.place.value.centerY - before.centerY) < 0.08f)
            // a jump leaves the panel open
            tap(ContentsTags.entry("1"))
            waitFor("page 21") { session.place.value.page == 20 }
            Thread.sleep(500)
            assertTrue("the panel is still open after the jump", present(ContentsTags.PANEL))
            assertTrue("and the jump can be undone", present(NavigationTags.JUMP_BACK))
            // Back closes the panel first, then the document
            shell("input keyevent KEYCODE_BACK")
            waitFor("the panel to close") { !present(ContentsTags.PANEL) }
            assertTrue("the document is still open", !closed())
            shell("input keyevent KEYCODE_BACK")
            waitFor("the document to close") { closed() }
        }
    }

    // ---------------------------------------------------------------- every new control clear of the bars, with real touches (3-button navigation)

    private fun controlsClearOfTheBars(landscape: Boolean) {
        withDocument(pdf(), nav = LinkNav.THREE_BUTTON, landscape = landscape) { scenario, session ->
            var bars: SystemBarsEnvironment.Bars? = null
            scenario.onActivity { bars = env.bars(it) }
            val b = bars!!
            val where = "THREE_BUTTON, ${if (landscape) "landscape" else "portrait"}: "
            if (landscape) assertTrue("${where}the window is wider than high ($b)", b.window.width() > b.window.height())
            // D-06: a real touch on a link; Open and Cancel are clear of the bars
            tapLink(web)
            waitFor("D-06") { present(LinkTags.DIALOG) }
            for ((what, tag) in listOf("the link dialog's Open" to LinkTags.OPEN, "the link dialog's Cancel" to LinkTags.CANCEL)) {
                assertShownWithHeight("$where$what", tag)
                env.assertClear("$where$what", boundsOf(compose.onNodeWithTag(tag)), b, top = true)
            }
            tap(LinkTags.CANCEL)
            waitFor("the dialog to go") { !present(LinkTags.DIALOG) }
            // the note of an unsupported link is clear of the bars (page 1's link is in view in both orientations)
            if (!landscape) {
                tapLink(unsupported)
                waitFor("the notice") { present(LinkTags.NOTICE) }
                env.assertClear("${where}the unsupported-link note", boundsOf(compose.onNodeWithTag(LinkTags.NOTICE)), b, top = true)
                waitFor("the notice to go", 15_000) { !present(LinkTags.NOTICE) }
            }
            // SH-01: the button, the sheet's Close and its first entry are clear; a real touch on an entry jumps
            RealTouch.showBarsWhenTheWindowIsShort(compose) // the Contents button is in the top bar, and landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
            env.assertClear("${where}the Contents button", boundsOf(compose.onNodeWithTag(ContentsTags.BUTTON)), b, top = true)
            openContents()
            for ((what, tag) in listOf("the Contents sheet's Close" to ContentsTags.CLOSE, "the first entry" to ContentsTags.entry("0"))) {
                assertShownWithHeight("$where$what", tag)
                env.assertClear("$where$what", boundsOf(compose.onNodeWithTag(tag)), b, top = true)
            }
            // in landscape the sheet is low: scroll the entry into view first, as a person would
            compose.onNodeWithTag(ContentsTags.entry("1")).performScrollTo()
            assertShownWithHeight("${where}Part B", ContentsTags.entry("1"))
            tap(ContentsTags.entry("1"))
            waitFor("page 21") { session.place.value.page == 20 }
            // a sheet closes after a jump (Compact); a side panel (a wide window) stays
            if (isCompactWindow()) waitFor("the sheet to close") { !present(ContentsTags.SHEET) }
            // and the Close button closes it without a jump
            if (!present(ContentsTags.SHEET) && !present(ContentsTags.PANEL)) openContents()
            tap(ContentsTags.CLOSE)
            waitFor("Contents to close") { !present(ContentsTags.SHEET) && !present(ContentsTags.PANEL) }
            assertEquals(20, session.place.value.page)
        }
    }

    @Test fun withThreeButtonNavigationInPortraitEveryNewControlIsClearAndATouchReachesIt() = controlsClearOfTheBars(landscape = false)

    @Test fun withThreeButtonNavigationInLandscapeEveryNewControlIsClearAndATouchReachesIt() = controlsClearOfTheBars(landscape = true)

    // ---------------------------------------------------------------- small things

    private fun isCompactWindow(): Boolean {
        val c = context.resources.configuration
        return !(c.screenWidthDp >= 600 && c.screenHeightDp >= 480)
    }

    /** The address D-06 shows, read from its own node: the text itself, as a person would read it (the spoken form is "Address: ..."). */
    private fun addressOfDialog(): String {
        val node = compose.onNodeWithTag(LinkTags.ADDRESS).fetchSemanticsNode()
        return node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }
}
