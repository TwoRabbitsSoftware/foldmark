// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.ui.design.ColourThemes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * Real touch on every new control of S-06 (plan section 5, WO-13), clear of the bars (04, "System bars and insets"), in 3-button navigation, in portrait and in landscape with the Activity really landscape:
 * the way in (Home's Settings, the document menu's Settings row), Back, each switch and choice, Clear recent files, the list of drafts and Delete all drafts, Reset all settings. The touch goes through the
 * system (`input tap`), with the bars in place; the emulator's navigation mode and rotation are put back afterwards. Each touch is checked by what it does, not only by the control being there.
 */
@RunWith(AndroidJUnit4::class)
class SettingsRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, if a test runs 2 minutes (viewer-flakes: a one-off timeout in a long suite). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var current: ActivityScenario<MainActivity>? = null
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitUntil(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the screen's coroutines run only while the test moves the Compose clock
            Thread.sleep(100)
        }
    }

    private fun idOf(address: String) = DocumentIdentity.idOf(DocumentIdentity.of(address))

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
        Thread.sleep(700) // a dialog has finished opening
        compose.waitForIdle()
    }

    /** The touch is real; a control that is scrolled partly out of the list is first scrolled into view, as the user would. */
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

    private fun prefs() = app().home.prefs

    private fun listedFile(): Pair<DeviceProvider, DocumentId> {
        val provider = DeviceProvider(context, "normal", plain)
        app().openDocument(MAIN_WINDOW, Uri.parse(provider.address))
        val id = idOf(provider.address)
        waitUntil("the file is open and listed") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open && app().home.store.entry(id)?.pageCount == 3 }
        compose.blockingWithClock { app().closeDocument(MAIN_WINDOW).join() }
        waitUntil("no document is open") { app().sessions.peek(MAIN_WINDOW) == null }
        return provider to id
    }

    /** A file with unsaved changes (an edit in its journal), closed again: Home lists it as unsaved. */
    private fun fileWithADraft(): Pair<DeviceProvider, DocumentId> {
        val (provider, id) = listedFile()
        compose.blockingWithClock { app().editLedgers.forDocument(id).append(EditOp.AddHighlight(0, emptyList(), 0xFFFFFF00.toInt())) }
        return provider to id
    }

    private fun waitForHome(idA: DocumentId? = null) {
        compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
        compose.waitUntil(30_000) { exists(HomeTags.SCREEN) && (idA == null || exists(HomeTags.row(idA))) }
    }

    /** The colour of the pixel [dx] px from the left edge of the node, at its middle height, as it is drawn. */
    private fun pixelOf(tag: String, dx: Int): Int {
        val image = compose.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().asAndroidBitmap()
        return image.getPixel(dx.coerceAtMost(image.width - 1), image.height / 2)
    }

    private fun near(expected: Int, actual: Int, tolerance: Int = 10): Boolean {
        fun ch(c: Int, shift: Int) = (c shr shift) and 0xFF
        return listOf(16, 8, 0).all { abs(ch(expected, it) - ch(actual, it)) <= tolerance }
    }

    private fun everyControl(landscape: Boolean) {
        val (_, idA) = listedFile()
        val (_, idB) = fileWithADraft()
        compose.blockingWithClock { app().home.refresh() }

        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario) // the display must really be in the orientation asked for (lesson landscape-tests-must-check-the-activity-is-landscape)
                current = scenario
                waitForHome(idA)
                compose.waitForIdle()
                val safe = RealTouch.safeArea(scenario)

                // the way in: Home's Settings, in the top bar
                RealTouch.assertClear("Settings in Home's top bar", node(HomeTags.SETTINGS), safe)
                tapForReal(HomeTags.SETTINGS)
                waitForTag(SettingsTags.SCREEN)
                settle()
                assertTrue("Settings is shown", app().settings.shown.value)
                RealTouch.assertClear("the title of Settings", node(SettingsTags.TITLE), safe)

                // Light or dark: each choice takes effect at once (the drawn colour of the selected choice is the theme's accent in that mode)
                touch("Light", SettingsTags.choice("mode", "light"), safe)
                waitUntil("Light is kept") { prefs().colourMode == ColourMode.Light }
                touch("Plum", SettingsTags.choice("theme", "plum"), safe)
                waitUntil("Plum is kept") { prefs().colourTheme == ColourTheme.Plum }
                compose.waitForIdle()
                assertTrue("the selected theme is drawn in Plum's light accent", near(ColourThemes.of(ColourTheme.Plum, dark = false).accent.toArgb(), pixelOf(SettingsTags.choice("theme", "plum"), 3)))
                touch("Dark", SettingsTags.choice("mode", "dark"), safe)
                waitUntil("Dark is kept") { prefs().colourMode == ColourMode.Dark }
                compose.waitForIdle()
                assertTrue("and in Plum's dark accent once dark is chosen", near(ColourThemes.of(ColourTheme.Plum, dark = true).accent.toArgb(), pixelOf(SettingsTags.choice("theme", "plum"), 3)))
                touch("Follow system", SettingsTags.choice("mode", "system"), safe)
                waitUntil("Follow system is kept") { prefs().colourMode == ColourMode.System }
                for (theme in listOf(ColourTheme.Sage, ColourTheme.Ember, ColourTheme.Ink)) {
                    touch(theme.name, SettingsTags.choice("theme", theme.key), safe)
                    waitUntil("${theme.name} is kept") { prefs().colourTheme == theme }
                }
                // Match wallpaper: on Android 12 and later it can be chosen; before that it is unavailable, with the reason, and a touch changes nothing
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    touch("Wallpaper", SettingsTags.choice("theme", "wallpaper"), safe)
                    waitUntil("Wallpaper is kept") { prefs().colourTheme == ColourTheme.Wallpaper }
                    touch("Ink again", SettingsTags.choice("theme", "ink"), safe)
                    waitUntil("Ink is kept") { prefs().colourTheme == ColourTheme.Ink }
                } else {
                    waitForTag(SettingsTags.WALLPAPER_REASON)
                    RealTouch.assertClear("the reason Wallpaper is unavailable", node(SettingsTags.WALLPAPER_REASON), safe)
                    touch("Wallpaper (unavailable)", SettingsTags.choice("theme", "wallpaper"), safe)
                    Thread.sleep(500)
                    assertEquals("an unavailable choice changes nothing", ColourTheme.Ink, prefs().colourTheme)
                }

                // Reading
                touch("Remember reading position", SettingsTags.REMEMBER_POSITION, safe)
                waitUntil("Remember reading position is off") { !prefs().rememberPosition }
                touch("Fit page", SettingsTags.choice("zoom", "fit_page"), safe)
                waitUntil("Fit page is kept") { prefs().defaultZoom == DefaultZoom.FitPage }
                touch("Ask before opening web links", SettingsTags.ASK_LINKS, safe)
                waitUntil("Ask before links is off") { !prefs().askBeforeLinks }

                // Saving
                touch("Save automatically", SettingsTags.SAVE_AUTOMATICALLY, safe)
                waitUntil("Save automatically is on") { prefs().saveAutomatically }

                // Clear recent files: it asks, Cancel changes nothing, then Clear removes the clean entry and keeps the draft with its grant
                touch("Clear recent files", SettingsTags.CLEAR_RECENT, safe)
                waitForTag(SettingsTags.CLEAR_DIALOG)
                settle()
                val popupSafe = RealTouch.safeArea(scenario, belowTitleBar = false)
                RealTouch.assertClear("Clear in its question", node(SettingsTags.CLEAR_CONFIRM), popupSafe)
                RealTouch.assertClear("Cancel in its question", node(SettingsTags.CLEAR_CANCEL), popupSafe)
                RealTouch.tap(node(SettingsTags.CLEAR_CANCEL))
                gone(SettingsTags.CLEAR_DIALOG)
                assertEquals("Cancel cleared nothing", setOf(idA, idB), app().home.store.entries().map { it.id }.toSet())
                touch("Clear recent files", SettingsTags.CLEAR_RECENT, safe)
                waitForTag(SettingsTags.CLEAR_DIALOG)
                settle()
                RealTouch.tap(node(SettingsTags.CLEAR_CONFIRM))
                gone(SettingsTags.CLEAR_DIALOG)
                waitUntil("the clean entry went and the draft stayed") { app().home.store.entries().map { it.id } == listOf(idB) }
                assertEquals("the draft is untouched", 1, app().editLedgers.forDocument(idB).unsavedCount.value)

                // Delete drafts: the main page's row opens the per-file list; its Back, its action, its question, its answer
                touch("Delete drafts", SettingsTags.DELETE_DRAFTS, safe)
                waitForTag(SettingsTags.DRAFTS_SCREEN)
                settle()
                RealTouch.assertClear("Back of the list of drafts", node(SettingsTags.DRAFTS_BACK), safe)
                waitForTag(SettingsTags.draftRow(idB.value))
                RealTouch.assertClear("the draft's line in the list", node(SettingsTags.draftRow(idB.value)), safe)
                RealTouch.assertClear("the total of the drafts", node(SettingsTags.DRAFTS_TOTAL), safe)
                touch("Delete all drafts", SettingsTags.DRAFTS_DELETE, safe)
                waitForTag(SettingsTags.DRAFTS_DIALOG)
                settle()
                RealTouch.assertClear("Delete in its question", node(SettingsTags.DRAFTS_CONFIRM), popupSafe)
                RealTouch.assertClear("Cancel in its question", node(SettingsTags.DRAFTS_CANCEL), popupSafe)
                RealTouch.tap(node(SettingsTags.DRAFTS_CANCEL))
                gone(SettingsTags.DRAFTS_DIALOG)
                settle() // the question's window goes after its content: a tap at once on "Delete all drafts" could land on it and be lost (seen once on pdf-phone-360, rq-b10004fcaf39)
                assertEquals("Cancel deleted nothing", 1, app().editLedgers.forDocument(idB).unsavedCount.value)
                touch("Delete all drafts", SettingsTags.DRAFTS_DELETE, safe)
                waitForTag(SettingsTags.DRAFTS_DIALOG)
                settle()
                RealTouch.tap(node(SettingsTags.DRAFTS_CONFIRM))
                waitForTag(SettingsTags.DRAFTS_RESULT)
                settle()
                RealTouch.assertClear("OK of the result", node(SettingsTags.DRAFTS_RESULT_OK), popupSafe)
                RealTouch.tap(node(SettingsTags.DRAFTS_RESULT_OK))
                gone(SettingsTags.DRAFTS_RESULT)
                assertEquals("the draft was deleted", 0, app().editLedgers.forDocument(idB).unsavedCount.value)
                // Back of the list: to Settings (not out of it)
                touch("Back of the list", SettingsTags.DRAFTS_BACK, safe)
                waitForTag(SettingsTags.SCREEN)
                assertTrue("still in Settings", app().settings.shown.value)

                // Reset all settings: Cancel changes nothing, Reset brings every default back
                touch("Reset all settings", SettingsTags.RESET_ALL, safe)
                waitForTag(SettingsTags.RESET_DIALOG)
                settle()
                RealTouch.assertClear("Reset in its question", node(SettingsTags.RESET_CONFIRM), popupSafe)
                RealTouch.assertClear("Cancel in its question", node(SettingsTags.RESET_CANCEL), popupSafe)
                RealTouch.tap(node(SettingsTags.RESET_CANCEL))
                gone(SettingsTags.RESET_DIALOG)
                assertTrue("Cancel reset nothing", prefs().saveAutomatically && !prefs().rememberPosition)
                touch("Reset all settings", SettingsTags.RESET_ALL, safe)
                waitForTag(SettingsTags.RESET_DIALOG)
                settle()
                RealTouch.tap(node(SettingsTags.RESET_CONFIRM))
                gone(SettingsTags.RESET_DIALOG)
                waitUntil("every default is back") { !prefs().saveAutomatically && prefs().rememberPosition && prefs().askBeforeLinks && prefs().defaultZoom == DefaultZoom.FitWidth }
                assertEquals(ColourTheme.Ink, prefs().colourTheme)

                // Back (the top bar's) returns to Home; the system Back does too
                touch("Back", SettingsTags.BACK, safe)
                waitForHome()
                assertFalse(app().settings.shown.value)
                tapForReal(HomeTags.SETTINGS)
                waitForTag(SettingsTags.SCREEN)
                settle()
                RealTouch.back()
                waitForHome()
                assertFalse("the system Back leaves Settings", app().settings.shown.value)
            }
        }
    }

    @Test fun everyNewControlOfS06WorksWithARealTouchWithThreeButtonNavigationInPortrait() = everyControl(landscape = false)

    @Test fun everyNewControlOfS06WorksWithARealTouchWithThreeButtonNavigationInLandscape() = everyControl(landscape = true)

    /** SH-04's Settings row, with a real touch: the document menu button, then the Settings row; the document stays open under it, and Back returns to it. */
    private fun theDocumentMenuRow(landscape: Boolean) {
        RealTouch.withSystemBars(threeButton = true, landscape = landscape) {
            ActivityScenario.launch<MainActivity>(openIntent(Fixtures.PLAIN_TEXT)).use { scenario ->
                RealTouch.awaitOrientation(scenario)
                current = scenario
                compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                waitForTag(ViewerTags.page(0))
                val session = app().sessions.peek(MAIN_WINDOW)!!
                waitUntil("the document screen handles Back") { var handled = false; scenario.onActivity { handled = it.onBackPressedDispatcher.hasEnabledCallbacks() }; handled }
                // landscape is under 480 dp tall: the bars come with a tap on the page (WO-8). A tap on the page shows the bars when they are hidden and hides them when they are shown, so it is repeated
                // only while the menu button is not there (viewer-flakes: a touch can be lost while the window is still settling); every repeat is logged
                TouchRetry.until(compose, "the tap on the page that shows the bars", touch = {
                    if (!exists(MenuTags.BUTTON)) RealTouch.showBarsWhenTheWindowIsShort(compose)
                    "on the page"
                }, effect = { exists(MenuTags.BUTTON) })
                waitForTag(MenuTags.BUTTON)
                TouchRetry.until(compose, "the Document menu button", touch = {
                    tapForReal(MenuTags.BUTTON)
                    "on the menu button"
                }, effect = { exists(MenuTags.row(DocumentMenuRowId.Settings)) })
                waitForTag(MenuTags.row(DocumentMenuRowId.Settings))
                settle()
                // The menu scrolls when it is long (06, SH-04: "scrolls if long"). Night reading's Page colours row made it taller than a 360 dp window held sideways (the Settings row ended at 1212 px in a 1080 px
                // window, tk-f0b950741934), so the Settings row is scrolled into view first, as the sheets' tests do. The real touch below proves that the row works once it is scrolled to (the scroll here is a semantics one), not that a finger swipe scrolls the menu.
                runCatching { compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.Settings), useUnmergedTree = true).performScrollTo() }
                compose.waitForIdle()
                settle()
                // the menu is a popup drawn over the title bar: its rows are checked against the real bars only
                val popupSafe = RealTouch.safeArea(scenario, belowTitleBar = false)
                RealTouch.assertClear("the Settings row of the document menu", node(MenuTags.row(DocumentMenuRowId.Settings)), popupSafe)
                TouchRetry.until(compose, "the Settings row of the document menu", touch = {
                    tapForReal(MenuTags.row(DocumentMenuRowId.Settings))
                    "on the Settings row"
                }, effect = { exists(SettingsTags.SCREEN) })
                waitForTag(SettingsTags.SCREEN)
                settle()
                assertTrue("the document is still open under Settings", app().sessions.peek(MAIN_WINDOW) === session && session.state.value is SessionState.Open)
                val safe = RealTouch.safeArea(scenario)
                touch("Back", SettingsTags.BACK, safe)
                waitForTag(ViewerTags.page(0))
                assertFalse(app().settings.shown.value)
                assertTrue("the document is as it was", session.state.value is SessionState.Open)
            }
        }
    }

    @Test fun theDocumentMenusSettingsRowOpensSettingsOverTheDocumentInPortrait() = theDocumentMenuRow(landscape = false)

    @Test fun theDocumentMenusSettingsRowOpensSettingsOverTheDocumentInLandscape() = theDocumentMenuRow(landscape = true)

    /**
     * S-06 "Default zoom for new documents" (F-11): in landscape a page is taller than the window at fit width, so Fit page is a smaller zoom. A new document starts at it when the setting says Fit page,
     * and at fit width (zoom 1) when it says Fit width. Landscape is where the two differ on a phone, so the Activity is really turned.
     */
    private fun startZoom(setting: DefaultZoom): Float {
        prefs().defaultZoom = setting
        var zoom = 1f
        RealTouch.withSystemBars(threeButton = true, landscape = true) {
            // the Activity is landscape BEFORE the document is opened (WO-13 review F-1: opened first, the first layout could be portrait and Fit page then equals fit width: 1 run in 6 failed)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                RealTouch.awaitOrientation(scenario)
                current = scenario
                compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT), openedFromHome = true)
                waitForTag(ViewerTags.page(0))
                val session = app().sessions.peek(MAIN_WINDOW)!!
                if (setting == DefaultZoom.FitPage) waitUntil("the document starts at Fit page") { session.place.value.zoom < 0.9f } else Thread.sleep(3_000)
                zoom = session.place.value.zoom
            }
        }
        return zoom
    }

    @Test fun theDefaultZoomFitPageStartsANewDocumentWholeOnTheWindowAndFitWidthAtFullWidth() {
        assertTrue("fit width starts at the width of the window", startZoom(DefaultZoom.FitWidth) >= 0.99f)
        resetApp(compose)
        assertTrue("fit page starts smaller, the whole page showing", startZoom(DefaultZoom.FitPage) < 0.9f)
    }

    /**
     * WO-13 review F-1: a turn or a fold in the first seconds rebuilds the Activity. The run of the default zoom that the rebuild cut short must try again in the new Activity, so the document still ends at Fit page.
     * The zoom is held back for 4 s (a seam) and the Activity is rebuilt inside that time, so the cut is certain. (The mutation puts the mark back before the zoom is applied: the new Activity then skips it.)
     */
    @Test fun aRebuildOfTheActivityRightAfterTheOpenStillEndsAtFitPage() {
        prefs().defaultZoom = DefaultZoom.FitPage
        app().defaultZoomDelayMillis = 4_000
        try {
            RealTouch.withSystemBars(threeButton = true, landscape = true) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    RealTouch.awaitOrientation(scenario)
                    current = scenario
                    compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                    app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT), openedFromHome = true)
                    waitForTag(ViewerTags.page(0))
                    val session = app().sessions.peek(MAIN_WINDOW)!!
                    assertTrue("the zoom is not applied yet", session.place.value.zoom >= 0.99f)
                    scenario.recreate() // the turn or the fold: the Activity is rebuilt while the zoom is held back
                    compose.waitUntil(30_000) { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess }
                    waitForTag(ViewerTags.page(0))
                    waitUntil("the document still ends at Fit page", 30_000) { session.place.value.zoom < 0.9f }
                }
            }
        } finally {
            app().defaultZoomDelayMillis = 0L
        }
    }

    @Test fun aStoredMatchWallpaperThatThePhoneCannotGiveIsDrawnInInk() {
        // Android 10 and 11 cannot give wallpaper colours: a stored "wallpaper" (not possible to choose there) must show Ink, never nothing or a crash
        prefs().colourMode = ColourMode.Light
        prefs().colourTheme = ColourTheme.Wallpaper
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            current = scenario
            waitForHome()
            compose.waitForIdle()
            assertNotNull(app().home.state.value)
            if (android.os.Build.VERSION.SDK_INT < 31) {
                // Home's empty state has the accent-coloured Open file button: its drawn colour is Ink's
                waitForTag(HomeTags.OPEN_FILE)
                assertTrue("the accent is Ink's", near(ColourThemes.of(ColourTheme.Ink, dark = false).accent.toArgb(), pixelOf(HomeTags.OPEN_FILE, 12)))
            }
            assertNull("no crash and no error state", app().sessions.peek(MAIN_WINDOW))
        }
    }

    /** The app's own colours follow the choice at once, on Home itself (not only on the Settings screen). */
    @Test fun theChosenThemeAndModeAreDrawnOnHome() {
        prefs().colourMode = ColourMode.Light
        prefs().colourTheme = ColourTheme.Sage
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            current = scenario
            waitForHome()
            waitForTag(HomeTags.OPEN_FILE)
            compose.waitForIdle()
            assertTrue("Sage light", near(ColourThemes.of(ColourTheme.Sage, dark = false).accent.toArgb(), pixelOf(HomeTags.OPEN_FILE, 12)))
            app().settings.setColourTheme(ColourTheme.Ember)
            app().settings.setColourMode(ColourMode.Dark)
            waitUntil("Ember dark is on Home") { runCatching { compose.waitForIdle(); near(ColourThemes.of(ColourTheme.Ember, dark = true).accent.toArgb(), pixelOf(HomeTags.OPEN_FILE, 12)) }.getOrDefault(false) }
        }
    }
}
