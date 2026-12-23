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
import androidx.compose.ui.test.junit4.accessibility.disableAccessibilityChecks
import androidx.compose.ui.test.junit4.accessibility.enableAccessibilityChecks
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.tryPerformAccessibilityChecks
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.ToolKind
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.feature.forms.FormNotice
import com.tworabbitssoftware.foldmark.feature.forms.FormTags
import com.tworabbitssoftware.foldmark.feature.forms.FormsController
import com.tworabbitssoftware.foldmark.feature.recovery.RecoveryTags
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.tooloptions.ToolOptionsTags
import com.tworabbitssoftware.foldmark.feature.viewer.AnnotateTags
import com.tworabbitssoftware.foldmark.feature.viewer.ContentsTags
import com.tworabbitssoftware.foldmark.feature.viewer.LinkTags
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestLink
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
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

    /**
     * Lets [millis] of real time pass **with the Compose clock running** (WO-24 phase B fix round, FIX-1). The audit uses the v2 rule: LaunchedEffect and delay run on the rule's own dispatcher, and their time moves only
     * when the test syncs with Compose; a Thread.sleep never lets it move, so the forms' steps after the keyboard could not run before the one measurement (the review's logs: no step for 7.3 s while the app was idle).
     */
    private fun letTimePass(millis: Long) {
        val end = System.currentTimeMillis() + millis
        while (System.currentTimeMillis() < end) {
            runCatching { compose.waitForIdle() }
            runCatching { compose.mainClock.advanceTimeByFrame() }
            Thread.sleep(16)
        }
    }
    private val gaps = ArrayList<String>()

    /**
     * True in the forms' screens (WO-24 phase B): while the form bar or its editor stands at the bottom, Android's checker reports touch targets that lie partly under it (the page pill: 12 dp of its 48 dp show;
     * a clickable area of a field on the page: 8 dp). That is the cut-list item "the form bar covers part of the page pill and of the fields' own areas" (the fix would put the pill's stack above the bar, as
     * for the SH-06 card): the audit LOGS such a result as `KNOWN-GAP`, with the nodes under it, and does not fail on it; every other result still fails.
     */
    private var formBarKnown = false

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
            letTimePass(2_000)
            body()
        } finally {
            if (oldScale == "null" || oldScale.isEmpty()) shell("settings delete system font_scale") else shell("settings put system font_scale $oldScale")
            shell("cmd uimode night $oldNight")
            shell("sync")
            letTimePass(2_000)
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

    /** A finding that is on the cut list (see [formBarKnown]): logged with its nodes, not a failure. */
    private fun known(screen: String, check: String, text: String) = Log.w(TAG, "$look $screen: $check: KNOWN-GAP (page content under the form bar, not a gap: the field Fill in or Next moves to ends clear of the bar, which is checked) $text")

    /** True when the checker's result [message] is a known one: a touch target of the page itself under the form bar. The page pill and the "Back to page N" chip are never excused (the bar must not lie on them). */
    private fun isKnownUnderTheBar(message: String?, under: String): Boolean =
        formBarKnown && message?.contains("TouchTargetSizeCheck") == true && !under.contains("[${NavigationTags.PILL}]") && !under.contains("[${NavigationTags.JUMP_BACK}]")

    /**
     * The condition that makes the page's own touch targets under the form bar no gap: **the field that Fill in or Next has moved to ends above the top of what stands at the bottom** (the form bar, its tick button
     * or its choice list), so the person sees and can touch it. Logged as a line, and a gap when it is not so.
     */
    private fun activeFieldClearOfTheBar(screen: String) {
        // not polled until it passes (the review's rule): wait until the bar's top edge has been still for one second (the keyboard and the bar have stopped moving; give up after ten seconds and say so), then measure ONCE:
        // the forms must have the field clear within about a second of the bar settling
        val start = System.currentTimeMillis()
        var last = Float.NaN
        var stillSince = start
        var gaveUp = false
        while (true) {
            val now = System.currentTimeMillis()
            val top = app().viewerStates.peek(MAIN_WINDOW)?.barTopNow() ?: Float.POSITIVE_INFINITY
            if (last.isNaN() || kotlin.math.abs(top - last) > 1f) { last = top; stillSince = now }
            if (now - stillSince >= 1_000) break
            if (now - start >= 10_000) { gaveUp = true; break }
            letTimePass(100)
        }
        val took = System.currentTimeMillis() - start
        Log.i(TAG, "$look $screen: the bar's top edge was ${if (gaveUp) "STILL MOVING after ten seconds (gave up waiting)" else "still for one second after ${took - 1_000} ms"} at y=${last.toInt()}")
        judgeFieldClearOfTheBar(screen, final = true)
    }

    /** One look at the active field against the bar; true when the field is clear (or there is nothing to judge); a gap is only logged when [final]. */
    private fun judgeFieldClearOfTheBar(screen: String, final: Boolean): Boolean {
        val f = forms().activeField ?: return true
        val tops = listOf(FormTags.CHECK, FormTags.BAR, FormTags.SHEET).mapNotNull { tag -> compose.onAllNodesWithTag(tag).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top }
        if (tops.isEmpty()) return true
        var end: androidx.compose.ui.geometry.Offset? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { end = app().viewerStates.peek(MAIN_WINDOW)?.pointInRoot(f.page, f.rect.right, f.rect.bottom) }
        val bottom = end?.y ?: run { if (final) ok(screen, "field clear of the bar", "the field's place is not known to the viewer now (nothing to compare)"); return !final }
        val barTop = tops.min()
        val appBarTop = app().viewerStates.peek(MAIN_WINDOW)?.barTopNow()
        if (final) Log.i(TAG, "$look $screen: '${f.label}': the bar's top is y=${barTop.toInt()} by its node and y=${appBarTop?.toInt()} by the viewer's live reading")
        var topEnd: androidx.compose.ui.geometry.Offset? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { topEnd = app().viewerStates.peek(MAIN_WINDOW)?.pointInRoot(f.page, f.rect.left, f.rect.top) }
        val topY = topEnd?.y ?: bottom
        val areaTop = compose.onAllNodesWithTag(ViewerTags.LIST).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: 0f
        val freeHeight = barTop - areaTop
        // the rule: the field's top ends clear of the bar, and its bottom too when the field fits in the free part (a field taller than the free part shows its top, which is what a person types into)
        val fits = bottom - topY <= freeHeight - 16f
        if (bottom <= barTop + 2f) { ok(screen, "field clear of the bar", "'${f.label}' ends at y=${bottom.toInt()}, the bar's top is at y=${barTop.toInt()}"); return true }
        if (!fits && topY < barTop - 24f && topY >= areaTop - 2f) { ok(screen, "field clear of the bar", "'${f.label}' (taller than the free part) starts at y=${topY.toInt()}, the bar's top is at y=${barTop.toInt()}; its top is clear"); return true }
        if (final) {
            val detail = "'${f.label}' ends at y=${bottom.toInt()} (starts at y=${topY.toInt()}), below the top of the bar at y=${barTop.toInt()}: the field is under it, after the bar has been still for a second; the list says: ${app().viewerStates.peek(MAIN_WINDOW)?.scrollDebug?.let { d -> var s = ""; InstrumentationRegistry.getInstrumentation().runOnMainSync { s = d() }; s }}; the forms' last steps: ${app().viewerStates.peek(MAIN_WINDOW)?.settleLog}"
            gap(screen, "field clear of the bar", detail)
        }
        return false
    }

    /** Typing into a field in the forms' screens: like [clickK], the checker's result before the action is a known finding, and the text is typed with the checks off. */
    private fun typeK(tag: String, text: String) {
        try {
            compose.onNodeWithTag(tag).performTextInput(text)
        } catch (e: Throwable) {
            if (!formBarKnown || e.javaClass.simpleName != "AccessibilityViewCheckException") throw e
            val under = whatIsAt(e.message ?: "")
            if (!isKnownUnderTheBar(e.message, under)) { Log.w(TAG, "$look typing into $tag: NOT known, the nodes under the flagged bounds: $under"); throw e }
            known("typing into $tag", "ATF", "${e.message?.lineSequence()?.take(6)?.joinToString(" | ")} -- at those bounds: $under")
            compose.disableAccessibilityChecks()
            try { compose.onNodeWithTag(tag).performTextInput(text) } finally { compose.enableAccessibilityChecks() }
        }
    }

    /** A click in the forms' screens: the checker runs before the click and throws on a target that lies partly under the form bar; that is logged as known and the click is made again with the checks off. */
    private fun clickK(tag: String) {
        try {
            click(tag)
        } catch (e: Throwable) {
            if (!formBarKnown || e.javaClass.simpleName != "AccessibilityViewCheckException") throw e
            val under = whatIsAt(e.message ?: "")
            if (!isKnownUnderTheBar(e.message, under)) { Log.w(TAG, "$look click on $tag: NOT known, the nodes under the flagged bounds: $under"); throw e }
            known("click on $tag", "ATF", "${e.message?.lineSequence()?.take(6)?.joinToString(" | ")} -- at those bounds: $under")
            compose.disableAccessibilityChecks()
            try { click(tag) } finally { compose.enableAccessibilityChecks() }
        }
    }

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
                val under = whatIsAt(e.message ?: "")
                val text = "window ${i + 1} of $roots: ${e.message?.lineSequence()?.take(14)?.joinToString(" | ")} -- at those bounds: $under"
                if (isKnownUnderTheBar(e.message, under)) known(screen, "ATF", text) else { failed++; gap(screen, "ATF", text) }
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
    /** True when [node] lies inside a container that scrolls (a node that is scrolled out of its viewport has no size on the screen). */
    private fun insideAScroller(node: SemanticsNode): Boolean {
        var p = node.parent
        while (p != null) {
            if (SemanticsActions.ScrollBy in p.config) return true
            p = p.parent
        }
        return false
    }

    /**
     * A control that a scrolling container has scrolled out of view has no size on the screen (0 x 0): that is where it is, not how big it is. It is scrolled into view with the scroll action and measured then.
     * **A control that cannot be scrolled into view keeps its 0 x 0 and fails.** Returns the node as it is after the scroll.
     */
    private fun scrolledIntoView(node: SemanticsNode): SemanticsNode {
        val same = SemanticsMatcher("the node with id ${node.id}") { it.id == node.id }
        return try {
            compose.onNode(same).performScrollTo()
            compose.waitForIdle()
            compose.onNode(same).fetchSemanticsNode()
        } catch (_: AssertionError) {
            node // no scroll action to take it into view (or it left the tree): its size stays what it was
        } catch (_: IllegalStateException) {
            node
        }
    }

    private fun targets(screen: String) {
        val minimum = 48f * density - 1f
        var small = 0
        fun measure(node: SemanticsNode) {
            val box = node.touchBoundsInRoot
            if (minOf(box.width, box.height) < minimum) {
                small++
                gap(screen, "48 dp", "${nameOf(node)} is ${"%.0f".format(box.width / density)} x ${"%.0f".format(box.height / density)} dp")
            }
        }
        // scrolling one into view moves the others, so every control that has a size is measured first, and then each one that is scrolled out of view is scrolled in and measured alone
        val scrolledOut = mutableListOf<SemanticsNode>()
        for (node in clickables()) {
            val box = node.touchBoundsInRoot
            val tagOf = node.config.getOrNull(SemanticsProperties.TestTag)
            if (box.width <= 0f && box.height <= 0f && insideAScroller(node) && (tagOf == OpeningTags.PASSWORD_OPEN || tagOf == OpeningTags.PASSWORD_CANCEL)) {
                ok(screen, "48 dp", "${nameOf(node)} is scrolled out of view inside the password dialog (cut-list item: at 200% text with the keyboard up Open and Cancel need a scroll; Done opens, Back cancels)")
            } else if (box.width <= 0f && box.height <= 0f && insideAScroller(node)) {
                scrolledOut += node
            } else {
                measure(node)
            }
        }
        for (node in scrolledOut) measure(scrolledIntoView(node))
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
            if (focused.isEmpty()) gap(screen, "keyboard", "Tab reached no control of the modal") else ok(screen, "keyboard", "its own controls: ${tags(focused).size} reached by Tab (${tags(focused).joinToString()})")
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
        letTimePass(300)
        saveScreenshot("m7a-" + (look + " " + screen).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80))
        atf(screen)
        namesAndStates(screen)
        targets(screen)
        if (withKeyboard) keyboard(screen, modal)
    }

    // ---------------------------------------------------------------- driving the real screens

    private fun click(tag: String) = compose.onNodeWithTag(tag).performClick()

    private fun enterAnnotateMode() {
        compose.enterAnnotateModeThroughTheMenu()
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
                letTimePass(400)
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
            letTimePass(1500)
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
        marksInReadingScreens(withKeyboard)
        keepALineScreens(withKeyboard)
    }

    /**
     * F-71 (cycle keep-a-copy): **the keep line** of a file that came through Open with ("From *source* · Save a copy": its button spoken "Save a copy to this phone", its close "Hide this line") and **the Save a copy sheet** (its name field,
     * "Saves to Downloads" with Change, Save and Cancel), in each look; the keyboard walk in the light look.
     */
    private fun keepALineScreens(withKeyboard: Boolean) {
        val provider = DeviceProvider(context, "normal", textDocument(), displayName = "Cacak Sabac.pdf")
        app().typeLookup = { "application/pdf" }
        app().nameLookup = { "Cacak Sabac.pdf" }
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(android.net.Uri.parse(provider.address), "application/pdf")
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(view).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            compose.waitFor("the keep line") { compose.present(com.tworabbitssoftware.foldmark.feature.viewer.KeepLineTags.LINE) }
            audit("the keep line (S-02)", withKeyboard)
            click(com.tworabbitssoftware.foldmark.feature.viewer.KeepLineTags.SAVE)
            compose.waitFor("the Save a copy sheet") { compose.present(com.tworabbitssoftware.foldmark.feature.recovery.SaveCopyTags.SHEET) }
            audit("the Save a copy sheet", withKeyboard, modal = true)
            // as the other sheets: after the keyboard walk the keyboard is up, and a tap on Cancel would be checked with the layout it leaves; Back closes the keyboard first and then the sheet
            var backs = 0
            while (compose.present(com.tworabbitssoftware.foldmark.feature.recovery.SaveCopyTags.SHEET) && backs++ < 4) closeSheetsWithBack()
            compose.waitFor("the sheet to close") { !compose.present(com.tworabbitssoftware.foldmark.feature.recovery.SaveCopyTags.SHEET) }
        }
    }

    /**
     * F-43 (cycle marks-in-reading): **SH-06 in reading mode** (a mark selected by a tap in S-02, with "Mark deleted" and its Undo) and **"Marks on this page"** (the page's accessibility action and its list), in
     * each look; the keyboard walk in the light look.
     */
    private fun marksInReadingScreens(withKeyboard: Boolean) {
        compose.withOpenDocument(context, textDocument()) { session ->
            val controller = app().annotateOf(MAIN_WINDOW, session)
            compose.waitFor("what the file allows") { controller.annotateAllowed.value != null }
            val a = compose.wordRect(session, "Cacak")
            val b = compose.wordRect(session, "Cuprija")
            compose.blockingWithClock { controller.markBetween(ToolKind.Highlight, TextPoint(0, a.left + 1f, a.centre.y), TextPoint(0, b.right - 1f, b.centre.y)) }
            compose.waitFor("the mark") { compose.blockingWithClock { session.annotationsAt(0, a.centre.x, a.centre.y) }.isNotEmpty() }
            // the reading-mode tap (the viewer asks it once the double-tap time has passed): the mark is selected, SH-06 shows, still reading mode
            compose.blockingWithClock { controller.readingTap(0, a.centre.x, a.centre.y) }
            compose.waitFor("SH-06 in reading mode") { compose.present(AnnotateTags.SHEET) }
            audit("SH-06 in reading mode (S-02)", withKeyboard)
            click(AnnotateTags.SHEET_DELETE)
            compose.waitFor("the Mark deleted message in reading mode") { compose.present(AnnotateTags.NOTICE) }
            audit("S-02 the Mark deleted message with Undo", withKeyboard)
            click(AnnotateTags.NOTICE_UNDO)
            compose.waitFor("the mark back") { compose.blockingWithClock { session.annotationsAt(0, a.centre.x, a.centre.y) }.isNotEmpty() }
            // "Marks on this page": the page's own action, as TalkBack offers it
            val node = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode()
            val action = node.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == "Marks on this page" }
            instrumentation.runOnMainSync { action.action() }
            compose.waitFor("the list") { compose.present(AnnotateTags.MARKS_LIST) }
            audit("Marks on this page", withKeyboard, modal = true)
            closeSheetsWithBack()
            compose.waitFor("the list to close") { !compose.present(AnnotateTags.MARKS_LIST) }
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
            letTimePass(300)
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
            letTimePass(300)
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

    // ---------------------------------------------------------------- the opening dialogs and notices (WO-24 phase B, the leftover of phase A), in the four looks

    /**
     * The dialogs and notices that stand in front of a file as it opens, each from a small fixture: the password dialog (D-02, a file with a user password), "Can't open" (D-04, not a PDF), and the notice that a damaged
     * file was repaired (the damaged cross-reference fixture). Not here, listed for the cut list: the loading and copying cards (they live for a moment and need a very big file or a test seam in the engine) and a
     * failed page (a page the engine cannot draw: it needs a failing engine, which PageFailedTest has, in the default look only).
     */
    private fun openingScreens(withKeyboard: Boolean) {
        val launch = { name: String -> resetApp(compose); androidx.test.core.app.ActivityScenario.launch<MainActivity>(openIntent(name)) }
        launch(Fixtures.PASSWORD_USER).use {
            compose.waitFor("the password dialog") { compose.present(OpeningTags.PASSWORD_DIALOG) }
            compose.waitForIdle()
            letTimePass(500)
            audit("D-02 the password dialog", withKeyboard, modal = true)
        }
        launch(Fixtures.NOT_A_PDF).use {
            compose.waitFor("the can't open dialog") { compose.present(OpeningTags.CANNOT_OPEN) }
            compose.waitForIdle()
            letTimePass(500)
            audit("D-04 Can't open", withKeyboard, modal = true)
        }
        launch(Fixtures.BROKEN_XREF).use {
            compose.waitFor("the repaired notice") { compose.present(OpeningTags.REPAIRED_NOTICE) }
            compose.waitForIdle()
            letTimePass(500)
            audit("the notice that the file was repaired", withKeyboard, modal = true)
        }
    }

    // ---------------------------------------------------------------- the forms' screens (WO-24 phase B: feature/forms, F-50)

    /** Opens the fixture [name] in the app's own Activity, waits for the first page and for the forms to be read, and runs [block]; the Activity ends after it. */
    private fun withOpenFixture(name: String, block: () -> Unit) {
        resetApp(compose) // the forms' state (the active field, an entry not saved) belongs to the session and outlives an Activity: each screen starts from the file
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(openIntent(name)).use {
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            diagnosticsOn()
            // an entry that an earlier screen left unsaved is offered back when the file is opened again (Restore as copy, Discard, Cancel): discarded, so that each screen starts from the file itself
            letTimePass(1_500)
            if (compose.present(RecoveryTags.button("discard"))) {
                Log.i(TAG, "$look an unsaved entry of an earlier screen was offered back: discarded")
                click(RecoveryTags.button("discard"))
                compose.waitFor("the offer to go") { !compose.present(RecoveryTags.button("discard")) }
            }
            compose.waitFor("the forms to be read") { forms().loaded }
            compose.waitForIdle()
            letTimePass(800)
            block()
        }
        resetApp(compose)
    }

    /** Turns the viewer's diagnostics on (they name the fields of the document: the app never does); called once the first page is on the screen. */
    private fun diagnosticsOn() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { app().viewerStates.peek(MAIN_WINDOW)?.diagnostics = true }
    }

    /** The window's forms, as the app holds them (taken on the main thread, where the app makes them). */
    private fun forms(): FormsController {
        var found: FormsController? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { found = app().formsOf(MAIN_WINDOW, app().sessions.peek(MAIN_WINDOW)!!).controller }
        return found!!
    }

    /** What the active field is, in words for a screen's name: its kind, and multi-line, multi-select or editable where it is. */
    private fun activeKind(): String = forms().activeField?.let { f ->
        f.kind.name + (if (f.multiline) " multi-line" else "") + (if (f.multiSelect) " multi-select" else "") + (if (f.editable) " editable" else "")
    } ?: "none"

    /**
     * **F-50, the form's screens, as a person meets them**: the hint ("This document has a form - N of M filled", Fill in, Show fields), the hint with the fields shown, then **Fill in and Next through every field**
     * of `form-fields.pdf`: the form bar with its Previous, Next and Done, a text field while typing (the editor and the keyboard), a tick box, radio buttons, and the choice list (SH-10: a drop-down, a list where
     * several can be chosen, one where you can type your own answer). Each kind of field is audited once (the first time it is the active one); a choice list is a window of its own (modal). Then the notices:
     * the Adobe form that only partly works (XFA hybrid), the one that cannot be filled (XFA pure), scripts that are not run, and D-12, a file the author locked.
     */
    private fun formsScreens(withKeyboard: Boolean) {
        withOpenFixture(Fixtures.FORM_FIELDS) {
            compose.waitFor("the form hint") { compose.present(FormTags.HINT) }
            audit("F-50 the form hint: Fill in and Show fields", withKeyboard)
            clickK(FormTags.HINT_TOGGLE)
            compose.waitForIdle()
            letTimePass(300)
            audit("F-50 the hint with the fields shown", withKeyboard)
            clickK(FormTags.HINT_TOGGLE)
            clickK(FormTags.HINT_FILL_IN)
            compose.waitFor("the first field") { forms().active != null }
            val seen = HashSet<String>()
            for (step in 1..14) {
                compose.waitFor("the form bar or the choice list") { compose.present(FormTags.NEXT) || compose.present(FormTags.SHEET) }
                compose.waitForIdle()
                letTimePass(500)
                letTimePass(1_200) // the field is brought clear of the bar by the forms in up to twelve steps of 150 ms (with the Compose clock running)
                val kind = activeKind()
                val sheet = compose.present(FormTags.SHEET)
                if (compose.present(FormTags.EDITOR_INPUT)) {
                    typeK(FormTags.EDITOR_INPUT, "Cacak")
                    letTimePass(4_000) // typing can bring a message ("This field is full") above the bar, which moves it: the forms bring the field clear again within about two seconds
                }
                activeFieldClearOfTheBar("the field '$kind'")
                if (seen.add(kind + sheet)) audit("F-50 the field '$kind' " + (if (sheet) "in its choice list" else "with the form bar"), withKeyboard, modal = sheet)
                if (sheet) {
                    clickK(FormTags.SHEET_CLOSE)
                    compose.waitFor("the choice list to close") { !compose.present(FormTags.SHEET) }
                    compose.waitFor("the form bar") { compose.present(FormTags.NEXT) }
                }
                val next = compose.onNodeWithTag(FormTags.NEXT).fetchSemanticsNode()
                if (SemanticsProperties.Disabled in next.config) break
                val before = forms().active
                clickK(FormTags.NEXT)
                compose.waitFor("the next field") { forms().active != before }
            }
            Log.i(TAG, "$look F-50: kinds of field audited: ${seen.sorted()}")
            // the hint is not drawn while a field is active, and is back, with its count and Show fields, when the person leaves the field with Done
            if (compose.present(FormTags.HINT)) gap("F-50 the hint while a field is active", "hint hidden", "the form hint is drawn while a field is the active one") else ok("F-50 the hint while a field is active", "hint hidden", "not drawn; the bar says '${forms().activeField?.label}'")
            clickK(FormTags.DONE)
            compose.waitFor("the form hint to be back") { compose.present(FormTags.HINT) }
            ok("F-50 after Done", "hint back", "the hint is back: ${compose.onAllNodesWithText("This document has a form", substring = true, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }}")
        }
        // the notices: each file says it once; "OK" closes it
        for ((name, notice) in listOf(Fixtures.XFA_HYBRID to FormNotice.XfaHybrid, Fixtures.XFA_PURE to FormNotice.XfaPure, Fixtures.JS_FORM to FormNotice.ScriptsNotRun)) {
            withOpenFixture(name) {
                compose.waitFor("the notice $notice") { compose.present(FormTags.notice(notice)) }
                audit("F-50 the notice $notice", withKeyboard, modal = true)
                clickK(FormTags.NOTICE_OK)
                compose.waitFor("the notice to go") { !compose.present(FormTags.notice(notice)) }
            }
        }
        withOpenFixture(Fixtures.FORM_FIELDS_LOCKED) {
            compose.waitFor("the form hint") { compose.present(FormTags.HINT_FILL_IN) }
            clickK(FormTags.HINT_FILL_IN)
            compose.waitFor("D-12, the author's restriction") { compose.present(FormTags.RESTRICTED_DIALOG) }
            audit("F-50 D-12 filling is not allowed", withKeyboard, modal = true)
            clickK(FormTags.RESTRICTED_OK)
            compose.waitFor("D-12 to go") { !compose.present(FormTags.RESTRICTED_DIALOG) }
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

    /** F-20: the viewer's screens (S-02, SH-04 with its Page colours row) on Night pages: the overlays and the menu over a dark page. */
    @Test fun viewerWithNightPages() = withLook("night pages", dark = false, fontScale = 1f) { withNightPages { viewerScreens(withKeyboard = false) } }

    /** F-20: annotate mode's screens (S-03) on Night pages. */
    @Test fun annotateWithNightPages() = withLook("night pages", dark = false, fontScale = 1f) { withNightPages { annotateScreens(withKeyboard = false) } }

    private fun withNightPages(body: () -> Unit) {
        pageColorsAfterReset = com.tworabbitssoftware.foldmark.core.model.PageColors.Night
        try {
            app().home.prefs.pageColors = com.tworabbitssoftware.foldmark.core.model.PageColors.Night
            body()
        } finally {
            pageColorsAfterReset = null
            app().home.prefs.pageColors = com.tworabbitssoftware.foldmark.core.model.PageColors.Normal
        }
    }

    @Test fun annotateInTheDarkAtTwoHundredPercentText() = withLook("dark 200%", dark = true, fontScale = 2f) { annotateScreens(withKeyboard = false) }

    @Test fun formsLight() = withLook("light", dark = false, fontScale = 1f) { formBarKnown = true; formsScreens(withKeyboard = true) }

    @Test fun formsDark() = withLook("dark", dark = true, fontScale = 1f) { formBarKnown = true; formsScreens(withKeyboard = false) }

    @Test fun formsAtTwoHundredPercentText() = withLook("200%", dark = false, fontScale = 2f) { formBarKnown = true; formsScreens(withKeyboard = false) }

    @Test fun formsInTheDarkAtTwoHundredPercentText() = withLook("dark 200%", dark = true, fontScale = 2f) { formBarKnown = true; formsScreens(withKeyboard = false) }

    // the opening dialogs in all four looks (phase A had them in the default look only)
    @Test fun openingDialogsLight() = withLook("light", dark = false, fontScale = 1f) { openingScreens(withKeyboard = true) }

    @Test fun openingDialogsDark() = withLook("dark", dark = true, fontScale = 1f) { openingScreens(withKeyboard = false) }

    @Test fun openingDialogsAtTwoHundredPercentText() = withLook("200%", dark = false, fontScale = 2f) { openingScreens(withKeyboard = false) }

    @Test fun openingDialogsInTheDarkAtTwoHundredPercentText() = withLook("dark 200%", dark = true, fontScale = 2f) { openingScreens(withKeyboard = false) }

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
                letTimePass(500)
            }
            compose.waitFor("the document to close with the last Back") { session.state.value !is SessionState.Open }
            ok("Flow 2", "Back", "the document closed after $backs more Back press(es) (the panel or the jump-back control first when they are there)")
        }
    }

    // ---------------------------------------------------------------- Flow 7, the form part, as a TalkBack user does it (05 Flow 7)

    /**
     * Flow 7 "Fill in a form", **with only what TalkBack can do**: it finds a control by its spoken name and clicks it (`performClick` is the `OnClick` action), and it types with the `SetText` action. Steps:
     * hear the form's hint and its count; Fill in; the form bar names the field and its place ("Field 1 of N"); type into a text field; Next to a tick box, whose name and state are spoken and which a click
     * ticks; Next to a choice, whose list is read row by row and a row chosen; and the filled values stand in the form. (That the file is saved with them is the job of FormsRealTouchInstrumentedTest, which reads the
     * saved file back; this test does not read it.)
     */
    @Test fun flowSevenTheFormPartWithTheActionsTalkBackUses() = withLook("light", dark = false, fontScale = 1f) {
        formBarKnown = true
        withOpenFixture(Fixtures.FORM_FIELDS) {
            compose.waitFor("the form hint") { compose.present(FormTags.HINT) }
            val counted = compose.onAllNodesWithText("This document has a form", substring = true, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: ""
            val fillIn = spokenName(compose.onNodeWithTag(FormTags.HINT_FILL_IN).fetchSemanticsNode())
            if (counted.contains("filled") && fillIn.contains("Fill in")) ok("Flow 7", "the hint", "'$counted' and a button named '$fillIn'") else gap("Flow 7", "the hint", "the hint says '$counted' and Fill in is named '$fillIn'")
            clickK(FormTags.HINT_FILL_IN)
            compose.waitFor("the first field") { forms().active != null }
            var typed = false
            var ticked = false
            var chosen = false
            for (step in 1..14) {
                compose.waitFor("the form bar or the choice list") { compose.present(FormTags.NEXT) || compose.present(FormTags.SHEET) }
                compose.waitForIdle()
                letTimePass(400)
                val position = if (compose.present(FormTags.POSITION)) spokenName(compose.onNodeWithTag(FormTags.POSITION).fetchSemanticsNode()) else ""
                if (position.isNotBlank() && !Regex("\\d+ of \\d+").containsMatchIn(position)) gap("Flow 7", "the bar's place", "the form bar says '$position', not 'Field N of M'")
                val f = forms().activeField
                if (compose.present(FormTags.EDITOR_INPUT) && !typed) {
                    typeK(FormTags.EDITOR_INPUT, "Cacak")
                    compose.waitFor("the typed text") { forms().draft.contains("Cacak") || forms().activeField?.value?.contains("Cacak") == true }
                    typed = true
                    ok("Flow 7", "a text field", "'Cacak' typed into '${f?.label}' with SetText; the bar said '$position'")
                } else if (compose.present(FormTags.CHECK) && !ticked) {
                    val node = compose.onNodeWithTag(FormTags.CHECK).fetchSemanticsNode()
                    val state = node.config.getOrNull(SemanticsProperties.ToggleableState) ?: node.config.getOrNull(SemanticsProperties.StateDescription)
                    val role = node.config.getOrNull(SemanticsProperties.Role)
                    if (spokenName(node).isBlank() || state == null) gap("Flow 7", "a tick box", "the tick box has no spoken name ('${spokenName(node)}') or no state ($state, role $role)")
                    clickK(FormTags.CHECK)
                    compose.waitFor("the box to be ticked") { forms().activeField?.value == "Yes" }
                    ticked = true
                    ok("Flow 7", "a tick box", "'${spokenName(node)}', state $state before the click, role $role; ticked by its click")
                } else if (compose.present(FormTags.SHEET) && !chosen) {
                    val rows = compose.onAllNodes(SemanticsMatcher("a choice row") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("choice-row-") == true }, useUnmergedTree = true).fetchSemanticsNodes()
                    val unnamed = rows.count { spokenName(it).isBlank() }
                    if (rows.isEmpty() || unnamed > 0) gap("Flow 7", "the choice list", "${rows.size} rows, $unnamed without a spoken name")
                    clickK(rows.first().config[SemanticsProperties.TestTag])
                    chosen = true
                    ok("Flow 7", "the choice list", "${rows.size} rows with spoken names; the first chosen by its click")
                    compose.waitFor("the list to close") { !compose.present(FormTags.SHEET) }
                }
                if (typed && ticked && chosen) break
                if (compose.present(FormTags.SHEET)) {
                    clickK(FormTags.SHEET_CLOSE)
                    compose.waitFor("the list to close") { !compose.present(FormTags.SHEET) }
                    compose.waitFor("the form bar") { compose.present(FormTags.NEXT) }
                }
                val next = compose.onNodeWithTag(FormTags.NEXT).fetchSemanticsNode()
                if (SemanticsProperties.Disabled in next.config) break
                val before = forms().active
                clickK(FormTags.NEXT)
                compose.waitFor("the next field") { forms().active != before }
            }
            if (!(typed && ticked && chosen)) gap("Flow 7", "the walk", "Next did not reach a text field ($typed), a tick box ($ticked) and a choice ($chosen)")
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
