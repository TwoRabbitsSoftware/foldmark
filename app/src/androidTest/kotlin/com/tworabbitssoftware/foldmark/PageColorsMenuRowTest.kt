// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import com.tworabbitssoftware.foldmark.core.model.PageColors
import com.tworabbitssoftware.foldmark.feature.viewer.DocumentMenuButton
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.PageColorsSetting
import com.tworabbitssoftware.foldmark.feature.viewer.ZoomState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * F-20, SH-04's **Page colours** row in the Document menu (300 dp wide on every phone): its three choices keep every label on one line. At 200 % text "Normal" broke inside the word ("Norm" / "al") in a third
 * of the row (found on pdf-phone-360 while night reading was brought into vc1, tk-f0b950741934): the choices then stand one under the other, full width, each at least 48 dp high, as Go to page's jump buttons do.
 *
 * The menu is a popup, which takes its text size from the phone, not from a density the test provides, so the phone's own font size is set (an emulator only; put back in a `finally`) before the Activity
 * starts.
 */
class PageColorsMenuRowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(180)

    private val env = SystemBarsEnvironment()

    private val labels = mapOf(PageColors.Normal to "Normal", PageColors.Dim to "Dim", PageColors.Night to "Night")

    /** Opens the menu in a new Activity at the phone font size [fontScale] and runs [check] while it is shown. */
    private fun shown(fontScale: Float, check: () -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's font size")
        val old = env.shell("settings get system font_scale").trim()
        try {
            env.shell("settings put system font_scale $fontScale")
            Thread.sleep(1_500)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        FoldmarkTheme {
                            DocumentMenuButton(
                                expanded = true, onExpandedChange = {}, rows = emptyList(), zoom = ZoomState(),
                                pageColors = PageColorsSetting(PageColors.Night, picturesAsDim = false) {},
                            )
                        }
                    }
                }
                compose.waitUntil(10_000) { compose.onAllNodes(androidx.compose.ui.test.hasTestTag(MenuTags.MENU)).fetchSemanticsNodes().isNotEmpty() }
                compose.waitForIdle()
                check()
            }
        } finally {
            if (old == "null" || old.isEmpty()) env.shell("settings delete system font_scale") else env.shell("settings put system font_scale $old")
            Thread.sleep(1_000)
        }
    }

    /** The line count of each choice's label (the label's own Text, in the unmerged tree). */
    private fun lines(): Map<PageColors, Int> = labels.mapValues { (_, label) ->
        val node = compose.onAllNodes(hasText(label, substring = false), useUnmergedTree = true).fetchSemanticsNodes().single()
        val layouts = ArrayList<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        layouts.single().lineCount
    }

    private fun boxes() = PageColors.entries.associateWith { compose.onNodeWithTag(MenuTags.pageColors(it)).fetchSemanticsNode() }

    @Test fun atNormalTextSizeTheThreeChoicesStandSideBySideOnOneLineEach() = shown(1f) {
        assertEquals("one line each", labels.keys.associateWith { 1 }, lines())
        val tops = boxes().values.map { it.positionInRoot.y }.toSet()
        assertEquals("side by side: the same top for all three ($tops)", 1, tops.size)
    }

    /** The review's MINOR-1 (rq-6aa8a8915eff): at 130 % text the three still stand side by side ("Normal" is 69 dp there, and a third gives its label 76 dp). */
    @Test fun atOneHundredAndThirtyPercentTextTheThreeChoicesStillStandSideBySideOnOneLineEach() = shown(1.3f) {
        assertEquals("one line each", labels.keys.associateWith { 1 }, lines())
        val tops = boxes().values.map { it.positionInRoot.y }.toSet()
        assertEquals("side by side: the same top for all three ($tops)", 1, tops.size)
    }

    @Test fun atTwoHundredPercentTextEveryLabelIsOneLineAndEveryChoiceIsAtLeast48DpHighInsideTheMenu() = shown(2f) {
        val fontScale = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.fontScale
        assertTrue("the phone's font size is 200 % ($fontScale)", fontScale >= 1.99f)
        assertEquals("one line each, no word broken", labels.keys.associateWith { 1 }, lines())
        val density = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val menu = compose.onNodeWithTag(MenuTags.MENU).fetchSemanticsNode()
        for ((choice, node) in boxes()) {
            assertTrue("$choice is at least 48 dp high (${node.size.height / density} dp)", node.size.height / density >= 47.5f)
            val left = node.positionInRoot.x
            val right = left + node.size.width
            assertTrue("$choice lies inside the menu ($left..$right, the menu ${menu.positionInRoot.x}..${menu.positionInRoot.x + menu.size.width})", left >= menu.positionInRoot.x - 1 && right <= menu.positionInRoot.x + menu.size.width + 1)
        }
    }
}
