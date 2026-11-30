// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SignatureArt
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.core.model.StrokePoint
import com.tworabbitssoftware.foldmark.core.model.TypeStyle
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.sign.ManageTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** S-06's "Saved signatures" (Manage), "Delete saved signatures" and what "Reset all settings" does to them (F-51: deletable in S-06; 10-settings), with the real app. */
@RunWith(AndroidJUnit4::class)
class SigningSettingsInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** What every thread was doing, and the idle wait bounded: a hang says what it was and fails in about 20 s, not after the guard's 300 s (the reviewer's trace
     * rq-2bb98b64865c; this class runs on its own and inside AccessibilityAuditM7bRealScreensTest). */
    @get:Rule val hangDump = HangDump(idleLimitMillis = 20_000)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = SIGNING_WAIT_MILLIS, condition: () -> Boolean) = compose.waitLogged(what, millis, condition = condition)

    private fun store(): SignatureStore = app().signatureStore

    private fun withSettings(block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(Intent(app(), MainActivity::class.java)).use {
            instrumentation.runOnMainSync { app().settings.open() }
            waitFor("S-06") { present(SettingsTags.SCREEN) }
            block()
        }
    }

    private val drawn = SignatureArt.Drawn(listOf(listOf(StrokePoint(10f, 300f), StrokePoint(300f, 100f), StrokePoint(600f, 300f))))

    private fun text(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()

    @Test fun theSignaturesRowSaysHowManyAreKeptAndOpensManage() {
        withSettings {
            compose.onNodeWithTag(SettingsTags.SIGNATURES).performScrollTo()
            compose.onNodeWithText("None saved", substring = true).assertExists()
            store().save(SignatureKind.Signature, drawn)
            store().save(SignatureKind.Signature, SignatureArt.Typed("Zabalj", TypeStyle.Caveat))
            store().save(SignatureKind.Initials, SignatureArt.Typed("ZZ", TypeStyle.Caveat))
            instrumentation.runOnMainSync { }
            kotlinx.coroutines.runBlocking { app().settings.refreshSignatures() }
            waitFor("the summary") { runCatching { compose.onNodeWithText("2 signatures, 1 initials", substring = true).assertExists() }.isSuccess }
            compose.onNodeWithTag(SettingsTags.SIGNATURES).performClick()
            waitFor("Manage") { present(ManageTags.PAGE) }
            compose.onNodeWithText("3 of 5 kept", substring = true).assertExists()
        }
    }

    @Test fun manageListsEachOneAndDeletingOneAsksFirstAndFreesARoom() {
        val ids = (1..2).map { (store().save(SignatureKind.Signature, SignatureArt.Typed("Zabalj $it", TypeStyle.Caveat)) as com.tworabbitssoftware.foldmark.core.model.SaveOutcome.Saved).signature.id }
        withSettings {
            instrumentation.runOnMainSync { app().settings.showSignatures(true) }
            waitFor("Manage") { present(ManageTags.PAGE) }
            waitFor("both rows") { ids.all { present(ManageTags.row(it)) } }
            compose.onNodeWithTag(ManageTags.delete(ids[0])).performClick()
            waitFor("the question") { present(ManageTags.DIALOG) }
            compose.onNodeWithTag(ManageTags.CANCEL).performClick()
            waitFor("the question to go") { !present(ManageTags.DIALOG) }
            assertEquals("Cancel deletes nothing", 2, store().list().size)
            compose.onNodeWithTag(ManageTags.delete(ids[0])).performClick()
            waitFor("the question") { present(ManageTags.DIALOG) }
            compose.onNodeWithTag(ManageTags.CONFIRM).performClick()
            waitFor("one deleted") { store().list().size == 1 && !present(ManageTags.row(ids[0])) }
            assertEquals(ids[1], store().list().single().id)
        }
    }

    @Test fun addIsUnavailableAtFiveWithTheReasonAndWorksBelowFiveFromSettings() {
        withSettings {
            instrumentation.runOnMainSync { app().settings.showSignatures(true) }
            waitFor("Manage") { present(ManageTags.PAGE) }
            waitFor("the empty list") { present(ManageTags.EMPTY) }
            compose.onNodeWithTag(ManageTags.ADD_INITIALS).performClick()
            waitFor("S-07 for initials") { present(SignTags.PAD) }
            compose.onNodeWithText("Your initials").assertExists()
            compose.onNodeWithTag(SignTags.TAB_TYPE).performClick()
            waitFor("the Type pane") { present(SignTags.NAME) }
            compose.onNodeWithTag(SignTags.NAME).performTextInput("ČĆ")
            waitFor("Done") { compose.onNodeWithTag(SignTags.DONE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null }
            assertFalse("no \"save for next time\" box in Settings: the point is to keep it", present(SignTags.SAVE_BOX))
            compose.onNodeWithTag(SignTags.DONE).performClick()
            waitFor("kept") { store().list().size == 1 }
            assertEquals(SignatureKind.Initials, store().list().single().kind)
            assertFalse("not signing: no D-16", present(SignTags.ABOUT) || app().home.prefs.drawnSignatureNoteSeen)
            repeat(4) { store().save(SignatureKind.Signature, drawn) }
            instrumentation.runOnMainSync { app().signing.refresh() }
            waitFor("Add to be unavailable") { compose.onNodeWithTag(ManageTags.ADD_SIGNATURE).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) != null }
            compose.onNodeWithText("You keep 5 already. Delete one to add another.").assertExists()
        }
    }

    @Test fun deleteSavedSignaturesAsksAndDeletesEveryOne() {
        repeat(3) { store().save(SignatureKind.Signature, drawn) }
        withSettings {
            compose.onNodeWithTag(SettingsTags.DELETE_SIGNATURES).performScrollTo()
            compose.onNodeWithTag(SettingsTags.DELETE_SIGNATURES).performClick()
            waitFor("the question") { present(SettingsTags.DELETE_SIGNATURES_DIALOG) }
            compose.onNodeWithTag(SettingsTags.DELETE_SIGNATURES_CANCEL).performClick()
            waitFor("the question to go") { !present(SettingsTags.DELETE_SIGNATURES_DIALOG) }
            assertEquals(3, store().list().size)
            compose.onNodeWithTag(SettingsTags.DELETE_SIGNATURES).performClick()
            waitFor("the question") { present(SettingsTags.DELETE_SIGNATURES_DIALOG) }
            compose.onNodeWithTag(SettingsTags.DELETE_SIGNATURES_CONFIRM).performClick()
            waitFor("all deleted") { store().list().isEmpty() }
            waitFor("the row to say so") { runCatching { compose.onNodeWithText("None saved", substring = true).assertExists() }.isSuccess }
        }
    }

    @Test fun resetAllSettingsKeepsTheSavedSignaturesButBringsD16Back() {
        store().save(SignatureKind.Signature, drawn)
        app().home.prefs.drawnSignatureNoteSeen = true
        withSettings {
            compose.onNodeWithTag(SettingsTags.RESET_ALL).performScrollTo()
            compose.onNodeWithTag(SettingsTags.RESET_ALL).performClick()
            waitFor("the question") { present(SettingsTags.RESET_DIALOG) }
            compose.onNodeWithTag(SettingsTags.RESET_CONFIRM).performClick()
            waitFor("the note to be unseen") { !app().home.prefs.drawnSignatureNoteSeen }
            assertEquals("saved signatures are not settings: Reset does not touch them", 1, store().list().size)
        }
    }

    @Test fun theAccessibilityChecksPassOnManageAndOnTheNewRows() {
        repeat(2) { store().save(SignatureKind.Signature, SignatureArt.Typed("Čačak Ćuprija", TypeStyle.DancingScript)) }
        store().save(SignatureKind.Signature, drawn)
        withSettings {
            if (android.os.Build.VERSION.SDK_INT >= ACCESSIBILITY_CHECKS_FROM_API) {
                compose.onNodeWithTag(SettingsTags.SIGNATURES).performScrollTo()
                compose.waitForIdle()
                compose.enableAccessibilityChecks()
                compose.onNodeWithTag(SettingsTags.SCREEN).tryPerformAccessibilityChecks()
            }
            instrumentation.runOnMainSync { app().settings.showSignatures(true) }
            waitFor("Manage") { present(ManageTags.PAGE) }
            Thread.sleep(500)
            saveScreenshot("s06-manage-saved-signatures")
            if (android.os.Build.VERSION.SDK_INT >= ACCESSIBILITY_CHECKS_FROM_API) compose.onNodeWithTag(ManageTags.PAGE).tryPerformAccessibilityChecks()
        }
    }
}
