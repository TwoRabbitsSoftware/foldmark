// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.PageSize
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.DocumentHandle
import com.tworabbitssoftware.foldmark.engine.api.EngineEvent
import com.tworabbitssoftware.foldmark.engine.api.FdProvider
import com.tworabbitssoftware.foldmark.engine.api.OpenResult
import com.tworabbitssoftware.foldmark.engine.api.PdfEngine
import com.tworabbitssoftware.foldmark.engine.api.TextRange
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.engine.api.WriteResult
import com.tworabbitssoftware.foldmark.feature.viewer.CannotOpenDialog
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningScreen
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.PasswordDialog
import com.tworabbitssoftware.foldmark.feature.viewer.PictureCache
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerScreen
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

private typealias SystemNav = SystemBarsEnvironment.Nav

/**
 * Spec 04, "System bars and insets", for the controls WO-7 added: the password dialog (D-01), the cannot-open dialog (D-04), the loading cards, Try again on a page
 * that failed, and the repaired notice. Each real screen is shown in a real window with 3-button navigation (portrait and landscape: a bar at the bottom, a bar at
 * the side), its controls must be **clear of the bars**, and **a real touch** (an input event through the system, not a semantic click) must reach each one.
 */
@RunWith(AndroidJUnit4::class)
class OpeningControlsClearOfBarsTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    private val env = SystemBarsEnvironment()

    @Before fun setUp() {
        assumeTrue("the 3-button overlay exists on this image", env.hasThreeButtonOverlay())
        env.begin()
    }

    /** The system goes back to what it was and the run fails if it did not (rule 2). */
    @After fun tearDown() = env.end()

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun boundsOf(node: SemanticsNodeInteraction): Rect {
        val n = node.fetchSemanticsNode()
        return Rect(
            n.positionOnScreen.x.roundToInt(), n.positionOnScreen.y.roundToInt(),
            (n.positionOnScreen.x + n.size.width).roundToInt(), (n.positionOnScreen.y + n.size.height).roundToInt(),
        )
    }

    private fun waitFor(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting: $what", e)
        }
    }

    /** Puts the system in [nav] and landscape or portrait, shows [content] edge to edge in a plain Activity, and runs [block] with the bars the window reports. */
    private fun shown(nav: SystemNav, landscape: Boolean, content: @Composable () -> Unit, hideKeyboard: Boolean = false, block: (b: SystemBarsEnvironment.Bars, where: String) -> Unit) {
        env.setNav(nav)
        env.setLandscape(landscape)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            env.awaitOrientation(scenario)
            fun show() = scenario.onActivity { activity ->
                activity.enableEdgeToEdge()
                activity.setContent { FoldmarkTheme { Box(Modifier.fillMaxSize()) { content() } } }
            }
            // On Android 10 the Activity can still be rebuilt by the turn after the content went in ("No compose hierarchies found"): then the content goes in again.
            show()
            try {
                compose.waitForIdle()
            } catch (_: IllegalStateException) {
                show() // rebuilt after all: once more
                compose.waitForIdle()
            }
            if (hideKeyboard) {
                // the password field takes the focus and the keyboard comes up; it is a test of the bars, so the keyboard is put away before anything is measured
                Thread.sleep(2_000)
                scenario.onActivity { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
                env.waitUntil("the keyboard is gone") {
                    var shown = true
                    scenario.onActivity { shown = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true }
                    !shown
                }
                Thread.sleep(1_000)
            }
            var bars: SystemBarsEnvironment.Bars? = null
            scenario.onActivity { bars = env.bars(it) }
            block(bars!!, "${nav.name}, ${if (landscape) "landscape" else "portrait"}: ")
        }
    }

    /**
     * A card or a page taller than the window (landscape) scrolls: a real swipe from the middle of the window (not fast, not from an edge: those are not taken as a
     * scroll) brings the control with [tag] into the safe area, as a reader would, before it is checked and touched.
     */
    private fun scrollIntoView(what: String, tag: String, b: SystemBarsEnvironment.Bars, top: Boolean) {
        val safe = b.safe(top)
        var rounds = 0
        while (true) {
            val r = boundsOf(compose.onNodeWithTag(tag))
            if (r.bottom <= safe.bottom && r.top >= safe.top) return
            if (++rounds > 15) throw AssertionError("$what could not be scrolled into the safe area: it is at $r, the safe area is $safe")
            val x = (safe.left + safe.right) / 2
            val middle = (safe.top + safe.bottom) / 2
            val quarter = (safe.bottom - safe.top) / 4
            val (from, to) = if (r.bottom > safe.bottom) (middle + quarter) to (middle - quarter) else (middle - quarter) to (middle + quarter)
            env.shell("input swipe $x $from $x $to 500")
            Thread.sleep(1000)
        }
    }

    /**
     * **The page pill floats over the bottom centre of the page, and the control to touch must not lie under it** (tk-799220fe74ab, the fold failure): [scrollIntoView] stops as soon as a control is inside the safe area, and on the
     * open fold in landscape that put "Try again" of the last page right under the pill (the page is taller than the window, the placeholder is in the middle of it): the tap reached the window, hit the pill, and opened Go to page
     * (screenshot `tryagain-land-after-tap`), so the page was never asked for again. A reader scrolls a little further; so does this: until the control and the pill no longer overlap.
     */
    private fun scrollClearOfPagePill(what: String, tag: String, b: SystemBarsEnvironment.Bars) {
        val safe = b.safe(false)
        var rounds = 0
        while (present(NavigationTags.PILL)) {
            val control = boundsOf(compose.onNodeWithTag(tag))
            val pill = boundsOf(compose.onNodeWithTag(NavigationTags.PILL))
            if (!Rect.intersects(control, pill)) return
            if (++rounds > 15) throw AssertionError("$what stays under the page pill: it is at $control, the pill at $pill")
            val x = (safe.left + safe.right) / 2 - 3 * (safe.right - safe.left) / 8 // a swipe on the left of the middle, away from the pill's column and from the scrubber at the end edge
            val middle = (safe.top + safe.bottom) / 2
            val quarter = (safe.bottom - safe.top) / 8
            env.shell("input swipe $x ${middle + quarter} $x ${middle - quarter} 500")
            Thread.sleep(1000)
        }
    }

    private fun clearAndTapped(b: SystemBarsEnvironment.Bars, what: String, tag: String, top: Boolean = true) {
        waitFor("$what is on the screen") { present(tag) }
        scrollIntoView(what, tag, b, top)
        val bounds = boundsOf(compose.onNodeWithTag(tag))
        env.assertClear(what, bounds, b, top)
        env.tap(bounds)
    }

    // ---------------------------------------------------------------- the dialogs

    private fun passwordDialog(landscape: Boolean) {
        var cancelled = 0
        shown(SystemNav.THREE_BUTTON, landscape, {
            PasswordDialog(fileName = "Čačak Ćuprija.pdf", wrong = true, restoring = false, busy = false, failedAttempts = 1, onSubmit = {}, onCancel = { cancelled++ })
        }, hideKeyboard = true) { b, where ->
            waitFor("the dialog") { present(OpeningTags.PASSWORD_DIALOG) }
            // the card scrolls when the window is too low for it (landscape): each control is brought into view first, then checked
            for ((what, tag) in listOf("the password field" to OpeningTags.PASSWORD_FIELD, "the Open button" to OpeningTags.PASSWORD_OPEN)) {
                scrollIntoView("$where$what", tag, b, top = true)
                env.assertClear("$where$what", boundsOf(compose.onNodeWithTag(tag)), b, top = true)
            }
            clearAndTapped(b, "$where the Cancel button", OpeningTags.PASSWORD_CANCEL)
            waitFor("a real touch on Cancel") { cancelled == 1 }
        }
    }

    private fun cannotOpenDialog(landscape: Boolean) {
        var closed = 0
        var picked = 0
        shown(SystemNav.THREE_BUTTON, landscape, {
            CannotOpenDialog(fileName = "Šabac Žabalj.pdf", reason = CannotOpenReason.Damaged, openedFromHome = true, onClose = { closed++ }, onPickAnother = { picked++ })
        }) { b, where ->
            clearAndTapped(b, "$where the Pick another button", OpeningTags.CANNOT_OPEN_PICK)
            waitFor("a real touch on Pick another") { picked == 1 }
            clearAndTapped(b, "$where the Close button", OpeningTags.CANNOT_OPEN_CLOSE)
            waitFor("a real touch on Close") { closed == 1 }
        }
    }

    // ---------------------------------------------------------------- the loading cards

    private fun openingCard(landscape: Boolean) {
        var cancelled = 0
        shown(SystemNav.THREE_BUTTON, landscape, { OpeningScreen("Čačak Ćuprija.pdf", null, null, onCancel = { cancelled++ }) }) { b, where ->
            env.assertClear("$where the opening card", run { waitFor("the card") { present(OpeningTags.OPENING_CARD) }; boundsOf(compose.onNodeWithTag(OpeningTags.OPENING_CARD)) }, b, top = true)
            clearAndTapped(b, "$where the opening card's Cancel (offered after 2 seconds)", OpeningTags.OPENING_CANCEL)
            waitFor("a real touch on Cancel") { cancelled == 1 }
        }
    }

    private fun copyingCard(landscape: Boolean) {
        var cancelled = 0
        shown(SystemNav.THREE_BUTTON, landscape, { OpeningScreen("Čačak Ćuprija.pdf", 2_202_009L, 6_081_741L, onCancel = { cancelled++ }) }) { b, where ->
            waitFor("the card") { present(OpeningTags.OPENING_COPYING) }
            env.assertClear("$where the copying card", boundsOf(compose.onNodeWithTag(OpeningTags.OPENING_COPYING)), b, top = true)
            clearAndTapped(b, "$where the copying card's Cancel", OpeningTags.OPENING_CANCEL)
            waitFor("a real touch on Cancel") { cancelled == 1 }
        }
    }

    /** An engine for the viewer: 1,240 pages whose pictures wait for the test, or three pages of which one cannot be drawn, or a file that was repaired. */
    private class HostEngine(
        private val pages: Int,
        private val wasRepaired: Boolean = false,
        private val brokenPage: Int = -1,
        private val holdPictures: Boolean = false,
    ) : PdfEngine {
        val release = CompletableDeferred<Unit>()
        @Volatile var broken = true
        val asked = java.util.concurrent.ConcurrentHashMap<Int, Int>()
        override val events: Flow<EngineEvent> = emptyFlow()
        override suspend fun open(source: FdProvider, password: String?): OpenResult = OpenResult.Opened(DocumentHandle(1), pages, wasRepaired = wasRepaired, epoch = 1)
        override suspend fun pageSize(handle: DocumentHandle, page: Int) = PageSize(595f, 842f)
        override suspend fun renderTile(handle: DocumentHandle, request: TileRequest): Bitmap {
            asked.merge(request.page, 1, Int::plus)
            if (holdPictures) release.await()
            if (request.page == brokenPage && broken) throw IOException("Page $brokenPage could not be drawn")
            return Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFFFFFFFF.toInt()) }
        }
        override suspend fun close(handle: DocumentHandle) = Unit
        override suspend fun writeNewVersion(handle: DocumentHandle, pendingFile: File): WriteResult = throw UnsupportedOperationException()
        override suspend fun wordAt(handle: DocumentHandle, page: Int, x: Float, y: Float): TextRange? = null
        override fun shutdown() = Unit
    }

    private fun sessionOf(engine: HostEngine, scope: CoroutineScope): DocumentSession =
        DocumentSession(DocumentId("bars-${System.nanoTime()}"), engine, scope).also { runBlocking { it.open(FdProvider { throw IOException("unused") }, null) } }

    private fun largeFileCard(landscape: Boolean) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = HostEngine(pages = 1_240, holdPictures = true)
        val session = sessionOf(engine, scope)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        var cancelled = 0
        try {
            shown(SystemNav.THREE_BUTTON, landscape, { ViewerScreen(session, viewer, onCancelLoading = { cancelled++ }) }) { b, where ->
                waitFor("the large file's card") { present(OpeningTags.OPENING_CARD) }
                env.assertClear("$where the large file's card", boundsOf(compose.onNodeWithTag(OpeningTags.OPENING_CARD)), b, top = true)
                clearAndTapped(b, "$where the large file card's Cancel (offered after 2 seconds)", OpeningTags.OPENING_CANCEL)
                waitFor("a real touch on Cancel") { cancelled == 1 }
            }
        } finally {
            engine.release.complete(Unit)
            scope.cancel()
        }
    }

    // ---------------------------------------------------------------- a page that failed, a repaired file

    private fun tryAgainOnTheLastPage(landscape: Boolean) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = HostEngine(pages = 3, brokenPage = 2)
        val session = sessionOf(engine, scope)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        // WHAT REACHES THE WINDOW (tk-799220fe74ab, the fold failure): every touch that comes down on the window is logged (FOLDMARK-TRYAGAIN) and kept, so that a failure says whether the tap reached the app at all
        val downs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val probe = Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                downs += "down at ${d.position}"
                android.util.Log.i("FOLDMARK-TRYAGAIN", "a touch came down on the window at ${d.position}")
            }
        }
        val tag = if (landscape) "land" else "port"
        try {
            shown(SystemNav.THREE_BUTTON, landscape, { Box(probe) { ViewerScreen(session, viewer) } }) { b, where ->
                waitFor("the last page to fail") { present(ViewerTags.LIST) }
                compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(2)
                waitFor("the last page's placeholder") { present(ViewerTags.pageFailed(2)) && present(ViewerTags.tryAgain(2)) }
                compose.waitForIdle()
                Thread.sleep(800)
                scrollIntoView("$where Try again on the last page", ViewerTags.tryAgain(2), b, top = false)
                scrollClearOfPagePill("$where Try again on the last page", ViewerTags.tryAgain(2), b)
                engine.broken = false
                val before = engine.asked[2] ?: 0
                val button = boundsOf(compose.onNodeWithTag(ViewerTags.tryAgain(2)))
                android.util.Log.i("FOLDMARK-TRYAGAIN", "$where before the tap: Try again at $button (centre ${button.centerX()}, ${button.centerY()}), safe area ${b.safe(false)}, window ${b.window}, page requests of the last page so far $before")
                saveScreenshot("tryagain-$tag-before-tap")
                clearAndTapped(b, "$where Try again on the last page", ViewerTags.tryAgain(2), top = false)
                android.util.Log.i("FOLDMARK-TRYAGAIN", "$where the tap is sent; touches that reached the window so far: $downs")
                try {
                    waitFor("a real touch on Try again draws the page") { (engine.asked[2] ?: 0) > before && !present(ViewerTags.pageFailed(2)) }
                } catch (e: AssertionError) {
                    saveScreenshot("tryagain-$tag-after-tap")
                    throw AssertionError("${e.message}: touches that reached the window: $downs; page requests of the last page $before before the tap and ${engine.asked[2]} now; the failed-page placeholder is ${if (present(ViewerTags.pageFailed(2))) "still there" else "gone"}; Try again is at ${runCatching { boundsOf(compose.onNodeWithTag(ViewerTags.tryAgain(2))) }.getOrNull()}", e)
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private fun repairedNotice(landscape: Boolean) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = HostEngine(pages = 3, wasRepaired = true)
        val session = sessionOf(engine, scope)
        val viewer = ViewerState(PictureCache(64L * 1024 * 1024))
        try {
            shown(SystemNav.THREE_BUTTON, landscape, { ViewerScreen(session, viewer) }) { b, where ->
                waitFor("the notice") { present(OpeningTags.REPAIRED_NOTICE) }
                env.assertClear("$where the repaired notice", boundsOf(compose.onNodeWithTag(OpeningTags.REPAIRED_NOTICE)), b, top = true)
                clearAndTapped(b, "$where the repaired notice's OK", OpeningTags.REPAIRED_OK)
                waitFor("a real touch on OK closes the notice") { !present(OpeningTags.REPAIRED_NOTICE) }
                assertTrue("the pages are still there", present(ViewerTags.page(0)))
            }
        } finally {
            scope.cancel()
        }
    }

    // ---------------------------------------------------------------- the combinations

    @Test fun thePasswordDialogIsClearOfTheBarsInPortraitAndATouchReachesIt() = passwordDialog(landscape = false)

    @Test fun thePasswordDialogIsClearOfTheBarsInLandscapeAndATouchReachesIt() = passwordDialog(landscape = true)

    @Test fun theCannotOpenDialogIsClearOfTheBarsInPortraitAndATouchReachesIt() = cannotOpenDialog(landscape = false)

    @Test fun theCannotOpenDialogIsClearOfTheBarsInLandscapeAndATouchReachesIt() = cannotOpenDialog(landscape = true)

    @Test fun theOpeningCardIsClearOfTheBarsInPortraitAndATouchReachesCancel() = openingCard(landscape = false)

    @Test fun theOpeningCardIsClearOfTheBarsInLandscapeAndATouchReachesCancel() = openingCard(landscape = true)

    @Test fun theCopyingCardIsClearOfTheBarsInPortraitAndATouchReachesCancel() = copyingCard(landscape = false)

    @Test fun theCopyingCardIsClearOfTheBarsInLandscapeAndATouchReachesCancel() = copyingCard(landscape = true)

    @Test fun theLargeFileCardIsClearOfTheBarsInPortraitAndATouchReachesCancel() = largeFileCard(landscape = false)

    @Test fun theLargeFileCardIsClearOfTheBarsInLandscapeAndATouchReachesCancel() = largeFileCard(landscape = true)

    @Test fun tryAgainOnTheLastPageIsClearOfTheBarsInPortraitAndATouchReachesIt() = tryAgainOnTheLastPage(landscape = false)

    @Test fun tryAgainOnTheLastPageIsClearOfTheBarsInLandscapeAndATouchReachesIt() = tryAgainOnTheLastPage(landscape = true)

    @Test fun theRepairedNoticeIsClearOfTheBarsInPortraitAndATouchReachesOk() = repairedNotice(landscape = false)

    @Test fun theRepairedNoticeIsClearOfTheBarsInLandscapeAndATouchReachesOk() = repairedNotice(landscape = true)
}
