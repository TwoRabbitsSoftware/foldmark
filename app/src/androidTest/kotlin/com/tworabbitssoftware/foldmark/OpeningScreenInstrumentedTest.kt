// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The "Opening…" screen (tk-b0b7d51fe3d9). It starts below the framework's title bar ("Foldmark"), which lies over the top of the window: a person sees which file is opening, and the top of its page, upright and on
 * its side, in every page colour and both themes. And a file that does not come from Home never shows Home on its way.
 */
@RunWith(AndroidJUnit4::class)
class OpeningScreenInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val hangDump = HangDump(idleLimitMillis = 60_000)

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val env = SystemBarsEnvironment()
    private val opens = HeldOpens()
    private val colourModeBefore = app().settings.state.value.colourMode

    @Before fun setUp() {
        resetApp(compose)
        env.begin()
    }

    @After fun tearDown() {
        try {
            env.end()
        } finally {
            opens.letThrough()
            app().settings.setColourMode(colourModeBefore)
            resetApp(compose)
            opens.putTheEngineBack()
        }
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode()

    private fun SemanticsNode.top() = positionOnScreen.y

    private fun SemanticsNode.bottom() = positionOnScreen.y + size.height

    private fun shot(name: String) {
        val folder = File(context.getExternalFilesDir("evidence"), "opening-title").also { it.mkdirs() }
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The name is wholly below the title bar and above the card; the page starts below the name and some of it shows above the card. */
    private fun assertBelowTheTitleBar(scenario: ActivityScenario<*>, what: String, card: String) {
        compose.waitUntil(30_000) { present(OpeningTags.OPENING_PAGE) && present(card) }
        var showing = false
        scenario.onActivity { showing = it.actionBar?.isShowing == true }
        assertTrue("$what: the framework's title bar is on the screen", showing)
        // the bar can be laid out after the screen's first layout: wait for the screen to have moved below it
        runCatching { compose.waitUntil(5_000) { node(OpeningTags.OPENING_NAME).top() >= RealTouch.safeArea(scenario).top - 1f } }
        compose.waitForIdle()
        val safe = RealTouch.safeArea(scenario)
        val name = node(OpeningTags.OPENING_NAME)
        val page = node(OpeningTags.OPENING_PAGE)
        val cardNode = node(card)
        shot(what)
        RealTouch.assertClear("$what: the file name", name, safe)
        assertTrue("$what: the page starts at ${page.top()}, under the name that ends at ${name.bottom()}", page.top() >= name.bottom())
        val density = page.layoutInfo.density.density
        // at a large text size on a window as short as a phone on its side the header and the card between them leave no room for the page: its top then lies under the card, the name does not
        val largeText = context.resources.configuration.fontScale >= 1.5f
        assertTrue("$what: the top of the page shows above the card (page ${page.top()}, card ${cardNode.top()})", largeText || cardNode.top() - page.top() >= 40 * density)
        assertTrue("$what: the card (${cardNode.top()}) does not cover the name (${name.bottom()})", cardNode.top() >= name.bottom())
    }

    private fun inEveryColourAndTheme(posture: String) {
        for (theme in listOf(ColourMode.Light, ColourMode.Dark)) {
            for (colors in PageColors.entries) {
                app().settings.setColourMode(theme)
                app().settings.setPageColors(colors)
                compose.waitUntil(10_000) { app().settings.state.value.let { it.colourMode == theme && it.pageColors == colors } }
                opens.hold()
                val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 1), displayName = "Čačak Ćuprija.pdf")
                ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)).use { scenario ->
                    env.awaitOrientation(scenario)
                    assertBelowTheTitleBar(scenario, "$posture-$theme-$colors", OpeningTags.OPENING_CARD)
                    opens.letThrough()
                    compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
                }
                resetApp(compose)
            }
        }
    }

    @Test fun uprightTheFileNameAndThePagesTopShowBelowTheTitleBar() = inEveryColourAndTheme("upright")

    @Test fun onItsSideTheFileNameAndThePagesTopShowBelowTheTitleBar() {
        env.setLandscape(true)
        inEveryColourAndTheme("sideways")
    }

    // ---------------------------------------------------------------- no Home on the way

    /** Holds the first thing an open does, the file's name lookup, and looks at the window meanwhile: there is no document yet. */
    private fun whileTheFileIsOnItsWay(open: () -> ActivityScenario<MainActivity>, look: () -> Unit) {
        val release = java.util.concurrent.CountDownLatch(1)
        app().nameLookup = { release.await(60, java.util.concurrent.TimeUnit.SECONDS); "Čačak Ćuprija.pdf" }
        runBlocking { app().closeDocument(MAIN_WINDOW).join() } // no document of an earlier test in the window
        try {
            open().use {
                compose.waitForIdle()
                Thread.sleep(800)
                compose.waitForIdle()
                look()
                release.countDown()
                compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            }
        } finally {
            release.countDown()
            app().resetNameLookup()
        }
    }

    private fun assertOpeningAndNotHome() {
        assertTrue("Home is not shown", !present(HomeTags.SCREEN))
        assertTrue("\"Opening…\" is shown", present(OpeningTags.OPENING_PAGE))
    }

    @Test fun aFileFromAnotherAppDoesNotShowHomeOnItsWay() {
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        whileTheFileIsOnItsWay({ ActivityScenario.launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address)).setClass(context, MainActivity::class.java)) }) { assertOpeningAndNotHome() }
    }

    @Test fun theReopenAfterAndroidClosedTheAppDoesNotShowHomeOnItsWay() {
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        whileTheFileIsOnItsWay({
            app().lastDocuments.save(MAIN_WINDOW, address, fromHome = true) // also a file first opened from Home: the person was reading it, not looking at Home
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).also {
                InstrumentationRegistry.getInstrumentation().runOnMainSync { app().restoreDocument(MAIN_WINDOW) }
            }
        }) { assertOpeningAndNotHome() }
    }

    /** From Home nothing changes: Home is where the person is until the document comes. */
    @Test fun anOpenFromHomeStaysOnHomeUntilTheDocumentComes() {
        val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1)).address
        whileTheFileIsOnItsWay({
            ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).also {
                InstrumentationRegistry.getInstrumentation().runOnMainSync { app().openDocument(MAIN_WINDOW, android.net.Uri.parse(address), openedFromHome = true) }
            }
        }) { assertTrue("Home is still shown", present(HomeTags.SCREEN)) }
    }

    // ---------------------------------------------------------------- below the title bar, while a copy is made

    @Test fun whileACopyIsMadeTheFileNameShowsBelowTheTitleBar() {
        val release = java.util.concurrent.CountDownLatch(1)
        val blocks = java.util.concurrent.atomic.AtomicInteger()
        val observer = app().copyObserver
        app().copyObserver = { _, _ -> if (blocks.incrementAndGet() > 1) release.await(60, java.util.concurrent.TimeUnit.SECONDS) }
        runBlocking { app().closeDocument(MAIN_WINDOW).join() } // the copy card is for a window with no document
        try {
            val address = DeviceProvider(context, "normal", TestPdf.build(pages = 1, padBytes = 500_000), displayName = "Čačak Ćuprija.pdf").address
            ActivityScenario.launch<MainActivity>(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address)).setClass(context, MainActivity::class.java)).use { scenario ->
                assertBelowTheTitleBar(scenario, "copying", OpeningTags.OPENING_COPYING)
                release.countDown()
                compose.waitUntil(30_000) { present(ViewerTags.page(0)) }
            }
        } finally {
            release.countDown()
            app().copyObserver = observer
        }
    }
}
