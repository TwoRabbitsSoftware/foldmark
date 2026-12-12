// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags

/**
 * The Annotate row of the Document menu, the way into annotate mode (the operator's change of 2026-12-09: it was a button in the top bar). It is `MenuTags.row(DocumentMenuRowId.Annotate)`, written out here so that
 * a test of the old screen can still be built (`AnnotateToolBarTest` checks the two are the same).
 */
internal const val ANNOTATE_ROW = "menu-row-Annotate"

/** The reading screen's top bar is up: it has the Document menu button (annotate mode's bar has none). */
internal fun ComposeTestRule.readingBarShown() = present(MenuTags.BUTTON)

/** Opens the Document menu (⋮), with a real touch when [real], and waits until it is on the screen. */
internal fun ComposeTestRule.openTheDocumentMenu(real: Boolean = false) {
    waitFor("the Document menu button") { present(MenuTags.BUTTON) }
    if (!present(MenuTags.MENU)) {
        val button = onNodeWithTag(MenuTags.BUTTON)
        if (real) RealTouch.tap(button.fetchSemanticsNode()) else button.performClick()
    }
    waitFor("the Document menu", 10_000) { present(MenuTags.MENU) }
    waitForIdle()
    if (real) Thread.sleep(600) // the menu grows from its corner: a real touch aims at where a row is when it has stopped
}

/** The Annotate row is there, can be used, and says plainly "Annotate" (the engine has said what the author allows). */
internal fun ComposeTestRule.annotateRowUsable(): Boolean {
    val node = onAllNodes(androidx.compose.ui.test.hasTestTag(ANNOTATE_ROW)).fetchSemanticsNodes().firstOrNull() ?: return false
    return !node.config.contains(SemanticsProperties.Disabled) && node.config.contains(SemanticsProperties.ContentDescription) && node.config[SemanticsProperties.ContentDescription].joinToString() == "Annotate"
}

/** Enters annotate mode the way a person does: ⋮, then Annotate once it is usable. The menu closes by itself. */
internal fun ComposeTestRule.enterAnnotateModeThroughTheMenu(real: Boolean = false) {
    openTheDocumentMenu(real)
    waitFor("the Annotate row, usable (the engine has said what the author allows)") { annotateRowUsable() }
    val row = onNodeWithTag(ANNOTATE_ROW)
    if (real) RealTouch.tap(row.fetchSemanticsNode()) else row.performClick()
}
