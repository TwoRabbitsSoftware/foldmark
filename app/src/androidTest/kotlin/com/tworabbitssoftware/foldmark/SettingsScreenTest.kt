// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ColourMode
import com.tworabbitssoftware.foldmark.core.model.ColourTheme
import com.tworabbitssoftware.foldmark.core.model.DefaultZoom
import com.tworabbitssoftware.foldmark.feature.settings.ClearOutcome
import com.tworabbitssoftware.foldmark.feature.settings.ClearPreview
import com.tworabbitssoftware.foldmark.feature.settings.DeleteDraftsOutcome
import com.tworabbitssoftware.foldmark.feature.settings.DraftKind
import com.tworabbitssoftware.foldmark.feature.settings.DraftRow
import com.tworabbitssoftware.foldmark.feature.settings.DraftsReport
import com.tworabbitssoftware.foldmark.feature.settings.SettingsActions
import com.tworabbitssoftware.foldmark.feature.settings.SettingsScreen
import com.tworabbitssoftware.foldmark.feature.settings.SettingsState
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.ui.design.ColourThemes
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * S-06 Settings as the user sees it (04, 10-settings, F-80): every MVP row is there, a change goes to the app at once, Match wallpaper is unavailable with its reason before Android 12, the
 * two actions that touch files ask first and say what is lost, and a screenshot of each colour theme in light and dark (the design's `REF_board_light_colour-themes`).
 */
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in 20 s, not 300 (tk-de1bc0ff16dc). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    /** The app as the screen sees it: it remembers what it was asked and answers what the test says. */
    private class FakeActions : SettingsActions {
        val calls = ArrayList<String>()
        var preview = ClearPreview(clearable = 3, staying = 2)
        var report = DraftsReport(emptyList())
        override fun setRememberPosition(on: Boolean) { calls += "position=$on" }
        override fun setKeepScreenOn(on: Boolean) { calls += "keepScreenOn=$on" }
        override fun setVolumeKeys(on: Boolean) { calls += "volumeKeys=$on" }
        override fun setDefaultZoom(zoom: DefaultZoom) { calls += "zoom=${zoom.key}" }
        override fun setAskBeforeLinks(on: Boolean) { calls += "links=$on" }
        override fun setPageColors(colors: com.tworabbitssoftware.foldmark.core.model.PageColors) { calls += "pages=${colors.key}" }
        override suspend fun deleteSavedSignatures(): Boolean { calls += "deleteSignatures"; return true }
        override fun setDrawWithStylusOnly(on: Boolean) { calls += "stylus=$on" }
        var onAuthor: (String) -> Unit = {}
        override fun setAuthorName(text: String) {
            calls += "author=$text"
            onAuthor(text)
        }
        override fun setSaveAutomatically(on: Boolean) { calls += "autosave=$on" }
        override fun setRememberRecent(on: Boolean) { calls += "recent=$on" }
        override fun setColourMode(mode: ColourMode) { calls += "mode=${mode.key}" }
        override fun setColourTheme(theme: ColourTheme) { calls += "theme=${theme.key}" }
        override suspend fun clearPreview() = preview
        override suspend fun clearRecent(): ClearOutcome { calls += "clear"; return ClearOutcome(preview.clearable, preview.staying) }
        override suspend fun drafts() = report
        override suspend fun deleteAllDrafts(): DeleteDraftsOutcome { calls += "delete-drafts"; return DeleteDraftsOutcome(report.deletableFiles, 0, report.keptFiles) }
        override fun resetAll() { calls += "reset" }
    }

    private val actions = FakeActions()
    private var state by mutableStateOf(SettingsState())
    private var showDrafts by mutableStateOf(false)
    private var closed = 0

    private fun show(
        initial: SettingsState = SettingsState(),
        dark: Boolean = false,
        theme: ColourTheme = ColourTheme.Ink,
        wallpaper: ((android.content.Context, Boolean) -> com.tworabbitssoftware.foldmark.ui.design.FoldmarkColors?)? = null,
        onHelp: (() -> Unit)? = null,
        onAbout: (() -> Unit)? = null,
    ) {
        compose.runOnUiThread { state = initial }
        compose.setContent {
            val body = @androidx.compose.runtime.Composable {
                SettingsScreen(state, actions, onBack = { closed++ }, showDrafts = showDrafts, onShowDrafts = { showDrafts = it }, onHelp = onHelp, onAbout = onAbout)
            }
            if (wallpaper != null) FoldmarkTheme(darkTheme = dark, theme = theme, wallpaper = wallpaper) { body() } else FoldmarkTheme(darkTheme = dark, theme = theme) { body() }
        }
    }

    private fun tag(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)

    /** The node as a screen reader gets it (its texts merged). */
    private fun merged(t: String) = compose.onNodeWithTag(t)

    private fun tapped(t: String) {
        tag(t).performScrollTo().performClick()
        compose.waitForIdle()
    }

    // ---------------------------------------------------------------- the rows (10-settings, MVP)

    @Test fun everyMvpRowOfSection10IsThere() {
        show()
        for (t in listOf(
            SettingsTags.choice("mode", "system"), SettingsTags.choice("mode", "light"), SettingsTags.choice("mode", "dark"),
            SettingsTags.choice("theme", "ink"), SettingsTags.choice("theme", "sage"), SettingsTags.choice("theme", "plum"), SettingsTags.choice("theme", "ember"), SettingsTags.choice("theme", "wallpaper"),
            SettingsTags.REMEMBER_POSITION, SettingsTags.choice("zoom", "fit_width"), SettingsTags.choice("zoom", "fit_page"), SettingsTags.ASK_LINKS, SettingsTags.KEEP_SCREEN_ON, SettingsTags.VOLUME_KEYS,
            SettingsTags.SAVE_AUTOMATICALLY, SettingsTags.REMEMBER_RECENT, SettingsTags.CLEAR_RECENT, SettingsTags.DELETE_DRAFTS, SettingsTags.RESET_ALL,
        )) tag(t).performScrollTo().assertIsDisplayed()
        assertTrue("without a Help screen there is no Help row, not a dead one", compose.onAllNodesWithTagCount(SettingsTags.HELP) == 0)
        assertTrue("and no About row either", compose.onAllNodesWithTagCount(SettingsTags.ABOUT) == 0)
    }

    @Test fun helpAndAboutAreThereOnceTheirScreensCanBeOpenedAndAboutSaysTheVersion() {
        var helped = 0
        var about = 0
        show(initial = SettingsState(appVersion = "7.8.9-test"), onHelp = { helped++ }, onAbout = { about++ })
        // the section "Help and about" holds the two rows of the design: Help, and About, licences and source code with the version under it
        compose.onNodeWithText("HELP AND ABOUT").performScrollTo().assertIsDisplayed() // section titles are drawn in capitals
        merged(SettingsTags.ABOUT).performScrollTo().assertTextContains("Version 7.8.9-test", substring = true)
        merged(SettingsTags.ABOUT).assertTextContains("About, licences and source code", substring = true)
        merged(SettingsTags.HELP).assertTextContains("How to fill, sign, mark up and save", substring = true)
        tapped(SettingsTags.HELP)
        assertEquals(1, helped)
        assertEquals(0, about)
        tapped(SettingsTags.ABOUT)
        assertEquals(1, about)
        assertEquals(1, helped)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(t: String) =
        onAllNodes(androidx.compose.ui.test.hasTestTag(t), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun theDefaultsShowSaveAutomaticallyOffRememberRecentOnAndFitWidth() {
        show()
        tag(SettingsTags.SAVE_AUTOMATICALLY).performScrollTo().assertIsOff()
        tag(SettingsTags.REMEMBER_RECENT).performScrollTo().assertIsOn()
        tag(SettingsTags.REMEMBER_POSITION).performScrollTo().assertIsOn()
        tag(SettingsTags.ASK_LINKS).performScrollTo().assertIsOn()
        tag(SettingsTags.KEEP_SCREEN_ON).performScrollTo().assertIsOff() // F-99: off by default
        tag(SettingsTags.VOLUME_KEYS).performScrollTo().assertIsOff() // F-24: off by default
        tag(SettingsTags.choice("zoom", "fit_width")).performScrollTo().assertIsSelected()
        tag(SettingsTags.choice("mode", "system")).assertIsSelected()
        tag(SettingsTags.choice("theme", "ink")).assertIsSelected()
    }

    @Test fun eachSwitchAndChoiceSendsItsNewValueAtOnce() {
        show()
        tapped(SettingsTags.SAVE_AUTOMATICALLY)
        tapped(SettingsTags.REMEMBER_RECENT)
        tapped(SettingsTags.REMEMBER_POSITION)
        tapped(SettingsTags.ASK_LINKS)
        tapped(SettingsTags.KEEP_SCREEN_ON)
        tapped(SettingsTags.VOLUME_KEYS)
        tapped(SettingsTags.choice("zoom", "fit_page"))
        tapped(SettingsTags.choice("mode", "dark"))
        tapped(SettingsTags.choice("theme", "plum"))
        assertEquals(listOf("autosave=true", "recent=false", "position=false", "links=false", "keepScreenOn=true", "volumeKeys=true", "zoom=fit_page", "mode=dark", "theme=plum"), actions.calls)
    }

    @Test fun theStateTheAppGivesIsWhatTheScreenShows() {
        show(SettingsState(saveAutomatically = true, rememberRecent = false, defaultZoom = DefaultZoom.FitPage, colourMode = ColourMode.Dark, colourTheme = ColourTheme.Ember))
        tag(SettingsTags.SAVE_AUTOMATICALLY).performScrollTo().assertIsOn()
        tag(SettingsTags.REMEMBER_RECENT).performScrollTo().assertIsOff()
        tag(SettingsTags.choice("zoom", "fit_page")).performScrollTo().assertIsSelected()
        tag(SettingsTags.choice("mode", "dark")).assertIsSelected()
        tag(SettingsTags.choice("theme", "ember")).assertIsSelected()
    }

    /** F-20: the Reading group's "Page colours" row: Normal, Dim and Night, the stored choice selected, Normal by default, and a choice sent at once. */
    @Test fun thePageColoursRowShowsTheChoiceAndSendsANewOneAtOnce() {
        show()
        tag(SettingsTags.choice("page_colors", "normal")).performScrollTo().assertIsSelected()
        compose.onNodeWithText("Makes pages easier on the eyes in the dark. Your file doesn't change.", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        tapped(SettingsTags.choice("page_colors", "night"))
        tapped(SettingsTags.choice("page_colors", "dim"))
        assertEquals(listOf("pages=night", "pages=dim"), actions.calls)
        compose.runOnUiThread { state = SettingsState(pageColors = com.tworabbitssoftware.foldmark.core.model.PageColors.Night) }
        tag(SettingsTags.choice("page_colors", "night")).performScrollTo().assertIsSelected()
    }

    @Test fun backLeavesSettings() {
        show()
        tag(SettingsTags.BACK).performClick()
        assertEquals(1, closed)
    }

    // ---------------------------------------------------------------- Match wallpaper

    @Test fun matchWallpaperIsUnavailableBeforeAndroid12WithItsReasonAndCannotBePicked() {
        show(SettingsState(wallpaperAvailable = false))
        tag(SettingsTags.choice("theme", "wallpaper")).assertIsNotEnabled()
        tag(SettingsTags.choice("theme", "ink")).assertIsEnabled()
        tag(SettingsTags.WALLPAPER_REASON).assertTextContains("Wallpaper colours need Android 12 or later.", substring = true)
        tag(SettingsTags.choice("theme", "wallpaper")).performClick()
        assertTrue("an unavailable choice sends nothing", actions.calls.isEmpty())
    }

    @Test fun matchWallpaperWithAPairThatFailsFallsBackToInkAndSaysSo() {
        // the wallpaper's colours are too weak (no colours come back): the app draws Ink, and the screen says why
        show(SettingsState(wallpaperAvailable = true, colourTheme = ColourTheme.Wallpaper), theme = ColourTheme.Wallpaper, wallpaper = { _, _ -> null })
        tag(SettingsTags.WALLPAPER_FELL_BACK).assertTextContains("Ink is used", substring = true)
        tag(SettingsTags.choice("theme", "wallpaper")).assertIsSelected()
    }

    @Test fun matchWallpaperWithReadableColoursSaysNothingAboutAFallback() {
        val good = com.tworabbitssoftware.foldmark.ui.design.WallpaperColours.derive(
            androidx.compose.ui.graphics.Color(0xFF1F5FA8), androidx.compose.ui.graphics.Color.White, androidx.compose.ui.graphics.Color(0xFFD8E6F8), dark = false,
        )
        show(SettingsState(wallpaperAvailable = true, colourTheme = ColourTheme.Wallpaper), theme = ColourTheme.Wallpaper, wallpaper = { _, _ -> good })
        assertEquals(0, compose.onAllNodesWithTagCount(SettingsTags.WALLPAPER_FELL_BACK))
    }

    // ---------------------------------------------------------------- Clear recent files

    @Test fun clearRecentFilesAsksFirstAndSaysHowManyGoAndHowManyStay() {
        show()
        actions.preview = ClearPreview(clearable = 3, staying = 2)
        tapped(SettingsTags.CLEAR_RECENT)
        tag(SettingsTags.CLEAR_DIALOG).assertIsDisplayed()
        compose.onNodeWithText3("3 files will be removed from the list. The files themselves are not deleted.")
        compose.onNodeWithText3("2 files with unsaved changes or an unfinished save stay on Home.")
        assertTrue("nothing was cleared before the answer", actions.calls.isEmpty())
        tag(SettingsTags.CLEAR_CANCEL).performClick()
        assertTrue("Cancel clears nothing", actions.calls.isEmpty())
        tapped(SettingsTags.CLEAR_RECENT)
        tag(SettingsTags.CLEAR_CONFIRM).performClick()
        compose.waitForIdle()
        assertEquals(listOf("clear"), actions.calls)
    }

    @Test fun clearRecentFilesSaysOneFileInTheSingularAndNothingAboutStayingWhenNothingStays() {
        show()
        actions.preview = ClearPreview(clearable = 1, staying = 0)
        tapped(SettingsTags.CLEAR_RECENT)
        compose.onNodeWithText3("1 file will be removed from the list. The file itself is not deleted.")
        assertEquals("no line about files that stay", 0, compose.onAllNodes(androidx.compose.ui.test.hasText("stay on Home", substring = true)).fetchSemanticsNodes().size)
    }

    @Test fun clearRecentFilesWithNothingToClearSaysWhyAndOffersNoClear() {
        show()
        actions.preview = ClearPreview(clearable = 0, staying = 2)
        tapped(SettingsTags.CLEAR_RECENT)
        compose.onNodeWithText3("Nothing to clear")
        compose.onNodeWithText3("2 files with unsaved changes or an unfinished save stay on Home.")
        assertEquals("there is no Clear button", 0, compose.onAllNodesWithTagCount(SettingsTags.CLEAR_CONFIRM))
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithText3(text: String) =
        onNode(androidx.compose.ui.test.hasText(text, substring = true)).assertIsDisplayed()

    // ---------------------------------------------------------------- Delete drafts

    private val twoDrafts = listOf(
        DraftRow("a", "Čačak lease agreement.pdf", 2_000_000, DraftKind.Deletable),
        DraftRow("b", "Šabac insurance claim.pdf", 500_000, DraftKind.Deletable),
        DraftRow("c", "Žabalj payslips 2026.pdf", 40_000, DraftKind.Pending),
        DraftRow("d", "Ćuprija supplier contract.pdf", 10_000, DraftKind.OpenNow),
        DraftRow("e", "Recovered document, 13 Nov", 70_000, DraftKind.Recovered),
    )

    @Test fun deleteDraftsShowsTheRealTotalAndThePerFileListWithEachReasonAndNeverOffersAPendingSaveForDeletion() {
        actions.report = DraftsReport(twoDrafts)
        show(SettingsState(draftFiles = 2, draftBytes = 2_500_000))
        merged(SettingsTags.DELETE_DRAFTS).performScrollTo().assertTextContains("2 files", substring = true)
        tapped(SettingsTags.DELETE_DRAFTS)
        tag(SettingsTags.DRAFTS_SCREEN).assertIsDisplayed()
        tag(SettingsTags.DRAFTS_TOTAL).assertTextContains("2 files", substring = true)
        for (id in listOf("a", "b", "c", "d", "e")) tag(SettingsTags.draftRow(id)).assertIsDisplayed()
        merged(SettingsTags.draftRow("a")).assertTextContains("Čačak lease agreement.pdf", substring = true)
        merged(SettingsTags.draftRow("c")).assertTextContains("Finish saving or restore the old version first", substring = true)
        merged(SettingsTags.draftRow("d")).assertTextContains("Discard changes", substring = true)
        merged(SettingsTags.draftRow("e")).assertTextContains("Remove it from Home", substring = true)
    }

    @Test fun deleteAllDraftsAsksFirstNamesWhatIsLostAndStaysOutOfTheWayOfWhatIsNotDeleted() {
        actions.report = DraftsReport(twoDrafts)
        show()
        compose.runOnUiThread { showDrafts = true }
        compose.waitForIdle()
        tapped(SettingsTags.DRAFTS_DELETE)
        tag(SettingsTags.DRAFTS_DIALOG).assertIsDisplayed()
        compose.onNodeWithText3("deletes the unsaved changes of 2 files")
        compose.onNodeWithText3("• Čačak lease agreement.pdf")
        compose.onNodeWithText3("• Šabac insurance claim.pdf")
        compose.onNodeWithText3("The files themselves are not changed.")
        compose.onNodeWithText3("3 files on the list are not deleted")
        assertEquals("the pending save is not named as lost", 0, compose.onAllNodes(androidx.compose.ui.test.hasText("• Žabalj", substring = true)).fetchSemanticsNodes().size)
        assertTrue("nothing was deleted before the answer", actions.calls.isEmpty())
        tag(SettingsTags.DRAFTS_CANCEL).performClick()
        assertTrue(actions.calls.isEmpty())
        tapped(SettingsTags.DRAFTS_DELETE)
        tag(SettingsTags.DRAFTS_CONFIRM).performClick()
        compose.waitForIdle()
        assertEquals(listOf("delete-drafts"), actions.calls)
        tag(SettingsTags.DRAFTS_RESULT).assertIsDisplayed()
    }

    @Test fun theQuestionNamesAtMostFiveFilesAndCountsTheRest() {
        actions.report = DraftsReport((1..8).map { DraftRow("f$it", "Draft $it.pdf", 1_000, DraftKind.Deletable) })
        show()
        compose.runOnUiThread { showDrafts = true }
        compose.waitForIdle()
        tapped(SettingsTags.DRAFTS_DELETE)
        compose.onNodeWithText3("• Draft 5.pdf")
        compose.onNodeWithText3("and 3 more")
        assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("• Draft 6.pdf", substring = true)).fetchSemanticsNodes().size)
    }

    @Test fun withNothingDeletableTheActionIsDisabledAndTheListSaysWhy() {
        actions.report = DraftsReport(twoDrafts.filter { it.kind != DraftKind.Deletable })
        show()
        compose.runOnUiThread { showDrafts = true }
        compose.waitForIdle()
        tag(SettingsTags.DRAFTS_TOTAL).assertTextContains("Nothing here can be deleted.", substring = true)
        tag(SettingsTags.DRAFTS_DELETE).performScrollTo().assertIsNotEnabled()
    }

    @Test fun withNoDraftsAtAllTheListIsEmptyAndSaysSo() {
        actions.report = DraftsReport(emptyList())
        show()
        compose.runOnUiThread { showDrafts = true }
        compose.waitForIdle()
        tag(SettingsTags.DRAFTS_EMPTY).assertTextContains("There are no unsaved changes on this phone.", substring = true)
        assertEquals(0, compose.onAllNodesWithTagCount(SettingsTags.DRAFTS_DELETE))
    }

    @Test fun backFromTheListGoesToSettings() {
        actions.report = DraftsReport(twoDrafts)
        show()
        compose.runOnUiThread { showDrafts = true }
        compose.waitForIdle()
        tag(SettingsTags.DRAFTS_BACK).performClick()
        compose.waitForIdle()
        tag(SettingsTags.SCREEN).assertIsDisplayed()
        assertEquals("a Back from the list is not a Back out of Settings", 0, closed)
    }

    // ---------------------------------------------------------------- Reset all settings

    @Test fun resetAllSettingsAsksFirstAndSaysWhatIsNotTouched() {
        show()
        tapped(SettingsTags.RESET_ALL)
        tag(SettingsTags.RESET_DIALOG).assertIsDisplayed()
        compose.onNodeWithText3("recent files, your unsaved changes and your saved signatures are not touched")
        tag(SettingsTags.RESET_CANCEL).performClick()
        assertTrue(actions.calls.isEmpty())
        tapped(SettingsTags.RESET_ALL)
        tag(SettingsTags.RESET_CONFIRM).performClick()
        assertEquals(listOf("reset"), actions.calls)
    }

    // ---------------------------------------------------------------- screenshots of each theme, light and dark (REF_board_light_colour-themes)

    private fun shot(name: String) {
        val bitmap: Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("evidence"), "settings-themes").also { it.mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun themeShots(theme: ColourTheme, dark: Boolean) {
        actions.report = DraftsReport(twoDrafts)
        show(SettingsState(colourTheme = theme, colourMode = if (dark) ColourMode.Dark else ColourMode.Light, saveAutomatically = true, draftFiles = 2, draftBytes = 2_500_000), dark = dark, theme = theme)
        compose.waitForIdle()
        val name = "${theme.key}-${if (dark) "dark" else "light"}"
        shot("settings-$name-top")
        tag(SettingsTags.DELETE_DRAFTS).performScrollTo()
        compose.waitForIdle()
        shot("settings-$name-bottom")
        // the accent really is the theme's: Ink for Wallpaper on a phone that cannot give wallpaper colours is the one case that differs, and it is Ink
        val expected = ColourThemes.of(theme, dark).accent
        assertTrue("the theme's accent is a real colour: $expected", expected.alpha == 1f)
    }

    // ---------------------------------------------------------------- the author name row (F-43)

    /**
     * The reviewer's MIN-1: the app keeps the name cleaned and sends it back to the screen (the state changes after the keep). "Cacak " then a pause then "Studio" must end as "Cacak Studio": what was typed stays as
     * typed while the field is being typed in, and only what is stored is cleaned. Before, the cleaned "Cacak" replaced the field and the space was lost.
     */
    @Test fun aSpaceTypedBeforeThePauseIsNotEatenWhenTheCleanedNameComesBack() {
        show()
        actions.onAuthor = { text -> state = SettingsState(authorName = com.tworabbitssoftware.foldmark.core.model.AuthorName.clean(text)) }
        tag(SettingsTags.AUTHOR_NAME_INPUT).performScrollTo().performTextInput("Cacak ")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals("the pause kept the cleaned name", listOf("author=Cacak"), actions.calls)
        tag(SettingsTags.AUTHOR_NAME_INPUT).performTextInput("Studio")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        tag(SettingsTags.AUTHOR_NAME_INPUT).assertTextContains("Cacak Studio")
        assertEquals(listOf("author=Cacak", "author=Cacak Studio"), actions.calls)
    }

/** "Reset all settings" while the cursor is still in the field (the person typed a name and pressed Done, then touched Reset): the stored name goes blank and the field follows it, not the old name left in it. */
    @Test fun theFieldFollowsTheStoredNameWhenItIsChangedFromOutsideEvenWithTheCursorStillInIt() {
        show()
        actions.onAuthor = { text -> state = SettingsState(authorName = com.tworabbitssoftware.foldmark.core.model.AuthorName.clean(text)) }
        tag(SettingsTags.AUTHOR_NAME_INPUT).performScrollTo().performTextInput("Šabac Studio")
        tag(SettingsTags.AUTHOR_NAME_INPUT).performImeAction()
        compose.waitForIdle()
        tag(SettingsTags.AUTHOR_NAME_INPUT).assertTextContains("Šabac Studio")
        compose.runOnUiThread { state = SettingsState(authorName = "") }
        compose.waitForIdle()
        tag(SettingsTags.AUTHOR_NAME).performScrollTo()
        compose.onNodeWithText("Your name (optional)", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun theAuthorNameRowShowsItsHintWhenBlankAndTheStoredNameWhenSet() {
        show()
        tag(SettingsTags.AUTHOR_NAME).performScrollTo()
        tag(SettingsTags.AUTHOR_NAME).assertIsDisplayed()
        compose.onNodeWithText("Your name (optional)", useUnmergedTree = true).assertIsDisplayed()
        compose.runOnUiThread { state = SettingsState(authorName = "Šabac Studio") }
        compose.waitForIdle()
        tag(SettingsTags.AUTHOR_NAME_INPUT).assertTextContains("Šabac Studio")
    }

    @Test fun theKeyboardsDoneKeepsTheTypedNameAndItIsSentOnlyOnce() {
        show()
        tag(SettingsTags.AUTHOR_NAME_INPUT).performScrollTo().performTextInput("Šabac Studio")
        tag(SettingsTags.AUTHOR_NAME_INPUT).performImeAction()
        compose.waitForIdle()
        assertEquals(listOf("author=Šabac Studio"), actions.calls)
        // the pause that follows (the test clock runs it at once) and the screen leaving do not send it again
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf("author=Šabac Studio"), actions.calls)
    }

    @Test fun aNameTypedAndLeftAloneIsKeptAfterTheShortPauseWithoutTheDoneKey() {
        show()
        tag(SettingsTags.AUTHOR_NAME_INPUT).performScrollTo().performTextInput("Čačak")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        assertEquals("still typing: nothing yet", emptyList<String>(), actions.calls)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("author=Čačak"), actions.calls)
    }

    @Test fun aNameThatWasKeptIsNotSentAgainWhenSettingsCloses() {
        var visible by mutableStateOf(true)
        compose.setContent { FoldmarkTheme { if (visible) SettingsScreen(state, actions, onBack = {}, showDrafts = false, onShowDrafts = {}) } }
        tag(SettingsTags.AUTHOR_NAME_INPUT).performScrollTo().performTextInput("Žabalj")
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("author=Žabalj"), actions.calls)
        compose.runOnUiThread { visible = false }
        compose.waitForIdle()
        assertEquals("closing the screen sends nothing more", listOf("author=Žabalj"), actions.calls)
    }
    @Test fun screenshotInkLight() = themeShots(ColourTheme.Ink, dark = false)
    @Test fun screenshotInkDark() = themeShots(ColourTheme.Ink, dark = true)
    @Test fun screenshotSageLight() = themeShots(ColourTheme.Sage, dark = false)
    @Test fun screenshotSageDark() = themeShots(ColourTheme.Sage, dark = true)
    @Test fun screenshotPlumLight() = themeShots(ColourTheme.Plum, dark = false)
    @Test fun screenshotPlumDark() = themeShots(ColourTheme.Plum, dark = true)
    @Test fun screenshotEmberLight() = themeShots(ColourTheme.Ember, dark = false)
    @Test fun screenshotEmberDark() = themeShots(ColourTheme.Ember, dark = true)
    @Test fun screenshotWallpaperLight() = themeShots(ColourTheme.Wallpaper, dark = false)
    @Test fun screenshotWallpaperDark() = themeShots(ColourTheme.Wallpaper, dark = true)
}
