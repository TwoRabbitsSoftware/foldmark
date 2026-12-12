// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.app.UiAutomation
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.model.ToolStyleDefaults
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.sign.ResourceTextWidth
import com.tworabbitssoftware.foldmark.feature.sign.SessionSignaturePlacer
import com.tworabbitssoftware.foldmark.feature.sign.SignTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

/**
 * **The Play store screenshots** (tk-afe634e6884c; docs/release/play/listing.md, "Screenshots"). Each test opens the app in one state of the listing, with the sample documents of [StoreSamples] (our own text,
 * place names only), and saves the picture of the whole screen as `store-<phone|fold>-NN-<name>.png` in the evidence folder; the run script pulls it, and the PNGs are copied to `docs/release/play/screenshots/`.
 *
 * **A clean look**, made by the test and undone by it: the System UI demo mode (clock 12:00, full battery, full signal, no notifications), the light theme, the default text size, and, on a tall phone, a display
 * no taller than twice its width (Play's rule: the long side at most twice the short side; pdf-phone is 1080 x 2424). The app is the debug build, whose label is "Foldmark".
 *
 * **Phone** (portrait, the 7 of the listing): the tests whose names begin `phone`; they are skipped in a wide window. **Open fold** (landscape, the 2): `fold`; they are skipped in a narrow window.
 * Not taken: forms (not in the app), the recover dialog (the listing's alternative to "Saved just now").
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshotsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    /** Said once, before anything is changed: a window that is wide (the open fold) or narrow (a phone). */
    private var wideWindow = false

    private var nightBefore: String? = null
    private var fontScaleBefore: String? = null
    private var userRotationBefore: String? = null
    private var autoRotateBefore: String? = null
    private var demoAllowedBefore: String? = null
    private var sizeChanged = false

    /**
     * Set once [setUp] is past its emulator check, before it changes anything. JUnit runs [tearDown] also when the check SKIPPED the test (an assumption in `@Before`),
     * and a skipped test must change nothing on the phone: without this, the tearDown of a skip on a real Pixel 9 unfroze the screen turn and the phone turned to
     * landscape for the classes after it (Test Lab, 2026-12-03, matrix-3p7lmtd0ao1j0: TalkBackFlowsM7bTest found no top bar; tk-468cb7458c18).
     */
    private var changing = false

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { fd -> java.io.FileInputStream(fd.fileDescriptor).readBytes().toString(Charsets.UTF_8) }

    @Before fun setUp() {
        DeviceKind.assumeEmulator("turns the display size, the screen turn, the night mode and the text size, and shows a demo status bar")
        changing = true
        val config = context.resources.configuration
        wideWindow = config.screenWidthDp >= 600 && config.screenHeightDp >= 480
        resetApp(compose)
        nightBefore = Regex("Night mode: (\\w+)").find(shell("cmd uimode night"))?.groupValues?.get(1)
        fontScaleBefore = shell("settings get system font_scale").trim()
        userRotationBefore = shell("settings get system user_rotation").trim()
        autoRotateBefore = shell("settings get system accelerometer_rotation").trim()
        demoAllowedBefore = shell("settings get global sysui_demo_allowed").trim()
        shell("cmd uimode night no")
        shell("settings put system font_scale 1.0")
        demoMode(true)
        if (!wideWindow) {
            // Play: the long side at most twice the short side (pdf-phone: 1080 x 2424); the density stays, so the layout is the phone's
            val size = Regex("Physical size: (\\d+)x(\\d+)").find(shell("wm size"))
            val w = size?.groupValues?.get(1)?.toInt()
            val h = size?.groupValues?.get(2)?.toInt()
            if (w != null && h != null && h > 2 * w) {
                shell("wm size ${w}x${2 * w}")
                sizeChanged = true
                Thread.sleep(2_000)
            }
        }
    }

    @After fun tearDown() {
        // a skipped test changed nothing: no screen-turn unfreeze, no demo-mode broadcast, no device_state reset, no resetApp
        if (!changing) return
        runCatching { demoMode(false) }
        runCatching { if (sizeChanged) shell("wm size reset") }
        runCatching { instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_UNFREEZE) }
        // the freeze of the screen turn leaves user_rotation at 1: the two shared settings are put back as they were
        runCatching { userRotationBefore?.takeIf { it.toIntOrNull() != null }?.let { shell("settings put system user_rotation $it") } }
        runCatching { autoRotateBefore?.takeIf { it.toIntOrNull() != null }?.let { shell("settings put system accelerometer_rotation $it") } }
        runCatching { shell("cmd device_state state reset") }
        runCatching { nightBefore?.let { shell("cmd uimode night $it") } }
        runCatching { fontScaleBefore?.let { shell(if (it == "null" || it.isEmpty()) "settings delete system font_scale" else "settings put system font_scale $it") } }
        resetApp(compose)
    }

    /** The status bar of the pictures: 12:00, full battery, full signal, no notification icons. */
    private fun demoMode(on: Boolean) {
        if (on) {
            shell("settings put global sysui_demo_allowed 1")
            for (c in listOf(
                "enter", "clock -e hhmm 1200", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4 -e fully true",
                "network -e mobile show -e datatype none -e level 4 -e fully true", "notifications -e visible false",
            )) shell("am broadcast -a com.android.systemui.demo -e command $c")
        } else {
            shell("am broadcast -a com.android.systemui.demo -e command exit")
            val before = demoAllowedBefore
            shell(if (before == null || before == "null" || before.isEmpty()) "settings delete global sysui_demo_allowed" else "settings put global sysui_demo_allowed $before")
        }
    }

    // ---------------------------------------------------------------- the phone (portrait)

    @Test fun phone01Reading() {
        assumeTrue("a phone: this picture is for a narrow window", !wideWindow)
        withDocument(StoreSamples.report(), REPORT_NAME) {
            compose.waitFor("the top bar") { compose.present(NavigationTags.TOP_BAR) }
            // the page pill comes with the first move of the page: a small move down and back brings it
            if (!compose.present(NavigationTags.PILL)) {
                compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { swipe(Offset(width / 2f, height * 0.45f), Offset(width / 2f, height * 0.40f), durationMillis = 300) }
                compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { swipe(Offset(width / 2f, height * 0.40f), Offset(width / 2f, height * 0.45f), durationMillis = 300) }
            }
            settlePage()
            shot("phone-01-reading")
        }
    }

    @Test fun phone02Highlighting() {
        assumeTrue("a phone", !wideWindow)
        withDocument(StoreSamples.report(), REPORT_NAME) { session ->
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            highlightFirstLine(session)
            shot("phone-02-highlighting")
        }
    }

    @Test fun phone03Drawing() {
        assumeTrue("a phone", !wideWindow)
        withDocument(StoreSamples.report(), REPORT_NAME) { session ->
            enterAnnotateMode()
            drawPenAndHighlighterPen(session)
            awaitMarksOnThePage(session, marks = 2)
            shot("phone-03-drawing")
        }
    }

    @Test fun phone04Signing() {
        assumeTrue("a phone", !wideWindow)
        // as SigningInstrumentedTest does it, and as a person meets it the first time: the pad, Done, D-16 ("About drawn signatures") with its OK, then the placing
        // resetApp puts the placing seam back to "nothing to place with" (UnavailablePlacer, for the tests that count what is placed): the app's own placer is put back, as FoldmarkApp builds it
        app().signaturePlacer = SessionSignaturePlacer({ app().sessions.peek(MAIN_WINDOW) }, ResourceTextWidth(app()))
        withDocument(StoreSamples.booking(), "Guesthouse booking.pdf") { session ->
            // the pad opens on the open document, for the line to sign on (its field), as a form's signature field does
            instrumentation.runOnMainSync { app().signing.open(SignTarget("page 1", page = 0, field = StoreSamples.SIGNATURE_FIELD)) }
            compose.waitFor("the signature pad") { compose.present(SignTags.CANVAS) }
            Thread.sleep(800) // the sheet has finished moving in
            compose.onNodeWithTag(SignTags.CANVAS).performTouchInput {
                // a signature: a flowing line with a loop, then a short underline
                swipe(curve = { t ->
                    val f = t / 900f
                    Offset(width * (0.12f + 0.70f * f), height * (0.52f - 0.20f * sin(f * 3.5f * PI.toFloat()) * (1f - 0.45f * f)))
                }, durationMillis = 900)
            }
            compose.onNodeWithTag(SignTags.CANVAS).performTouchInput { swipe(Offset(width * 0.18f, height * 0.78f), Offset(width * 0.78f, height * 0.70f), durationMillis = 350) }
            compose.waitFor("the strokes to be seen") { !disabled(SignTags.DONE) }
            shot("phone-04-signing-pad") // the drawing pad, as an extra
            runCatching { compose.onNodeWithTag(SignTags.DONE).performScrollTo() }
            compose.onNodeWithTag(SignTags.DONE).performClick()
            try {
                waitUntil("the signature to be placed on the page") {
                    // D-16 ("About drawn signatures") comes once, if the note was not marked seen: OK goes on to the placing
                    if (compose.present(SignTags.ABOUT_OK)) {
                        runCatching { compose.onNodeWithTag(SignTags.ABOUT_OK).performScrollTo() }
                        compose.onNodeWithTag(SignTags.ABOUT_OK).performClick()
                    }
                    runBlocking { session.edits.entriesAfterBase() }.any { it.op is EditOp.AddInk }
                }
            } catch (e: AssertionError) {
                saveScreenshot("store-fail-signing-not-placed")
                val notice = if (compose.present(SignTags.NOTICE)) textOf(SignTags.NOTICE) else "no notice"
                throw AssertionError("${e.message}; on the screen: pad ${compose.present(SignTags.CANVAS)}, D-16 ${compose.present(SignTags.ABOUT_OK)}, notice: $notice; edits: ${runBlocking { session.edits.entriesAfterBase() }.map { it.op::class.simpleName }}", e)
            }
            compose.waitFor("the pad to be gone") { !compose.present(SignTags.CANVAS) }
            settlePage()
            Thread.sleep(1_000) // the page is drawn again with the signature in it
            shot("phone-04-signing")
        }
    }

    @Test fun phone05Search() {
        assumeTrue("a phone", !wideWindow)
        withDocument(StoreSamples.report(), REPORT_NAME) {
            compose.onNodeWithTag(SearchTags.BUTTON).performClick()
            compose.waitFor("the search field") { compose.present(SearchTags.FIELD) }
            compose.onNodeWithTag(SearchTags.FIELD).performTextInput(StoreSamples.SEARCH_WORD)
            compose.waitFor("the matches: 1 of ${StoreSamples.SEARCH_MATCHES}") { textOf(SearchTags.STATUS).contains("of ${StoreSamples.SEARCH_MATCHES}") }
            repeat(2) {
                compose.onNodeWithTag(SearchTags.NEXT).performClick()
                compose.waitForIdle()
                Thread.sleep(400)
            }
            compose.waitFor("the third match: 3 of ${StoreSamples.SEARCH_MATCHES}") { textOf(SearchTags.STATUS).contains("3 of ${StoreSamples.SEARCH_MATCHES}") }
            settlePage()
            shot("phone-05-search")
        }
    }

    @Test fun phone06Home() {
        assumeTrue("a phone", !wideWindow)
        val notes = listOf(
            Triple("Niš timetable.pdf", StoreSamples.notes("Niš timetable", "Trains to Niš leave Čačak every second hour. The last one is at ten in the evening.", "Buy the ticket at the station: the machine on the platform takes only coins.", "A day return to Kruševac costs less than a coffee in the square, and the carriages are warm in winter.", "Plan an hour in Niš itself: the fortress is close to the station and the market opens at seven."), false),
            Triple("Kraljevo and Kruševac.pdf", StoreSamples.notes("Kraljevo and Kruševac", "Kraljevo sits where two rivers meet. The old town is small and the cafes by the water open early.", "Kruševac has a long main street and a hilltop park. From the top the roofs run down to the river.", "Between the two towns the road passes orchards, a sawmill and a very old bridge.", "Allow a morning for each, and take the afternoon train back."), false),
            Triple("Šabac and Žabalj.pdf", StoreSamples.notes("Šabac and Žabalj", "Two small towns on the plain, an easy day apart. Šabac has its walk along the river and Žabalj its quiet main street.", "Žabalj has a museum of local crafts. Šabac has a fortress, a market and a long beach in summer.", "The road between them is flat and straight, good for cycling, with a fountain in every village.", "Take water and a hat: there is little shade on the plain."), false),
            Triple("Zrenjanin walking notes.pdf", StoreSamples.zrenjaninNotes(), false),
            Triple("Kolubara river book.epub", StoreSamples.book("Kolubara river book"), true),
            Triple(REPORT_NAME, StoreSamples.report(), false),
        )
        val ids = notes.map { (name, bytes, _) ->
            closeSession()
            val provider = DeviceProvider(context, "normal", bytes, displayName = name)
            app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
            val id = DocumentIdentity.idOf(DocumentIdentity.of(provider.address))
            waitUntil("$name is open and in the recent list") {
                app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && (app().home.store.entry(id)?.pageCount ?: 0) > 0
            }
            Thread.sleep(500)
            id
        }
        closeSession()
        runBlocking { app().home.refresh() }
        ids.forEach { id -> waitUntil("the first-page picture of $id") { runBlocking { app().home.thumbnail(id) } != null } }
        app().lastDocuments.clear(MAIN_WINDOW)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitFor("Home") { compose.onRoot().fetchSemanticsNode().children.isNotEmpty() }
            Thread.sleep(1_500)
            compose.waitForIdle()
            shot("phone-06-home")
        }
    }

    @Test fun phone07Saved() {
        assumeTrue("a phone", !wideWindow)
        withDocument(StoreSamples.report(), REPORT_NAME) { session ->
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            highlightFirstLine(session)
            compose.onNodeWithTag(AnnotateTags.DONE).performClick()
            compose.waitFor("the reading screen") { compose.readingBarShown() }
            compose.waitFor("the Save button") { compose.present(RecoveryTags.SAVE_BUTTON) }
            compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).performClick()
            compose.waitFor("Saved just now") { textOf(RecoveryTags.STATUS).contains("Saved") }
            settlePage()
            shot("phone-07-saved")
        }
    }

    // ---------------------------------------------------------------- the open fold (landscape)

    @Test fun fold01ContentsBesideThePage() {
        assumeTrue("an open fold: this picture is for a wide window", wideWindow)
        openFoldedOutLandscape()
        withDocument(StoreSamples.report(), REPORT_NAME) {
            compose.waitFor("the Contents button") { compose.present(ContentsTags.BUTTON) }
            compose.onNodeWithTag(ContentsTags.BUTTON).performClick()
            compose.waitFor("the side panel") { compose.present(ContentsTags.PANEL) }
            compose.waitFor("the contents to load") { !compose.present(ContentsTags.LOADING) }
            settlePage()
            shot("fold-01-contents")
        }
    }

    @Test fun fold02AnnotateRail() {
        assumeTrue("an open fold", wideWindow)
        openFoldedOutLandscape()
        // a short note, not the report: the page pill floats over the lower middle of the open fold's window, and over a full page it would lie on the text
        withDocument(StoreSamples.zrenjaninNotes(), "Zrenjanin walking notes.pdf") { session ->
            enterAnnotateMode()
            choose(ToolKind.Highlight)
            highlightFirstLine(session, "long", "over")
            awaitMarksOnThePage(session, marks = 1)
            shot("fold-02-annotate")
        }
    }

    // ---------------------------------------------------------------- what the pictures are made of

    private fun shot(name: String) {
        compose.waitForIdle()
        saveScreenshot("store-$name")
    }

    /**
     * Waits until the screen shows the [marks] just made on page 1, so that no picture is taken between a mark and the page's new picture (it then lacked the highlight, or showed the highlighter stroke twice:
     * the live copy over the saved one; tk-c6e419fc0478). The app says when: the page has had that many changes, the viewer has drawn its newest picture, and the ink layer holds no copy of its own. The screen
     * can be a frame behind the app, so the pictures of it are then taken until two in a row are the same.
     */
    private fun awaitMarksOnThePage(session: DocumentSession, marks: Int) {
        compose.waitFor("page 1 drawn with its $marks marks") {
            val changes = session.pageRevisions.value[0] ?: 0
            changes >= marks && session.pageRevisionsDrawn.value[0] == changes && (app().inkOverlays[MAIN_WINDOW]?.strokesHeldForPicture ?: 0) == 0
        }
        var last = instrumentation.uiAutomation.takeScreenshot()
        repeat(25) {
            Thread.sleep(200)
            compose.waitForIdle()
            val now = instrumentation.uiAutomation.takeScreenshot()
            if (now.sameAs(last)) return
            last = now
        }
        throw AssertionError("the screen did not stand still after the page was drawn")
    }

    private fun waitUntil(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            Thread.sleep(100)
        }
    }

    private fun closeSession() = runBlocking {
        app().sessions.peek(MAIN_WINDOW)?.let {
            it.close()
            app().sessions.release(MAIN_WINDOW)
        }
        app().viewerStates.release(MAIN_WINDOW)
    }

    /** The text (or the spoken text) of a node. */
    private fun textOf(tag: String): String {
        val config = runCatching { compose.onNodeWithTag(tag).fetchSemanticsNode().config }.getOrNull() ?: return ""
        val text = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        return "$text $description".trim()
    }

    private fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) != null

    /** Opens [bytes] as a file called [name] in the app's own window, waits until it is open and the page has stopped moving, runs [block]. */
    private fun withDocument(bytes: ByteArray, name: String, block: (DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes, displayName = name)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            compose.waitFor("the document to be open") { session.state.value is SessionState.Open }
            compose.waitFor("the open to settle") { app().openSettledOf(MAIN_WINDOW).value }
            settlePage()
            block(session)
        }
    }

    /** Waits until the first page has stopped moving on the screen (the same place and size three times, 400 ms apart). */
    private fun settlePage() {
        fun box() = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().let { it.positionOnScreen to it.size }
        var last = box()
        var equal = 0
        repeat(30) {
            Thread.sleep(400)
            compose.waitForIdle()
            val now = box()
            if (now == last) {
                if (++equal >= 3) return
            } else {
                equal = 0
                last = now
            }
        }
    }

    private fun enterAnnotateMode() {
        compose.enterAnnotateModeThroughTheMenu()
        compose.waitFor("the tools") { compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL) }
        settlePage()
    }

    private fun choose(tool: ToolKind) {
        compose.onNodeWithTag(AnnotateTags.tool(tool)).performClick()
        compose.waitFor("$tool to be the active tool") { app().activeTool.tool == tool }
    }

    /** A drag along the whole first line of the first paragraph ("The route starts in Čačak, where the river bends below the"): from the page's text margin to just past "below" and its next word. */
    private fun highlightFirstLine(session: DocumentSession, firstWord: String = "starts", lastWord: String = "below") {
        val a = compose.wordRect(session, firstWord)
        val b = compose.wordRect(session, lastWord)
        val from = compose.pointInPageBox(session, 0, 41f, a.centre.y)
        val to = compose.pointInPageBox(session, 0, b.right + 22f, a.centre.y)
        compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { swipe(from, to, durationMillis = 600) }
        Thread.sleep(800)
        compose.waitForIdle()
    }

    /** A red pen line under the stops paragraph and a highlighter-pen stroke over its third line. */
    private fun drawPenAndHighlighterPen(session: DocumentSession) {
        // a word of the stops paragraph's first line ("Žabalj has a quiet main street ..."): the first word has a letter the engine's search may or may not fold, so it is not searched for
        val anchor = compose.wordRect(session, "quiet")
        val red = com.tworabbitssoftware.foldmark.core.model.ToolPalette.penColours.first { it.key == "red" }.argb
        app().toolStyles.setStyle(ToolKind.Pen, ToolStyleDefaults.of(ToolKind.Pen).copy(colorArgb = red))
        choose(ToolKind.Pen)
        val left = 41f // the page's text margin
        // under the paragraph's fifth and last line ("morning to see."): 4 lines of about 16 points below the first, so that the wave is in the white and not across the words
        val y = anchor.bottom + 3f + 4 * 16f + 2f
        val start = compose.pointInPageBox(session, 0, left, y)
        compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput {
            // a hand-drawn wavy underline of about 120 points, on a page that is 420 wide
            val scale = width / 420f
            swipe(curve = { t ->
                val f = t / 800f
                Offset(start.x + 120f * scale * f, start.y + 3.5f * scale * sin(f * 6f * PI.toFloat()))
            }, durationMillis = 800)
        }
        Thread.sleep(800)
        compose.waitForIdle()
        val green = com.tworabbitssoftware.foldmark.core.model.ToolPalette.markupColours.first { it.key == "green" }.argb
        app().toolStyles.setStyle(ToolKind.HighlighterPen, ToolStyleDefaults.of(ToolKind.HighlighterPen).copy(colorArgb = green))
        choose(ToolKind.HighlighterPen)
        val third = compose.pointInPageBox(session, 0, left, anchor.centre.y + 33f)
        compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput {
            val scale = width / 420f
            swipe(Offset(third.x, third.y), Offset(third.x + 300f * scale, third.y), durationMillis = 700)
        }
        Thread.sleep(800)
        compose.waitForIdle()
    }

    /** The open fold in landscape: the device state OPENED (a fold of the emulator), the screen turned before the app starts, so that no window is rebuilt by it. */
    private fun openFoldedOutLandscape() {
        val states = Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(shell("cmd device_state print-states")).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        assumeTrue("this device cannot fold: $states", opened != null)
        shell("cmd device_state state $opened")
        Thread.sleep(2_000)
        instrumentation.uiAutomation.setRotation(UiAutomation.ROTATION_FREEZE_90)
        Thread.sleep(2_500)
    }

    private companion object {
        const val REPORT_NAME = "Morava trip.pdf"
    }
}
