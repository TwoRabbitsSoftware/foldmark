// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real touch on the row "Author name for annotations" (F-43, S-06): the field is touched through the system (`input tap`), the name is typed as a keyboard would (`input text`, the system's own key
 * events), the keyboard's Done key keeps it, leaving the field keeps it too, and "Reset all settings" empties it. What the person sees (the field's text) and what is kept (the stored setting) are both
 * checked. A name with a letter outside ASCII is typed through the field's own text input, because the shell's `input text` sends ASCII only.
 */
@RunWith(AndroidJUnit4::class)
class AuthorNameRealTouchInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)
    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().first()

    private fun waitUntil(what: String, millis: Long = 30_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + millis
        while (!condition()) {
            if (System.currentTimeMillis() > end) throw AssertionError("Timed out waiting: $what")
            runCatching { compose.mainClock.advanceTimeByFrame() } // the v2 rule: the screen's coroutines run only while the test moves the Compose clock
            Thread.sleep(100)
        }
    }

    private fun prefs() = app().home.prefs

    private fun touch(tag: String) {
        compose.waitUntil(20_000) { exists(tag) }
        compose.waitForIdle()
        runCatching { compose.onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        compose.waitForIdle()
        RealTouch.tap(node(tag))
        compose.waitForIdle()
    }

    private fun inSettings(block: (ActivityScenario<MainActivity>) -> Unit) {
        RealTouch.withSystemBars(threeButton = true, landscape = false) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                compose.waitUntil(30_000) { exists(HomeTags.SCREEN) }
                compose.waitForIdle()
                touch(HomeTags.SETTINGS)
                compose.waitUntil(20_000) { exists(SettingsTags.SCREEN) }
                compose.waitForIdle()
                block(scenario)
            }
        }
    }

    /** Types as a keyboard does: ASCII through the system's key events ("%s" is a space for `input text`). */
    private fun type(text: String) {
        RealTouch.shell("input text ${text.replace(" ", "%s")}")
        compose.waitForIdle()
    }

    @Test fun theRowIsBlankByDefaultAndATouchAndTypingThenTheDoneKeyKeepTheName() {
        inSettings {
            compose.waitUntil(20_000) { exists(SettingsTags.AUTHOR_NAME_INPUT) }
            compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).performScrollTo()
            assertEquals("blank by default", "", prefs().authorName)
            touch(SettingsTags.AUTHOR_NAME_INPUT)
            type("Sabac Studio")
            compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).assertTextEquals("Sabac Studio")
            RealTouch.shell("input keyevent KEYCODE_ENTER") // the keyboard's Done key
            waitUntil("the name is kept after Done") { prefs().authorName == "Sabac Studio" }
        }
    }

    @Test fun aNameTypedAndLeftAloneIsKeptAfterAShortPauseEvenWithoutTheDoneKey() {
        inSettings {
            compose.waitUntil(20_000) { exists(SettingsTags.AUTHOR_NAME_INPUT) }
            touch(SettingsTags.AUTHOR_NAME_INPUT)
            type("Cacak")
            // the person puts the phone down: no Done key, no other touch
            waitUntil("the name is kept after a short pause") { prefs().authorName == "Cacak" }
        }
    }

    @Test fun aNameWithLettersOutsideAsciiIsKeptAndResetAllSettingsEmptiesTheField() {
        inSettings {
            compose.waitUntil(20_000) { exists(SettingsTags.AUTHOR_NAME_INPUT) }
            touch(SettingsTags.AUTHOR_NAME_INPUT)
            compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).performTextInput("Šabac Studio")
            compose.waitForIdle()
            RealTouch.shell("input keyevent KEYCODE_ENTER")
            waitUntil("Šabac Studio is kept") { prefs().authorName == "Šabac Studio" }
            // Reset all settings (its question first): the stored name and the field are blank
            touch(SettingsTags.RESET_ALL)
            compose.waitUntil(20_000) { exists(SettingsTags.RESET_CONFIRM) }
            compose.waitForIdle()
            Thread.sleep(700)
            RealTouch.tap(node(SettingsTags.RESET_CONFIRM))
            waitUntil("the name is blank after the reset") { prefs().authorName == "" }
            waitUntil("the field is empty after the reset") {
                runCatching { compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).assertTextEquals(""); true }.getOrDefault(false)
            }
            assertEquals("Settings shows it blank too", "", app().settings.state.value.authorName)
        }
    }

    // ---------------------------------------------------------------- the reviewer's probes (rq-d90d3427e4de), kept as tests

    private fun fieldText() = compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text

    /**
     * MIN-1: a name typed with a space, a pause long enough for the 0.8 s keep, then more letters: **the space survives**. Before, the stored name came back cleaned ("Cacak") and replaced what was in the field while it
     * was still being typed in, so "Cacak " and "Studio" became "CacakStudio". What was typed stays as typed; only what is stored is cleaned.
     */
    @Test fun aSpaceTypedBeforeAPauseIsNotEatenWhileTyping() {
        inSettings {
            compose.waitUntil(20_000) { exists(SettingsTags.AUTHOR_NAME_INPUT) }
            touch(SettingsTags.AUTHOR_NAME_INPUT)
            type("Cacak ")
            waitUntil("the pause keeps the name") { prefs().authorName == "Cacak" }
            Thread.sleep(700) // the stored name goes round to the screen: it must not replace the field
            compose.waitForIdle()
            assertEquals("the field still holds what was typed, with its space", "Cacak ", fieldText())
            type("Studio")
            val end = System.currentTimeMillis() + 2_000
            while (System.currentTimeMillis() < end) {
                runCatching { compose.mainClock.advanceTimeByFrame() }
                Thread.sleep(50)
            }
            RealTouch.shell("input keyevent KEYCODE_ENTER")
            waitUntil("the whole name is kept after Done") { prefs().authorName == "Cacak Studio" }
            assertEquals("Cacak Studio", fieldText())
        }
    }

    /** A name typed and Settings closed at once (well under 0.8 s) is kept: the screen leaving keeps it. */
    @Test fun aNameTypedJustBeforeSettingsClosesIsKept() {
        inSettings {
            compose.waitUntil(20_000) { exists(SettingsTags.AUTHOR_NAME_INPUT) }
            touch(SettingsTags.AUTHOR_NAME_INPUT)
            type("Uzice")
            RealTouch.shell("input keyevent KEYCODE_BACK") // the keyboard goes
            RealTouch.shell("input keyevent KEYCODE_BACK") // Settings closes
            waitUntil("Settings closed") { !exists(SettingsTags.SCREEN) }
            waitUntil("the name typed just before closing is kept", 10_000) { prefs().authorName == "Uzice" }
        }
    }
}
