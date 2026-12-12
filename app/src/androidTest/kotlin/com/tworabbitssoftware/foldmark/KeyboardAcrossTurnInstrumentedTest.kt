// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.feature.forms.FormTags
import com.tworabbitssoftware.foldmark.feature.forms.FormsController
import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRowId
import com.tworabbitssoftware.foldmark.feature.recovery.SaveCopyTags
import com.tworabbitssoftware.foldmark.feature.search.SearchTags
import com.tworabbitssoftware.foldmark.feature.settings.SettingsTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTags
import com.tworabbitssoftware.foldmark.feature.sign.SignTarget
import com.tworabbitssoftware.foldmark.feature.viewer.MenuTags
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * K10: **after a turn (or a fold) a text field that had the focus with the keyboard showing gets the keyboard back by itself, at any text size**; a keyboard that was put away stays away. At 200 % text on a
 * phone held sideways the system sometimes took the keyboard into its full-screen mode while the new window had no text field yet, and it then closed itself: the person had to tap the field again
 * (tk-6462d28dae85). Every text field of the app is turned here, at 200 % text (the size that showed it; a run can give another, `-e k10TextSize 1.0`), the password question always at both. "The keyboard is
 * up" is the system's own word for it (`dumpsys input_method`: shown, not full screen) with an input-method window standing on the screen.
 */
