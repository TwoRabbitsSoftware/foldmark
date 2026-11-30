// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.FieldOption
import com.tworabbitssoftware.foldmark.core.model.FieldWidget
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldId
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.PageRect
import com.tworabbitssoftware.foldmark.feature.forms.ChoiceModel
import com.tworabbitssoftware.foldmark.feature.forms.ChoiceSheet
import com.tworabbitssoftware.foldmark.feature.forms.FormBar
import com.tworabbitssoftware.foldmark.feature.forms.FormBarState
import com.tworabbitssoftware.foldmark.feature.forms.FormHint
import com.tworabbitssoftware.foldmark.feature.forms.FormTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** F-50 (WO-21): the form bar, the hint and the choice list (SH-10) as the person sees and touches them: the texts of the design, 48 dp and 52 dp targets, what each control does. Place names only. */
class FormsScreenTest {
    @get:Rule val compose = createComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    /** Fails the test if Compose state is written off the main thread (see OffMainWriteDetector). */
    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val options = listOf(FieldOption("RS", "Serbia"), FieldOption("DE", "Germany"), FieldOption("JP", "Japan"))
    private fun field(kind: FormFieldKind, value: String, multi: Boolean = false, editable: Boolean = false) =
        FormField(FormFieldId("country"), 0, kind, "Country", listOf(FieldWidget(PageRect(0f, 0f, 10f, 10f))), value, options = options, multiSelect = multi, editable = editable)

    // ---------------------------------------------------------------- the form bar

