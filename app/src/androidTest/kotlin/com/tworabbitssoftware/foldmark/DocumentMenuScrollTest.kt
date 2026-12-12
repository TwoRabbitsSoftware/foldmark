// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.feature.viewer.DocumentMenuButton
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.ZoomState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The Document menu **opens at its first row** (Annotate), and a menu that was scrolled down **does not jump to its top while it closes** (the review's NIT-1 of rq-faebe3dd1489). The menu is made taller than any
 * window by a long reason on one of its rows, so that it scrolls on every phone, with nothing of the phone changed.
 */
class DocumentMenuScrollTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(120)

    private var expanded by mutableStateOf(true)

    private val rows = DocumentMenuRowId.entries.filter { it != DocumentMenuRowId.Zoom }.map { id ->
        val tall = id == DocumentMenuRowId.Settings
        DocumentMenuRow(id, id.name, id.name, enabled = !tall, disabledReason = if (tall) "Čačak Šabac Žabalj ".repeat(150) else null) {}
    }

    private fun opened(check: () -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    FoldmarkTheme { DocumentMenuButton(expanded = expanded, onExpandedChange = { expanded = it }, rows = rows, zoom = ZoomState()) }
                }
            }
            compose.waitUntil(10_000) { menuShown() }
            compose.waitForIdle()
            check()
        }
    }

    private fun menuShown() = compose.onAllNodes(hasTestTag(MenuTags.MENU)).fetchSemanticsNodes().isNotEmpty()

    private fun topOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    /** The first row stands inside the menu, not scrolled out above it. */
    private fun atTheFirstRow() = topOf(MenuTags.row(DocumentMenuRowId.Annotate)) >= topOf(MenuTags.MENU) - 1f

    private fun scrollToTheLastRow() {
        compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.DiscardChanges)).performScrollTo()
        compose.waitForIdle()
        assertTrue("the menu scrolled: Annotate is above it", !atTheFirstRow())
    }

    @Test fun aMenuThatWasScrolledAndClosedOpensAgainAtAnnotateFromItsFirstFrame() = opened {
        assertTrue("it opens at its first row", atTheFirstRow())
        scrollToTheLastRow()
        compose.runOnUiThread { expanded = false }
        compose.waitUntil(10_000) { !menuShown() }
        // frame by frame, so that the first frame in which the menu is there is the one looked at
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { expanded = true }
        var frames = 0
        while (!menuShown() && frames++ < 30) compose.mainClock.advanceTimeByFrame()
        assertTrue("the menu is there again", menuShown())
        assertTrue("and at Annotate already", atTheFirstRow())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue("and it stays there", atTheFirstRow())
    }

    @Test fun aScrolledMenuStaysWhereItIsWhileItCloses() = opened {
        scrollToTheLastRow()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { expanded = false }
        repeat(2) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("the menu is still closing", menuShown())
        assertTrue("and has not jumped to its top", !atTheFirstRow())
        compose.mainClock.autoAdvance = true
        compose.waitUntil(10_000) { !menuShown() }
    }
}
