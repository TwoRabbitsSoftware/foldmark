// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.PendingState
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.feature.recovery.HeldSaveStatusLine
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **The one-line hold of the save status line** (page-still, the reviewer's NIT-2; spec 04 "The save status line"): while a stroke is drawn the line neither comes in nor goes, and what it says may change in place **on
 * one line, cut with an ellipsis, at the height it had**; after the stroke it follows what is due. No device timing: the line is shown in a narrow box and its state is set by the test.
 */
@RunWith(AndroidJUnit4::class)
class HeldSaveStatusLineTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(120)

    private fun lines(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithTag(RecoveryTags.STATUS).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single()
    }

    /** The height of the whole line (its box, as the page area sees it). */
    private fun height() = compose.onRoot().fetchSemanticsNode().size.height

    @Test fun whileAStrokeIsDrawnALongerTextStaysOnOneLineAtTheHeightTheLineHadAndTheLineNeitherComesNorGoes() {
        val due = mutableStateOf<SaveStatus>(SaveStatus.Unsaved(1))
        val holding = mutableStateOf(false)
        compose.setContent {
            FoldmarkTheme { Box(Modifier.requiredWidth(360.dp)) { HeldSaveStatusLine(due.value, holding.value, hideWhenClean = true, canSave = true, onSave = {}, onResolve = {}) } }
        }
        compose.waitForIdle()
        val before = height()
        assertEquals("the short text is one line", 1, lines().lineCount)
        // a stroke begins; the text changes to one that needs two lines at this width
        compose.runOnIdle { holding.value = true }
        compose.waitForIdle()
        compose.runOnIdle { due.value = SaveStatus.MayBeIncomplete(PendingState.AfterS1) }
        compose.waitForIdle()
        assertEquals("the height is unchanged while the stroke is drawn", before, height())
        assertEquals("the longer text is on one line", 1, lines().lineCount)
        assertTrue("and cut with an ellipsis", lines().isLineEllipsized(0))
        // the line that is there does not go while the stroke is drawn
        compose.runOnIdle { due.value = SaveStatus.NoChanges }
        compose.waitForIdle()
        compose.onNodeWithTag(RecoveryTags.STATUS).assertExists()
        assertEquals("still at its height", before, height())
        // the stroke ends: the line follows what is due (no changes: it goes)
        compose.runOnIdle { holding.value = false }
        compose.waitForIdle()
        compose.onNodeWithTag(RecoveryTags.STATUS).assertDoesNotExist()
    }

    /**
     * **As the second line of annotate mode's top bar** (cycle 71): the line is the text alone, with no Save button, and it has the same height whatever the status says ("No changes", "1 change, not saved yet",
     * "Saving…"), so the pages never move when it changes. With the rail the tool and colour come first; a read-only file with no changes says its words.
     */
    @Test fun asTheSecondLineOfAnnotateModesTopBarItIsTheTextAloneWithNoSaveButtonAndTheSameHeightForEveryStatus() {
        val due = mutableStateOf<SaveStatus>(SaveStatus.NoChanges)
        val bar = com.tworabbitssoftware.foldmark.feature.recovery.AnnotateBarLine(tool = "Highlight · Yellow", readOnlyWords = "Read-only · Save becomes Save a copy")
        compose.setContent {
            FoldmarkTheme { Box(Modifier.requiredWidth(360.dp)) { HeldSaveStatusLine(due.value, holding = false, hideWhenClean = false, canSave = true, onSave = {}, onResolve = {}, bar = bar) } }
        }
        compose.waitForIdle()
        val noChanges = height()
        compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).assertDoesNotExist()
        val says = { compose.onNodeWithTag(RecoveryTags.STATUS).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text } }
        assertEquals("a read-only file with no changes says its words after the tool", "Highlight · Yellow · Read-only · Save becomes Save a copy", says())
        for (status in listOf(SaveStatus.Unsaved(1), SaveStatus.Saving(40), SaveStatus.MayBeIncomplete(PendingState.AfterS1))) {
            compose.runOnIdle { due.value = status }
            compose.waitForIdle()
            compose.onNodeWithTag(RecoveryTags.SAVE_BUTTON).assertDoesNotExist()
            compose.onNodeWithTag(RecoveryTags.PROGRESS).assertDoesNotExist()
            compose.onNodeWithTag(RecoveryTags.RESOLVE).assertDoesNotExist()
            assertEquals("the same height for $status", noChanges, height())
        }
        compose.runOnIdle { due.value = SaveStatus.Unsaved(2) }
        compose.waitForIdle()
        assertEquals("tool, colour, status", "Highlight · Yellow · 2 changes, not saved yet", says())
    }

    @Test fun afterTheStrokeALongerTextTakesItsOwnHeight() {
        val due = mutableStateOf<SaveStatus>(SaveStatus.Unsaved(1))
        val holding = mutableStateOf(true)
        compose.setContent {
            FoldmarkTheme { Box(Modifier.requiredWidth(360.dp)) { HeldSaveStatusLine(due.value, holding.value, hideWhenClean = true, canSave = true, onSave = {}, onResolve = {}) } }
        }
        compose.waitForIdle()
        compose.runOnIdle { due.value = SaveStatus.MayBeIncomplete(PendingState.AfterS1) }
        compose.runOnIdle { holding.value = false }
        compose.waitForIdle()
        assertTrue("two lines or more once the stroke is over (${lines().lineCount})", lines().lineCount >= 2)
    }
}