@RunWith(AndroidJUnit4::class)
class KeyboardAcrossTurnInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val environment = SystemBarsEnvironment()
    private var fontScale = ""

    @Before fun setUp() {
        DeviceKind.assumeEmulator("turns the screen and sets the text size (both put back)")
        resetApp(compose)
        KeyboardProbe.ask(null) // the list of windows, for the keyboard's own
        fontScale = RealTouch.shell("settings get system font_scale").trim()
        environment.begin()
    }

    @After fun tearDown() {
        try {
            environment.end()
        } finally {
            RealTouch.shell(if (fontScale.isEmpty() || fontScale == "null") "settings delete system font_scale" else "settings put system font_scale $fontScale")
            resetApp(compose)
        }
    }

    /** The text size of every test that is not about one size: 200 %, the size that showed the fault, or what the run was given (`-e k10TextSize 1.0`). */
    private val usualSize = InstrumentationRegistry.getArguments().getString("k10TextSize") ?: "2.0"

    private fun textSize(scale: String) {
        RealTouch.shell("settings put system font_scale $scale")
        Thread.sleep(1_000)
    }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, millis: Long = 40_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(millis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what; ${keyboardWords()}", e)
        }
    }

    private fun keyboardWords(): String {
        val dump = RealTouch.shell("dumpsys input_method")
        val flags = Regex("""(mInputShown|mIsFullscreen)=(true|false)""").findAll(dump).map { it.value }.distinct().joinToString(" ")
        val tops = runCatching { instrumentation.uiAutomation.windows }.getOrDefault(emptyList()).filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }.map { android.graphics.Rect().also(it::getBoundsInScreen).top }
        return "$flags, input-method windows' tops $tops"
    }

    private fun keyboardUp(): Boolean = keyboardWords().let { it.contains("mInputShown=true") && !it.contains("mIsFullscreen=true") && Regex("""tops \[([1-9]\d*)""").containsMatchIn(it) }

    private fun focused(tag: String) = runCatching { compose.onNodeWithTag(tag).assertIsFocused() }.isSuccess

    /** The keyboard up on the field [tag]: tapped when it did not come by itself. */
    private fun keyboardOn(tag: String) {
        waitFor("the field $tag") { present(tag) }
        if (!waitedFor(3_000) { keyboardUp() }) {
            runCatching { compose.onNodeWithTag(tag).performScrollTo() }
            compose.onNodeWithTag(tag).performClick()
        }
        waitFor("the keyboard on $tag", 20_000) { keyboardUp() && focused(tag) }
        Thread.sleep(1_000)
    }

    private fun waitedFor(millis: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.uptimeMillis() + millis
        while (SystemClock.uptimeMillis() < end) {
            compose.waitForIdle()
            if (condition()) return true
            Thread.sleep(150)
        }
        return false
    }

    private fun resumed(): android.app.Activity? {
        var found: android.app.Activity? = null
        instrumentation.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull() }
        return found
    }

    /** The screen is turned ([sideways] or back upright); the field [tag] of the window built for it is there. */
    private fun turn(tag: String, sideways: Boolean = true) {
        val old = resumed()
        instrumentation.uiAutomation.setRotation(if (sideways) android.app.UiAutomation.ROTATION_FREEZE_90 else android.app.UiAutomation.ROTATION_FREEZE_0)
        waitFor("the turned screen") { resumed().let { it != null && it !== old } }
        Thread.sleep(500)
        waitFor("the field $tag after the turn") { runCatching { present(tag) }.getOrDefault(false) }
    }

    /** What the field [tag] shows (a password as dots) and where its cursor is. */
    private fun written(tag: String): Pair<String, Int> {
        val config = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        return (config.getOrNull(SemanticsProperties.EditableText)?.text ?: "") to (config.getOrNull(SemanticsProperties.TextSelectionRange)?.end ?: -1)
    }

    /** Types [text] on the keyboard's own path and returns what the field [tag] shows once it has taken it. */
    private fun type(tag: String, text: String): Pair<String, Int> {
        val length = written(tag).first.length
        RealTouch.shell("input text $text")
        waitFor("'$text' in $tag", 10_000) { written(tag).first.length >= length + text.length }
        Thread.sleep(500)
        return written(tag)
    }

    /**
     * Something is typed, the screen is turned (or [change]d some other way that builds the window again): the keyboard is back within a few seconds and is still there afterwards (it must not close itself), what was typed is there, and the next letter goes where the
     * cursor was.
     */
    private fun theKeyboardComesBack(tag: String, change: () -> Unit = { turn(tag) }) {
        keyboardOn(tag)
        val before = type(tag, "12")
        change()
        val back = waitedFor(5_000) { keyboardUp() }
        assertTrue("the keyboard is back after the turn (${keyboardWords()})", back)
        Thread.sleep(3_000)
        compose.waitForIdle()
        assertTrue("and it is still there 3 s later (${keyboardWords()})", keyboardUp())
        assertTrue("the field still has the focus", focused(tag))
        assertEquals("the text and the cursor after the turn", before, written(tag))
        val after = type(tag, "3")
        val (text, cursor) = before
        assertEquals("what is typed after the turn goes where the cursor was", (text.take(cursor) + after.first.getOrElse(cursor) { '?' } + text.drop(cursor)) to cursor + 1, after)
    }

    /**
     * The keyboard put away with Back before a turn stays away after it, and after the turn back. The field still has the focus, and keys typed on a real keyboard still arrive; a tap on the field then brings
     * the keyboard.
     */
    private fun aKeyboardPutAwayStaysAway(tag: String, byScreenReader: Boolean = false) {
        keyboardOn(tag)
        RealTouch.shell("input keyevent KEYCODE_BACK")
        waitFor("the keyboard to go away", 10_000) { !keyboardUp() }
        Thread.sleep(1_000)
        waitFor("the field still there after Back") { present(tag) }
        for (sideways in listOf(true, false)) {
            turn(tag, sideways)
            Thread.sleep(4_000)
            compose.waitForIdle()
            assertFalse("a keyboard that was put away does not come back by itself (sideways: $sideways; ${keyboardWords()})", keyboardUp())
        }
        assertTrue("the field still has the focus", focused(tag))
        type(tag, "3")
        assertFalse("and typing on a real keyboard brings none up (${keyboardWords()})", keyboardUp())
        runCatching { compose.onNodeWithTag(tag).performScrollTo() }
        if (byScreenReader) compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) else compose.onNodeWithTag(tag).performClick()
        waitFor("the keyboard after a tap on $tag", 20_000) { keyboardUp() }
    }

    // ---------------------------------------------------------------- a foldable

    /** The device states, as (identifier, name), from `cmd device_state print-states`. */
    private fun deviceStates(): List<Pair<Int, String>> =
        Regex("identifier=(\\d+)[^\\n]*?name='?([A-Z_]+)'?").findAll(RealTouch.shell("cmd device_state print-states")).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()

    private fun wake() {
        repeat(2) {
            RealTouch.shell("input keyevent KEYCODE_WAKEUP")
            RealTouch.shell("wm dismiss-keyguard")
            Thread.sleep(800)
        }
    }

    /** Typed on the cover screen of a folded phone, then opened: the keyboard comes along. Closing a foldable puts it to sleep, so unfolding is the change a person makes while typing. */
    @Test fun unfoldingWhileTypingKeepsTheKeyboard() {
        val states = deviceStates()
        val closed = states.firstOrNull { it.second.contains("CLOSED") }?.first
        val opened = states.firstOrNull { it.second == "OPENED" }?.first
        assumeTrue("this device cannot fold: $states", closed != null && opened != null)
        textSize(usualSize)
        try {
            RealTouch.shell("cmd device_state state $opened")
            wake()
            password {
                // closed and woken, as a person would: the app comes back to the front on the cover screen
                RealTouch.shell("cmd device_state state $closed")
                Thread.sleep(1_200)
                wake()
                bringAppBack()
                waitFor("the question on the cover screen") { runCatching { present(OpeningTags.PASSWORD_DIALOG) }.getOrDefault(false) }
                theKeyboardComesBack(OpeningTags.PASSWORD_FIELD) {
                    RealTouch.shell("cmd device_state state $opened")
                    // opening does not always build the Activity again, so it is the big screen that is waited for
                    waitFor("the unfolded window") { (resumed()?.resources?.configuration?.smallestScreenWidthDp ?: 0) >= 600 }
                    Thread.sleep(1_000)
                    waitFor("the field after unfolding") { runCatching { present(OpeningTags.PASSWORD_FIELD) }.getOrDefault(false) }
                }
            }
        } finally {
            RealTouch.shell("cmd device_state state reset")
            wake()
        }
    }

    /** The Activity that is already there, brought to the front when the fold left something else there (REORDER_TO_FRONT: never a second one on top of it). */
    private fun bringAppBack() {
        val top = RealTouch.shell("dumpsys activity activities").lines().firstOrNull { "topResumedActivity" in it }.orEmpty()
        if ("${app().packageName}/.MainActivity" in top) return
        RealTouch.shell("am start -f 0x20000 -n ${app().packageName}/.MainActivity")
        Thread.sleep(1_000)
    }

    // ---------------------------------------------------------------- how each field is reached

    private fun withFixture(name: String, block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(openIntent(name)).use { block() }
    }

    private fun withDocument(pages: Int = 4, block: () -> Unit) {
        val provider = DeviceProvider(instrumentation.targetContext, "normal", TestPdf.build(pages = pages), displayName = "Cacak.pdf")
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { present(ViewerTags.page(0)) }
            waitFor("the document") { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open }
            block()
        }
    }

    private fun password(block: () -> Unit) = withFixture(Fixtures.PASSWORD_USER) {
        waitFor("the password question") { present(OpeningTags.PASSWORD_DIALOG) }
        block()
    }

    private fun search(block: () -> Unit) = withDocument {
        waitFor("the search button") { present(SearchTags.BUTTON) }
        compose.onNodeWithTag(SearchTags.BUTTON).performClick()
        block()
    }

    private fun goToPage(block: () -> Unit) = withDocument {
        waitFor("the page pill") { present(NavigationTags.PILL) }
        compose.onNodeWithTag(NavigationTags.PILL).performClick()
        block()
    }

    private fun saveACopy(block: () -> Unit) = withDocument {
        waitFor("the menu button") { present(MenuTags.BUTTON) }
        compose.onNodeWithTag(MenuTags.BUTTON).performClick()
        waitFor("the menu's row") { present(MenuTags.row(DocumentMenuRowId.SaveACopy)) }
        compose.onNodeWithTag(MenuTags.row(DocumentMenuRowId.SaveACopy)).performClick()
        block()
    }

    private fun settings(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("Home") { present(com.tworabbitssoftware.foldmark.feature.home.HomeTags.SCREEN) }
            compose.onNodeWithTag(com.tworabbitssoftware.foldmark.feature.home.HomeTags.SETTINGS).performClick()
            waitFor("Settings") { present(SettingsTags.SCREEN) }
            runCatching { compose.onNodeWithTag(SettingsTags.AUTHOR_NAME_INPUT, useUnmergedTree = true).performScrollTo() }
            block()
        }
    }

    private fun signingByName(block: () -> Unit) = withFixture(Fixtures.PLAIN_TEXT) {
        waitFor("the first page") { present(ViewerTags.page(0)) }
        instrumentation.runOnMainSync { app().signing.open(SignTarget("page 1")) }
        waitFor("the Type tab") { present(SignTags.TAB_TYPE) }
        runCatching { compose.onNodeWithTag(SignTags.TAB_TYPE).performScrollTo() }
        compose.onNodeWithTag(SignTags.TAB_TYPE).performClick()
        block()
    }

    private fun forms(): FormsController {
        var found: FormsController? = null
        instrumentation.runOnMainSync { found = app().formsOf(MAIN_WINDOW, app().sessions.peek(MAIN_WINDOW)!!).controller }
        return found!!
    }

    /** The form's fields are stepped through until [until] is on the screen. */
    private fun form(until: String, block: () -> Unit) = withFixture(Fixtures.FORM_FIELDS) {
        waitFor("the first page") { present(ViewerTags.page(0)) }
        waitFor("the forms") { forms().loaded }
        waitFor("Fill in") { present(FormTags.HINT_FILL_IN) }
        compose.onNodeWithTag(FormTags.HINT_FILL_IN).performClick()
        waitFor("a field") { forms().active != null }
        for (step in 1..14) {
            Thread.sleep(1_000)
            compose.waitForIdle()
            if (present(until)) break
            val before = forms().active
            val controller = forms()
            instrumentation.runOnMainSync { kotlinx.coroutines.MainScope().launch { controller.next() } }
            waitFor("the next field") { forms().active != before }
        }
        block()
    }

    // ---------------------------------------------------------------- the password question

    @Test fun thePasswordQuestionKeepsItsKeyboardAcrossATurnAt200() {
        textSize("2.0")
        password { theKeyboardComesBack(OpeningTags.PASSWORD_FIELD) }
    }

    @Test fun thePasswordQuestionKeepsItsKeyboardAcrossATurnAt100() {
        textSize("1.0")
        password { theKeyboardComesBack(OpeningTags.PASSWORD_FIELD) }
    }

    @Test fun aPasswordKeyboardPutAwayStaysAwayAcrossATurnAt200() {
        textSize("2.0")
        password { aKeyboardPutAwayStaysAway(OpeningTags.PASSWORD_FIELD) }
    }

    @Test fun aPasswordKeyboardPutAwayStaysAwayAcrossATurnAt100() {
        textSize("1.0")
        password { aKeyboardPutAwayStaysAway(OpeningTags.PASSWORD_FIELD) }
    }

    @Test fun aSearchKeyboardPutAwayStaysAwayAcrossATurn() {
        textSize(usualSize)
        search { aKeyboardPutAwayStaysAway(SearchTags.FIELD) }
    }

    @Test fun aFormEditorsKeyboardPutAwayStaysAwayAcrossATurn() {
        textSize(usualSize)
        form(FormTags.EDITOR_INPUT) { aKeyboardPutAwayStaysAway(FormTags.EDITOR_INPUT) }
    }

    @Test fun aGoToPageKeyboardPutAwayStaysAwayAcrossATurn() {
        textSize(usualSize)
        goToPage { aKeyboardPutAwayStaysAway(NavigationTags.GO_FIELD) }
    }

    @Test fun whatIsTypedAfterAWrongPasswordIsKeptAcrossATurn() {
        textSize(usualSize)
        password {
            keyboardOn(OpeningTags.PASSWORD_FIELD)
            type(OpeningTags.PASSWORD_FIELD, "zz")
            RealTouch.shell("input keyevent KEYCODE_ENTER")
            waitFor("the wrong password to be said and the field emptied") { written(OpeningTags.PASSWORD_FIELD).first.isEmpty() }
            theKeyboardComesBack(OpeningTags.PASSWORD_FIELD)
        }
    }

    /** A field that does not take the focus by itself keeps it just the same, and keeps its keyboard away; a screen reader's activation brings it. */
    @Test fun saveACopysNameKeyboardPutAwayStaysAwayAcrossATurn() {
        textSize(usualSize)
        saveACopy { aKeyboardPutAwayStaysAway(SaveCopyTags.NAME, byScreenReader = true) }
    }

    // ---------------------------------------------------------------- every other text field, at 200 %

    @Test fun searchKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        search { theKeyboardComesBack(SearchTags.FIELD) }
    }

    @Test fun goToPageKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        goToPage { theKeyboardComesBack(NavigationTags.GO_FIELD) }
    }

    @Test fun theFormsTextEditorKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        form(FormTags.EDITOR_INPUT) { theKeyboardComesBack(FormTags.EDITOR_INPUT) }
    }

    @Test fun aChoiceListsOwnValueKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        form(FormTags.SHEET_OWN) {
            compose.onNodeWithTag(FormTags.SHEET_OWN).performScrollTo().performClick()
            theKeyboardComesBack(FormTags.SHEET_OWN_INPUT)
        }
    }

    /** A hardware keyboard's key press, as the window gets it: down and up, with Shift held when [shift]. */
    private fun key(code: Int, shift: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        val meta = if (shift) android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON else 0
        for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
            instrumentation.sendKeySync(android.view.KeyEvent(now, now, action, code, 0, meta, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD))
        }
        compose.waitForIdle()
    }

    /** The test tags of the focused node and of what holds it, nearest first. */
    private fun focusedTags(): List<String> {
        val node = compose.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().lastOrNull() ?: return emptyList()
        return generateSequence(node) { it.parent }.mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }.toList()
    }

    /** The pick list's keys after a turn (known issue K4 with K10): the own answer has the focus again, Tab and Shift+Tab move on from it and stay in the list, and Escape closes the list only. */
    @Test fun afterATurnTheOwnAnswerHasTheFocusAgainAndTabStaysInThePickList() {
        textSize(usualSize)
        form(FormTags.SHEET_OWN) {
            compose.onNodeWithTag(FormTags.SHEET_OWN).performScrollTo().performClick()
            theKeyboardComesBack(FormTags.SHEET_OWN_INPUT)
            val field = forms().active?.value
            val reached = LinkedHashSet<String>()
            for (shift in listOf(false, true)) {
                repeat(10) { step ->
                    key(android.view.KeyEvent.KEYCODE_TAB, shift)
                    val tags = focusedTags()
                    assertTrue("${if (shift) "Shift+Tab" else "Tab"} ${step + 1}: the focus is in the pick list, not at $tags", FormTags.SHEET in tags)
                    reached += tags.first()
                }
            }
            assertTrue("the keys go on from the own answer, round the list: $reached", reached.containsAll(listOf(FormTags.SHEET_CLOSE, FormTags.SHEET_DONE, FormTags.SHEET_OWN_INPUT)))
            val keyboardWasUp = keyboardUp()
            key(android.view.KeyEvent.KEYCODE_ESCAPE)
            if (!waitedFor(3_000) { !present(FormTags.SHEET) }) {
                // on Android 10 and 14 (not on 17) the on-screen keyboard takes the first Escape to put itself away, as it does a Back, and the app never sees it: the list closes with the next
                assertTrue("an Escape that left the list open was the on-screen keyboard's, which it put away (${keyboardWords()})", keyboardWasUp && !keyboardUp())
                key(android.view.KeyEvent.KEYCODE_ESCAPE)
            }
            waitFor("the list to close") { !present(FormTags.SHEET) && present(FormTags.BAR) }
            assertEquals("the field is still the one being filled", field, forms().active?.value)
            assertTrue("the document is still open", app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Open)
        }
    }

    /**
     * A Tab pressed as soon as the turned screen has the own answer back is the person's own: the field is not taken back (the keyboard is still on its way then, so the field is still being looked after).
     * The case is builder-2's.
     */
    @Test fun aTabRightAfterATurnIsNotUndone() {
        textSize(usualSize)
        form(FormTags.SHEET_OWN) {
            compose.onNodeWithTag(FormTags.SHEET_OWN).performScrollTo().performClick()
            keyboardOn(FormTags.SHEET_OWN_INPUT)
            turn(FormTags.SHEET_OWN_INPUT)
            waitFor("the own answer with the focus again") { focused(FormTags.SHEET_OWN_INPUT) }
            key(android.view.KeyEvent.KEYCODE_TAB)
            val moved = focusedTags()
            assertTrue("Tab left the own answer for another control of the list: $moved", FormTags.SHEET in moved && FormTags.SHEET_OWN_INPUT !in moved)
            Thread.sleep(3_000)
            compose.waitForIdle()
            assertEquals("and stays there", moved, focusedTags())
        }
    }

    /**
     * **Back right after a turn puts the keyboard away, and it stays away** (NIT-2 of rq-c4cd3c1becf4): the keyboard that has just come back is the person's to dismiss. The Back goes to the keyboard, so the app
     * gets no key from it. Three turns, so that one lucky moment is not enough to pass.
     */
    @Test fun aKeyboardPutAwayRightAfterATurnStaysAway() {
        textSize(usualSize)
        search {
            for (sideways in listOf(true, false, true)) {
                keyboardOn(SearchTags.FIELD)
                turn(SearchTags.FIELD, sideways)
                waitFor("the keyboard back after the turn (sideways: $sideways)", 20_000) { keyboardUp() && focused(SearchTags.FIELD) }
                Thread.sleep(600) // as soon as a person could: the keyboard has stood a moment, and is still being looked after
                RealTouch.shell("input keyevent KEYCODE_BACK")
                waitFor("the keyboard to go away", 10_000) { !keyboardUp() }
                Thread.sleep(4_000)
                compose.waitForIdle()
                assertFalse("put away right after the turn, it stays away (sideways: $sideways; ${keyboardWords()})", keyboardUp())
            }
        }
    }

    @Test fun saveACopysNameKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        saveACopy { theKeyboardComesBack(SaveCopyTags.NAME) }
    }

    @Test fun theAuthorsNameInSettingsKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        settings { theKeyboardComesBack(SettingsTags.AUTHOR_NAME_INPUT) }
    }

    @Test fun theTypedSignaturesNameKeepsItsKeyboardAcrossATurn() {
        textSize(usualSize)
        signingByName { theKeyboardComesBack(SignTags.NAME) }
    }
}
