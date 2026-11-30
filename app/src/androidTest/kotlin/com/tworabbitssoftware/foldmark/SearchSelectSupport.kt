// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.search.SearchController
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.viewer.PageMath
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What the tests of S-04 and SH-07 share (WO-16): a PDF with small pages (so two or three pages are on the screen at once, in a phone and in an unfolded foldable), opening a document through the app's
 * own Activity, the search and the selection of the open document, and the place of a word on the screen.
 */
/** The Highlight row of SH-07's menu (the long press on a word now opens this menu; the viewer's own floating Highlight button is no longer reached). */
internal val HIGHLIGHT_ACTION = com.tworabbitssoftware.foldmark.feature.search.SelectionTags.action(com.tworabbitssoftware.foldmark.core.model.SelectionActionId.Highlight)

internal object SearchSelectSupport {
    /**
     * A PDF of [pages] pages, each 300 x 150 points, with [line] drawn at the top left of every page in Helvetica 18 (an ASCII line: the standard font draws no other letters). Page 0 is "page 1".
     * Several pages are on one screen, at fit width, in a window of 360 dp (3.6 px a point: 540 px a page) as in one of 800 dp.
     */
    fun small(pages: Int, width: Int = 300, height: Int = 150, fontPt: Int = 18, lines: Int = 1, raw: ((Int) -> String)? = null, secondLine: ((Int) -> String)? = null, line: (Int) -> String): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun write(text: String) = out.write(text.toByteArray(Charsets.ISO_8859_1))
        fun obj(number: Int, body: String) {
            while (offsets.size < number) offsets.add(-1)
            offsets[number - 1] = out.size()
            write("$number 0 obj\n$body\nendobj\n")
        }
        write("%PDF-1.7\n%âãÏÓ\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        val kids = (0 until pages).joinToString(" ") { "${4 + it * 2} 0 R" }
        obj(2, "<< /Type /Pages /Kids [$kids] /Count $pages >>")
        obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        for (p in 0 until pages) {
            fun escaped(s: String) = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
            // [lines] lines of text: the first is [line], the others repeat it with their number (a page of text as a real document has, for the tests of a drag over many lines)
            val shown = (0 until lines).joinToString(" T* ") { i -> "(${escaped(if (i == 0) line(p) else "${line(p)} ${i + 1}")}) Tj" }
            // [secondLine] (WO-18: a drag across two lines) is a separate line of 18 points, 30 points below the first
            val second = if (secondLine == null) "" else " BT /F1 18 Tf 20 ${height - 70} Td (${escaped(secondLine(p))}) Tj ET"
            val content = (raw?.invoke(p) ?: "BT /F1 $fontPt Tf ${fontPt * 1.4f} TL 20 ${height - 40} Td $shown ET") + second
            obj(4 + p * 2, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] /Contents ${5 + p * 2} 0 R /Resources << /Font << /F1 3 0 R >> >> >>")
            obj(5 + p * 2, "<< /Length ${content.length} >>\nstream\n$content\nendstream")
        }
        val xref = out.size()
        write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        for (o in offsets) write(String.format(java.util.Locale.US, "%010d 00000 n \n", o))
        write("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}

internal fun ComposeTestRule.waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
    try {
        waitUntil(timeoutMillis, condition)
    } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
        throw AssertionError("Timed out waiting for $what", e)
    }
}

internal fun ComposeTestRule.present(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

/** Opens [bytes] in the app's own Activity (as the other tests do), waits for the first page and for the document to be open, and runs [block]; the Activity ends after it. */
internal fun ComposeTestRule.withOpenDocument(context: Context, bytes: ByteArray, preset: String = "normal", block: (DocumentSession) -> Unit) {
    val provider = DeviceProvider(context, preset, bytes)
    val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
    ActivityScenario.launch<MainActivity>(intent).use {
        waitFor("the first page") { present(ViewerTags.page(0)) }
        val session = app().sessions.peek(MAIN_WINDOW)!!
        waitFor("the document to be open") { session.state.value is SessionState.Open }
        waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
        block(session)
    }
}

/** The search of the open document (what the app keeps for the window), fetched on the main thread as the app does. */
internal fun searchOf(session: DocumentSession): SearchController {
    var found: SearchController? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().searchOf(MAIN_WINDOW, session, app().viewerStates.peek(MAIN_WINDOW)!!) }
    return found!!
}

/** The text selection of the open document. */
internal fun selectionOf(session: DocumentSession): SelectionController {
    var found: SelectionController? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().selectionOf(MAIN_WINDOW, session) }
    return found!!
}

/** A rectangle in PDF points. */
internal class PtRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centre get() = Offset((left + right) / 2f, (top + bottom) / 2f)
}

internal fun List<Quad>.bounds(): PtRect {
    val xs = flatMap { listOf(it.ulX, it.urX, it.llX, it.lrX) }
    val ys = flatMap { listOf(it.ulY, it.urY, it.llY, it.lrY) }
    return PtRect(xs.reduce(::min), ys.reduce(::min), xs.reduce(::max), ys.reduce(::max))
}

internal val SearchHit.rect get() = quads.bounds()

