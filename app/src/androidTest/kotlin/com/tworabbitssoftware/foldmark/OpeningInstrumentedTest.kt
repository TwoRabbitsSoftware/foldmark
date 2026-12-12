// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.os.Process
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tworabbitssoftware.foldmark.core.model.DocumentId
import com.tworabbitssoftware.foldmark.core.model.EditOp
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.data.files.DocumentDirs
import com.tworabbitssoftware.foldmark.data.files.DocumentIdentity
import com.tworabbitssoftware.foldmark.engine.api.CannotOpenReason
import com.tworabbitssoftware.foldmark.engine.api.TileRequest
import com.tworabbitssoftware.foldmark.feature.home.HomeTags
import com.tworabbitssoftware.foldmark.feature.viewer.OpeningTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.FixtureProvider
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-7: every way a file can open or fail to open, through the app's own screens: the password (D-01), a damaged file and the repaired hint, a file that cannot
 * open (D-04), an extreme page shape, and that the password is never written to disk.
 */
@RunWith(AndroidJUnit4::class)
class OpeningInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    /** A test that hangs fails after 5 minutes with the stack of where it hangs, instead of holding the shared emulator for ever. */
    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private companion object {
        /** How long the soft keyboard's top must stand still before keys are sent after a turn (the keyboard starts again for the new shape of the window, which took under a second here). */
        const val KEYBOARD_STILL_MILLIS = 1_500L
    }


    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun launch(name: String, fromHome: Boolean = false): ActivityScenario<MainActivity> {
        val intent = openIntent(name).putExtra(MainActivity.EXTRA_DEBUG_OPENED_FROM_HOME, fromHome)
        return ActivityScenario.launch<MainActivity>(intent)
    }

    /** Waits; when it times out, the failure carries the semantics tree and the session's state, so a failed run says what was on the screen. */
    private fun waitFor(timeoutMillis: Long = 20_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val tree = runCatching { compose.onRoot(useUnmergedTree = true).printToString(3000) }.getOrDefault("(no tree)")
            tree.chunked(900).forEachIndexed { i, part -> android.util.Log.e("TREE", "$i: $part") }
            throw AssertionError("${e.message}; session=${app().sessions.peek(MAIN_WINDOW)?.state?.value} :: ${tree.take(400)}", e)
        }
    }

    /**
     * Waits for the note that says the password was wrong. **When it does not come, the message says why** (the reviewer's own fold failure, rq-c498d452128d: the 20 s wait ended with `session=NeedsPassword(wrong=false)`, so the typed
     * password never reached the field or was never submitted): what the field holds, whether it has the focus, whether Open is there and usable, whether the card is still up, and how many times Open was tapped.
     */
    private fun waitForTheWrongPasswordNote() {
        try {
            compose.waitUntil(20_000) { present(OpeningTags.PASSWORD_WRONG) }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("no note about the wrong password came in 20 s: ${whatTheCardShows()}", e)
        }
    }

    /** What the password card shows now: the field's text and focus, Open's state, and the session's state; for a failure message. */
    private fun whatTheCardShows(): String = runCatching {
        val field = compose.onAllNodesWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNodes().firstOrNull()
        val open = compose.onAllNodesWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNodes().firstOrNull()
        val typed = field?.config?.let { c -> if (androidx.compose.ui.semantics.SemanticsProperties.EditableText in c) c[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text else null }
        val focused = field?.config?.let { c -> if (androidx.compose.ui.semantics.SemanticsProperties.Focused in c) c[androidx.compose.ui.semantics.SemanticsProperties.Focused] else null }
        val openState = open?.config?.let { c -> if (androidx.compose.ui.semantics.SemanticsProperties.Disabled in c) "disabled" else "enabled" }
        "the card is ${if (present(OpeningTags.PASSWORD_DIALOG)) "up" else "gone"}; the field holds ${typed?.length ?: "(no field)"} letters, focus=$focused; Open is ${openState ?: "not there"}; the session is ${app().sessions.peek(MAIN_WINDOW)?.state?.value}"
    }.getOrElse { "(the card could not be read: $it)" }

    private fun present(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private val session get() = app().sessions.peek(MAIN_WINDOW)!!

    /**
     * Types the password and presses Open **through the button's own click action, not at a place on the screen**: none of the tests that call this is about the finger (those press Open with [RealTouch]).
     * The text goes into the field without the keyboard, so this can run while the keyboard is still on its way (the first one of a fresh phone took 2 to 5 s), and the card moves when it comes: a touch aimed
     * at where Open was can then miss (tk-48aeec3743c7). A person types on the keyboard, so for a person it is already there.
     */
    private fun typePassword(text: String) {
        compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).performTextInput(text)
        compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).assertIsEnabled().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
    }

    /**
     * The card scrolls (at a large text size it must, to give the field room), so a test that scrolled it to a title or a sentence has the field and Open outside the card's window, and a tap there lands nowhere. This brings them
     * back into view, as a person would, before [typePassword]. Nothing moves when they are in view already. Only the tests that scroll the card call it.
     */
    private fun scrollToTheFieldAndOpen() {
        compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).performScrollTo()
        compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).performScrollTo()
    }

    /** One node of the PLATFORM's accessibility tree (`AccessibilityNodeInfo`: what TalkBack reads), with what the check needs. */
    private class PlatformNode(val text: String?, val description: String?, val error: String?, val editable: Boolean, val live: Boolean, val liveAncestor: Boolean) {
        override fun toString() = "text='$text' desc='$description' error='$error' editable=$editable live=$live liveAncestor=$liveAncestor"
    }

    /** Every window the platform lists (UiAutomation.windows): its kind, layer, whether it is the one in front and the one with the focus, its title and what its tree starts with. For a failure message. */
    private fun windowsDump(): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return try {
            automation.windows.joinToString("; ") { w ->
                val root = w.root
                "[id=${w.id} display=${if (android.os.Build.VERSION.SDK_INT >= 30) w.displayId else 0} type=${w.type} layer=${w.layer} active=${w.isActive} focused=${w.isFocused} title='${w.title}' package=${root?.packageName} children=${root?.childCount} bounds=${android.graphics.Rect().also { r -> w.getBoundsInScreen(r) }}]"
            }
        } catch (e: Exception) {
            "the windows could not be listed: $e"
        }
    }

    /** The platform's accessibility tree of the window in front (`UiAutomation.rootInActiveWindow`, as TalkBack gets it), as a flat list of the nodes that carry any text, description, error or live region. */
    private fun platformTree(): List<PlatformNode> {
        val out = ArrayList<PlatformNode>()
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, liveAbove: Boolean) {
            if (n == null) return
            val live = n.liveRegion != 0
            val text = n.text?.toString()
            val desc = n.contentDescription?.toString()
            val error = n.error?.toString()
            if (text != null || desc != null || error != null || live) out += PlatformNode(text, desc, error, n.isEditable, live, liveAbove)
            for (i in 0 until n.childCount) walk(n.getChild(i), liveAbove || live)
        }
        // A UiAutomation connected just now (the first test of a run to read the tree) sees no window for a moment, and the tree read was empty (pdf-phone-360, tk-15c0ffe8c8d6): wait for one, up to 5 s
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        var root = automation.rootInActiveWindow
        val end = android.os.SystemClock.uptimeMillis() + 5_000
        while (root == null && android.os.SystemClock.uptimeMillis() < end) {
            Thread.sleep(100)
            root = automation.rootInActiveWindow
        }
        walk(root, false)
        return out
    }

    /**
     * D-01 NIT-1, **what TalkBack reads after a wrong password**: the reason is ONE error, on the field, and it is the full message (not Compose's generic "Invalid input"); the words "Wrong password" are
     * heard once more only as the live note. It reads **two trees**, and says which for each part (the reviewer's NIT-1 on the D-01 NITs, `tk-654eec594b3e`):
     *
     * 1. **The PLATFORM's accessibility tree** (`UiAutomation.rootInActiveWindow`: `AccessibilityNodeInfo`, **what TalkBack really gets**): exactly one node has an error; it is the editable field; it says the whole
     *    reason. The note: where it lies inside the visible content (above the keyboard, below the bars) the words "Wrong password" are in this tree once, and that node is a live region (or inside one). **Where
     *    the note is scrolled out of the content** (Android 10 sideways with the keyboard up: the card scrolls the note off the top) **Compose's own tree still has it but the platform tree does not**: the
     *    check then says so in its log and passes on the field's error alone. It does not fail for the missing note, and does not count it as heard.
     * 2. **Compose's merged semantics tree** (what the Compose test rule reads, richer than the platform's): the same one error, on the field, with the whole reason; and the note's structure (the text inside the
     *    live row, which is a live region). This part cannot tell what is on the screen: it has the note even where the platform tree does not.
     *
     * The platform tree is checked FIRST, so that a failure says what TalkBack would have heard.
     */
    private fun assertTheReasonIsHeardOnce(scenario: ActivityScenario<MainActivity>) {
        val full = "Wrong password. Check it and try again. Passwords are case-sensitive."
        // 1. the platform tree
        val platform = platformTree()
        val platformErrors = platform.filter { it.error != null }
        // what the platform sees, said when it is not the one error: every window (which one is in front, which has the focus) and the first nodes of the tree that was read
        val seen = if (platformErrors.size == 1) "" else " -- the windows: ${windowsDump()} -- the tree read (${platform.size} nodes): ${platform.take(12)}"
        assertEquals("PLATFORM tree: exactly one node carries an error (found $platformErrors)$seen", 1, platformErrors.size)
        assertTrue("PLATFORM tree: the error is on the editable field (${platformErrors.single()})", platformErrors.single().editable)
        assertEquals("PLATFORM tree: the error says the whole reason", full, platformErrors.single().error)
        val platformSaying = platform.filter { it.error == null && (it.text?.contains("Wrong password") == true || it.description?.contains("Wrong password") == true) }
        val note = compose.onNodeWithTag(OpeningTags.PASSWORD_WRONG).fetchSemanticsNode()
        val noteTop = note.positionOnScreen.y.toInt()
        val noteBottom = noteTop + note.size.height
        val contentTop = contentTopOf(scenario)
        val contentBottom = keyboardTop() ?: android.content.res.Resources.getSystem().displayMetrics.heightPixels
        val where = when {
            noteTop >= contentTop && noteBottom <= contentBottom -> "inside"
            noteBottom <= contentTop || noteTop >= contentBottom -> "outside"
            else -> "partly"
        }
        android.util.Log.i("D01-PLATFORM-TREE", "the live note is $where the visible content ($noteTop..$noteBottom against $contentTop..$contentBottom); the platform tree has 'Wrong password' in ${platformSaying.size} node(s): $platformSaying")
        when (where) {
            "inside" -> {
                assertEquals("PLATFORM tree: the note is inside the visible content, so 'Wrong password' is in the tree once, as the note (found $platformSaying)", 1, platformSaying.size)
                assertTrue("PLATFORM tree: and it is a live region (or inside one): ${platformSaying.single()}", platformSaying.single().live || platformSaying.single().liveAncestor)
            }
            "outside" -> {
                // scrolled out of the content: the platform tree does not have it; the field's error is what is heard (not a failure, and not 'heard')
                assertTrue("PLATFORM tree: the note is out of the visible content ($noteTop..$noteBottom against $contentTop..$contentBottom): it is either absent from the tree or, if present, one live node (found $platformSaying)", platformSaying.isEmpty() || (platformSaying.size == 1 && (platformSaying.single().live || platformSaying.single().liveAncestor)))
            }
            else -> assertTrue("PLATFORM tree: the note is partly in the content: at most one node, and a live one (found $platformSaying)", platformSaying.size <= 1 && platformSaying.all { it.live || it.liveAncestor })
        }
        // 2. Compose's merged tree
        val errors = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Error)).fetchSemanticsNodes()
        assertEquals("COMPOSE tree: exactly one node carries an error: ${errors.map { it.config }}", 1, errors.size)
        assertEquals("COMPOSE tree: and it says the whole reason", full, errors.single().config[androidx.compose.ui.semantics.SemanticsProperties.Error])
        assertEquals("COMPOSE tree: it is the field", errors.single().id, compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().id)
        val saying = compose.onAllNodesWithText("Wrong password", substring = true).fetchSemanticsNodes()
        assertEquals("COMPOSE tree: the words are in the tree once, as the note (found ${saying.map { it.config }})", 1, saying.size)
        assertEquals("COMPOSE tree: and that is the live note (the text inside the live row)", note.id, saying.single().parent?.id)
        assertTrue("COMPOSE tree: the note is a live region", note.config.contains(androidx.compose.ui.semantics.SemanticsProperties.LiveRegion))
    }

    /** The document's id the way the app makes it (WO-2: from the file's identity, which the registry also uses): its ledger is where the user's changes are. */
    private fun idFor(name: String): DocumentId = DocumentIdentity.idOf(DocumentIdentity.of(FixtureProvider.uriFor(app(), name).toString()))

    // ---------------------------------------------------------------- D-01

    @Test fun aProtectedFileAsksForItsPasswordBeforeAnythingOfItShowsAndTheRightPasswordOpensIt() {
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            // at a large text size the card scrolls and its title is out of view by design (PasswordLargeTextInstrumentedTest has that layout): the title is scrolled to, as a person would, and then looked at
            compose.onNodeWithText("This file needs a password").performScrollTo().assertIsDisplayed()
            scrollToTheFieldAndOpen()
            // the field has its own spoken name ("Password"), and the visible label is not read a second time on its own
            compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertContentDescriptionEquals("Password")
            assertFalse("no page and no page count behind the dialog", present(ViewerTags.page(0)) || present(ViewerTags.LIST))
            compose.checkAccessibility()
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            assertFalse("the dialog is gone", present(OpeningTags.PASSWORD_DIALOG))
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    /**
     * WO-16 round 2 (MAJ-1): the password typed with real key presses and sent with the keyboard's own Enter (Done) key, through the system's input as a person does. The keyboard of Android 10 changes the window, and a
     * window-wide setting once made the password never arrive. The keyboard's own Done key reaches the same submit as the Open button; a real tap on
     * Open with the keyboard up is `withTheKeyboardUpTheFieldAndTheOpenButtonAreOnTheScreenAboveItAndARealTapOnOpenOpensTheFile`'s (on Android 10 the keyboard once covered the card's Open button).
     */
    @Test fun thePasswordTypedWithRealKeysAndSentWithTheEnterKeyOpensTheFile() {
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            waitFor { runCatching { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused() }.isSuccess } // the dialog puts the focus in the field itself
            RealTouch.shell("input text ${Fixtures.PASSWORD}")
            waitFor { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.length == Fixtures.PASSWORD.length }
            Thread.sleep(500)
            saveScreenshot("password-before-open")
            RealTouch.shell("input keyevent KEYCODE_ENTER")
            try {
                waitFor { present(ViewerTags.page(0)) }
            } catch (e: AssertionError) {
                saveScreenshot("password-after-enter")
                throw e
            }
            assertFalse("the dialog is gone", present(OpeningTags.PASSWORD_DIALOG))
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    /** The top of the soft keyboard on the screen, in pixels, or null while there is none (the system's input-method window, read through the accessibility windows). */
    private fun keyboardTop(): Int? {
        KeyboardProbe.ask(null) // makes the list of windows available to this test
        val automation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        val window = runCatching { automation.windows }.getOrDefault(emptyList()).firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        val bounds = android.graphics.Rect()
        window.getBoundsInScreen(bounds)
        return bounds.top.takeIf { it > 0 }
    }

    /**
     * **D-01 with the keyboard up** (viewer, D-01 keyboard order): the password typed with real keys, so the soft keyboard is on the screen, and **Open is above the keyboard and a real tap on it opens the file**
     * (not the keyboard's Done key). On Android 10 the window is not resized for the keyboard, so the card was covered until it was padded by the keyboard's height (this dialog only: a window-wide soft-input
     * mode once made the password never arrive). The field is above the keyboard as well.
     */
    @Test fun withTheKeyboardUpTheFieldAndTheOpenButtonAreOnTheScreenAboveItAndARealTapOnOpenOpensTheFile() = fieldAndOpenAreInViewAboveTheKeyboard("password-open-above-keyboard")

    /**
     * **D-01 round 2, landscape** (the reviewer's probe, kept): the phone held sideways, where the window is short and the keyboard takes most of it (about 70 dp are left on Android 10, 107 dp on Android 17).
     * The field and Open must be **on the screen** (not above its top, not under the bars: the earlier check, "above the keyboard", passed for a field pushed off the screen) and above the keyboard, and a real
     * tap on Open opens the file. The rotation is put back in a `finally`.
     */
    @Test fun inLandscapeTheFieldAndTheOpenButtonAreOnTheScreenAboveTheKeyboardAndARealTapOnOpenOpensTheFile() {
        // the team's helper turns the display, checks that it really turned and waits for the Activity to be landscape (on Android 10 a "landscape" test once ran in a portrait window and passed for nothing),
        // and puts the rotation back and checks it (rule 2)
        val environment = SystemBarsEnvironment()
        environment.begin()
        try {
            environment.setLandscape(true)
            fieldAndOpenAreInViewAboveTheKeyboard("password-open-above-keyboard-landscape", environment)
        } finally {
            environment.end()
        }
    }

    /** The top of the content: the lowest of the Compose root's top, the status bar's bottom and the bottom of the action bar (the app's "Foldmark" bar: from Android 15 the content lies under it). */
    private fun contentTopOf(scenario: ActivityScenario<MainActivity>): Int {
        var covered = 0
        scenario.onActivity { activity ->
            val status = androidx.core.view.ViewCompat.getRootWindowInsets(activity.window.decorView)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars())?.top ?: 0
            val barId = activity.resources.getIdentifier("action_bar_container", "id", "android")
            val bar = if (barId != 0) activity.window.decorView.findViewById<android.view.View>(barId) else null
            val barBottom = if (bar != null && bar.isShown) IntArray(2).also { bar.getLocationOnScreen(it) }.let { it[1] + bar.height } else 0
            covered = maxOf(status, barBottom)
        }
        return maxOf(compose.onRoot().fetchSemanticsNode().positionOnScreen.y.toInt(), covered)
    }

    /** How many characters the password field holds (its text is masked, so its length is what can be compared). */
    private fun typedLength(): Int = compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.length

    /**
     * **D-01 round 3 (the reviewer's MIN-1, his probe A made a test):** the phone held sideways, the keyboard up, a WRONG password sent with the keyboard's own Enter key. Afterwards the field was cleared and
     * is red; **the person must also be told why, on the screen**: the message about the wrong password, in whatever form the layout gives it (the full note under the field, or the short text in the field
     * where the room is only 70 to 110 dp), lies in the room between the top of the content (below the bars) and the keyboard, as do the field and Open; then the right password opens the file with a real tap.
     * (The semantics still carry the full message for TalkBack: the note is in the tree even where it is out of sight.)
     */
    private fun aWrongPasswordIsExplainedOnTheScreenAndTheRightOneOpens(screenshot: String, landscape: SystemBarsEnvironment? = null) {
        launch(Fixtures.PASSWORD_USER).use { scenario ->
            landscape?.awaitOrientation(scenario)
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            waitFor { runCatching { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused() }.isSuccess }
            if (landscape != null) {
                val root = compose.onRoot().fetchSemanticsNode().size
                assertTrue("the window is wider than high (${root.width} x ${root.height}): this is the landscape case", root.width > root.height)
            }
            RealTouch.shell("input text Sabac")
            waitFor { typedLength() == 5 }
            waitFor { keyboardTop() != null }
            Thread.sleep(1_500)
            RealTouch.shell("input keyevent KEYCODE_ENTER")
            waitForTheWrongPasswordNote()
            Thread.sleep(1_500) // the card settles (the keyboard stays, the message came, the card is scrolled)
            saveScreenshot(screenshot)
            val keyboard = keyboardTop()
            val content = contentTopOf(scenario)
            fun inTheRoom(top: Int, bottom: Int) = keyboard != null && top >= content && bottom <= keyboard
            fun spanOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().let { it.positionOnScreen.y.toInt().let { top -> top to top + it.size.height } }
            assertTheReasonIsHeardOnce(scenario)
            // where the message is on the screen: the note, or (a short layout) the short text in the field (hidden from accessibility, found by its tag)
            val messages = (compose.onAllNodesWithText("Wrong password", substring = true, useUnmergedTree = true).fetchSemanticsNodes() + compose.onAllNodesWithTag(OpeningTags.PASSWORD_WRONG_SHORT, useUnmergedTree = true).fetchSemanticsNodes()).map { n -> n.positionOnScreen.y.toInt().let { it to it + n.size.height } }
            val problems = listOfNotNull(
                if (keyboard == null) "no keyboard" else null,
                if (messages.none { inTheRoom(it.first, it.second) }) "no message about the wrong password lies in the room $content..$keyboard (the messages are at $messages)" else null,
                spanOf(OpeningTags.PASSWORD_FIELD).let { if (inTheRoom(it.first, it.second)) null else "the field at $it is outside the room $content..$keyboard" },
                spanOf(OpeningTags.PASSWORD_OPEN).let { if (inTheRoom(it.first, it.second)) null else "Open at $it is outside the room $content..$keyboard" },
            )
            assertEquals("the field was cleared", 0, typedLength())
            compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused()
            // the right password, then a real tap on Open (done before the verdict, so the file is opened whatever the layout was)
            RealTouch.shell("input text ${Fixtures.PASSWORD}")
            waitFor { typedLength() == Fixtures.PASSWORD.length }
            Thread.sleep(1_000)
            RealTouch.tap(compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNode())
            waitFor { present(ViewerTags.page(0)) }
            assertTrue("after a wrong password, all of it is on the screen above the keyboard: $problems", problems.isEmpty())
        }
    }

    /**
     * **Turning the phone while the password is being typed** (the reviewer's note: proven on Android 10 only): the Activity is rebuilt by the turn and the card is composed again; what was typed stays (the
     * draft lives in the app's memory) and the rest of the password, typed after the turn, opens the file with a real tap on Open. The RUNNING Activity is turned with `UiAutomation.setRotation`, **not** with
     * `SystemBarsEnvironment.setLandscape` (that helper launches and closes a plain Activity, which ended the app's own: lesson `setlandscape-is-for-before-a-launch-and-password-text-is-masked`); the helper
     * only saves and restores the settings. The Compose root is briefly absent while the Activity is rebuilt, so it is waited for inside runCatching.
     */
    @Test fun turningThePhoneWhileTypingKeepsWhatWasTypedAndTheRestOpensTheFile() {
        val environment = SystemBarsEnvironment()
        environment.begin()
        try {
            turnWhileTypingOnce()
        } finally {
            environment.end()
        }
    }

    /**
     * Waits until the soft keyboard is on the screen and its top has not moved for [KEYBOARD_STILL_MILLIS]. **After a turn the soft keyboard starts again for the window's new shape** (at 200 % text it does not come
     * back at all until the field is tapped), and the field already has the focus meanwhile: keys sent into that gap reached the field out of order (the rest of "test-user-pw" came as "test-uers-pw", 5 of 20 runs at 200 %).
     */
    private fun awaitKeyboardStill() {
        var top: Int? = null
        var since = android.os.SystemClock.uptimeMillis()
        waitFor(30_000) {
            val now = keyboardTop()
            val at = android.os.SystemClock.uptimeMillis()
            if (now != top) {
                top = now
                since = at
            }
            now != null && at - since >= KEYBOARD_STILL_MILLIS
        }
    }

    private fun turnWhileTypingOnce() {
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            waitFor { runCatching { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused() }.isSuccess }
            val first = Fixtures.PASSWORD.take(5)
            RealTouch.shell("input text $first")
            waitFor { typedLength() == first.length }
            DeviceKind.assumeEmulator("turns the screen and holds the rotation with UiAutomation.setRotation")
            InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
            awaitTheTurnedActivityWithoutCompose()
            waitFor(40_000) {
                runCatching {
                    val root = compose.onRoot().fetchSemanticsNode().size
                    root.width > root.height && present(OpeningTags.PASSWORD_DIALOG) && typedLength() == first.length
                }.getOrDefault(false)
            }
            waitFor { runCatching { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused() }.isSuccess }
            // the keyboard does not come back by itself after a turn at 200 % text here (it does at 100 %): a person taps the field, and so does the test (a tap past the text puts the cursor at its end)
            if (keyboardTop() == null) compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).performClick()
            awaitKeyboardStill()
            RealTouch.shell("input text ${Fixtures.PASSWORD.drop(first.length)}")
            waitFor { typedLength() == Fixtures.PASSWORD.length }
            waitFor { keyboardTop() != null }
            Thread.sleep(1_000)
            // what is in the field, in order (the eye shows it; the fixture's password is not a secret): the characters typed after the turn go AFTER the ones typed before it (a restored draft once
            // put the cursor at its start, so "user-pw" went in front of "test-": a wrong password)
            compose.onNodeWithTag(OpeningTags.PASSWORD_SHOW).performClick()
            fun shownText() = compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
            // the eye reveals the text a moment after the click (a fixed 500 ms was not always enough: the dots were still there once in 14 runs): wait until it is revealed, with the reason if it is not
            waitFor(10_000) { shownText() != "•".repeat(Fixtures.PASSWORD.length) }
            val shown = shownText()
            assertEquals("what was typed before the turn and after it, in order", Fixtures.PASSWORD, shown)
            RealTouch.tap(compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNode())
            waitFor { present(ViewerTags.page(0)) }
            assertFalse("the dialog is gone", present(OpeningTags.PASSWORD_DIALOG))
        }
    }

    /**
     * **The turned Activity, found without a single Compose call** (tk-6f37556e4279). The turn rebuilds the Activity. A Compose test call made while it is being rebuilt (`onRoot().fetchSemanticsNode()` is
     * one: it first waits for Compose to be idle) can find Compose never idle: measured on api29 in the hang of this test (about 1 run in 7, also on main without WO-18): the app's window is drawn and in front,
     * **the app draws no frame for as long as the hang lasts, the test clock stands still, the main thread sleeps**, and the test thread is inside `Espresso.onIdle` 2,400 times a second, each wait returning at once
     * (the spin the idle bound stops). So the app is right (no frame loop: the window is idle) and the test must not ask Compose anything until the new Activity is there: resumed, sideways, with the window's
     * focus, and two frames of the new window drawn. In the experiment on api29 the flow without this wait hung in 2 of 18 runs and with it in 0 of 7 (the gate's 14 runs are in the task's reply).
     */
    private fun awaitTheTurnedActivityWithoutCompose() {
        val end = System.currentTimeMillis() + 40_000
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var ready = false
        var turned: android.app.Activity? = null
        while (!ready && System.currentTimeMillis() < end) {
            instrumentation.runOnMainSync {
                val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).firstOrNull { it is MainActivity }
                ready = activity != null && activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE && activity.window.decorView.hasWindowFocus()
                if (ready) turned = activity
            }
            if (!ready) Thread.sleep(100)
        }
        assertTrue("the Activity was not resumed, sideways and in focus 40 s after the turn", ready)
        awaitFramesOfTheNewWindow(turned!!)
    }

    /**
     * **Two frames of the new window, drawn** (the reviewer's NIT-1 of rq-c498d452128d: the fixed 1.5 s was a guess at "the new composition has drawn"): a draw listener on the turned Activity's decor view, a
     * redraw asked for, and the wait for it to be drawn, twice. No Compose call, and no time: the condition is the window's own frames.
     */
    private fun awaitFramesOfTheNewWindow(activity: android.app.Activity) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        repeat(2) { n ->
            val drawn = java.util.concurrent.CountDownLatch(1)
            val listener = android.view.ViewTreeObserver.OnDrawListener { drawn.countDown() }
            instrumentation.runOnMainSync {
                activity.window.decorView.viewTreeObserver.addOnDrawListener(listener)
                activity.window.decorView.invalidate()
            }
            val got = drawn.await(10, java.util.concurrent.TimeUnit.SECONDS)
            instrumentation.runOnMainSync { activity.window.decorView.viewTreeObserver.removeOnDrawListener(listener) }
            assertTrue("the turned window drew no frame within 10 s (frame ${n + 1} of 2)", got)
        }
    }

    @Test fun afterAWrongPasswordTheMessageIsOnTheScreenAboveTheKeyboardAndTheRightOneOpens() =aWrongPasswordIsExplainedOnTheScreenAndTheRightOneOpens("wrong-password-above-keyboard")

    @Test fun inLandscapeAfterAWrongPasswordTheMessageIsOnTheScreenAboveTheKeyboardAndTheRightOneOpens() {
        val environment = SystemBarsEnvironment()
        environment.begin()
        try {
            environment.setLandscape(true)
            aWrongPasswordIsExplainedOnTheScreenAndTheRightOneOpens("wrong-password-above-keyboard-landscape", environment)
        } finally {
            environment.end()
        }
    }

    /**
     * D-01 held sideways with the keyboard up (tk-881d76297bdb): **the file's name behind the dialog lies below the bars** (it was drawn across the status bar on a 360 dp phone, tk-f0b950741934, and behind the title
     * bar and then under the status bar on the unfolded Fold), the window is not lifted by the keyboard, and the field and the buttons are above the keyboard. What the title bar does depends on the window: in a short
     * one (under 480 dp tall, a phone on its side) it gives way; in a tall one (the unfolded Fold on its side) it stays, and the name is below it.
     */
    @Test fun inLandscapeTheFileNameBehindTheDialogIsBelowTheStatusBar() {
        val environment = SystemBarsEnvironment()
        environment.begin()
        try {
            environment.setLandscape(true)
            launch(Fixtures.PASSWORD_USER).use { scenario ->
                environment.awaitOrientation(scenario)
                waitFor { present(OpeningTags.PASSWORD_DIALOG) }
                waitFor { keyboardTop() != null }
                // the keyboard settles, the card is put right, and any lift of the window by Android has happened (the screen's own waits run while the test looks)
                val end = System.currentTimeMillis() + 3_000
                while (System.currentTimeMillis() < end) {
                    compose.waitForIdle()
                    Thread.sleep(40)
                }
                var windowTop = 0
                var heightDp = 0f
                var barShows = false
                var keyboardInset = 0
                scenario.onActivity { activity ->
                    val decor = activity.window.decorView
                    val ime = androidx.core.view.ViewCompat.getRootWindowInsets(decor)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())?.bottom ?: 0
                    if (ime > 0) keyboardInset = decor.height - ime
                    windowTop = IntArray(2).also { decor.getLocationOnScreen(it) }[1]
                    heightDp = decor.height / activity.resources.displayMetrics.density
                    barShows = activity.actionBar?.isShowing == true
                }
                val short = heightDp < 480f
                val covered = RealTouch.safeArea(scenario).top
                // where the keyboard starts, as Android tells the app (the system's list of windows also counts a keyboard's own pop-up strip above it); Android 10 tells the app nothing, so the list there
                val keyboard = keyboardInset.takeIf { it > 0 } ?: checkNotNull(keyboardTop()) { "the keyboard went away" }
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { picture ->
                    val folder = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
                    java.io.File(folder, "password-sideways-keyboard-up.png").outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
                }
                val where = "a window $heightDp dp tall, covered down to $covered px, the keyboard from $keyboard px, the window's top at $windowTop"
                android.util.Log.i("FOLDMARK-D01", where)
                assertEquals("the title bar gives way in a short window and stays in a tall one: $where", !short, barShows)
                val name = compose.onNodeWithText(Fixtures.PASSWORD_USER).fetchSemanticsNode()
                assertTrue("the file's name (top at ${name.positionOnScreen.y}) lies below the bars: $where", name.positionOnScreen.y >= covered - 1f)
                assertTrue("the window was not lifted by the keyboard: $where", windowTop >= 0)
                for (tag in listOf(OpeningTags.PASSWORD_FIELD, OpeningTags.PASSWORD_CANCEL, OpeningTags.PASSWORD_OPEN)) {
                    val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
                    val top = node.positionOnScreen.y
                    assertTrue("$tag ($top to ${top + node.size.height}) is below the bars and above the keyboard: $where", top >= covered - 1f && top + node.size.height <= keyboard + 1f)
                }
            }
        } finally {
            environment.end()
        }
    }

    /**
     * **Review NIT-3 of tk-35fd466e3ad3: in a short window D-01's explanation is DRAWN under the field and its buttons, and TalkBack still READS it right after the title**: the title, the explanation, the
     * field, Cancel, Open.
     *
     * The order is read from the PLATFORM's accessibility tree (`UiAutomation`, what TalkBack gets): Compose links every node to the next one in its reading order (`traversalBefore`), and the chain is
     * followed from the title (Compose sets those links as it does with a screen reader on: [readingOrderAsWithAScreenReaderOn]). That tree has only the nodes that are on the screen, and in a window that is really short the card scrolls, so its title and its explanation are never on the screen
     * together. So the dialog is GIVEN a short window (360 dp high, a phone held sideways: `LocalWindowInfo`, which is what the dialog asks) in a phone held upright, with the keyboard put away, where
     * the whole card fits; the test checks that the card is laid out as in a short window (the explanation under Open) before it reads the order.
     */
    @Test fun inAShortWindowTheExplanationDrawnUnderTheButtonsIsStillReadRightAfterTheTitle() {
        val title = "This file needs a password"
        val explanationStart = "“Čačak lease agreement.pdf” is protected."
        ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme {
                        val real = androidx.compose.ui.platform.LocalWindowInfo.current
                        val shortPx = with(androidx.compose.ui.platform.LocalDensity.current) { 360.dp.roundToPx() }
                        val short = androidx.compose.runtime.remember(real, shortPx) {
                            object : androidx.compose.ui.platform.WindowInfo by real {
                                override val containerSize: androidx.compose.ui.unit.IntSize get() = androidx.compose.ui.unit.IntSize(real.containerSize.width, shortPx)
                            }
                        }
                        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalWindowInfo provides short) {
                            com.tworabbitssoftware.foldmark.feature.viewer.PasswordDialog(
                                fileName = "Čačak lease agreement.pdf", wrong = false, restoring = false, busy = false, failedAttempts = 0, onSubmit = {}, onCancel = {},
                            )
                        }
                    }
                }
            }
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            // UiAutomation connected first: the platform's accessibility is then on in this process (Compose, once switched on, sends events, and with accessibility off the platform throws)
            waitFor { platformAccessibilityOn() }
            scenario.onActivity { readingOrderAsWithAScreenReaderOn(it) }
            // the field takes the focus and the keyboard comes; it is put away, so that the whole card is on the screen
            Thread.sleep(1_500)
            scenario.onActivity { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView).hide(androidx.core.view.WindowInsetsCompat.Type.ime()) }
            waitFor {
                var shown = true
                scenario.onActivity { shown = androidx.core.view.ViewCompat.getRootWindowInsets(it.window.decorView)?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true }
                !shown
            }
            Thread.sleep(1_000)
            // the short window's layout: the explanation is drawn under Open
            val open = compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNode()
            val explanation = compose.onNodeWithText(explanationStart, substring = true).fetchSemanticsNode()
            assertTrue(
                "the short window's layout: the explanation (top ${explanation.positionOnScreen.y}) is drawn under Open (bottom ${open.positionOnScreen.y + open.size.height})",
                explanation.positionOnScreen.y >= open.positionOnScreen.y + open.size.height,
            )
            // the platform's reading order, from the title, once every part is in the platform's tree (on the screen). The buttons' nodes carry no text there (found on pdf-phone-360): each is
            // known by its place on the screen, the same as the place of its Compose node
            fun screenRect(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().let { n ->
                android.graphics.Rect(n.positionOnScreen.x.toInt(), n.positionOnScreen.y.toInt(), (n.positionOnScreen.x + n.size.width).toInt(), (n.positionOnScreen.y + n.size.height).toInt())
            }
            fun near(a: android.graphics.Rect, b: android.graphics.Rect) = kotlin.math.abs(a.left - b.left) <= 2 && kotlin.math.abs(a.top - b.top) <= 2 && kotlin.math.abs(a.right - b.right) <= 2 && kotlin.math.abs(a.bottom - b.bottom) <= 2
            val cancelAt = screenRect(OpeningTags.PASSWORD_CANCEL)
            val openAt = screenRect(OpeningTags.PASSWORD_OPEN)
            var order: List<String> = emptyList()
            var chain: List<Pair<String, android.graphics.Rect>> = emptyList()
            try {
                waitFor(10_000) {
                    chain = platformReadingOrderFrom { it.text?.toString() == title }
                    order = chain.mapNotNull { (part, at) ->
                        when {
                            part == "text=$title" -> "title"
                            part.startsWith("text=$explanationStart") -> "explanation"
                            part.startsWith("editable") -> "field"
                            part == "text=Cancel" || near(at, cancelAt) -> "Cancel"
                            part == "text=Open" || near(at, openAt) -> "Open"
                            else -> null
                        }
                    }
                    order.toSet().size == 5
                }
            } catch (e: AssertionError) {
                throw AssertionError("not every part of the card was in the platform's reading order from the title: $order (the chain: $chain)", e)
            }
            assertEquals("TalkBack's reading order in a short window (the chain: $chain)", listOf("title", "explanation", "field", "Cancel", "Open"), order)
        }
    }

    /** The password typed with real keys (the keyboard is up); then the field and Open are in the room between the top of the content (below the bars) and the keyboard, and a real tap on Open opens the file. */
    private fun fieldAndOpenAreInViewAboveTheKeyboard(screenshot: String, landscape: SystemBarsEnvironment? = null) {
        launch(Fixtures.PASSWORD_USER).use { scenario ->
            landscape?.awaitOrientation(scenario) // the Activity really is landscape (else every check below would measure a portrait window)
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            waitFor { runCatching { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused() }.isSuccess }
            if (landscape != null) {
                val root = compose.onRoot().fetchSemanticsNode().size
                assertTrue("the window is wider than high (${root.width} x ${root.height}): this is the landscape case", root.width > root.height)
            }
            RealTouch.shell("input text ${Fixtures.PASSWORD}")
            waitFor { compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.length == Fixtures.PASSWORD.length }
            waitFor { keyboardTop() != null }
            fun contentTop(): Int = contentTopOf(scenario)
            // the card settles (the keyboard has to settle first): the field and Open each lie in the room, top and bottom; null when they do
            fun misplaced(): String? {
                val keyboard = keyboardTop() ?: return "the keyboard is not there"
                val content = contentTop()
                for (tag in listOf(OpeningTags.PASSWORD_FIELD, OpeningTags.PASSWORD_OPEN)) {
                    val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
                    val top = node.positionOnScreen.y.toInt()
                    val bottom = top + node.size.height
                    if (top < content || bottom > keyboard) return "$tag is at $top..$bottom, the room is $content..$keyboard"
                }
                return null
            }
            var problem: String? = "not looked at"
            try {
                waitFor(10_000) { problem = misplaced(); problem == null }
            } catch (e: AssertionError) {
                // problem says where they were last
            }
            saveScreenshot(screenshot)
            assertNull("the field and Open are on the screen and above the keyboard: $problem", problem)
            RealTouch.tap(compose.onNodeWithTag(OpeningTags.PASSWORD_OPEN).fetchSemanticsNode())
            waitFor { present(ViewerTags.page(0)) }
            assertFalse("the dialog is gone", present(OpeningTags.PASSWORD_DIALOG))
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    /** The merge of WO-7 and WO-2: a protected file opens after the password, so the steps that follow an open (the working copy known to the session, the open finished by the save logic) must follow then. */
    @Test fun aProtectedFileGetsItsWorkingCopyAndSaveHandlingOnceThePasswordIsRight() {
        // What `finishOpen` does is shown by one of its effects: it sweeps the leftovers of an earlier Save a copy (a `copy-*.pdf` in the save folder). A stray one is put
        // there before the open; it must still be there while the password is asked for, and gone once the password is right.
        val dirs = DocumentDirs.of(app().appRoot, idFor(Fixtures.PASSWORD_USER)).also { it.save.mkdirs() }
        val stray = File(dirs.save, "copy-stray.pdf").also { it.writeText("left by a Save a copy that was cut short") }
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            assertTrue("no working copy is attached before the password is answered", session.workingCopy.value == null)
            assertTrue("and the open is not finished: the stray copy is still there", stray.exists())
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            waitFor { session.workingCopy.value != null }
            assertNotNull("the save logic of the window exists", app().saverOf(MAIN_WINDOW))
            waitFor { !stray.exists() } // finishOpen ran: the leftovers are swept
        }
    }

    @Test fun aWrongPasswordClearsTheFieldAndKeepsTheFocusInIt() {
        launch(Fixtures.PASSWORD_USER).use { scenario ->
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            typePassword("not-the-password")
            waitForTheWrongPasswordNote()
            compose.onNodeWithText("Wrong password. Check it and try again. Passwords are case-sensitive.").assertIsDisplayed()
            val typed = compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
            assertEquals("the field was cleared", "", typed)
            compose.onNodeWithTag(OpeningTags.PASSWORD_FIELD).assertIsFocused()
            assertTheReasonIsHeardOnce(scenario)
            compose.checkAccessibility()
            // and the user can try again: the right password opens it
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
        }
    }

    @Test fun thePasswordSurvivesAnEngineKillAndTheDocumentReopensWithoutAsking() {
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            val reloadsBefore = session.reloads.value
            Process.killProcess(enginePid()!!)
            waitFor(30_000) { session.reloads.value > reloadsBefore }
            assertTrue("open again, not asking: ${session.state.value}", session.state.value is SessionState.Open)
            assertFalse("the dialog never came back", present(OpeningTags.PASSWORD_DIALOG))
            assertTrue(present(ViewerTags.page(0)))
        }
    }

    @Test fun afterAProcessDeathTheRestoreFormAsksAndTheRightPasswordBringsTheChangesBack() {
        val ledger = app().editLedgers.forDocument(idFor(Fixtures.PASSWORD_USER))
        launch(Fixtures.PASSWORD_USER).use { scenario ->
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            // a change of the user's, in the journal
            val wide = Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)
            compose.blockingWithClock { ledger.append(EditOp.AddHighlight(0, listOf(wide), 0xFFFFFF00.toInt())) }
            // The whole app process dies: the session, and with it the password, is gone; the address and the journal stay. (The same state, made in process.)
            compose.blockingWithClock {
                session.close()
                app().sessions.release(MAIN_WINDOW)
            }
            scenario.recreate() // Android brings the Activity back with saved state and no session: the app reopens the file
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            // a picture of the form as it comes up, keyboard and all, for the evidence
            Thread.sleep(1_500)
            compose.waitForIdle()
            val evidence = java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "evidence").also { it.mkdirs() }
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()?.let { b -> java.io.File(evidence, "restore-password-form.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) } }
            // The card scrolls: on a short screen a tall keyboard leaves room for the field and its buttons only (a Galaxy S9, 740 dp, with Samsung's keyboard), and the words above are a scroll away.
            // A person drags the card; the test scrolls to each sentence and then looks.
            for (words in listOf("Enter the password to continue", "Enter the password to continue where you left off. Your unsaved changes are kept.", "Cancel goes back to Home and keeps your changes.")) {
                compose.onNodeWithText(words).performScrollTo()
                compose.waitForIdle()
                compose.onNodeWithText(words).assertIsDisplayed()
            }
            scrollToTheFieldAndOpen()
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            assertFalse("the journal was put back, not held back (read-only: ${session.readOnly.value}, entries: ${compose.blockingWithClock { ledger.entriesAfterBase().size }})", session.readOnly.value)
            val tile = compose.blockingWithClock { session.renderTile(TileRequest(0, 1.5f, 0, 0, 512, 512)) }
            val pixels = IntArray(tile.width * tile.height).also { tile.getPixels(it, 0, tile.width, 0, 0, tile.width, tile.height) }
            val yellow = pixels.count { val r = (it shr 16) and 0xFF; val g = (it shr 8) and 0xFF; val b = it and 0xFF; r > 200 && g > 200 && b < 140 }
            assertTrue("the user's highlight is back ($yellow yellow pixels)", yellow > 60)
        }
    }

    @Test fun cancelOnTheRestoreFormGoesHomeAndKeepsTheDraft() {
        val ledger = app().editLedgers.forDocument(idFor(Fixtures.PASSWORD_USER))
        launch(Fixtures.PASSWORD_USER).use { scenario ->
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            compose.blockingWithClock { ledger.append(EditOp.AddHighlight(0, listOf(Quad(50f, 60f, 400f, 60f, 50f, 90f, 400f, 90f)), 0xFFFFFF00.toInt())) }
            compose.blockingWithClock {
                session.close()
                app().sessions.release(MAIN_WINDOW)
            }
            scenario.recreate()
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            compose.onNodeWithTag(OpeningTags.PASSWORD_CANCEL).performClick()
            waitFor { present(HomeTags.SCREEN) } // the real Home (WO-10), not the stub
            assertEquals("the draft stays in the journal", 1, ledger.unsavedCount.value)
            assertNull("and the app does not ask for the file again by itself", app().lastDocuments.load(MAIN_WINDOW))
        }
    }

    /** Cancel while a file is opening (the loading card's Cancel) must leave the engine able to open the next file. */
    @Test fun anOpenThatIsCancelledLeavesTheEngineUsableForTheNextFile() = runBlocking {
        val engine = app().engine // the app's own engine: a second MuPdfEngine in the same process is not a supported setup
        run {
            val slow = com.tworabbitssoftware.foldmark.engine.api.FdProvider {
                Thread.sleep(1_500) // a descriptor that takes its time, like a provider that is busy
                fixtureSource(Fixtures.PLAIN_TEXT).open()
            }
            val job = kotlinx.coroutines.GlobalScope.launch { engine.open(slow, null) }
            kotlinx.coroutines.delay(300)
            job.cancel()
            job.join()
            assertEquals(com.tworabbitssoftware.foldmark.engine.api.OpenResult.NeedsPassword, engine.open(fixtureSource(Fixtures.PASSWORD_USER), null))
            val opened = engine.open(fixtureSource(Fixtures.PLAIN_TEXT), null)
            assertTrue("the next file opens: $opened", opened is com.tworabbitssoftware.foldmark.engine.api.OpenResult.Opened)
        }
    }

    // ---------------------------------------------------------------- F-04: no password on disk

    @Test fun thePasswordIsNotOnDiskAnywhereInTheAppsFiles() {
        launch(Fixtures.PASSWORD_USER).use {
            waitFor { present(OpeningTags.PASSWORD_DIALOG) }
            typePassword("wrong-" + Fixtures.PASSWORD) // a wrong try, then the right one: neither may be written
            waitForTheWrongPasswordNote()
            typePassword(Fixtures.PASSWORD)
            waitFor { present(ViewerTags.page(0)) }
            // the place note and the last-document address are written when the app goes to the background; do it, so every file the app writes exists
            app().saveNote(MAIN_WINDOW)
            Thread.sleep(1_000)
            val needle = Fixtures.PASSWORD.toByteArray()
            val found = mutableListOf<String>()
            var scanned = 0
            for (root in listOfNotNull(app().dataDir, app().getExternalFilesDir(null), app().externalCacheDir)) {
                root.walkTopDown().filter { it.isFile }.forEach { file ->
                    scanned++
                    val bytes = try { file.readBytes() } catch (_: java.io.IOException) { return@forEach }
                    if (indexOf(bytes, needle) >= 0) found += file.path
                }
            }
            assertTrue("the app's files were searched ($scanned files)", scanned > 0)
            assertEquals("no file of the app holds the password: $found", emptyList<String>(), found)
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    // ---------------------------------------------------------------- F-05: repaired files

    @Test fun aTruncatedFileOpensWithTheRepairedHintThatStaysUntilOk() {
        launch(Fixtures.TRUNCATED).use {
            waitFor { present(OpeningTags.REPAIRED_NOTICE) }
            compose.onNodeWithText("This file was damaged").assertIsDisplayed()
            compose.onNodeWithText("It has been repaired for viewing. To keep the original safe, changes are saved as a copy. Some content may be missing from the copy.").assertIsDisplayed()
            assertTrue(session.wasRepaired.value)
            compose.checkAccessibility()
            compose.onNodeWithTag(OpeningTags.REPAIRED_OK).performClick()
            waitFor { !present(OpeningTags.REPAIRED_NOTICE) }
        }
    }

    /** Spec 04, "Notices": a notice never covers page text, so the pages start below it while it shows; closing it moves them up. NIT-1: a rebuilt Activity does not bring it back. */
    @Test fun theRepairedNoticeIsAboveThePagesNotOverThemAndStaysClosedAfterTheActivityIsRebuilt() {
        launch(Fixtures.TRUNCATED).use { scenario ->
            waitFor { present(OpeningTags.REPAIRED_NOTICE) && present(ViewerTags.page(0)) }
            val notice = compose.onNodeWithTag(OpeningTags.REPAIRED_NOTICE).fetchSemanticsNode()
            // the page list moves down by the notice's height once it has been measured
            waitFor { compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y >= notice.positionOnScreen.y + notice.size.height - 1f }
            val pageTopWithNotice = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y
            compose.onNodeWithTag(OpeningTags.REPAIRED_OK).performClick()
            waitFor { !present(OpeningTags.REPAIRED_NOTICE) }
            waitFor { compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().positionOnScreen.y < pageTopWithNotice - 20f }
            // a fold or a rotation rebuilds the Activity: the notice stays closed
            scenario.recreate()
            waitFor { runCatching { compose.onRoot().fetchSemanticsNode() }.isSuccess && present(ViewerTags.page(0)) }
            Thread.sleep(1_000)
            assertFalse("the closed notice came back after the rebuild", present(OpeningTags.REPAIRED_NOTICE))
        }
    }

    /** MIN-1: the file's name is asked from the provider off the main thread, so a slow provider does not hold the screen. */
    @Test fun aSlowProviderNameLookupDoesNotHoldTheMainThreadOrTheOpen() {
        val lookupThreadWasMain = java.util.concurrent.atomic.AtomicBoolean(false)
        val lookupStarted = java.util.concurrent.CountDownLatch(1)
        app().nameLookup = {
            lookupThreadWasMain.set(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
            lookupStarted.countDown()
            Thread.sleep(4_000)
            "slow-provider.pdf"
        }
        var returnedAfterMillis = Long.MAX_VALUE
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val before = System.nanoTime()
            app().openDocument(MAIN_WINDOW, FixtureProvider.uriFor(app(), Fixtures.PLAIN_TEXT))
            returnedAfterMillis = (System.nanoTime() - before) / 1_000_000
        }
        assertTrue("openDocument held the main thread for $returnedAfterMillis ms", returnedAfterMillis < 1_000)
        assertTrue("the name lookup started", lookupStarted.await(10, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse("the name lookup ran on the main thread", lookupThreadWasMain.get())
        val end = System.currentTimeMillis() + 30_000
        while (app().displayName(MAIN_WINDOW) != "slow-provider.pdf") {
            assertTrue("the name never arrived", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    @Test fun aFileThatIsNotRepairedShowsNoHint() {
        launch(Fixtures.PLAIN_TEXT).use {
            waitFor { present(ViewerTags.page(0)) }
            Thread.sleep(500)
            assertFalse(present(OpeningTags.REPAIRED_NOTICE))
        }
    }

    // ---------------------------------------------------------------- after a process death: "opened from Home" is restored with the document (the reviewer's NIT-1)

    @Test fun theRememberedLastDocumentKeepsWhetherItWasOpenedFromHome() {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "last-document-test-${System.nanoTime()}")
        val store = com.tworabbitssoftware.foldmark.LastDocumentStore(dir)
        store.save("w", "content://example/document/a")
        assertEquals("content://example/document/a", store.load("w"))
        assertFalse(store.loadFromHome("w"))
        store.save("w", "content://example/document/b", fromHome = true)
        assertEquals("content://example/document/b", store.load("w"))
        assertTrue(store.loadFromHome("w"))
        // a file written before the flag existed has no third line: not from Home, and still readable
        File(dir, "w.last").writeText("foldmark-last-document 1\ncontent://example/document/old\n")
        assertEquals("content://example/document/old", store.load("w"))
        assertFalse(store.loadFromHome("w"))
        dir.deleteRecursively()
    }

    /** The document was opened from Home and the file cannot open: after Android closed the app, the restored open fails the same way, and D-04 still offers Pick another file. */
    @Test fun aDocumentOpenedFromHomeIsRestoredAsOpenedFromHomeSoD04OffersPickAnotherFile() {
        launch(Fixtures.NOT_A_PDF, fromHome = true).use { scenario ->
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            assertTrue("\"from Home\" is remembered with the address", app().lastDocuments.loadFromHome(MAIN_WINDOW))
            // the process dies: no session is left, the remembered address stays, and so does "from Home"
            compose.blockingWithClock {
                app().sessions.peek(MAIN_WINDOW)!!.close()
                app().sessions.release(MAIN_WINDOW)
            }
            scenario.recreate()
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            assertTrue("the restored open is an open from Home", app().isOpenedFromHome(MAIN_WINDOW))
            assertTrue("so D-04 offers Pick another file", present(OpeningTags.CANNOT_OPEN_PICK))
        }
    }

    /** The other way round: a file that was not opened from Home is restored without it. */
    @Test fun aDocumentNotOpenedFromHomeIsRestoredWithoutPickAnotherFile() {
        launch(Fixtures.NOT_A_PDF, fromHome = false).use { scenario ->
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            assertFalse(app().lastDocuments.loadFromHome(MAIN_WINDOW))
            compose.blockingWithClock {
                app().sessions.peek(MAIN_WINDOW)!!.close()
                app().sessions.release(MAIN_WINDOW)
            }
            scenario.recreate()
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            assertFalse(app().isOpenedFromHome(MAIN_WINDOW))
            assertFalse(present(OpeningTags.CANNOT_OPEN_PICK))
        }
    }

    // ---------------------------------------------------------------- D-04

    private fun reasonShown(name: String, text: String, fromHome: Boolean) {
        launch(name, fromHome).use {
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            compose.onNodeWithText("Can't open this file").assertIsDisplayed()
            compose.onNodeWithText(text, substring = true).assertIsDisplayed()
            compose.onNodeWithTag(OpeningTags.CANNOT_OPEN_CLOSE).assertIsDisplayed()
            assertEquals("Pick another file shows only when the file came from Home", fromHome, present(OpeningTags.CANNOT_OPEN_PICK))
            compose.checkAccessibility()
        }
    }

    @Test fun aTextFileNamedPdfSaysItIsNotAPdf() = reasonShown(Fixtures.NOT_A_PDF, "This file is not a PDF", fromHome = false)

    @Test fun anEmptyFileSaysItIsEmpty() = reasonShown(Fixtures.EMPTY, "This file is empty", fromHome = false)

    @Test fun aHopelessFileSaysItIsDamagedAndCannotBeRepaired() = reasonShown(Fixtures.HOPELESS, "is damaged and can't be repaired", fromHome = false)

    @Test fun whenTheFileCameFromHomePickAnotherFileIsTheMainAction() = reasonShown(Fixtures.NOT_A_PDF, "This file is not a PDF", fromHome = true)

    @Test fun closeOnTheCannotOpenDialogGoesHome() {
        launch(Fixtures.EMPTY).use {
            waitFor { present(OpeningTags.CANNOT_OPEN) }
            compose.onNodeWithTag(OpeningTags.CANNOT_OPEN_CLOSE).performClick()
            waitFor { present(HomeTags.SCREEN) } // the real Home (WO-10), not the stub
            assertFalse(present(OpeningTags.CANNOT_OPEN))
        }
    }

    // ---------------------------------------------------------------- an extreme page shape

    @Test fun aPageOfOnePointByTenMillionPointsIsLaidOutInsideItsClampedBoxAndTheNextPageScrollsIntoView() {
        launch(Fixtures.EXTREME_MEDIABOX).use {
            waitFor { present(ViewerTags.page(0)) }
            assertTrue("it is a damaged file: repaired", session.wasRepaired.value)
            val first = compose.onNodeWithTag(ViewerTags.page(0)).fetchSemanticsNode().size
            assertEquals("laid out 50 times as high as wide, not 10 million", 50f, first.height.toFloat() / first.width, 0.2f)
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(1)
            waitFor { present(ViewerTags.page(1)) }
            compose.onNodeWithTag(ViewerTags.page(1)).assertIsDisplayed()
            assertNotNull("the engine process is still there", enginePid())
            assertTrue(session.state.value is SessionState.Open)
        }
    }

    @Test fun theFailedReasonsAreTheOnesOfTheEngine() {
        // the three fixtures map to three different reasons, so the dialogs above are not one text for everything
        val reasons = mutableMapOf<String, CannotOpenReason>()
        for (name in listOf(Fixtures.NOT_A_PDF, Fixtures.EMPTY, Fixtures.HOPELESS)) {
            resetApp(compose)
            launch(name).use {
                waitFor { app().sessions.peek(MAIN_WINDOW)?.state?.value is SessionState.Failed }
                reasons[name] = (session.state.value as SessionState.Failed).reason
            }
        }
        assertEquals(CannotOpenReason.NotAPdf, reasons[Fixtures.NOT_A_PDF])
        assertEquals(CannotOpenReason.Empty, reasons[Fixtures.EMPTY])
        assertEquals(CannotOpenReason.Damaged, reasons[Fixtures.HOPELESS])
    }
}
