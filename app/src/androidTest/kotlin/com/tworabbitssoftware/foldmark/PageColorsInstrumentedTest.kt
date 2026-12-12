// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.AnnotationId
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.MarkupKind
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryDialogState
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.ui.design.InkTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/**
 * F-20 "Page colours" (Normal / Dim / Night) in the real app, measured on the real screen (`UiAutomation.takeScreenshot`, so what is checked is what the phone shows): the page's pixels are the colour matrix of the Normal
 * page, the paper of a page with no tiles yet is not white, the selected word keeps its own colour, switching renders nothing, a JPEG is dimmed, a save in Night is the save of Normal, and the menu and Settings are one
 * setting. Tolerances: 10 levels a channel for a pixel compared with the matrix of the same pixel in Normal (the screen is the same picture, so only rounding differs).
 */
@RunWith(AndroidJUnit4::class)
class PageColorsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val hangDump = HangDump(idleLimitMillis = 60_000)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val evidence get() = File(context.getExternalFilesDir("evidence"), "page-colours").also { it.mkdirs() }
    private var originalFactory: (() -> PdfEngine)? = null

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        try {
            resetApp(compose)
        } finally {
            // the app's own engine back only after the document is closed: shutting an engine down under a render in flight ends that render with a cancellation its caller did not ask for
            originalFactory?.let { app().engineFactory = it; app().resetEngine() }
            opens.putTheEngineBack()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun viewer() = app().viewerStates.peek(MAIN_WINDOW)!!

    /** Opens [bytes] (a PDF unless [name] says otherwise) and runs [block] with the open session; the page's pictures are drawn first unless [waitForTiles] is false. */
    private fun withDocument(bytes: ByteArray = TestPdf.build(pages = 2), name: String? = null, waitForTiles: Boolean = true, block: (ActivityScenario<MainActivity>, DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes, displayName = name)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            if (waitForTiles) {
                waitFor("the tiles of page 1", 30_000) { viewer().cache.tilesOf(0) > 0 }
                settle()
            }
            block(scenario, session)
        }
    }

    /**
     * Waits until the page cache has held the same number of tiles for 1.5 s (real time, the Compose clock moving): the baseline of a count is taken when the first tile of page 1 has arrived plus 0.8 s, and on a
     * big window (pdf-fold, 2076 x 2152) more tiles were still coming: the count went from 5 to 10 in one long run and passed alone (tk-f0b950741934), a count that grew with no colour switched.
     */
    private fun waitForTheCacheToStandStill(standStillMillis: Long = 1_500, timeoutMillis: Long = 30_000) {
        val cache = viewer().cache
        var last = cache.tileCount
        var since = android.os.SystemClock.uptimeMillis()
        val end = since + timeoutMillis
        while (android.os.SystemClock.uptimeMillis() < end) {
            compose.waitForIdle()
            Thread.sleep(100)
            val now = cache.tileCount
            val at = android.os.SystemClock.uptimeMillis()
            if (now != last) { last = now; since = at }
            if (at - since >= standStillMillis) return
        }
        throw AssertionError("the page cache did not stand still in $timeoutMillis ms (it holds ${cache.tileCount} tiles)")
    }

    private fun settle() {
        Thread.sleep(800)
        compose.waitForIdle()
    }

    /** Chooses [colors] the way Settings does (the stored setting) and waits until the pages show [shown]. */
    private fun choose(colors: PageColors, shown: PageColors = colors) {
        app().settings.setPageColors(colors)
        waitFor("the pages in $shown") { viewer().pageColors == shown }
        settle()
    }

    private fun shot(name: String): Bitmap = instrumentation.uiAutomation.takeScreenshot().also { bitmap ->
        java.io.FileOutputStream(File(evidence, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Where a point of page 1, in PDF points from its top-left corner, is on the screen. */
    private fun screenOf(session: DocumentSession, xPt: Float, yPt: Float, page: Int = 0): Offset {
        val node = compose.onNodeWithTag(ViewerTags.page(page)).fetchSemanticsNode()
        val widthPt = runBlocking { session.pageSize(page) }.widthPt
        val scale = node.size.width / widthPt
        return Offset(node.positionOnScreen.x + xPt * scale, node.positionOnScreen.y + yPt * scale)
    }

    private fun Bitmap.at(p: Offset): Int = getPixel(p.x.toInt().coerceIn(0, width - 1), p.y.toInt().coerceIn(0, height - 1))

    private fun rgb(c: Int) = Triple(Color.red(c), Color.green(c), Color.blue(c))

    private fun close(a: Int, b: Int, tolerance: Int): Boolean = abs(Color.red(a) - Color.red(b)) <= tolerance && abs(Color.green(a) - Color.green(b)) <= tolerance && abs(Color.blue(a) - Color.blue(b)) <= tolerance

    /** The darkest pixel (the core of a glyph) inside the screen box of [quad], and where it is. */
    private fun darkestIn(shot: Bitmap, session: DocumentSession, quad: Quad): Offset {
        val tl = screenOf(session, quad.ulX, quad.ulY)
        val br = screenOf(session, quad.lrX, quad.lrY)
        var best = Offset(tl.x, tl.y)
        var darkest = Int.MAX_VALUE
        for (y in tl.y.toInt()..br.y.toInt()) for (x in tl.x.toInt()..br.x.toInt()) {
            val c = shot.at(Offset(x.toFloat(), y.toFloat()))
            val l = Color.red(c) + Color.green(c) + Color.blue(c)
            if (l < darkest) { darkest = l; best = Offset(x.toFloat(), y.toFloat()) }
        }
        return best
    }

    /** The most frequent colour inside the screen box of [quad] (the background under the glyphs: the paper, or the paper under a highlight). */
    private fun commonIn(shot: Bitmap, session: DocumentSession, quad: Quad): Int {
        val tl = screenOf(session, quad.ulX, quad.ulY)
        val br = screenOf(session, quad.lrX, quad.lrY)
        val counts = HashMap<Int, Int>()
        for (y in tl.y.toInt() + 1 until br.y.toInt()) for (x in tl.x.toInt() + 1 until br.x.toInt()) counts.merge(shot.at(Offset(x.toFloat(), y.toFloat())), 1, Int::plus)
        return counts.maxByOrNull { it.value }!!.key
    }

    private fun wordQuad(session: DocumentSession, word: String): Quad = compose.blockingWithClock { session.search(word).toList() }.flatMap { it.hits }.first { it.page == 0 }.quads.first()

    // ---------------------------------------------------------------- the colours of the page

    /**
     * Night and Dim are the colour matrix of the Normal page, pixel for pixel: the paper, the core of a glyph and the paper under a yellow highlight, read from the same screen in Normal, Dim and Night. Night's paper is
     * a very dark grey and its text a light grey, a yellow highlight keeps a yellow hue (a dark amber), and Dim's paper is about 60 %.
     */
    @Test fun dimAndNightAreTheColourMatrixOfTheNormalPageAndAHighlightStaysYellow() {
        withDocument { _, session ->
            val first = wordQuad(session, "Čačak")
            val second = wordQuad(session, "Ćuprija")
            runBlocking { session.perform(EditOp.AddMarkup(0, MarkupKind.Highlight, listOf(second), 0xFFFFF050.toInt(), 1f, AnnotationId.newId())) }
            waitFor("the highlight drawn") { val r = session.pageRevisions.value[0] ?: 0; r > 0 && session.pageRevisionsDrawn.value[0] == r }
            Thread.sleep(1_500)
            compose.waitForIdle()
            // the paper: well below the text line, in the left half (the scrubber is on the end edge, the pill at the bottom)
            val paper = screenOf(session, first.ulX, first.lrY + 60f)
            val normal = shot("01-normal")
            val glyph = darkestIn(normal, session, first)
            val underHighlight = commonIn(normal, session, second)
            val normalPaper = normal.at(paper)
            assertTrue("the Normal paper is white (${rgb(normalPaper)})", close(normalPaper, Color.WHITE, 6))
            assertTrue("the highlight is yellow in Normal (${rgb(underHighlight)})", Color.red(underHighlight) > 200 && Color.blue(underHighlight) < 160)

            choose(PageColors.Night)
            val night = shot("02-night")
            for ((what, at, normalColour) in listOf(Triple("the paper", paper, normalPaper), Triple("a glyph's core", glyph, normal.at(glyph)))) {
                val expected = PageColors.Night.apply(normalColour)
                assertTrue("Night: $what is the matrix of Normal's ${rgb(normalColour)}: expected ${rgb(expected)}, got ${rgb(night.at(at))}", close(night.at(at), expected, 10))
            }
            assertTrue("Night: the paper is a very dark grey, about #1E1E1E (${rgb(night.at(paper))})", close(night.at(paper), Color.rgb(30, 30, 30), 8))
            assertTrue("Night: black text is a light grey (${rgb(night.at(glyph))})", Color.red(night.at(glyph)) > 170)
            val highlightNight = commonIn(night, session, second)
            assertTrue("Night: the highlight is the matrix of Normal's: expected ${rgb(PageColors.Night.apply(underHighlight))}, got ${rgb(highlightNight)}", close(highlightNight, PageColors.Night.apply(underHighlight), 12))
            assertTrue("Night: the highlight keeps a yellow hue (red over green over blue: ${rgb(highlightNight)})", Color.red(highlightNight) > Color.blue(highlightNight) + 20 && Color.green(highlightNight) > Color.blue(highlightNight))

            choose(PageColors.Dim)
            val dim = shot("03-dim")
            assertTrue("Dim: the paper is about 60 % (${rgb(dim.at(paper))})", close(dim.at(paper), Color.rgb(153, 153, 153), 8))
            val highlightDim = commonIn(dim, session, second)
            assertTrue("Dim: the highlight is the matrix of Normal's: expected ${rgb(PageColors.Dim.apply(underHighlight))}, got ${rgb(highlightDim)}", close(highlightDim, PageColors.Dim.apply(underHighlight), 10))
        }
    }

    /** Switching the choice asks the engine for nothing and adds no bitmap (NFR-20, NFR-21): the page cache keeps its tiles, their count and their bytes, through Dim, Night and back to Normal. */
    @Test fun switchingThePageColoursRendersNothingAndAddsNoBitmap() {
        withDocument { _, _ ->
            val cache = viewer().cache
            waitForTheCacheToStandStill()
            val count = cache.tileCount
            val bytes = cache.bytes
            val generation = cache.generation
            for (colors in listOf(PageColors.Dim, PageColors.Night, PageColors.Normal, PageColors.Night)) {
                choose(colors)
                assertEquals("$colors: the cache's tiles", count, cache.tileCount)
                assertEquals("$colors: the cache's bytes", bytes, cache.bytes)
                assertEquals("$colors: the cache was not emptied", generation, cache.generation)
            }
        }
    }

    /** [color] at [alpha] over the Night paper: what one of Foldmark's own marks looks like on a Night page (it is laid over it, F-20, not multiplied into it). */
    private fun overNightPaper(color: Int, alpha: Double): Int =
        Color.rgb((alpha * Color.red(color) + (1 - alpha) * 30).toInt(), (alpha * Color.green(color) + (1 - alpha) * 30).toInt(), (alpha * Color.blue(color) + (1 - alpha) * 30).toInt())

    /**
     * The text selection and a search match are Foldmark's own marks: on a Night page they keep their own colours, laid over the dark paper (multiplying them into a nearly black page, as on a light page, hid them:
     * found by this build), and are not put through the page's matrix.
     */
    @Test fun theSelectionAndASearchMatchKeepTheirOwnColoursOnANightPage() {
        withDocument { _, session ->
            choose(PageColors.Night)
            val quad = wordQuad(session, "Šabac")
            val centre = screenOf(session, (quad.ulX + quad.lrX) / 2f, (quad.ulY + quad.lrY) / 2f)
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(Offset(centre.x - node.positionOnScreen.x, centre.y - node.positionOnScreen.y)) }
            waitFor("the word selected (its menu)") { present(com.tworabbitssoftware.foldmark.feature.search.SelectionTags.MENU) }
            settle()
            val selected = commonIn(shot("04-night-selection"), session, quad)
            val shade = overNightPaper(Color.rgb(0xB9, 0xCC, 0xF5), 0.45)
            assertTrue("the selection's shade over the Night paper: expected ${rgb(shade)}, got ${rgb(selected)}", close(selected, shade, 12))
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            waitFor("the selection gone") { !present(com.tworabbitssoftware.foldmark.feature.search.SelectionTags.MENU) }
            // a search for the second word: its match on page 1 is the current one
            compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.search.SearchTags.BUTTON).performClick()
            waitFor("S-04's box") { present(com.tworabbitssoftware.foldmark.feature.search.SearchTags.FIELD) }
            // the word goes in only once the box has the focus (tk-36f134317c1c: typed while the keyboard of a fresh phone image was still coming up, it was lost), and replaces what is there; then the
            // test waits for the search itself to hold the word and its current match, not for a time (a sleep does not move the test's clock)
            waitFor("S-04's box to have the focus") {
                compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.search.SearchTags.FIELD).fetchSemanticsNode().config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Focused) { false }
            }
            compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.search.SearchTags.FIELD).performTextReplacement("Ćuprija")
            val search = searchOf(session)
            waitFor("the search to hold the word and its current match on page 1") {
                val state = search.model.state
                state.query == "Ćuprija" && !state.searching && state.currentHit?.page == 0
            }
            compose.waitForIdle()
            val match = wordQuad(session, "Ćuprija")
            val marked = commonIn(shot("05-night-search-match"), session, match)
            val current = overNightPaper(Color.rgb(0xFF, 0xA2, 0x4A), 0.6)
            assertTrue("the current match over the Night paper: expected ${rgb(current)}, got ${rgb(marked)}", close(marked, current, 14))
        }
    }

    // ---------------------------------------------------------------- marks in reading (F-43) on a Night page

    /** What a highlight selected in reading mode shows (F-43), read the same way in each page colour. */
    private data class MarkShown(val sheetLine: String, val frameColour: Boolean, val noticeColour: Int, val listRow: String)

    private fun annotate(session: DocumentSession): com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return app().annotateOf(MAIN_WINDOW, session) // a wait's condition runs on the main thread
        var found: com.tworabbitssoftware.foldmark.feature.annotate.AnnotateController? = null
        instrumentation.runOnMainSync { found = app().annotateOf(MAIN_WINDOW, session) }
        return found!!
    }

    private fun textOf(tag: String): String {
        val config = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        val text = config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString(" ") { it.text }.orEmpty()
        val spoken = config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { null }?.joinToString(" ").orEmpty()
        return "$text | $spoken"
    }

    /** The most frequent colour inside the node [tag] on [shot], away from its edges (a card's own background). */
    private fun commonInNode(shot: Bitmap, tag: String): Int {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val counts = HashMap<Int, Int>()
        val inset = 6
        for (y in node.positionOnScreen.y.toInt() + inset until (node.positionOnScreen.y + node.size.height).toInt() - inset) for (x in node.positionOnScreen.x.toInt() + inset until (node.positionOnScreen.x + node.size.width).toInt() - inset) {
            counts.merge(shot.at(Offset(x.toFloat(), y.toFloat())), 1, Int::plus)
        }
        return counts.maxByOrNull { it.value }!!.key
    }

    /**
     * Selects the highlight over [word] with a real tap in reading mode and reads what F-43 shows: SH-06's line, whether the selection frame is drawn in its own blue (AnnotateOverlay's FRAME, #1565C0) along the mark's top edge,
     * the colour of the "Mark deleted" line after Delete (then Undo), and the row of "Marks on this page".
     */
    private fun markShown(session: DocumentSession, word: String, name: String): MarkShown {
        val quad = wordQuad(session, word)
        val centre = screenOf(session, (quad.ulX + quad.lrX) / 2f, (quad.ulY + quad.lrY) / 2f)
        RealTouch.shell("input tap ${centre.x.toInt()} ${centre.y.toInt()}")
        waitFor("SH-06 for the highlight in reading mode") { present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.SHEET) && annotate(session).selected.value != null }
        settle()
        val bounds = annotate(session).selected.value!!.bounds
        val frameShot = shot("12-$name-mark-selected")
        val topLeft = screenOf(session, bounds.left, bounds.top)
        val topRight = screenOf(session, bounds.right, bounds.top)
        var frame = 0
        for (y in topLeft.y.toInt() - 6..topLeft.y.toInt() + 6) for (x in topLeft.x.toInt() + 4..topRight.x.toInt() - 4) {
            if (close(frameShot.at(Offset(x.toFloat(), y.toFloat())), Color.rgb(0x15, 0x65, 0xC0), 16)) frame++
        }
        val sheetLine = textOf(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.SHEET_TYPE)
        compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.SHEET_DELETE).performClick()
        waitFor("Mark deleted") { present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.NOTICE) }
        settle()
        val notice = commonInNode(shot("13-$name-mark-deleted"), com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.NOTICE)
        compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.NOTICE_UNDO).performClick()
        waitFor("Undo to bring the highlight back") { compose.blockingWithClock { session.annotationsAt(0, (quad.ulX + quad.lrX) / 2f, (quad.ulY + quad.lrY) / 2f) }.isNotEmpty() }
        waitFor("the Mark deleted line gone") { !present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.NOTICE) }
        settle()
        instrumentation.runOnMainSync { annotate(session).deselect() }
        waitFor("the mark let go") { !present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.SHEET) && !present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.NOTICE) }
        val page = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
        val action = page.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == "Marks on this page" }
        instrumentation.runOnMainSync { action.action() }
        waitFor("Marks on this page") { present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.MARKS_LIST) }
        settle()
        val row = textOf(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.markRow(0))
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        waitFor("the list closed") { !present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.MARKS_LIST) }
        settle()
        return MarkShown(sheetLine, frame >= 20, notice, row)
    }

    /**
     * Marks in reading (F-43) on a Night page (tk-ea0f6117f5be): F-43 says the selection frame and SH-06 are overlays and keep their own colours. Read once in Normal and once in Night, for the same highlight: SH-06's line
     * names the STORED colour (the same words in both), the frame is drawn in its own blue in both (not put through the page's matrix), the "Mark deleted" line has the same colour, and "Marks on this page" names the
     * mark with the same words.
     */
    @Test fun aMarkSelectedInReadingModeKeepsItsFrameAndItsStoredColourNameOnANightPage() {
        withDocument { _, session ->
            val quad = wordQuad(session, "Ćuprija")
            compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.TextMarkup.add(session, app().toolStyles, MarkupKind.Highlight, listOf(0 to listOf(quad))) }
            waitFor("the highlight drawn") { val r = session.pageRevisions.value[0] ?: 0; r > 0 && session.pageRevisionsDrawn.value[0] == r }
            settle()
            val normal = markShown(session, "Ćuprija", "normal")
            choose(PageColors.Night)
            val night = markShown(session, "Ćuprija", "night")
            assertTrue("Normal: the selection frame is drawn in its blue", normal.frameColour)
            assertTrue("Night: the selection frame keeps its blue (it is not put through the page's matrix)", night.frameColour)
            assertEquals("SH-06 names the stored colour, the same in Normal and Night", normal.sheetLine, night.sheetLine)
            assertEquals("Marks on this page names the mark the same way in Normal and Night", normal.listRow, night.listRow)
            assertTrue("the Mark deleted line keeps its colour in Night: ${rgb(normal.noticeColour)} and ${rgb(night.noticeColour)}", close(normal.noticeColour, night.noticeColour, 6))
        }
    }

    // ---------------------------------------------------------------- no white flash (MIN-1)

    /**
     * Given Night, when a page comes on screen before its tiles are drawn, then no white page is shown (MIN-1 of rq-a32a5c14b85f): the engine is made to hold every picture back, and the page box is read while it has
     * nothing but its paper. That paper is the colour the same page has once it is drawn blank, in the app's light theme and in its dark one (the dark theme's own page colour is a shade off white, which showed on a
     * real phone set to dark, day 7).
     */
    @Test fun inNightAPageWithNoPicturesYetIsNotWhite() = noPicturesYet(ColourMode.Light, "05-night-no-pictures-yet")

    @Test fun inNightAPageWithNoPicturesYetIsNotWhiteInTheDarkTheme() = noPicturesYet(ColourMode.Dark, "05-night-no-pictures-yet-dark")

    private fun noPicturesYet(theme: ColourMode, name: String) {
        val gate = CompletableDeferred<Unit>()
        val app = app()
        originalFactory = app.engineFactory
        val real = originalFactory!!
        app.engineFactory = {
            val engine = real()
            object : PdfEngine by engine {
                override suspend fun renderTile(handle: com.tworabbitssoftware.foldmark.engine.api.DocumentHandle, request: TileRequest): Bitmap {
                    gate.await()
                    return engine.renderTile(handle, request)
                }
            }
        }
        app.resetEngine()
        val before = app.settings.state.value.colourMode
        app.settings.setColourMode(theme)
        app.settings.setPageColors(PageColors.Night)
        try {
            waitFor("the app's theme in memory") { app.settings.state.value.colourMode == theme }
            withDocument(waitForTiles = false) { _, session ->
                waitFor("the pages in Night") { viewer().pageColors == PageColors.Night }
                settle()
                assertEquals("no picture of page 1 yet", 0, viewer().cache.tilesOf(0))
                val shot = shot(name)
                val quad = Quad(100f, 300f, 400f, 300f, 100f, 400f, 400f, 400f)
                val paper = commonIn(shot, session, quad)
                assertTrue("the page with no pictures is the Night paper, not white (${rgb(paper)})", close(paper, Color.rgb(30, 30, 30), 8))
                // the pictures let through before the document closes, so no render is in flight when the test ends
                gate.complete(Unit)
                waitFor("the pictures after the gate opened", 30_000) { viewer().cache.tilesOf(0) > 0 }
                settle()
                val drawn = commonIn(shot("$name-then-drawn"), session, quad)
                assertTrue("before and after its pictures the blank page is the same colour: ${rgb(paper)} and ${rgb(drawn)}", close(paper, drawn, 3))
            }
        } finally {
            gate.complete(Unit)
            app.settings.setColourMode(before)
        }
    }

    // ---------------------------------------------------------------- the first frame (MIN-2 of rq-b973a202329e)

    /** Makes the engine hold every picture back until [gate] opens (the page then shows only its paper). */
    private fun holdPicturesBack(gate: CompletableDeferred<Unit>) {
        val app = app()
        originalFactory = app.engineFactory
        val real = originalFactory!!
        app.engineFactory = {
            val engine = real()
            object : PdfEngine by engine {
                override suspend fun renderTile(handle: com.tworabbitssoftware.foldmark.engine.api.DocumentHandle, request: TileRequest): Bitmap {
                    gate.await()
                    return engine.renderTile(handle, request)
                }
            }
        }
        app.resetEngine()
    }

    /**
     * A document opened in Night is in Night **from its first drawn frame** (MIN-2 of rq-b973a202329e): the Compose clock is held, the frames are let through one at a time until the page is there, and at that very
     * frame the pages must already be in Night and the paper (the pictures are held back) must not be white. Before the fix the choice was read from the file in an effect after the screen was up, so the first frames
     * were drawn in Normal.
     */
    @Test fun aDocumentOpenedInNightIsInNightFromItsFirstFrame() {
        val gate = CompletableDeferred<Unit>()
        holdPicturesBack(gate)
        app().settings.setPageColors(PageColors.Night)
        waitFor("the setting in memory") { app().settings.state.value.pageColors == PageColors.Night }
        val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 2))
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        compose.mainClock.autoAdvance = false
        try {
            ActivityScenario.launch<MainActivity>(intent).use {
                val end = System.currentTimeMillis() + 60_000
                while (!present(ViewerTags.page(0))) {
                    assertTrue("the page came within a minute", System.currentTimeMillis() < end)
                    compose.mainClock.advanceTimeByFrame()
                    Thread.sleep(20)
                }
                assertEquals("at the first frame that has the page, the pages are already in Night", PageColors.Night, viewer().pageColors)
                Thread.sleep(300) // the frame reaches the screen; the clock stays held, so nothing else is drawn meanwhile
                val session = app().sessions.peek(MAIN_WINDOW)!!
                val paper = commonIn(shot("08-first-frame-night"), session, Quad(100f, 300f, 400f, 300f, 100f, 400f, 400f, 400f))
                assertTrue("the paper of the first frame is not white (${rgb(paper)})", !close(paper, Color.WHITE, 40))
                gate.complete(Unit)
                compose.mainClock.autoAdvance = true
                waitFor("the pictures after the gate opened", 30_000) { viewer().cache.tilesOf(0) > 0 }
                settle()
            }
        } finally {
            gate.complete(Unit)
            compose.mainClock.autoAdvance = true
        }
    }

    // ---------------------------------------------------------------- the markup being dragged (MIN-1 of rq-b973a202329e)

    private var downTime = 0L

    private fun inject(action: Int, at: Offset) {
        val event = android.view.MotionEvent.obtain(downTime, android.os.SystemClock.uptimeMillis(), action, at.x, at.y, 0)
        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        try {
            assertTrue("the system took the injected event", instrumentation.uiAutomation.injectInputEvent(event, true))
        } finally {
            event.recycle()
        }
    }

    /**
     * The most frequent **coloured** pixel (red well over blue) in the strip from [from] to [to], 6 px above and below: the band being dragged, or the highlight's paper under the letters. Not the most coloured
     * one: an edge of a white letter over the band is a little "more yellow" than the band itself (real phones, day 7: (115,105,69) against the band's (57,47,12)).
     */
    private fun highlightColour(shot: Bitmap, from: Offset, to: Offset): Int {
        val counts = HashMap<Int, Int>()
        for (y in from.y.toInt() - 6..from.y.toInt() + 6) for (x in from.x.toInt()..to.x.toInt()) {
            val c = shot.at(Offset(x.toFloat(), y.toFloat()))
            if (Color.red(c) - Color.blue(c) > 20) counts.merge(c, 1, Int::plus)
        }
        return requireNotNull(counts.maxByOrNull { it.value }) { "no highlight colour between $from and $to" }.key
    }

    /**
     * Given Night, the highlight being dragged in annotate mode (the line that previews it) has the colour of the mark it makes (MIN-1 of rq-b973a202329e): before the fix the preview was drawn unfiltered, a bright
     * yellow that turned into a dark amber at the lift.
     */
    @Test fun inNightTheHighlightBeingDraggedHasTheColourOfTheHighlightItMakes() {
        withDocument { _, session ->
            choose(PageColors.Night)
            compose.enterAnnotateModeThroughTheMenu(real = true)
            waitFor("annotate mode's tools") { present(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.tool(com.tworabbitssoftware.foldmark.core.model.ToolKind.Highlight)) }
            RealTouch.tap(compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags.tool(com.tworabbitssoftware.foldmark.core.model.ToolKind.Highlight)).fetchSemanticsNode())
            waitFor("the Highlight tool") { app().activeTool.tool == com.tworabbitssoftware.foldmark.core.model.ToolKind.Highlight }
            settle()
            val word = wordQuad(session, "Čačak")
            val from = screenOf(session, word.ulX + 2f, (word.ulY + word.lrY) / 2f)
            val to = screenOf(session, word.lrX - 2f, (word.ulY + word.lrY) / 2f)
            downTime = android.os.SystemClock.uptimeMillis()
            inject(android.view.MotionEvent.ACTION_DOWN, from)
            for (i in 1..12) {
                inject(android.view.MotionEvent.ACTION_MOVE, Offset(from.x + (to.x - from.x) * i / 12f, from.y))
                Thread.sleep(20)
            }
            Thread.sleep(500)
            compose.waitForIdle()
            val preview = highlightColour(shot("09-night-highlight-dragged"), from, to)
            inject(android.view.MotionEvent.ACTION_UP, to)
            waitFor("the highlight made and drawn") { val r = session.pageRevisions.value[0] ?: 0; r > 0 && session.pageRevisionsDrawn.value[0] == r }
            Thread.sleep(1_000)
            compose.waitForIdle()
            val word2 = wordQuad(session, "Čačak") // again: the "1 change" line moved the pages down
            val middle2 = (word2.ulY + word2.lrY) / 2f
            val made = highlightColour(shot("10-night-highlight-made"), screenOf(session, word2.ulX + 2f, middle2), screenOf(session, word2.lrX - 2f, middle2))
            assertTrue("the preview and the highlight it makes have the same colour in Night: ${rgb(preview)} and ${rgb(made)}", close(preview, made, 30))
            assertTrue("and it is the dark amber of a Night highlight, not a bright yellow (${rgb(preview)})", Color.green(preview) < 110)
        }
    }

    // ---------------------------------------------------------------- a picture file

    /** A JPEG open in Night is shown dimmed, not inverted (a picture file shows Night as Dim), and the menu row says so. */
    @Test fun aJpegInNightIsDimmedNotInvertedAndTheMenuSaysSo() {
        val bitmap = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        for (y in 0 until 200) for (x in 0 until 300) bitmap.setPixel(x, y, Color.rgb(200, 40, 40))
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        withDocument(jpeg, name = "Šabac.jpg") { _, session ->
            val size = runBlocking { session.pageSize(0) }
            val white = screenOf(session, size.widthPt * 0.75f, size.heightPt * 0.75f)
            val red = screenOf(session, size.widthPt * 0.25f, size.heightPt * 0.25f)
            val normal = shot("06-jpeg-normal")
            choose(PageColors.Night, shown = PageColors.Dim)
            val night = shot("07-jpeg-night")
            for ((what, at) in listOf("the white" to white, "the red" to red)) {
                val expected = PageColors.Dim.apply(normal.at(at))
                assertTrue("a JPEG in Night is dimmed: $what is ${rgb(night.at(at))}, Dim of ${rgb(normal.at(at))} is ${rgb(expected)}", close(night.at(at), expected, 10))
            }
            compose.onAllNodesWithTag(MenuTags.BUTTON).onFirst().performClick()
            waitFor("the menu") { present(MenuTags.MENU) }
            val announced = compose.onNodeWithTag(MenuTags.PAGE_COLORS_ANNOUNCEMENT).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
            assertEquals("Page colours: Night (pictures: Dim)", announced)
            assertEquals("and no line of words says it", 0, compose.onAllNodesWithText("(pictures: Dim)", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    // ---------------------------------------------------------------- the file never changes

    /**
     * Given Night and an edit, when the document is saved, then the file is the same as the same edit saved in Normal: the two saved files draw the same pixels (here with MuPDF; `qpdf --check` and a Poppler render of
     * the two files, which this test writes to the evidence, are run on the computer).
     */
    @Test fun aSaveInNightIsTheSaveOfNormal() {
        val files = PageColors.entries.filter { it != PageColors.Dim }.map { colors ->
            var out: File? = null
            withDocument { _, session ->
                choose(colors)
                runBlocking { session.perform(EditOp.AddMarkup(0, MarkupKind.Highlight, listOf(wordQuad(session, "Čačak")), 0xFFFFF050.toInt(), 1f, AnnotationId.newId())) }
                val file = File(evidence, "saved-in-${colors.key}.pdf")
                runBlocking { session.writeNewVersion(file) }
                out = file
            }
            resetApp(compose)
            out!!
        }
        val engine = app().engine
        val pictures = files.map { file ->
            val handle = (runBlocking { engine.open(fileSource(file), null) } as com.tworabbitssoftware.foldmark.engine.api.OpenResult.Opened).handle
            try {
                runBlocking { engine.renderTile(handle, TileRequest(0, 0.5f, 0, 0, 297, 421)) }.let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) } }
            } finally {
                runBlocking { engine.close(handle) }
            }
        }
        assertTrue("the file saved in Night draws exactly what the file saved in Normal draws", pictures[0].contentEquals(pictures[1]))
    }

    // ---------------------------------------------------------------- one setting

    /** "Page colours" chosen in the Document menu is the Settings choice too; it is kept when the screen is made again (the stored setting) and "Reset all settings" makes it Normal. */
    @Test fun theMenuAndSettingsAreOneSettingKeptAndResetAllMakesItNormal() {
        withDocument { scenario, _ ->
            compose.onAllNodesWithTag(MenuTags.BUTTON).onFirst().performClick()
            waitFor("the menu") { present(MenuTags.MENU) }
            compose.onNodeWithTag(MenuTags.pageColors(PageColors.Night)).performClick()
            waitFor("the pages in Night") { viewer().pageColors == PageColors.Night }
            assertTrue("the menu stays open after a choice", present(MenuTags.MENU))
            val announced = compose.onNodeWithTag(MenuTags.PAGE_COLORS_ANNOUNCEMENT).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
            assertEquals("Page colours: Night", announced)
            assertEquals("and no line of words says it", 0, compose.onAllNodesWithText("Page colours: Night", useUnmergedTree = true).fetchSemanticsNodes().size)
            assertTrue("the chosen button shows it", compose.onNodeWithTag(MenuTags.pageColors(PageColors.Night)).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Selected])
            assertTrue("a screen reader hears the choice (a live region)", compose.onNodeWithTag(MenuTags.PAGE_COLORS_ANNOUNCEMENT).fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsProperties.LiveRegion))
            waitFor("Settings shows Night") { app().settings.state.value.pageColors == PageColors.Night }
            assertEquals("the stored setting", PageColors.Night, app().home.prefs.pageColors)
            scenario.recreate()
            waitFor("the first page again") { present(ViewerTags.page(0)) }
            waitFor("still Night after the screen was made again") { viewer().pageColors == PageColors.Night }
            app().settings.resetAll()
            waitFor("Normal after Reset all settings") { viewer().pageColors == PageColors.Normal }
            assertEquals(PageColors.Normal, app().home.prefs.pageColors)
            waitFor("Settings shows Normal") { app().settings.state.value.pageColors == PageColors.Normal }
        }
    }

    // ---------------------------------------------------------------- the "Opening…" screen (review MINOR-A of rq-629bb5285ffa)

    private val opens = HeldOpens()

    private fun choose(theme: ColourMode, colors: PageColors) {
        app().settings.setColourMode(theme)
        app().settings.setPageColors(colors)
        waitFor("the settings in memory") { app().settings.state.value.let { it.colourMode == theme && it.pageColors == colors } }
    }

    /** What the "Opening…" screen shows: the paper of its page (below the lines), one of the grey lines, and the room around the page. */
    private class Opening(val paper: Int, val line: Int, val around: Int)

    private fun openingScreen(name: String): Opening {
        waitFor("the Opening screen's page") { present(OpeningTags.OPENING_PAGE) }
        settle()
        val node = compose.onNodeWithTag(OpeningTags.OPENING_PAGE).fetchSemanticsNode()
        val density = node.layoutInfo.density.density
        val shot = shot(name)
        fun at(xDp: Float, yDp: Float) = shot.at(Offset(node.positionOnScreen.x + xDp * density, node.positionOnScreen.y + yDp * density))
        // the fifth line (32 dp of padding, 24 dp a line): the page's top rows lie under the framework's title bar
        return Opening(paper = at(150f, 300f), line = at(60f, 133f), around = at(-6f, 300f))
    }

    private fun viewIntent(address: String) = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address)).setClass(context, MainActivity::class.java)

    private fun debugIntent(address: String) = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, address)

    /** The "Opening…" page is the colour the document's own blank paper has when it is drawn, and its lines and the room around it are the page colours' too. */
    private fun theOpeningPageIsTheDrawnPaper(theme: ColourMode, colors: PageColors, name: String) {
        opens.hold()
        val before = app().settings.state.value.colourMode
        try {
            choose(theme, colors)
            ActivityScenario.launch<MainActivity>(debugIntent(DeviceProvider(context, "normal", TestPdf.build(pages = 2)).address)).use {
                val opening = openingScreen(name)
                opens.letThrough()
                waitFor("the first page") { present(ViewerTags.page(0)) }
                waitFor("the tiles of page 1", 30_000) { viewer().cache.tilesOf(0) > 0 }
                settle()
                val session = app().sessions.peek(MAIN_WINDOW)!!
                val drawn = commonIn(shot("$name-then-drawn"), session, Quad(100f, 300f, 400f, 300f, 100f, 400f, 400f, 400f))
                assertTrue("the Opening page has the colour of a drawn blank page: ${rgb(opening.paper)} and ${rgb(drawn)}", close(opening.paper, drawn, 3))
                val line = colors.apply(0xFFF3F4F7.toInt())
                assertTrue("its lines are the page's grey in these colours: ${rgb(opening.line)}, expected ${rgb(line)}", close(opening.line, line, 2))
                assertTrue("around the page it is dark, as in the viewer: ${rgb(opening.around)}", close(opening.around, 0xFF0E0E0E.toInt(), 3))
            }
        } finally {
            opens.letThrough()
            app().settings.setColourMode(before)
        }
    }

    @Test fun inNightTheOpeningPageIsTheColourOfTheDrawnPage() = theOpeningPageIsTheDrawnPaper(ColourMode.Light, PageColors.Night, "11-opening-night")

    @Test fun inNightTheOpeningPageIsTheColourOfTheDrawnPageInTheDarkTheme() = theOpeningPageIsTheDrawnPaper(ColourMode.Dark, PageColors.Night, "11-opening-night-dark")

    @Test fun inDimTheOpeningPageIsTheColourOfTheDrawnPage() = theOpeningPageIsTheDrawnPaper(ColourMode.Light, PageColors.Dim, "12-opening-dim")

    @Test fun inDimTheOpeningPageIsTheColourOfTheDrawnPageInTheDarkTheme() = theOpeningPageIsTheDrawnPaper(ColourMode.Dark, PageColors.Dim, "12-opening-dim-dark")

    /** Normal is as it was: the theme's page, its field grey for the lines, its background around. */
    @Test fun inNormalTheOpeningScreenKeepsTheThemesColours() {
        opens.hold()
        val before = app().settings.state.value.colourMode
        try {
            for ((theme, expected) in listOf(ColourMode.Light to InkTheme.light, ColourMode.Dark to InkTheme.dark)) {
                opens.hold()
                choose(theme, PageColors.Normal)
                ActivityScenario.launch<MainActivity>(debugIntent(DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address)).use {
                    val opening = openingScreen("13-opening-normal-$theme")
                    assertTrue("$theme paper ${rgb(opening.paper)}", close(opening.paper, expected.page.toArgb(), 2))
                    assertTrue("$theme line ${rgb(opening.line)}", close(opening.line, expected.field.toArgb(), 2))
                    assertTrue("$theme around ${rgb(opening.around)}", close(opening.around, expected.bg.toArgb(), 2))
                    opens.letThrough()
                    waitFor("the first page") { present(ViewerTags.page(0)) }
                }
                resetApp(compose)
            }
        } finally {
            opens.letThrough()
            app().settings.setColourMode(before)
        }
    }

    /** A picture shows Night as Dim, and so does its "Opening…" page. */
    @Test fun inNightAPicturesOpeningPageIsDimmed() {
        opens.hold()
        val bitmap = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        choose(ColourMode.Light, PageColors.Night)
        try {
            ActivityScenario.launch<MainActivity>(debugIntent(DeviceProvider(context, "normal", jpeg, displayName = "Šabac.jpg").address)).use {
                val opening = openingScreen("20-opening-picture")
                assertTrue("Dim's paper ${rgb(opening.paper)}", close(opening.paper, PageColors.Dim.apply(Color.WHITE), 3))
                opens.letThrough()
                waitFor("the picture") { present(ViewerTags.page(0)) }
            }
        } finally {
            opens.letThrough()
        }
    }

    // each way a document opens passes through the Night "Opening…" page

    private fun theWayInShowsTheNightPage(name: String, launch: () -> ActivityScenario<MainActivity>, afterwards: () -> Unit = { waitFor("the first page") { present(ViewerTags.page(0)) } }) {
        choose(ColourMode.Light, PageColors.Night)
        try {
            launch().use {
                val opening = openingScreen(name)
                assertTrue("the page is the Night paper: ${rgb(opening.paper)}", close(opening.paper, PageColors.Night.apply(Color.WHITE), 3))
                opens.letThrough()
                afterwards()
            }
        } finally {
            opens.letThrough()
        }
    }

    @Test fun openWithFromAnotherAppShowsTheNightPage() {
        opens.hold()
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        theWayInShowsTheNightPage("14-opening-open-with", { ActivityScenario.launch(viewIntent(address)) })
    }

    @Test fun openingFromHomeShowsTheNightPage() {
        opens.hold()
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        theWayInShowsTheNightPage("15-opening-home", {
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).also {
                instrumentation.runOnMainSync { app().openDocument(MAIN_WINDOW, android.net.Uri.parse(address), openedFromHome = true) } // what a tap on Home's list calls
            }
        })
    }

    @Test fun theReopenAfterAndroidClosedTheAppShowsTheNightPage() {
        opens.hold()
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        theWayInShowsTheNightPage("16-opening-restored", {
            app().lastDocuments.save(MAIN_WINDOW, address)
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).also {
                instrumentation.runOnMainSync { app().restoreDocument(MAIN_WINDOW) } // what the Activity does when it comes back with no session
            }
        })
    }

    @Test fun aFileWithUnsavedChangesShowsTheNightPageBeforeItsQuestion() {
        opens.hold()
        opens.letThrough() // the first open goes straight through
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        ActivityScenario.launch<MainActivity>(debugIntent(address)).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            val word = wordQuad(session, "Čačak")
            runBlocking { session.perform(EditOp.AddMarkup(0, MarkupKind.Highlight, listOf(word), 0xFFFFF050.toInt(), 1f, AnnotationId.newId())) }
            runBlocking { app().closeDocument(MAIN_WINDOW).join() }
        }
        opens.hold()
        theWayInShowsTheNightPage("17-opening-unsaved", { ActivityScenario.launch(debugIntent(address)) }) {
            waitFor("D-03's question") { app().recoveryOf(MAIN_WINDOW)?.dialog?.value is RecoveryDialogState.Recover }
        }
    }

    /** A protected file passes through the same page; the password question itself draws no page. */
    @Test fun aProtectedFileShowsTheNightPageAndThenAsksOverNoPage() {
        opens.hold()
        theWayInShowsTheNightPage("18-opening-password", { ActivityScenario.launch(openIntent(Fixtures.PASSWORD_USER)) }) {
            waitFor("the password question") { present(OpeningTags.PASSWORD_DIALOG) }
            assertTrue("no page under the question", !present(OpeningTags.OPENING_PAGE))
            shot("18-password-question")
        }
    }

    /** While a copy is made there is no page, only the room for it: in Night that room is dark too, in the light theme. */
    @Test fun whileACopyIsMadeTheRoomForThePageIsDarkInNight() {
        val release = java.util.concurrent.CountDownLatch(1)
        val blocks = java.util.concurrent.atomic.AtomicInteger()
        val observer = app().copyObserver
        app().copyObserver = { _, _ -> if (blocks.incrementAndGet() > 1) release.await(60, java.util.concurrent.TimeUnit.SECONDS) } // the first block's progress is shown, then the copy stands still
        choose(ColourMode.Light, PageColors.Night)
        runBlocking { app().closeDocument(MAIN_WINDOW).join() } // the card is for a window with no document: an earlier test's must not be left in it
        try {
            val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1, padBytes = 500_000)).address // several blocks of 64 KB
            ActivityScenario.launch<MainActivity>(viewIntent(address)).use {
                waitFor("the copy card") { present(OpeningTags.OPENING_COPYING) }
                val opening = openingScreen("19-copying-night")
                assertTrue("the room for the page ${rgb(opening.paper)}", close(opening.paper, 0xFF0E0E0E.toInt(), 3))
                assertTrue("around it ${rgb(opening.around)}", close(opening.around, 0xFF0E0E0E.toInt(), 3))
                release.countDown()
                waitFor("the first page") { present(ViewerTags.page(0)) }
            }
        } finally {
            release.countDown()
            app().copyObserver = observer
        }
    }
}