/**
 * Where a point of [page] (PDF points) is in the Compose root, in pixels, **as the app itself works it out** (`ViewerState.pointInRoot`: the page's own width, its zoom and the sideways pan of the list, the fit of an extreme
 * shape). The page's box is not a measure of that: it is the room the page area gives, which is wider than the page on an open fold and beside a rail, so a scale taken from the box aimed too far down the page (a tap aimed at
 * y = 33 pt landed at 55 or 67 pt on the fold: tk-436aa8663cef). The page must be on the screen.
 *
 * **Cross-checked against a second way** (the reviewer's NIT-1, rq-8a35b107cc6e): the same point is also worked out from where the page's box is DRAWN (the page node's own place in the root and its own width) and the page's
 * fit in that box (`PageMath.fit`), as the drawn page is laid out, and the helper fails if the two differ by more than [CROSS_CHECK_PX] and go on differing for [CROSS_CHECK_SETTLE_MS] (while the page is still moving the two may
 * be a frame apart). A mistake that the app's `pointInRoot` and the app's touch handling share cannot hide then. A zoomed page (wider than the window) is moved sideways inside its node, which the semantics tree does not show, so
 * only its y is compared.
 */
internal fun ComposeTestRule.rootPointOf(session: DocumentSession, page: Int, xPt: Float, yPt: Float): Offset {
    val size = blockingWithClock { session.pageSize(page) }
    val deadline = System.currentTimeMillis() + CROSS_CHECK_SETTLE_MS
    while (true) {
        val fromApp = checkNotNull(app().viewerStates.peek(MAIN_WINDOW)?.pointInRoot(page, xPt, yPt)) { "page ${page + 1} is not on the screen: it has no place for the point ($xPt, $yPt)" }
        val node = onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()
        val fit = PageMath.fit(node.size.width, size)
        val scale = fit?.scale ?: PageMath.scale(node.size.width, size)
        val fromNode = Offset(node.positionInRoot.x + (fit?.offsetX ?: 0) + xPt * scale, node.positionInRoot.y + (fit?.offsetY ?: 0) + yPt * scale)
        // a page wider than the window (zoomed in) is moved sideways INSIDE its node (the node itself stays at the list's left edge): the sideways pan is not in the semantics tree, so only y can be compared then
        val panned = node.size.width > onRoot().fetchSemanticsNode().size.width
        val agree = (panned || abs(fromApp.x - fromNode.x) <= CROSS_CHECK_PX) && abs(fromApp.y - fromNode.y) <= CROSS_CHECK_PX
        if (agree) return fromApp
        // the semantics tree and the list's own state may be a frame apart while the page is still moving: look again once the page has been still for a moment, and fail only if they still disagree
        if (System.currentTimeMillis() > deadline) {
            throw IllegalStateException(
                "the app puts the point ($xPt, $yPt) pt of page ${page + 1} at $fromApp in the root, but the drawn page puts it at $fromNode (the page node is at ${node.positionInRoot}, ${node.size.width} px wide, scale $scale px per pt; " +
                    "sideways pan ${if (panned) "not compared" else "compared"}): the two disagree by more than $CROSS_CHECK_PX px after ${CROSS_CHECK_SETTLE_MS / 1000f} s",
            )
        }
        waitForIdle()
        Thread.sleep(150)
    }
}

/** How far (px) the app's place for a point and the place worked out from the drawn page may differ: rounding of the fit's offsets, no more. */
private const val CROSS_CHECK_PX = 2f

/** How long the two may disagree while the page is still moving before the helper fails (they are compared again every 150 ms). */
private const val CROSS_CHECK_SETTLE_MS = 2_000L

/** Where a point of [page] (PDF points) is on the screen, in pixels: its place in the root (see [rootPointOf]) and the root's own place on the screen. The page must be on the screen. */
internal fun ComposeTestRule.screenPointOf(session: DocumentSession, page: Int, xPt: Float, yPt: Float): Offset =
    rootPointOf(session, page, xPt, yPt) + onRoot().fetchSemanticsNode().positionOnScreen

/**
 * The same point relative to the page node's **visible** top left, for a touch injected on the page node: Compose places `click(position)` from the node's bounds in the root (`boundsInRoot`, which are clipped to the list),
 * not from where the unclipped node begins (`positionInRoot`). A page scrolled partly above the list (after Done, on the open fold, its top was 188 px above the list's) put the tap that far down the page (tk-436aa8663cef).
 */
internal fun ComposeTestRule.pointInPageBox(session: DocumentSession, page: Int, xPt: Float, yPt: Float): Offset {
    val bounds = onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode().boundsInRoot
    return rootPointOf(session, page, xPt, yPt) - Offset(bounds.left, bounds.top)
}

/** What a word is, for a long press: the first hit of [word] on [page], in PDF points. */
internal fun ComposeTestRule.wordRect(session: DocumentSession, word: String, page: Int = 0, nth: Int = 0): PtRect {
    val hits = blockingWithClock { session.search(word).let { flow -> val all = ArrayList<SearchHit>(); flow.collect { all += it.hits }; all } }
    return hits.filter { it.page == page }.getOrNull(nth)?.rect ?: throw AssertionError("no '$word' number $nth on page ${page + 1}")
}

/** Brings the top of [page] to the reader's place (the viewer's own call for a rectangle: the same one the search uses) and waits until the reader is on it. */
internal fun ComposeTestRule.goToPage(session: DocumentSession, page: Int) {
    val viewer = app().viewerStates.peek(MAIN_WINDOW)!!
    blockingWithClock { viewer.centerOn(session, page, 0f, 0f, 1f, 1f) }
    waitFor("the reader to be on page ${page + 1}") { session.place.value.page == page }
    Thread.sleep(500)
}

/** A picture of the whole screen in the evidence folder of the run (the run script keeps it): what a person would see in this state. */
internal fun saveScreenshot(name: String) {
    Thread.sleep(600) // the frame of the state the test has just seen is on the screen
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
    val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
    File(dir, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
}
