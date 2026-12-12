// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The viewer's top bar at a large text size (tk-e45fe52fbcbd; 08, "Text size": at 200 % "the file name gets its own row", Q-15). At 200 % on a 360 dp phone the actions took the whole row and the document's
 * name was left with ".." (found while night reading was brought into vc1, tk-f0b950741934). From 130 % text the name is on a row of its own under Back and the actions, with the full width, one line, and no
 * cut; at normal size it stays beside Back as before. Annotate mode's bar, whose title is "Annotate", is the same bar.
 *
 * The phone's own font size is set (an emulator only; put back in a `finally`).
 */
@RunWith(AndroidJUnit4::class)
class TopBarLargeTextInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val env = SystemBarsEnvironment()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    /** Where the bar's Back button, name and the bar itself are (screen pixels), and what the name's text layout says. */
    private class Bar(val backTop: Int, val backBottom: Int, val nameTop: Int, val nameBottom: Int, val nameWidth: Int, val barWidth: Int, val nameLines: Int, val nameCut: Boolean, val nameText: String) {
        override fun toString() = "Back $backTop..$backBottom; the name \"$nameText\" $nameTop..$nameBottom, ${nameWidth}px of ${barWidth}px, $nameLines line(s), cut: $nameCut"
    }

    private fun readBar(): Bar {
        val back = compose.onNodeWithTag(NavigationTags.TOP_BAR_BACK).fetchSemanticsNode()
        val name = compose.onNodeWithTag(NavigationTags.TOP_BAR_NAME).fetchSemanticsNode()
        val bar = compose.onNodeWithTag(NavigationTags.TOP_BAR).fetchSemanticsNode()
        val layouts = ArrayList<TextLayoutResult>()
        name.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val layout = layouts.single()
        val backTop = back.positionOnScreen.y.toInt()
        val nameTop = name.positionOnScreen.y.toInt()
        return Bar(backTop, backTop + back.size.height, nameTop, nameTop + name.size.height, name.size.width, bar.size.width, layout.lineCount, layout.isLineEllipsized(0), layout.layoutInput.text.text)
    }

    /** Opens a two-page document called "Čačak.pdf" at the phone font size [fontScale] and runs [check] on the open reading screen. */
    private fun shown(fontScale: Float, check: (ActivityScenario<MainActivity>) -> Unit) {
        DeviceKind.assumeEmulator("changes the phone's font size")
        resetApp(compose)
        env.begin()
        val old = env.shell("settings get system font_scale").trim()
        try {
            env.shell("settings put system font_scale $fontScale")
            Thread.sleep(1_500)
            val provider = DeviceProvider(context, "normal", TestPdf.build(pages = 2), displayName = "Čačak.pdf")
            val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                waitFor("the first page") { present(ViewerTags.page(0)) }
                val session = app().sessions.peek(MAIN_WINDOW)!!
                waitFor("the document to be open") { session.state.value is SessionState.Open }
                waitFor("the top bar") { present(NavigationTags.TOP_BAR_NAME) }
                compose.waitForIdle()
                Thread.sleep(800)
                saveScreenshot("topbar-x$fontScale")
                check(scenario)
            }
        } finally {
            try {
                if (old == "null" || old.isEmpty()) env.shell("settings delete system font_scale") else env.shell("settings put system font_scale $old")
                Thread.sleep(1_000)
            } finally {
                try { env.end() } finally { resetApp(compose) }
            }
        }
    }

    private fun saveScreenshot(name: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = java.io.File(context.getExternalFilesDir("evidence"), "top-bar-large-text").also { it.mkdirs() }
        java.io.FileOutputStream(java.io.File(dir, "$name.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The review's MINOR-1 (rq-b10004fcaf39): the name has a negative traversal index on the node TalkBack orders, its own or that of its traversal group below the bar. An index on a plain Row is ignored by
     * Compose (the Row is left out of the order and its children keep their own), so a negative index must sit on the name itself or on a traversal group around it.
     */
    private fun assertTheNameIsOrderedBeforeTheActions() {
        val bar = compose.onNodeWithTag(NavigationTags.TOP_BAR, useUnmergedTree = true).fetchSemanticsNode()
        var node: SemanticsNode? = compose.onNodeWithTag(NavigationTags.TOP_BAR_NAME, useUnmergedTree = true).fetchSemanticsNode()
        fun index(n: SemanticsNode): Float? = if (SemanticsProperties.TraversalIndex in n.config) n.config[SemanticsProperties.TraversalIndex] else null
        var found = index(node!!)
        while (found == null) {
            node = node!!.parent
            if (node == null || node.id == bar.id) break
            if (SemanticsProperties.IsTraversalGroup in node.config && node.config[SemanticsProperties.IsTraversalGroup]) {
                found = index(node)
                break
            }
        }
        assertTrue("the name, or its traversal group below the bar, has a negative traversal index (found $found)", found != null && found < 0f)
    }

    /**
     * What TalkBack gets: from Back, the platform's reading order comes to the name before any of the actions on Back's row (ReadingOrder.kt).
     */
    private fun assertTalkBackReadsTheNameAfterBackAndBeforeTheActions(scenario: ActivityScenario<MainActivity>, name: String) {
        waitFor("the platform's accessibility") { platformAccessibilityOn() }
        scenario.onActivity { readingOrderAsWithAScreenReaderOn(it) }
        val backLabel = context.getString(com.tworabbitssoftware.foldmark.feature.viewer.R.string.topbar_back)
        var chain: List<Pair<String, android.graphics.Rect>> = emptyList()
        waitFor("the reading order from Back to the name") {
            chain = platformReadingOrderFrom { it.contentDescription?.toString() == backLabel }
            chain.any { it.first == "text=$name" } && chain.size > 3
        }
        val back = chain.first().second
        val nameAt = chain.indexOfFirst { it.first == "text=$name" }
        // the actions: what the chain reads on Back's own row, to the right of Back
        val actions = chain.indices.filter { i -> val r = chain[i].second; r.left >= back.right && r.centerY() > back.top && r.centerY() < back.bottom }
        assertTrue("there are actions on Back's row in the reading order: $chain", actions.isNotEmpty())
        assertTrue("TalkBack reads Back, then the name (number $nameAt), then the actions (numbers $actions): $chain", nameAt >= 1 && actions.all { it > nameAt })
    }

    @Test fun atNormalTextSizeTheNameStaysBesideBack() = shown(1f) {
        val b = readBar()
        assertTrue("the name is on Back's row: $b", b.nameTop < b.backBottom && b.nameBottom > b.backTop)
        assertEquals("one line: $b", 1, b.nameLines)
    }

    @Test fun atTwoHundredPercentTextTheNameHasARowOfItsOwnWithTheFullWidthAndIsNotCut() = shown(2f) { scenario ->
        val b = readBar()
        assertTrue("the name is on a row under Back and the actions (its top ${b.nameTop}, Back's bottom ${b.backBottom}): $b", b.nameTop >= b.backBottom - 2)
        assertEquals("one line: $b", 1, b.nameLines)
        assertFalse("the name \"Čačak.pdf\" is not cut to dots: $b", b.nameCut)
        assertEquals("the whole name", "Čačak.pdf", b.nameText)
        assertTheNameIsOrderedBeforeTheActions()
        assertTalkBackReadsTheNameAfterBackAndBeforeTheActions(scenario, "Čačak.pdf")
    }

    @Test fun atTwoHundredPercentTextAnnotateModesTitleHasItsOwnRowToo() = shown(2f) { scenario ->
        compose.enterAnnotateModeThroughTheMenu()
        waitFor("annotate mode (its title in the bar)") { runCatching { readBar().nameText == "Annotate" }.getOrDefault(false) }
        Thread.sleep(800)
        saveScreenshot("topbar-annotate-x2.0")
        val b = readBar()
        assertTrue("the title is on a row under Back and the actions: $b", b.nameTop >= b.backBottom - 2)
        assertFalse("the title \"Annotate\" is not cut to dots: $b", b.nameCut)
        assertEquals("one line: $b", 1, b.nameLines)
        assertTheNameIsOrderedBeforeTheActions()
        assertTalkBackReadsTheNameAfterBackAndBeforeTheActions(scenario, "Annotate")
    }
}
