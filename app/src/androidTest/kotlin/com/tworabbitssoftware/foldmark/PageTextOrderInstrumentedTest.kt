// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.viewer.ColumnZoom
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.P5Pdf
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

/**
 * WO-9 M2f: the page text for TalkBack (08 "Page content", the P5 column step) read from **the accessibility tree the system builds**: the same nodes `uiautomator dump`
 * lists (`UiAutomation.rootInActiveWindow`; a `uiautomator dump` cannot run beside the instrumentation, which holds the one accessibility connection). Real TalkBack was not
 * run (a device, P13). The file is the four-page one of the P5 spike: one column; two columns column by column; two columns listed across; a picture page.
 */
@RunWith(AndroidJUnit4::class)
class PageTextOrderInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector): the page text is loaded off the main thread and must be written back on it. */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val env = SystemBarsEnvironment()

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
    }

    @After fun tearDown() {
        try {
            env.end()
        } finally {
            resetApp(compose)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String, timeoutMillis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; place=${app().sessions.peek(MAIN_WINDOW)?.place?.value}", e)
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

    private fun viewerState(): ViewerState = app().viewerStates.peek(MAIN_WINDOW)!!

    private fun withP5(block: (scenario: ActivityScenario<MainActivity>, session: DocumentSession) -> Unit) {
        // the file is also left in the evidence folder, so a run script can open it and take a real `uiautomator dump` after the tests (the dump cannot run beside them)
        File(File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }, "p5.pdf").writeBytes(P5Pdf.build())
        val provider = DeviceProvider(context, "normal", P5Pdf.build())
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            env.awaitOrientation(scenario)
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the page size") { runCatching { compose.blockingWithClock { session.pageSize(0) } }.isSuccess }
            waitFor("the scrubber") { present(NavigationTags.SCRUBBER) }
            block(scenario, session)
        }
    }

    private fun goToPage(session: DocumentSession, page: Int) {
        compose.onNodeWithTag(NavigationTags.SCRUBBER).performSemanticsAction(SemanticsActions.SetProgress) { it((page + 1).toFloat()) }
        waitFor("page ${page + 1}") { session.place.value.page == page }
    }

    /** What the accessibility tree holds for the pages on screen, in tree order: each page node ("Page N of M...") with the texts of its children. */
    private class PageNodes(val description: String, val children: List<String>)

    private fun pageNodesNow(): List<PageNodes> {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return emptyList()
        val pageNode = Regex("""^Page \d+ of \d+(, scanned image, no text)?$""")
        val out = ArrayList<PageNodes>()
        fun walk(node: AccessibilityNodeInfo) {
            val description = node.contentDescription?.toString()
            if (description != null && pageNode.matches(description)) {
                val kids = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { c -> (c.text ?: c.contentDescription)?.toString() } }
                out += PageNodes(description, kids)
                return
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it) }
        }
        walk(root)
        return out
    }

    /** Waits until the tree shows a node for [description] whose children satisfy [done] (the text is loaded off the main thread, so it arrives a moment after the page). */
    private fun pageNodeWhen(description: String, what: String, done: (PageNodes) -> Boolean): PageNodes {
        var found: PageNodes? = null
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) {
            found = pageNodesNow().firstOrNull { it.description == description && done(it) }
            if (found != null) {
                // the tree as the system holds it, for the evidence
                val dir = File(context.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
                val lines = listOf(description) + found.children.mapIndexed { i, t -> "  ${i + 1}. $t" }
                File(dir, "tree-${description.substringBefore(" of ").replace(' ', '-').lowercase()}.txt").writeText(lines.joinToString(System.lineSeparator()) + System.lineSeparator())
                return found
            }
            compose.waitForIdle()
            Thread.sleep(250)
        }
        throw AssertionError("the tree has no '$description' with $what; it holds: " + pageNodesNow().joinToString(" | ") { "${it.description} -> ${it.children}" })
    }

    // ---------------------------------------------------------------- the plan's test: the tree order of the P5 file

    @Test fun page1OneColumnReadsItsThreeParagraphsInOrder() {
        withP5 { _, _ ->
            val node = pageNodeWhen("Page 1 of 4", "its paragraphs") { it.children.size == 3 }
            assertEquals(P5Pdf.paragraphs(0), node.children)
        }
    }

    @Test fun page2TwoColumnsListedColumnByColumnReadsLeftThenRight() {
        withP5 { _, session ->
            goToPage(session, 1)
            val node = pageNodeWhen("Page 2 of 4", "its paragraphs") { it.children.size == 6 }
            assertEquals(P5Pdf.paragraphs(1), node.children)
        }
    }

    /** MuPDF's own order is wrong here (one node per row, a left line joined to the right line of the same height); the column step makes it right. */
    @Test fun page3TwoColumnsListedAcrossReadsColumnByColumnNeverLineByLine() {
        withP5 { _, session ->
            goToPage(session, 2)
            val node = pageNodeWhen("Page 3 of 4", "its paragraphs") { it.children.size == 6 }
            assertEquals(P5Pdf.paragraphs(2), node.children)
            assertTrue("no node joins a line of one column to a line of the other", node.children.none { it.contains("Cacak") && it.contains("Sabac") })
        }
    }

    @Test fun page4ThePictureSaysItIsAScannedImageWithNoText() {
        withP5 { _, session ->
            goToPage(session, 3)
            val node = pageNodeWhen("Page 4 of 4, scanned image, no text", "no children") { it.children.isEmpty() }
            assertEquals("Page 4 of 4, scanned image, no text", node.description)
        }
    }

    // ---------------------------------------------------------------- the pages on screen only

    @Test fun theTextOfAPageThatHasLeftTheScreenIsLetGo() {
        withP5 { _, session ->
            waitFor("the columns of page 1 or its text") { present(ViewerTags.page(0)) }
            goToPage(session, 1)
            waitFor("the columns of page 2") { viewerState().columnsOf(1).size == 2 }
            goToPage(session, 3)
            waitFor("page 2 to be let go") { viewerState().columnsOf(1).isEmpty() }
            assertTrue("page 1 is far above and let go too", viewerState().columnsOf(0).isEmpty())
        }
    }

    // ---------------------------------------------------------------- the pages of the open fold, in order

    /** On `pdf-fold` unfolded: the page area is tall, so the end of one page and the start of the next are on screen together; they are in the tree in page order. */
    /** Each paragraph of [found] is in [page], in the same order as there (a subsequence: paragraphs off the screen may be missing between them; none on the screen is in order too, as before). */
    private fun inPageOrder(found: List<String>, page: List<String>): Boolean {
        var at = 0
        for (paragraph in found) {
            at = page.subList(at, page.size).indexOf(paragraph).takeIf { it >= 0 }?.let { at + it + 1 } ?: return false
        }
        return true
    }

    @Test fun onAWideWindowTwoPagesOnScreenAreInTheTreeInPageOrder() {
        val c = context.resources.configuration
        assumeTrue("a tall wide window (the open fold)", c.screenWidthDp >= 600 && c.screenHeightDp >= 480)
        withP5 { _, session ->
            // scroll down until the end of page 1 and the start of page 2 are both on screen
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            // the left quarter of the window: the page pill is at the bottom centre and the scrubber on the end edge, and a swipe that starts on them is theirs
            val x = list.left + list.width() / 4
            var both = false
            for (step in 0 until 20) {
                val nodes = pageNodesNow()
                if (nodes.any { it.description.startsWith("Page 1 ") } && nodes.any { it.description.startsWith("Page 2 ") }) {
                    both = true
                    break
                }
                // a short, slow swipe, so that it does not fling past the place where the end of one page and the start of the next are on screen together
                env.shell("input swipe $x ${list.bottom - 400} $x ${list.bottom - 1000} 700")
                compose.waitForIdle()
                Thread.sleep(700)
            }
            assertTrue("two pages were on screen together", both)
            Thread.sleep(1_000)
            val nodes = pageNodesNow()
            val order = nodes.map { it.description.substringBefore(" of ") }
            assertEquals("the pages are in the tree in page order", listOf("Page 1", "Page 2"), order.take(2))
            // each page's paragraphs that are in the tree are its own, in page order. Only the part of a page that is on screen is in the tree, so they are a SUBSEQUENCE of the page's
            // paragraphs, not its first N: on a Lenovo Tab M11 (800 x 1280 dp) the top of page 2 showed the first two paragraphs of each column, Cacak one and two, then Sabac one and two,
            // with Cacak three below the screen (Test Lab, 2026-12-05, tk-0c30706c5190). Two paragraphs out of order still fail.
            val first = nodes[0].children
            val second = nodes[1].children
            assertTrue("page 1 shows its paragraphs in page order: $first", inPageOrder(first, P5Pdf.paragraphs(0)))
            assertTrue("page 2 shows its paragraphs in page order: $second", inPageOrder(second, P5Pdf.paragraphs(1)))
            assertTrue(session.place.value.page in 0..1)
        }
    }

    // ---------------------------------------------------------------- the double tap into a column (cycle 26), with real touches

    /** A real double tap: two touches 80 ms apart, as one finger would make them. */
    private fun doubleTapAt(x: Int, y: Int) {
        val ui = instrumentation.uiAutomation
        fun event(action: Int, time: Long): android.view.MotionEvent =
            android.view.MotionEvent.obtain(time, time, action, x.toFloat(), y.toFloat(), 0).also { it.source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
        val t = android.os.SystemClock.uptimeMillis()
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_DOWN, t), true)
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_UP, t + 40), true)
        Thread.sleep(80)
        val t2 = android.os.SystemClock.uptimeMillis()
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_DOWN, t2), true)
        ui.injectInputEvent(event(android.view.MotionEvent.ACTION_UP, t2 + 40), true)
    }

    private fun columnZoomTest(columnIndex: Int) {
        withP5 { _, session ->
            goToPage(session, 1)
            waitFor("the columns of page 2") { viewerState().columnsOf(1).size == 2 }
            Thread.sleep(800)
            val columns = viewerState().columnsOf(1)
            val column = columns[columnIndex]
            val expected = ColumnZoom.zoomFor(column, 612f, 1f)!!
            // a point inside the column: its horizontal middle, a third of the way down the page
            val page = boundsOf(compose.onNodeWithTag(ViewerTags.page(1)))
            val x = page.left + ((column.left + column.right) / 2f / 612f * page.width()).roundToInt()
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            val y = (maxOf(page.top, list.top) + minOf(page.bottom, list.bottom)) / 2
            doubleTapAt(x, y)
            waitFor("the zoom to reach the column's (about $expected)") { abs(session.place.value.zoom - expected) < 0.12f }
            Thread.sleep(800)
            val place = session.place.value
            val wanted = (column.left + column.right) / 2f / 612f
            assertTrue("the column's middle is at the middle of the window: the place is at ${place.centerX} of the page width, the column's middle is at $wanted", abs(place.centerX - wanted) < 0.05f)
            // the next double tap goes back
            doubleTapAt(list.centerX(), (list.top + list.bottom) / 2)
            waitFor("the zoom to go back") { abs(session.place.value.zoom - 1f) < 0.1f }
        }
    }

    @Test fun aDoubleTapOnTheLeftColumnZoomsIntoTheLeftColumn() = columnZoomTest(0)

    @Test fun aDoubleTapOnTheRightColumnZoomsIntoTheRightColumn() = columnZoomTest(1)

    @Test fun aDoubleTapOnAOneColumnPageKeepsTheFixedZoom() {
        withP5 { _, session ->
            Thread.sleep(1_000)
            assertTrue("a one-column page has no columns", viewerState().columnsOf(0).isEmpty())
            val list = boundsOf(compose.onNodeWithTag(ViewerTags.LIST))
            doubleTapAt(list.centerX(), (list.top + list.bottom) / 2)
            waitFor("the fixed zoom of a double tap (2.5)") { abs(session.place.value.zoom - 2.5f) < 0.1f }
        }
    }
}
