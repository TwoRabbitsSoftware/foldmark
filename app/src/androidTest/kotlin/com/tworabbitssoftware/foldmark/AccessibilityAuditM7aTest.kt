// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.LinkTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestLink
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestOutline
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * **WO-24 (M7a, F-86): the accessibility audit of `feature/viewer` and `feature/annotate`, on the REAL screens** (the activity, a real document, the real controllers), in four looks: **light, dark, light at
 * 200% text and dark at 200% text** (08 "Text size", "Contrast"), through the phone's own settings, as [AccessibilityAuditM7bRealScreensTest] does. The pattern is WO-25's: every sub-check of every screen
 * writes one `FOLDMARK-A11Y` line (`adb logcat -s FOLDMARK-A11Y`), **all gaps of all screens of a look are collected and reported together**, and the phone's settings are put back at the end.
 *
 * Per screen (each screen is shown in its own Activity; the sub-checks run on what is on the screen):
 *  1. **ATF**: the Accessibility Test Framework checks on every window (a sheet or a menu is a window of its own);
 *  2. **names and states**: every control that can be clicked has a spoken name, and a control with a chosen/unchosen state (a tool, a colour) says it with a role or a state text;
 *  3. **48 dp**: every enabled control's touch area is at least 48 x 48 dp;
 *  4. **keyboard and Switch Access** (light, 100% only): from the first Tab on, the focus reaches every control that can be clicked;
 *  5. **greyscale** (annotate mode): the chosen tool differs from the others by LUMINANCE, 3:1 or more, in a picture of the screen, so "chosen" is not told by colour alone.
 * And **Flow 2 as a TalkBack user does it** ([flowTwoWithTheActionsTalkBackUses]): scroll, zoom, Go to page, Contents, "Back to page N" and system Back, all through the accessibility actions and the
 * spoken names, never a touch. Remove animations is in [theScreensWorkWithRemoveAnimationsOn].
 *
 * Android 14 and later only (the library's own limit): run it on `pdf-phone` or `pdf-fold`.
 */
@SdkSuppress(minSdkVersion = ACCESSIBILITY_CHECKS_FROM_API)
class AccessibilityAuditM7aTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** Eight screens a look, each in an Activity of its own: a quarter of an hour is far more than needed, and a hang ends with the stack. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(900)

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.uiAutomation
    private val context = instrumentation.targetContext
    private val density get() = context.resources.displayMetrics.density

    private var look = "light"
    private val gaps = ArrayList<String>()

    // ---------------------------------------------------------------- the phone's look (as the real-screens audit of WO-25 does)

    private fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8).trim() }
    }

    private fun withLook(name: String, dark: Boolean, fontScale: Float, body: () -> Unit) {
        look = name
        gaps.clear()
        DeviceKind.assumeEmulator("changes the phone's font size, night mode and animation settings (put back only in a finally, which a cut-off run never reaches)")
        val oldScale = shell("settings get system font_scale")
        val oldNight = Regex("(yes|no|auto)").find(shell("cmd uimode night"))?.value ?: "no"
        Log.i(TAG, "the phone's look before: font_scale=$oldScale night=$oldNight")
        try {
            shell("settings put system font_scale $fontScale")
            shell("cmd uimode night ${if (dark) "yes" else "no"}")
            Thread.sleep(2_000)
            body()
        } finally {
            if (oldScale == "null" || oldScale.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $oldScale")
            shell("cmd uimode night $oldNight")
            shell("sync")
            Thread.sleep(2_000)
            Log.i(TAG, "the phone's look after: font_scale=${shell("settings get system font_scale")} night=${shell("cmd uimode night")}")
        }
        gaps.forEach { Log.w(TAG, it) }
        assertTrue("accessibility gaps in the $name look (${gaps.size}):\n" + gaps.joinToString("\n"), gaps.isEmpty())
    }

    private fun gap(screen: String, check: String, text: String) {
        gaps += "$look $screen [$check]: $text"
        Log.w(TAG, "$look $screen: $check: GAP $text")
    }

    private fun ok(screen: String, check: String, detail: String = "no gaps") = Log.i(TAG, "$look $screen: $check: $detail")

    // ---------------------------------------------------------------- the documents

    // short, so that at 200% text no row of the list runs off the screen: the screen's edge cuts a row, and ATF reports the cut row as a small target (the lesson of the M7b audit)
    private val outline = listOf(
        TestOutline("Part A", 0, listOf(TestOutline("Chapter 1", 2))),
        TestOutline("Part B", 20),
    )

    /** Sixty pages with a three-level outline (reading, Contents, Go to page, the jump-back control). */
    private fun longDocument() = TestPdf.build(pages = 60, outline = outline)

    /** Two lines of text on a few pages (search, selection, annotate mode). */
    private fun textDocument() = SearchSelectSupport.small(3, secondLine = { "Sabac Zabalj Zrenjanin" }, height = 400) { "Cacak Cuprija Djurdjevdan" }

    // ---------------------------------------------------------------- the sub-checks

    private fun clickables(): List<SemanticsNode> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes()
        .filter { SemanticsProperties.Disabled !in it.config && !isTheScrim(it) }

    /** Material's scrim behind a sheet (a tap beside it): TalkBack reaches it by its name; the keyboard has the sheet's own Close and the Back key for the same thing. */
    private fun isTheScrim(node: SemanticsNode): Boolean {
        val name = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: ""
        return name.equals("Close sheet", ignoreCase = true) || name.equals("Dismiss", ignoreCase = true)
    }

    private fun nameOf(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.TestTag)
        ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text.take(24) }
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
        ?: "?"

    private fun spokenName(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "").ifBlank { node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: "" }

    /** 1. The Accessibility Test Framework checks, on every window (a sheet, a menu and a dialog are windows of their own). */
    private fun atf(screen: String) {
        compose.enableAccessibilityChecks()
        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
        var failed = 0
        for (i in 0 until roots) {
            try {
                compose.onAllNodes(isRoot())[i].tryPerformAccessibilityChecks()
            } catch (e: Throwable) {
                failed++
                gap(screen, "ATF", "window ${i + 1} of $roots: ${e.message?.lineSequence()?.take(14)?.joinToString(" | ")} -- at those bounds: ${whatIsAt(e.message ?: "")}")
            }
        }
        if (failed == 0) ok(screen, "ATF", "no gaps in $roots window(s)")
    }

    /** The controls of the screen under the bounds an ATF result names ("bounds: [l,t][r,b]"), by tag or name, so that a gap says what it is. */
    private fun whatIsAt(message: String): String {
        val found = Regex("bounds: \\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]").findAll(message).toList()
        if (found.isEmpty()) return "(no bounds)"
        val nodes = compose.onAllNodes(SemanticsMatcher("any node") { true }, useUnmergedTree = true).fetchSemanticsNodes()
        return found.joinToString("; ") { m ->
            val (l, t, r, b) = m.destructured.toList().map { it.toInt() }.let { listOf(it[0], it[1], it[2], it[3]) }
            nodes.filter { n -> val box = n.boundsInWindow; kotlin.math.abs(box.left - l) < 3 && kotlin.math.abs(box.top - t) < 3 && kotlin.math.abs(box.right - r) < 3 && kotlin.math.abs(box.bottom - b) < 3 }
                .joinToString { n -> nameOf(n) + (if (SemanticsActions.OnClick in n.config) " (clickable)" else "") }.ifBlank { "nothing exactly there" } +
                // and everything that overlaps them (WO-24 fix round 2: the strip under the gesture bar named no control): its name, tag, kind of action and window box
                " || overlapping: " + nodes.filter { n -> val box = n.boundsInWindow; box.left < r && box.right > l && box.top < b && box.bottom > t }.take(14).joinToString(" ; ") { n ->
                    val acts = listOfNotNull(
                        "click".takeIf { SemanticsActions.OnClick in n.config }, "scroll".takeIf { SemanticsActions.ScrollBy in n.config },
                        "dismiss".takeIf { SemanticsActions.Dismiss in n.config }, "role=${n.config.getOrNull(SemanticsProperties.Role)}".takeIf { SemanticsProperties.Role in n.config },
                    ).joinToString("+")
                    "${nameOf(n)} [${n.config.getOrNull(SemanticsProperties.TestTag) ?: "-"}] $acts ${n.boundsInWindow}"
                } + " || the sheets: " + listOf(NavigationTags.GO_SHEET, ContentsTags.SHEET, ToolOptionsTags.SHEET).joinToString(" ; ") { tag ->
                    "$tag " + (nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }?.boundsInWindow?.toString() ?: "not there")
                }
        }
    }

    /** 2. Spoken names and states. */
    private fun namesAndStates(screen: String) {
        var missing = 0
        val all = clickables()
        for (node in all) {
            if (spokenName(node).isBlank()) {
                missing++
                gap(screen, "names", "a control that can be clicked has no spoken name: ${nameOf(node)} at ${node.boundsInWindow}")
            }
        }
        // a control that is chosen or not (a tool, a colour, a switch) says which, with a role (radio button, switch) or a state text, never by looks alone
        val stateful = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected).or(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))).fetchSemanticsNodes()
        var unstated = 0
        for (node in stateful) {
            val hasRole = node.config.getOrNull(SemanticsProperties.Role) != null
            val hasText = node.config.getOrNull(SemanticsProperties.StateDescription) != null
            if (!hasRole && !hasText) {
                unstated++
                gap(screen, "states", "${nameOf(node)} is chosen or not, with no role and no state text")
            }
        }
        if (missing == 0 && unstated == 0) ok(screen, "names and states", "${all.size} controls named, ${stateful.size} with a state")
    }

    /** 3. 48 dp. */
    private fun targets(screen: String) {
        val minimum = 48f * density - 1f
        var small = 0
        for (node in clickables()) {
            val box = node.touchBoundsInRoot
            if (minOf(box.width, box.height) < minimum) {
                small++
                gap(screen, "48 dp", "${nameOf(node)} is ${"%.0f".format(box.width / density)} x ${"%.0f".format(box.height / density)} dp")
            }
        }
        if (small == 0) ok(screen, "48 dp", "every control has 48 x 48 dp or more")
    }

    /** 4. The keyboard (and Switch Access, which uses the same focus): Tab reaches every control that can be clicked. */
    private fun keyboard(screen: String, modal: Boolean = false) {
        val clickable = LinkedHashSet<String>()
        val focused = LinkedHashSet<String>()
        fun keys(nodes: List<SemanticsNode>) = nodes.map { "${nameOf(it)}@${it.boundsInWindow}" }
        clickable += keys(clickables())
        repeat(clickable.size * 2 + 8) {
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB))
            instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_TAB))
            compose.waitForIdle()
            clickable += keys(clickables())
            focused += keys(compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes())
        }
        val tags = { set: Set<String> -> set.map { it.substringBefore('@') }.toSet() }
        if (modal) {
            // a menu or a sheet is modal: the focus stays inside it and the controls behind it are not reached (right); what must be true is that the keyboard reaches its own controls and a way out
            if (focused.isEmpty()) gap(screen, "keyboard", "Tab reached no control of the modal") else ok(screen, "keyboard", "modal: ${tags(focused).size} controls reached by Tab (${tags(focused).joinToString()})")
            return
        }
        val missed = tags(clickable) - tags(focused)
        if (missed.isEmpty()) ok(screen, "keyboard", "${tags(focused).size} of ${tags(clickable).size} clickable controls reached by Tab")
        else gap(screen, "keyboard", "Tab never reached ${missed.joinToString()} (reached: ${tags(focused).joinToString()})")
    }

    private fun luminance(pixel: Int): Double {
        fun lin(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * lin(Color.red(pixel)) + 0.7152 * lin(Color.green(pixel)) + 0.0722 * lin(Color.blue(pixel))
    }

    /** 5. Greyscale: the chosen tool differs from an unchosen one by luminance alone (WCAG non-text contrast, 3:1), in a picture of the screen. */
    private fun greyscale(screen: String, chosenTag: String, otherTag: String) {
        val shot: Bitmap = automation.takeScreenshot() ?: run {
            gap(screen, "greyscale", "no picture of the screen")
            return
        }
        fun sample(tag: String): Double {
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            val x = (node.positionOnScreen.x + 6f).toInt().coerceIn(0, shot.width - 1)
            val y = (node.positionOnScreen.y + node.size.height / 2f).toInt().coerceIn(0, shot.height - 1)
            return luminance(shot.getPixel(x, y))
        }
        val a = sample(chosenTag)
        val b = sample(otherTag)
        val ratio = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
        if (ratio >= 3.0) ok(screen, "greyscale", "the chosen tool differs by luminance %.1f:1".format(ratio))
        else gap(screen, "greyscale", "the chosen tool and an unchosen one differ by luminance only %.2f:1 (3:1 is the least)".format(ratio))
    }

    /** All the sub-checks but the keyboard and the greyscale, on what is on the screen now. */
    private fun audit(screen: String, withKeyboard: Boolean, modal: Boolean = false) {
        compose.waitForIdle()
        Thread.sleep(300)
        saveScreenshot("m7a-" + (look + " " + screen).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80))
        atf(screen)
        namesAndStates(screen)
        targets(screen)
        if (withKeyboard) keyboard(screen, modal)
    }

    // ---------------------------------------------------------------- driving the real screens

    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun enterAnnotateMode() {
        compose.waitFor("the Annotate button, usable (the engine has said what the author allows)") {
            compose.present(AnnotateTags.ENTER) && !compose.onNodeWithTag(AnnotateTags.ENTER).fetchSemanticsNode().config.contains(SemanticsProperties.StateDescription)
        }
        click(AnnotateTags.ENTER)
        compose.waitFor("the tools of annotate mode") { compose.present(AnnotateTags.TOOL_ROW) || compose.present(AnnotateTags.RAIL) }
        compose.waitForIdle()
    }

    private fun choose(tool: ToolKind) {
        click(AnnotateTags.tool(tool))
        compose.waitFor("$tool to be the active tool") { app().activeTool.tool == tool }
        compose.waitForIdle()
    }

    /** A mark over the first two words of the first line, made by the controller as a finished drag does, and SH-06 open on it. */
    private fun markAndSelect(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession) {
        val controller = app().annotateOf(MAIN_WINDOW, session)
        val a = compose.wordRect(session, "Cacak")
        val b = compose.wordRect(session, "Cuprija")
        compose.blockingWithClock { controller.markBetween(ToolKind.Highlight, TextPoint(0, a.left + 1f, a.centre.y), TextPoint(0, b.right - 1f, b.centre.y)) }
        compose.waitFor("the mark") { compose.blockingWithClock { session.annotationsAt(0, a.centre.x, a.centre.y) }.isNotEmpty() }
        choose(ToolKind.Select)
        compose.blockingWithClock { controller.tapAt(0, a.centre.x, a.centre.y) }
        compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
        compose.waitForIdle()
    }

    /**
     * **SH-07: a long press on [word] of page 1**, aimed after the search is really gone and the page has stopped moving, and **logged** (FIX-2 of the review rq-f1bdeff29a56: on the open fold the press missed the
     * menu in 2 of 5 runs, and the log said nothing of where it went): before each try one `FOLDMARK-A11Y` line says what stands on the screen, where the page's box is and the point that is pressed, in the page box
     * and in the window, and a screenshot is saved before and after the press. Up to three tries; no menu after them is a failure that carries all of it.
     */
    private fun longPressWord(session: com.tworabbitssoftware.foldmark.core.session.DocumentSession, word: String) {
        val menu = com.tworabbitssoftware.foldmark.feature.search.SelectionTags.MENU
        val name = "m7a-" + look.lowercase().replace(Regex("[^a-z0-9]+"), "-") + "-sh07"
        val search = searchOf(session)
        compose.waitFor("the search to be closed") { !compose.runOnIdle { search.open } && !compose.present(SearchTags.FIELD) }
        val trail = StringBuilder()
        // the search leaves the page where it showed the match, which in a wide window can be a place where the word is above the window's top (the log of the failed runs: the point was 185 px above it): the page goes to its top first
        compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(0)
        repeat(3) { attempt ->
            // the page does not move any more: its box is the same at two looks 400 ms apart
            var box = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().boundsInRoot
            for (look in 1..15) {
                compose.waitForIdle()
                Thread.sleep(400)
                val now = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().boundsInRoot
                if (now == box) break
                box = now
            }
            val rect = compose.wordRect(session, word)
            val local = compose.pointInPageBox(session, 0, rect.centre.x, rect.centre.y)
            val line = "SH-07 try ${attempt + 1}: search field=${compose.present(SearchTags.FIELD)} status=${compose.present(SearchTags.STATUS)} result list=${compose.present(SearchTags.result(0))} " +
                "page box=$box point in the page box=$local point in the window=${Offset(box.left + local.x, box.top + local.y)}"
            Log.i(TAG, "${this.look} $line")
            trail.append(line).append("; ")
            saveScreenshot("$name-before-press-${attempt + 1}")
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { longClick(local) }
            Thread.sleep(1500)
            saveScreenshot("$name-after-press-${attempt + 1}")
            if (compose.present(menu)) {
                Log.i(TAG, "${this.look} SH-07 try ${attempt + 1}: the selection menu is there")
                return
            }
            Log.i(TAG, "${this.look} SH-07 try ${attempt + 1}: NO selection menu after the press")
        }
        throw AssertionError("SH-07: no selection menu after three long presses on '$word': $trail")
    }

    private fun closeSheetsWithBack() {
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        instrumentation.sendKeySync(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        compose.waitForIdle()
    }

    // ---------------------------------------------------------------- the viewer's screens

    private fun viewerScreens(withKeyboard: Boolean) {
        compose.withOpenDocument(context, longDocument()) { _ ->
            compose.waitFor("the pill") { compose.present(NavigationTags.PILL) }
            audit("S-02 reading: the top bar, the page pill and the scrubber", withKeyboard)

            click(MenuTags.BUTTON)
            compose.waitFor("the document menu") { compose.present(MenuTags.MENU) }
            audit("SH-04 the document menu", withKeyboard, modal = true)
            closeSheetsWithBack()

            click(ContentsTags.BUTTON)
            compose.waitFor("Contents") { compose.present(ContentsTags.SHEET) || compose.present(ContentsTags.PANEL) }
            compose.waitFor("the contents to load") { !compose.present(ContentsTags.LOADING) }
            audit(if (compose.present(ContentsTags.PANEL)) "SH-01 Contents beside the page" else "SH-01 Contents as a sheet", withKeyboard, modal = !compose.present(ContentsTags.PANEL))
            click(ContentsTags.entry("1"))
            compose.waitFor("the jump-back control after a jump") { compose.present(NavigationTags.JUMP_BACK) }
            compose.waitForIdle()
            audit("S-02 with the jump-back control", withKeyboard)
            // a jump closes the sheet by itself (Back now would close the document); the side panel stays and is closed with its own button
            if (compose.present(ContentsTags.PANEL)) click(ContentsTags.CLOSE)
            compose.waitForIdle()

            click(NavigationTags.PILL)
            compose.waitFor("Go to page") { compose.present(NavigationTags.GO_SHEET) }
            audit("SH-09 Go to page", withKeyboard, modal = true)
        }
        // D-06, the link dialog: a web link is tapped, the dialog asks "Open this link?" and shows the whole address; it is a window of its own with a modal focus (nothing was checked of it anywhere: WO-24 MIN-2)
        compose.withOpenDocument(context, TestPdf.build(pages = 3, links = listOf(TestLink(0, floatArrayOf(60f, 90f, 300f, 120f), uri = "https://example.org/lease/Cacak-Cuprija-Djurdjevdan")))) { session ->
            compose.waitFor("the pill") { compose.present(NavigationTags.PILL) }
            compose.onNodeWithTag(ViewerTags.page(0)).performTouchInput { click(compose.pointInPageBox(session, 0, 180f, 105f)) }
            compose.waitFor("D-06, the link dialog") { compose.present(LinkTags.DIALOG) }
            audit("D-06 the link dialog", withKeyboard, modal = true)
            click(LinkTags.CANCEL)
            compose.waitFor("the link dialog to go") { !compose.present(LinkTags.DIALOG) }
        }
        compose.withOpenDocument(context, textDocument()) { session ->
            click(SearchTags.BUTTON)
            compose.waitFor("the search field") { compose.present(SearchTags.FIELD) }
            compose.onNodeWithTag(SearchTags.FIELD).performTextInput("Cuprija")
            // in a wide window the matches are a list beside the page, not the bar under it: the status line says "1 of n" in both
            compose.waitFor("a result") {
                compose.present(SearchTags.STATUS) &&
                    compose.onNodeWithTag(SearchTags.STATUS).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString(" ") { it.text }.contains(" of ")
            }
            audit("S-04 search with a result", withKeyboard)
            // Back closes what the search holds, one thing at a time (the keyboard, the field, in a wide window the list beside the page): until the search is closed
            val search = searchOf(session)
            var backs = 0
            while (compose.runOnIdle { search.open } && backs++ < 5) closeSheetsWithBack()

            longPressWord(session, "Cuprija")
            audit("SH-07 the selection and its menu", withKeyboard)
        }
    }

    // ---------------------------------------------------------------- annotate mode's screens

    private fun annotateScreens(withKeyboard: Boolean) {
        compose.withOpenDocument(context, textDocument()) { session ->
            enterAnnotateMode()
            val chosen = AnnotateTags.tool(ToolKind.Select)
            audit("S-03 annotate mode: the top bar and the tools", withKeyboard)
            greyscale("S-03 annotate mode: the top bar and the tools", chosen, AnnotateTags.tool(ToolKind.Highlight))
            saveScreenshot("m7a-" + look.lowercase().replace(Regex("[^a-z0-9]+"), "-") + "-annotate")

            choose(ToolKind.Pen)
            audit("S-03 with the Pen", withKeyboard)
            choose(ToolKind.Highlight)

            // SH-02, the options of the active tool (a sheet on Compact, a panel beside the page where there is room)
            if (compose.present(AnnotateTags.OPTIONS)) {
                click(AnnotateTags.OPTIONS)
                compose.waitFor("SH-02") { compose.present(ToolOptionsTags.SHEET) || compose.present(ToolOptionsTags.PANEL) }
                audit(if (compose.present(ToolOptionsTags.PANEL)) "SH-02 options beside the page" else "SH-02 options as a sheet", withKeyboard, modal = !compose.present(ToolOptionsTags.PANEL))
                app().toolOptions.close()
                compose.waitFor("SH-02 to close") { !compose.present(ToolOptionsTags.SHEET) && !compose.present(ToolOptionsTags.PANEL) }
            }

            markAndSelect(session)
            audit("SH-06 the card of a selected mark", withKeyboard)
            click(AnnotateTags.SHEET_COLOUR)
            compose.waitFor("the colours") { compose.present(AnnotateTags.colour("blue")) }
            audit("SH-06 with its colours", withKeyboard)
            click(AnnotateTags.SHEET_DELETE)
            compose.waitFor("the Mark deleted notice") { compose.present(AnnotateTags.NOTICE) }
            audit("S-03 the Mark deleted notice with Undo", withKeyboard)
        }
        noticeAboveTheJumpBackChip(withKeyboard)
    }

    /** Where the card, the notice, the jump-back chip and the pill stand now (boundsInRoot), for a log line. */
    private fun where(): String = listOf("card" to AnnotateTags.SHEET, "notice" to AnnotateTags.NOTICE, "chip" to NavigationTags.JUMP_BACK, "pill" to NavigationTags.PILL).joinToString("; ") { (name, tag) ->
        "$name " + (compose.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.toString() ?: "not there")
    }

    /** MIN-1 of the review rq-f1bdeff29a56: after a jump the "Back to page N" chip stands above the pill; the "Mark deleted" notice stands above both, and covers neither. */
    private fun noticeAboveTheJumpBackChip(withKeyboard: Boolean) {
        compose.withOpenDocument(context, textDocument()) { session ->
            enterAnnotateMode()
            click(NavigationTags.PILL)
            compose.waitFor("Go to page") { compose.present(NavigationTags.GO_SHEET) }
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("2")
            click(NavigationTags.GO_BUTTON)
            compose.waitFor("the jump-back chip") { compose.present(NavigationTags.JUMP_BACK) }
            // a mark on page 2, selected, and deleted: its notice comes with the chip and the pill on the screen
            val controller = app().annotateOf(MAIN_WINDOW, session)
            val a = compose.wordRect(session, "Cacak", page = 1)
            val b = compose.wordRect(session, "Cuprija", page = 1)
            compose.blockingWithClock { controller.markBetween(ToolKind.Highlight, TextPoint(1, a.left + 1f, a.centre.y), TextPoint(1, b.right - 1f, b.centre.y)) }
            compose.waitFor("the mark") { compose.blockingWithClock { session.annotationsAt(1, a.centre.x, a.centre.y) }.isNotEmpty() }
            choose(ToolKind.Select)
            compose.blockingWithClock { controller.tapAt(1, a.centre.x, a.centre.y) }
            compose.waitFor("SH-06") { compose.present(AnnotateTags.SHEET) }
            val screen = "S-03 the Mark deleted notice above the jump-back chip"
            compose.waitForIdle()
            Thread.sleep(300)
            Log.i(TAG, "$look $screen: before the delete: ${where()}")
            run {
                val card = compose.onNodeWithTag(AnnotateTags.SHEET).fetchSemanticsNode().boundsInRoot
                val chip = compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().boundsInRoot
                if (card.overlaps(chip)) gap(screen, "card and chip", "the card $card lies on the jump-back chip $chip") else ok(screen, "card and chip", "the card $card is clear of the chip $chip")
            }
            saveScreenshot("m7a-" + look.lowercase().replace(Regex("[^a-z0-9]+"), "-") + "-chip-before-delete")
            // the click runs the Accessibility Test Framework itself (enableAccessibilityChecks): a result of it is a finding of this screen, and the rest of the case goes on
            try {
                click(AnnotateTags.SHEET_DELETE)
            } catch (e: Throwable) {
                if (e.javaClass.simpleName != "AccessibilityViewCheckException") throw e
                gap(screen, "ATF on the click", e.message?.lineSequence()?.take(4)?.joinToString(" | ") ?: "")
            }
            compose.waitFor("the Mark deleted notice") { compose.present(AnnotateTags.NOTICE) }
            compose.waitForIdle()
            Thread.sleep(300)
            Log.i(TAG, "$look $screen: after the delete: ${where()}")
            saveScreenshot("m7a-" + look.lowercase().replace(Regex("[^a-z0-9]+"), "-") + "-chip-after-delete")
            if (!compose.present(NavigationTags.JUMP_BACK)) {
                gap(screen, "overlap", "the jump-back chip went before the notice came: nothing to check, the case is not met")
            } else {
                val notice = compose.onNodeWithTag(AnnotateTags.NOTICE).fetchSemanticsNode().boundsInRoot
                val chip = compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode().boundsInRoot
                val pill = compose.onNodeWithTag(NavigationTags.PILL).fetchSemanticsNode().boundsInRoot
                if (notice.overlaps(chip) || notice.overlaps(pill)) gap(screen, "overlap", "the notice $notice lies on the chip $chip or the pill $pill") else ok(screen, "overlap", "the notice $notice is clear of the chip $chip and the pill $pill")
            }
            audit(screen, withKeyboard)
        }
    }

    // ---------------------------------------------------------------- the tests: four looks, the viewer and annotate mode

    @Test fun viewerLight() = withLook("light", dark = false, fontScale = 1f) { viewerScreens(withKeyboard = true) }

    @Test fun annotateLight() = withLook("light", dark = false, fontScale = 1f) { annotateScreens(withKeyboard = true) }

    @Test fun viewerDark() = withLook("dark", dark = true, fontScale = 1f) { viewerScreens(withKeyboard = false) }

    @Test fun annotateDark() = withLook("dark", dark = true, fontScale = 1f) { annotateScreens(withKeyboard = false) }

    @Test fun viewerAtTwoHundredPercentText() = withLook("200%", dark = false, fontScale = 2f) { viewerScreens(withKeyboard = false) }

    @Test fun annotateAtTwoHundredPercentText() = withLook("200%", dark = false, fontScale = 2f) { annotateScreens(withKeyboard = false) }

    @Test fun viewerInTheDarkAtTwoHundredPercentText() = withLook("dark 200%", dark = true, fontScale = 2f) { viewerScreens(withKeyboard = false) }

    @Test fun annotateInTheDarkAtTwoHundredPercentText() = withLook("dark 200%", dark = true, fontScale = 2f) { annotateScreens(withKeyboard = false) }

    // ---------------------------------------------------------------- Flow 2 as a TalkBack user does it (05 Flow 2): the accessibility actions and the spoken names, never a touch

    /**
     * Flow 2 "Read and navigate", with **only what TalkBack can do**: it finds a control by its spoken name and clicks it (`performClick` is the `OnClick` action TalkBack's double tap runs), and it scrolls a
     * list with the scroll action (`performScrollToIndex`). Steps: scroll to a later page and hear the page counter say so; zoom in from the document menu and hear the zoom announced; jump with Go to page;
     * jump with Contents; hear "Back to page N" and return with it; system Back closes the sheet first, then the document.
     */
    @Test fun flowTwoWithTheActionsTalkBackUses() = withLook("light", dark = false, fontScale = 1f) {
        compose.withOpenDocument(context, longDocument()) { session ->
            fun pillText() = compose.onNodeWithTag(NavigationTags.PILL).fetchSemanticsNode().let { n ->
                (n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "") + " " + (n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: "")
            }
            compose.waitFor("the pill") { compose.present(NavigationTags.PILL) }
            val first = pillText()
            // 1. scroll: the list's own scroll action
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(4)
            compose.waitFor("the page counter to say a later page") { pillText() != first }
            ok("Flow 2", "scroll", "the pill said '$first' and now says '${pillText().trim()}'")
            // 2. zoom from the menu: the button's name, and the announcement the menu keeps for TalkBack
            click(MenuTags.BUTTON)
            compose.waitFor("the menu") { compose.present(MenuTags.MENU) }
            val before = session.place.value.zoom
            click(MenuTags.ZOOM_IN)
            compose.waitFor("the zoom to grow") { session.place.value.zoom > before }
            compose.waitFor("the zoom announced") { compose.present(MenuTags.ZOOM_ANNOUNCEMENT) }
            ok("Flow 2", "zoom", "zoom in from the menu, announced")
            closeSheetsWithBack()
            // 3. Go to page
            click(NavigationTags.PILL)
            compose.waitFor("Go to page") { compose.present(NavigationTags.GO_SHEET) }
            compose.onNodeWithTag(NavigationTags.GO_FIELD).performTextInput("12")
            click(NavigationTags.GO_BUTTON)
            compose.waitFor("the jump-back control after Go to page") { compose.present(NavigationTags.JUMP_BACK) }
            val backName = spokenName(compose.onNodeWithTag(NavigationTags.JUMP_BACK).fetchSemanticsNode())
            if (!Regex("Back to page \\d+").containsMatchIn(backName)) gap("Flow 2", "jump back", "the control's spoken name is '$backName', not 'Back to page N'") else ok("Flow 2", "jump back", "'$backName'")
            click(NavigationTags.JUMP_BACK)
            compose.waitFor("the jump-back control to go after it is used") { !compose.present(NavigationTags.JUMP_BACK) }
            // 4. Contents
            click(ContentsTags.BUTTON)
            compose.waitFor("Contents") { compose.present(ContentsTags.SHEET) || compose.present(ContentsTags.PANEL) }
            compose.waitFor("the contents to load") { !compose.present(ContentsTags.LOADING) }
            click(ContentsTags.entry("1"))
            compose.waitFor("the jump-back control after Contents") { compose.present(NavigationTags.JUMP_BACK) }
            ok("Flow 2", "Contents", "an entry jumps, and 'Back to page N' appears")
            // 5. system Back: what is open first (a sheet, or beside the page the Contents panel), then the document (the Back rule, 04). A jump jumps the sheet away by itself; the side panel stays.
            if (compose.present(ContentsTags.SHEET)) {
                closeSheetsWithBack()
                if (compose.present(ContentsTags.SHEET)) gap("Flow 2", "Back", "system Back did not close the Contents sheet") else ok("Flow 2", "Back", "closes the sheet first")
            }
            var backs = 0
            while (session.state.value is SessionState.Open && backs < 4) {
                closeSheetsWithBack()
                backs++
                Thread.sleep(500)
            }
            compose.waitFor("the document to close with the last Back") { session.state.value !is SessionState.Open }
            ok("Flow 2", "Back", "the document closed after $backs more Back press(es) (the panel or the jump-back control first when they are there)")
        }
    }

    // ---------------------------------------------------------------- Remove animations

    /**
     * With the phone's "Remove animations" on (the animator, transition and window scales at 0) the viewer and annotate mode still work: the screens come, the controls answer, nothing waits for an animation
     * that never runs. (The code's animations were listed by `grep`: the scrubber's bubble fade, which takes the setting into account itself, `animationsRemoved`, and Material's own sheet and ripple.)
     */
    @Test fun theScreensWorkWithRemoveAnimationsOn() = withLook("animations off", dark = false, fontScale = 1f) {
        val old = listOf("animator_duration_scale", "transition_animation_scale", "window_animation_scale").map { it to shell("settings get global $it") }
        try {
            for ((key, _) in old) shell("settings put global $key 0")
            viewerScreens(withKeyboard = false)
            annotateScreens(withKeyboard = false)
        } finally {
            for ((key, value) in old) if (value == "null" || value.isEmpty()) shell("settings delete global $key") else shell("settings put global $key $value")
            shell("sync")
        }
    }

    private companion object {
        const val TAG = "FOLDMARK-A11Y"
    }
}
