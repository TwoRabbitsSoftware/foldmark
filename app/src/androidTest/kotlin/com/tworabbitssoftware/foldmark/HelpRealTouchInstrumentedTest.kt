// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTags
import com.tworabbitssoftware.foldmark.feature.settings.help.HelpTopicId
import com.tworabbitssoftware.foldmark.feature.settings.help.LicenceCatalogue
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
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
 * Real touch on every new row and screen of S-09 Help and about (plan section 5, WO-14), clear of the bars (04, "System bars and insets"), in 3-button navigation, in portrait and in landscape with the Activity
 * really landscape: the three ways in (Home's Help link, Settings' Help and About rows, the document menu's "Help and about" row), each topic, About and its four rows, every licence, the list of
 * libraries, Back at every step, and the system Back. The touch goes through the system (`input tap`), with the bars in place; the emulator's navigation mode and rotation are put back afterwards.
 */
@RunWith(AndroidJUnit4::class)
class HelpRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not after the guard (tk-f42c2aa7c944; a display turn can leave Espresso.onIdle waiting for ever). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val launchBefore = app().helpEnvironment.launch

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() {
        app().helpEnvironment.launch = launchBefore
        resetApp(compose)
    }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun waitForTag(tag: String) {
        try {
            compose.waitUntil(20_000) { exists(tag) }
        } catch (e: Throwable) {
            val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            val dir = java.io.File(context.getExternalFilesDir("evidence"), "realtouch").also { it.mkdirs() }
            java.io.FileOutputStream(java.io.File(dir, "missing-$tag.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            android.util.Log.e("FOLDMARK-REALTOUCH", "missing $tag; foreground ${RealTouch.foregroundPackage()}")
            throw e
        }
    }

    private fun gone(tag: String) = compose.waitUntil(20_000) { !exists(tag) }

    private fun settle() {
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
    }

    private fun waitForHome() {
        compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        compose.waitUntil(30_000) { exists(HomeTags.SCREEN) }
    }

    /** The touch is real; a control that is scrolled partly out of the page is first scrolled into view, as the user would. */
    private fun tapForReal(tag: String) {
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
    }

    /** A control: scrolled into view, clear of every bar, then touched for real. */
    private fun touch(what: String, tag: String, safe: RealTouch.Safe) {
        waitForTag(tag)
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.assertClear(what, node(tag), safe)
        RealTouch.tap(node(tag))
        compose.waitForIdle()
    }

    private fun theVersion(): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /** Home's Help link, every topic, About and all that is behind it, and the system Back. */
    private fun everyPageFromHome(landscape: Boolean) {
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                waitForHome()
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)
                val started = ArrayList<Intent>()
                app().helpEnvironment.launch = { started += it }

                // the way in: Home's Help link, in the top bar
                RealTouch.assertClear("Help in Home's top bar", node(HomeTags.HELP), safe)
                tapForReal(HomeTags.HELP)
                waitForTag(HelpTags.SCREEN)
                settle()
                assertTrue("Help is shown", app().help.shown)
                RealTouch.assertClear("the title of Help", node(HelpTags.TITLE), safe)
                RealTouch.assertClear("Back of Help", node(HelpTags.BACK), safe)

                // each topic: its row, its page, Back to the topics
                for (topic in HelpTopicId.entries) {
                    touch(topic.key, HelpTags.topic(topic), safe)
                    waitForTag(HelpTags.TOPIC_TEXT)
                    settle()
                    RealTouch.assertClear("Back of the ${topic.key} page", node(HelpTags.BACK), safe)
                    touch("Back from ${topic.key}", HelpTags.BACK, safe)
                    waitForTag(HelpTags.topic(topic))
                }

                // About, reached from the topics
                touch("About Foldmark", HelpTags.ABOUT_ROW, safe)
                waitForTag(HelpTags.ABOUT_SCREEN)
                settle()
                compose.onNodeWithText("Version ${theVersion()}", useUnmergedTree = false).assertExists()
                // Source code: the browser is asked for the organisation's repository (the real browser is not started: the test sees the request)
                touch("Source code", HelpTags.ABOUT_SOURCE, safe)
                compose.waitUntil(10_000) { started.size == 1 }
                assertEquals(Intent.ACTION_VIEW, started[0].action)
                assertEquals("https://github.com/TwoRabbitsSoftware/foldmark", started[0].data.toString())
                assertTrue("Foldmark is still the app on the screen", RealTouch.foregroundPackage() == context.packageName)
                // the footer's text is on the screen and clear of the bars when the page is scrolled to its foot
                compose.onNodeWithTag(HelpTags.ABOUT_MADE_BY, useUnmergedTree = true).performScrollTo()
                compose.waitForIdle()
                RealTouch.assertClear("Made by TwoRabbitsSoftware", node(HelpTags.ABOUT_MADE_BY), safe)

                // Licence: Foldmark's full text, and back
                touch("Licence", HelpTags.ABOUT_LICENCE, safe)
                waitForTag(HelpTags.LICENCE_TEXT_SCREEN)
                compose.waitUntil(10_000) { compose.onAllNodesWithTag(HelpTags.LICENCE_TEXT, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                touch("Back from the licence", HelpTags.BACK, safe)
                waitForTag(HelpTags.ABOUT_SCREEN)

                // Open-source licences: each licence opens its text and Back returns to the list
                touch("Open-source licences", HelpTags.ABOUT_LICENCES, safe)
                waitForTag(HelpTags.LICENCES_SCREEN)
                // the rows of this build: Foldmark, MuPDF and the fonts whose files are in the app (none yet); each licence opens its text
                val rows = listOf(LicenceCatalogue.foldmark, LicenceCatalogue.mupdf) + LicenceCatalogue.listedFonts(kotlinx.coroutines.runBlocking { app().helpEnvironment.bundledFonts() })
                for (entry in rows) {
                    touch(entry.id, HelpTags.licence(entry.id), safe)
                    waitForTag(HelpTags.LICENCE_TEXT_SCREEN)
                    settle()
                    touch("Back from ${entry.id}", HelpTags.BACK, safe)
                    waitForTag(HelpTags.LICENCES_SCREEN)
                }
                // Fonts inside MuPDF: its page, each family and the publisher's terms open their text, and Back returns to the page
                touch("Fonts inside MuPDF", HelpTags.licence(LicenceCatalogue.MUPDF_FONTS), safe)
                waitForTag(HelpTags.MUPDF_FONTS_SCREEN)
                for (entry in LicenceCatalogue.mupdfFonts + LicenceCatalogue.urwException) {
                    touch(entry.id, HelpTags.licence(entry.id), safe)
                    waitForTag(HelpTags.LICENCE_TEXT_SCREEN)
                    settle()
                    touch("Back from ${entry.id}", HelpTags.BACK, safe)
                    waitForTag(HelpTags.MUPDF_FONTS_SCREEN)
                }
                touch("Back from the fonts inside MuPDF", HelpTags.BACK, safe)
                waitForTag(HelpTags.LICENCES_SCREEN)
                // Other libraries: the build's list, and the Apache text behind it
                touch("Other libraries", HelpTags.licence(LicenceCatalogue.LIBRARIES), safe)
                waitForTag(HelpTags.LIBRARIES_SCREEN)
                touch("Read the Apache licence", HelpTags.LIBRARIES_READ_LICENCE, safe)
                waitForTag(HelpTags.LICENCE_TEXT_SCREEN)
                touch("Back from the Apache text", HelpTags.BACK, safe)
                waitForTag(HelpTags.LIBRARIES_SCREEN)
                touch("Back from the libraries", HelpTags.BACK, safe)
                waitForTag(HelpTags.LICENCES_SCREEN)
                touch("Back from the licences", HelpTags.BACK, safe)
                waitForTag(HelpTags.ABOUT_SCREEN)

                // Privacy: its page, and Back to About
                touch("Privacy", HelpTags.ABOUT_PRIVACY, safe)
                waitForTag(HelpTags.TOPIC_TEXT)
                touch("Back from Privacy", HelpTags.BACK, safe)
                waitForTag(HelpTags.ABOUT_SCREEN)

                // Back to the topics, Back to Home; then the system Back does the same from a page
                touch("Back from About", HelpTags.BACK, safe)
                waitForTag(HelpTags.topic(HelpTopicId.Open))
                touch("Back from Help", HelpTags.BACK, safe)
                waitForHome()
                assertFalse("Help is closed", app().help.shown)
                tapForReal(HomeTags.HELP)
                waitForTag(HelpTags.SCREEN)
                touch("Save and recover", HelpTags.topic(HelpTopicId.Save), safe)
                waitForTag(HelpTags.TOPIC_TEXT)
                settle()
                RealTouch.back()
                waitForTag(HelpTags.topic(HelpTopicId.Open))
                RealTouch.back()
                waitForHome()
                assertFalse("the system Back leaves Help", app().help.shown)
            }
        }
    }

    @Test fun everyRowAndPageOfS09WorksWithARealTouchWithThreeButtonNavigationInPortrait() = everyPageFromHome(landscape = false)

    @Test fun everyRowAndPageOfS09WorksWithARealTouchWithThreeButtonNavigationInLandscape() = everyPageFromHome(landscape = true)

    /** Settings' two rows, with a real touch: Help opens the topics, About opens About (with the version under its row), and Back returns to Settings both times. */
    private fun fromSettings(landscape: Boolean) {
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario)
                waitForHome()
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)
                tapForReal(HomeTags.SETTINGS)
                waitForTag(SettingsTags.SCREEN)
                settle()
                compose.onNodeWithTag(SettingsTags.ABOUT).performScrollTo().assertTextContains("Version ${theVersion()}", substring = true)
                touch("Help", SettingsTags.HELP, safe)
                waitForTag(HelpTags.SCREEN)
                settle()
                assertTrue("Settings is still there under Help", app().settings.shown.value)
                touch("Back from Help", HelpTags.BACK, safe)
                waitForTag(SettingsTags.SCREEN)
                assertFalse(app().help.shown)
                touch("About, licences and source code", SettingsTags.ABOUT, safe)
                waitForTag(HelpTags.ABOUT_SCREEN)
                settle()
                touch("Back from About", HelpTags.BACK, safe)
                waitForTag(SettingsTags.SCREEN)
                assertFalse("About opened straight from Settings goes back to Settings, not to the topics", app().help.shown)
                RealTouch.back() // the system Back from Settings goes to Home as before
                waitForHome()
            }
        }
    }

    @Test fun settingsHelpAndAboutRowsWorkWithARealTouchInPortrait() = fromSettings(landscape = false)

    @Test fun settingsHelpAndAboutRowsWorkWithARealTouchInLandscape() = fromSettings(landscape = true)

    /** SH-04's Help row: the document menu button, then "Help and about"; the document stays open under Help, and Back returns to it. */
    private fun theDocumentMenuRow(landscape: Boolean) {
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
                RealTouch.awaitOrientation(scenario)
                compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                waitForTag(ViewerTags.page(0))
                val session = app().sessions.peek(MAIN_WINDOW)!!
                compose.waitUntil(20_000) { var handled = false; scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
                RealTouch.showBarsWhenTheWindowIsShort(compose) // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8)
                waitForTag(MenuTags.BUTTON)
                tapForReal(MenuTags.BUTTON)
                waitForTag(MenuTags.row(DocumentMenuRowId.Help))
                settle()
                // The menu scrolls when it is long (SH-04 "scrolls if long"), and Help is its lowest row: with Page colours and Save a copy it is under a short window's end, so it is scrolled into view first.
                runCatching { compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Help), useUnmergedTree = true).performScrollTo() }
                compose.waitForIdle()
                settle()
                // the menu is a popup drawn over the title bar: its rows are checked against the real bars only
                val popupSafe = RealTouch.safeArea(scenario, belowTitleBar = false)
                RealTouch.assertClear("the Help row of the document menu", node(MenuTags.row(DocumentMenuRowId.Help)), popupSafe)
                compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Help), useUnmergedTree = true).assertContentDescriptionEquals("Help and about") // the row is spoken by its own name
                tapForReal(MenuTags.row(DocumentMenuRowId.Help))
                waitForTag(HelpTags.SCREEN)
                settle()
                assertTrue("the document is still open under Help", app().sessions.peek(MAIN_WINDOW) === session && session.state.value is SessionState.Open)
                val safe = RealTouch.safeArea(scenario)
                touch("Save and recover", HelpTags.topic(HelpTopicId.Save), safe)
                waitForTag(HelpTags.TOPIC_TEXT)
                touch("Back from the topic", HelpTags.BACK, safe)
                touch("Back from Help", HelpTags.BACK, safe)
                waitForTag(ViewerTags.page(0))
                assertFalse(app().help.shown)
                assertTrue("the document is as it was", session.state.value is SessionState.Open)
                gone(HelpTags.SCREEN)
            }
        }
    }

    @Test fun theDocumentMenusHelpRowOpensHelpOverTheDocumentInPortrait() = theDocumentMenuRow(landscape = false)

    @Test fun theDocumentMenusHelpRowOpensHelpOverTheDocumentInLandscape() = theDocumentMenuRow(landscape = true)
}