    @Test fun theBarShowsTheLabelAndThePositionAndItsButtonsAreBigEnough() {
        compose.setContent { FoldmarkTheme { FormBar(FormBarState("Full name", 2, 6), {}, {}, {}) } }
        compose.onNodeWithTag(FormTags.BAR).assertIsDisplayed()
        compose.onNodeWithText("Full name").assertIsDisplayed()
        compose.onNodeWithText("Field 2 of 6").assertIsDisplayed()
        for (tag in listOf(FormTags.PREVIOUS, FormTags.NEXT, FormTags.DONE)) {
            compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
        compose.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test fun previousNextAndDoneDoWhatTheySay() {
        val calls = ArrayList<String>()
        compose.setContent { FoldmarkTheme { FormBar(FormBarState("Full name", 2, 6), { calls += "previous" }, { calls += "next" }, { calls += "done" }) } }
        compose.onNodeWithTag(FormTags.PREVIOUS).performClick()
        compose.onNodeWithTag(FormTags.NEXT).performClick()
        compose.onNodeWithTag(FormTags.DONE).performClick()
        assertEquals(listOf("previous", "next", "done"), calls)
    }

    @Test fun theFirstPreviousAndTheLastNextAreOffAndDoNothing() {
        val calls = ArrayList<String>()
        var state by mutableStateOf(FormBarState("Full name", 1, 3))
        compose.setContent { FoldmarkTheme { FormBar(state, { calls += "previous" }, { calls += "next" }, { calls += "done" }) } }
        compose.onNodeWithTag(FormTags.PREVIOUS).assertIsNotEnabled().performClick()
        compose.onNodeWithTag(FormTags.NEXT).assertIsEnabled()
        compose.runOnUiThread { state = FormBarState("Town", 3, 3) }
        compose.waitForIdle()
        compose.onNodeWithTag(FormTags.NEXT).assertIsNotEnabled().performClick()
        compose.onNodeWithTag(FormTags.PREVIOUS).assertIsEnabled()
        compose.onNodeWithText("Field 3 of 3").assertIsDisplayed()
        assertEquals("a button that is off does nothing", emptyList<String>(), calls)
    }

    // ---------------------------------------------------------------- the hint

    @Test fun theHintSaysHowManyAreFilledAndTheSwitchChangesItsWords() {
        var shown by mutableStateOf(false)
        var taps = 0
        compose.setContent { FoldmarkTheme { FormHint(2, 6, shown, { taps++; shown = !shown }, {}) } }
        compose.onNodeWithText("This document has a form · 2 of 6 filled").assertIsDisplayed()
        compose.onNodeWithText("Show fields").assertIsDisplayed()
        compose.onNodeWithTag(FormTags.HINT_TOGGLE).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Hide fields").assertIsDisplayed()
        assertEquals(1, taps)
    }


    @Test fun theHintHasFillInOfAtLeast48dpAndAskingForTheFirstFieldIsItsOnlyJob() {
        var asked = 0
        compose.setContent { FoldmarkTheme { FormHint(2, 6, false, {}, { asked++ }) } }
        compose.onNodeWithText("Fill in").assertIsDisplayed()
        compose.onNodeWithTag(FormTags.HINT_FILL_IN).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, asked)
        compose.onNodeWithText("Show fields").assertIsDisplayed()
    }

    // ---------------------------------------------------------------- the choice list

    @Test fun theChoiceListShowsTheLabelThePositionAndOneRowForEachOption() {
        compose.setContent { FoldmarkTheme { ChoiceSheet(field(FormFieldKind.DropDown, "DE"), 3, 6, {}, {}, {}, {}) } }
        compose.onNodeWithText("Country").assertIsDisplayed()
        compose.onNodeWithText("Field 3 of 6 · choose one").assertIsDisplayed()
        for (o in options) compose.onNodeWithTag(FormTags.row(o.value)).assertIsDisplayed().assertHeightIsAtLeast(52.dp)
        compose.onNodeWithTag(FormTags.row("DE")).assertIsSelected()
        compose.onNodeWithTag(FormTags.row("RS")).assertIsNotSelected()
        compose.onNodeWithTag(FormTags.SHEET_CLOSE).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag(FormTags.SHEET_DONE).assertHeightIsAtLeast(48.dp)
    }

    @Test fun aTapOnARowOfAChoiceOfOneGivesThatValueAndFinishes() {
        val calls = ArrayList<String>()
        compose.setContent { FoldmarkTheme { ChoiceSheet(field(FormFieldKind.DropDown, "DE"), 1, 1, { calls += "chosen=$it" }, {}, { calls += "close" }, { calls += "done" }) } }
        compose.onNodeWithTag(FormTags.row("JP")).performClick()
        assertEquals(listOf("chosen=JP", "done"), calls)
    }

    @Test fun aListOfSeveralSaysChooseAnyAndATapSwitchesARowWithoutFinishing() {
        val calls = ArrayList<String>()
        var f by mutableStateOf(field(FormFieldKind.List, "JP", multi = true))
        compose.setContent { FoldmarkTheme { ChoiceSheet(f, 2, 4, { calls += "chosen=$it"; f = f.copy(value = it) }, {}, {}, { calls += "done" }) } }
        compose.onNodeWithText("Field 2 of 4 · choose any").assertIsDisplayed()
        compose.onNodeWithTag(FormTags.row("RS")).performClick()
        compose.onNodeWithTag(FormTags.row("JP")).performClick()
        compose.waitForIdle()
        assertEquals(listOf("chosen=RS\u001FJP", "chosen=RS"), calls)
        compose.onNodeWithTag(FormTags.row("RS")).assertIsSelected()
        compose.onNodeWithTag(FormTags.row("JP")).assertIsNotSelected()
        compose.onNodeWithTag(FormTags.SHEET_DONE).performClick()
        assertEquals("chosen=RS", calls[1])
        assertEquals("done", calls.last())
    }

    @Test fun closeAndDoneAreTheirOwnControls() {
        val calls = ArrayList<String>()
        compose.setContent { FoldmarkTheme { ChoiceSheet(field(FormFieldKind.DropDown, "DE"), 1, 1, {}, {}, { calls += "close" }, { calls += "done" }) } }
        compose.onNodeWithTag(FormTags.SHEET_CLOSE).performClick()
        compose.onNodeWithTag(FormTags.SHEET_DONE).performClick()
        assertEquals(listOf("close", "done"), calls)
    }

    @Test fun onlyAnEditableDropDownOffersToTypeYourOwnAndTakesTheTypedText() {
        val calls = ArrayList<String>()
        var f by mutableStateOf(field(FormFieldKind.DropDown, "DE"))
        compose.setContent { FoldmarkTheme { ChoiceSheet(f, 1, 1, {}, { calls += "typed=$it" }, {}, {}) } }
        compose.onNodeWithTag(FormTags.SHEET_OWN).assertDoesNotExist()
        compose.runOnUiThread { f = field(FormFieldKind.DropDown, "DE", editable = true) }
        compose.waitForIdle()
        compose.onNodeWithText("Or type your own").assertIsDisplayed().assertHeightIsAtLeast(52.dp).performClick()
        compose.onNodeWithTag(FormTags.SHEET_OWN_INPUT).performTextInput("Čačak Šabac")
        compose.onNodeWithTag(FormTags.SHEET_OWN_INPUT).performImeAction()
        assertEquals(listOf("typed=Čačak Šabac"), calls)
    }

    @Test fun theChoiceModelAndTheSheetAgreeOnWhatTakesSeveral() {
        assertEquals(true, ChoiceModel.takesSeveral(field(FormFieldKind.List, "", multi = true)))
        assertEquals(false, ChoiceModel.takesSeveral(field(FormFieldKind.List, "")))
    }
}
