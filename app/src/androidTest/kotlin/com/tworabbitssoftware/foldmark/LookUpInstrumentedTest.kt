// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.search.AndroidLookUpApps
import com.tworabbitssoftware.foldmark.feature.search.LookUp
import com.tworabbitssoftware.foldmark.feature.search.LookUpApp
import com.tworabbitssoftware.foldmark.feature.search.LookUpApps
import com.tworabbitssoftware.foldmark.feature.search.LookUpTags
import com.tworabbitssoftware.foldmark.feature.search.SelectionController
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import org.junit.After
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
import java.util.concurrent.CopyOnWriteArrayList

/**
 * **F-35 Look up or translate** (0.9.3; SH-07's row, SH-13, `docs/spec/03-features.md`): the acceptance list, with real touches for every tappable control (the Look up row, a row of SH-13, a tap outside it)
 * and the keys for Back, Tab, the arrows and Enter. The app that takes text is [LookUpTestActivity] of the test APK (it reports what it was started with by a broadcast); the "no app" and "an app that cannot
 * be started" cases use a fake list (`FoldmarkApp.lookUpAppsOverride`).
 */
@RunWith(AndroidJUnit4::class)
class LookUpInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    /** What the test app was started with, one entry per start. */
    private val reports = CopyOnWriteArrayList<Bundle>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            intent.getBundleExtra(LookUpTestActivity.REPORT_KEY)?.let { reports += it }
        }
    }

    @Before fun setUp() {
        resetApp(compose)
        reports.clear()
        ContextCompat.registerReceiver(context, receiver, IntentFilter(LookUpTestActivity.ACTION_REPORT), ContextCompat.RECEIVER_EXPORTED)
    }

    @After fun tearDown() {
        runCatching { context.unregisterReceiver(receiver) }
        resetApp(compose)
    }

    // ---------------------------------------------------------------- what the tests stand on

    /** "Šabac" in a PDF's Helvetica: the standard font draws the Windows letters, where Š is the byte 0x8A. */
    private val word = "\u0160abac"
    private fun placeNames() = SearchSelectSupport.small(1) { "alpha \u008Aabac beta" }

    private fun tap(tag: String) = RealTouch.tap(compose.onNodeWithTag(tag).fetchSemanticsNode())

    private fun disabled(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)

    private fun reasonOf(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription).orEmpty()

    private fun key(code: String) = RealTouch.shell("input keyevent $code")

    /**
     * A real long press on the middle of the word that holds [part] on page 0: `input swipe` that stays on the spot for 1.5 s. **Not waited for:** the Compose test clock must tick while the finger is down, or
     * the long press never times out (a blocking shell call stops the clock), so this waits with the clock running until the finger is up again.
     */
    private fun longPressOn(session: DocumentSession, part: String) {
        val at = compose.wordRect(session, part).centre
        val p = compose.screenPointOf(session, 0, at.x, at.y)
        val fingerUp = System.currentTimeMillis() + 1_800
        automation.executeShellCommand("input swipe ${p.x.toInt()} ${p.y.toInt()} ${p.x.toInt()} ${p.y.toInt()} 1500").close()
        compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= fingerUp }
    }

    private fun selectWord(session: DocumentSession, part: String, expected: String): SelectionController {
        val selection = selectionOf(session)
        longPressOn(session, part)
        compose.waitFor("the selection of $expected") { selection.selection?.text == expected }
        compose.waitFor("the card") { compose.present(SelectionTags.action(SelectionActionId.LookUp)) }
        return selection
    }

    private fun waitMillis(millis: Long) {
        val end = System.currentTimeMillis() + millis
        compose.waitFor("$millis ms to pass") { System.currentTimeMillis() >= end }
    }

    private fun testAppRow(): Int = AndroidLookUpApps(context).apps().indexOfFirst { it.component.className == LookUpTestActivity::class.java.name }

    private fun fakeApp(name: String, action: String = "Translate") = LookUpApp(ComponentName("com.example.cuprija", "com.example.cuprija.$name"), action, name, null)

    /** A fake list. [sent] has what was handed to it, in order; [failure] is thrown by [send] when set. */
    private class FakeApps(var list: List<LookUpApp>, var failure: RuntimeException? = null) : LookUpApps {
        val sent = CopyOnWriteArrayList<Pair<LookUpApp, String>>()
        @Volatile var asked = 0
        @Volatile var loaded = 0
        override fun hasApps(): Boolean {
            asked++
            return list.isNotEmpty()
        }

        override fun apps(): List<LookUpApp> {
            loaded++
            return list
        }

        override fun send(app: LookUpApp, words: String) {
            failure?.let { throw it }
            sent += app to words
        }
    }

    // ---------------------------------------------------------------- the acceptance list

    @Test fun lookUpSendsOnlyTheSelectedWordsReadOnlyToTheAppThatIsPickedAndNeverFoldmark() {
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            assertEquals("the row is spoken as 04 says", "Look up or translate with another app", compose.onNodeWithTag(SelectionTags.action(SelectionActionId.LookUp)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
            assertFalse("Look up can be used: the test app takes text", disabled(SelectionTags.action(SelectionActionId.LookUp)))
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) }
            // the list: the test app, in the order Android gives, and not Foldmark; the sheet has a row for each
            val apps = AndroidLookUpApps(context).apps()
            val row = testAppRow()
            assertTrue("the test app is listed", row >= 0)
            assertTrue("Foldmark is never in the list", apps.none { it.component.packageName == context.packageName })
            compose.waitFor("one row for each app") { apps.indices.all { compose.present(LookUpTags.row(it)) } }
            assertFalse("and no more", compose.present(LookUpTags.row(apps.size)))
            assertEquals("a row is spoken by the action and the app", LookUp.spokenRow(apps[row].actionName, apps[row].appName), compose.onNodeWithTag(LookUpTags.row(row)).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
            assertEquals("nothing has left Foldmark yet: listing sends nothing", 0, reports.size)
            tap(LookUpTags.row(row))
            compose.waitFor("the test app to be started") { reports.isNotEmpty() }
            val got = reports.single()
            assertEquals(word, got.getString(LookUpTestActivity.TEXT_KEY))
            assertTrue("read only is asked", got.getBoolean(LookUpTestActivity.HAS_READONLY_KEY) && got.getBoolean(LookUpTestActivity.READONLY_KEY))
            assertEquals(Intent.ACTION_PROCESS_TEXT, got.getString(LookUpTestActivity.ACTION_KEY))
            assertEquals("text/plain", got.getString(LookUpTestActivity.TYPE_KEY))
            assertNull("no file address", got.getString(LookUpTestActivity.DATA_KEY))
            assertFalse("no clip, so no stream and no grant", got.getBoolean(LookUpTestActivity.HAS_CLIP_KEY))
            assertEquals("only the words and the flag", listOf(Intent.EXTRA_PROCESS_TEXT, Intent.EXTRA_PROCESS_TEXT_READONLY), got.getStringArrayList(LookUpTestActivity.EXTRA_KEYS_KEY))
            assertTrue("the picked activity by name", got.getString(LookUpTestActivity.COMPONENT_KEY).orEmpty().endsWith("LookUpTestActivity"))
            assertFalse("Foldmark asks for no result", got.getBoolean(LookUpTestActivity.RESULT_ASKED_KEY))
            // the sheet closes, and the selection and its card go, as after any action
            compose.waitFor("the sheet to go") { !compose.present(LookUpTags.SHEET) }
            compose.waitFor("the selection and its card to go") { selection.selection == null && !compose.present(SelectionTags.MENU) }
        }
    }

    @Test fun backSendsNothingAndKeepsTheSelection() {
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) }
            key("KEYCODE_BACK")
            compose.waitFor("the sheet to go") { !compose.present(LookUpTags.SHEET) }
            waitMillis(1_500)
            assertEquals("Back sent nothing: the test app was not started", 0, reports.size)
            assertEquals("the selection stays", word, selection.selection?.text)
            assertTrue("and its card", compose.present(SelectionTags.MENU))
        }
    }

    @Test fun aRealTapOutsideTheSheetSendsNothingAndKeepsTheSelection() {
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) }
            // the scrim, above the sheet
            val title = compose.onNodeWithTag(LookUpTags.TITLE).fetchSemanticsNode()
            val x = context.resources.displayMetrics.widthPixels / 2
            val y = 300
            assertTrue("there is room above the sheet to tap in ($y, the title is at ${title.positionOnScreen.y})", y < title.positionOnScreen.y - 100)
            RealTouch.shell("input tap $x $y")
            compose.waitFor("the sheet to go") { !compose.present(LookUpTags.SHEET) }
            waitMillis(1_500)
            assertEquals("a tap outside sent nothing", 0, reports.size)
            assertEquals("the selection stays", word, selection.selection?.text)
        }
    }

    @Test fun whenNoAppTakesTextTheRowIsUnavailableWithItsReasonAndTheListIsAskedAgainWhenTheCardOpensAgain() {
        val fake = FakeApps(emptyList())
        app().lookUpAppsOverride = fake
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            val row = SelectionTags.action(SelectionActionId.LookUp)
            assertTrue("Look up is unavailable", disabled(row))
            assertEquals("No app on this phone can look up text. A dictionary or translator app adds itself here.", reasonOf(row))
            // a real tap on it gives the reason (D-12), as for Copy
            tap(row)
            compose.waitFor("D-12") { compose.present(SelectionTags.DIALOG) }
            compose.onNodeWithText("Look up is unavailable", substring = true).assertExists()
            compose.onNodeWithText("No app on this phone can look up text.", substring = true).assertExists()
            tap(SelectionTags.DIALOG_OK)
            compose.waitFor("D-12 to close") { !compose.present(SelectionTags.DIALOG) }
            assertFalse("no sheet", compose.present(LookUpTags.SHEET))
            // an app is installed meanwhile: the list is asked again when the card opens again
            val asked = fake.asked
            fake.list = listOf(fakeApp("Cuprija Dictionary"))
            key("KEYCODE_BACK")
            compose.waitFor("the selection to go") { selection.selection == null }
            selectWord(session, "abac", word)
            assertTrue("the list was asked again", fake.asked > asked)
            assertFalse("and the row can be used now", disabled(row))
        }
    }

    @Test fun theSheetShowsEvenWithOneAppAndPickingSendsTheWordsToThatApp() {
        val only = fakeApp("Cuprija Dictionary", action = "Cuprija Dictionary")
        val fake = FakeApps(listOf(only))
        app().lookUpAppsOverride = fake
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            assertEquals("the card only asked whether there are apps: no labels, no icons yet", 0, fake.loaded)
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13, though there is one app") { compose.present(LookUpTags.SHEET) }
            assertEquals("nothing is sent by showing it", 0, fake.sent.size)
            assertEquals("the apps were loaded when SH-13 opened", 1, fake.loaded)
            assertTrue(compose.present(LookUpTags.row(0)))
            assertFalse(compose.present(LookUpTags.row(1)))
            // the action's name and the app's name are the same here: the app's name is not written twice
            assertEquals(1, compose.onAllNodesWithText("Cuprija Dictionary", useUnmergedTree = true).fetchSemanticsNodes().size)
            tap(LookUpTags.row(0))
            compose.waitFor("the words to be sent") { fake.sent.isNotEmpty() }
            assertEquals(only to word, fake.sent.single())
            compose.waitFor("the selection to go") { selection.selection == null }
        }
    }

    @Test fun anAppThatCannotBeStartedGivesCouldntOpenAndKeepsTheSelection() = cannotBeStarted(ActivityNotFoundException("uninstalled meanwhile"))

    @Test fun anAppThatRefusesGivesCouldntOpenAndKeepsTheSelection() = cannotBeStarted(SecurityException("guarded"))

    @Test fun anActivityGuardedByAPermissionFoldmarkDoesNotHoldOrNotExportedIsNotListed() {
        val listed = AndroidLookUpApps(context).apps().map { it.component.className }
        assertTrue("the test app is listed: $listed", LookUpTestActivity::class.java.name in listed)
        assertFalse("the guarded alias is not: $listed", listed.any { it.endsWith("LookUpGuardedAlias") })
        assertFalse("the alias that is not exported is not: $listed", listed.any { it.endsWith("LookUpHiddenAlias") })
    }

    private fun cannotBeStarted(failure: RuntimeException) {
        val broken = fakeApp("Cuprija Dictionary")
        val fake = FakeApps(listOf(broken), failure = failure)
        app().lookUpAppsOverride = fake
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) }
            tap(LookUpTags.row(0))
            compose.waitFor("the card to say so") { compose.present(SelectionTags.FAILURE) }
            compose.onNodeWithText("Couldn't open Cuprija Dictionary.").assertExists()
            assertEquals("the selection stays", word, selection.selection?.text)
            assertTrue("and its card", compose.present(SelectionTags.MENU))
            assertEquals("nothing was sent", 0, fake.sent.size)
        }
    }

    @Test fun whenTheAuthorRestrictedCopyingTheRowIsUnavailableWithItsReason() {
        app().lookUpAppsOverride = FakeApps(listOf(fakeApp("Cuprija Dictionary")))
        val bytes = Fixtures.copyTo(context, Fixtures.OWNER_RESTRICTED, File(context.cacheDir, "look-up-test")).let { f -> try { f.readBytes() } finally { f.delete() } }
        compose.withOpenDocument(context, bytes) { session ->
            val selection = selectionOf(session)
            longPressOn(session, "restrictedpage1")
            compose.waitFor("the selection") { selection.selection != null }
            compose.waitFor("the card") { compose.present(SelectionTags.action(SelectionActionId.LookUp)) }
            assertEquals("copying is restricted", false, selection.copyAllowed)
            val row = SelectionTags.action(SelectionActionId.LookUp)
            assertTrue("Look up is unavailable", disabled(row))
            assertEquals("The author of this document doesn't allow copying its text, so it can't be sent to another app. Reading and search still work.", reasonOf(row))
            tap(row)
            compose.waitFor("D-12") { compose.present(SelectionTags.DIALOG) }
            compose.onNodeWithText("so it can't be sent to another app", substring = true).assertExists()
            tap(SelectionTags.DIALOG_OK)
            compose.waitFor("D-12 to close") { !compose.present(SelectionTags.DIALOG) }
            assertFalse("no sheet", compose.present(LookUpTags.SHEET))
            assertTrue("Search for this stays available", !disabled(SelectionTags.action(SelectionActionId.SearchForThis)))
        }
    }

    /** One page of text whose "Select all on page" gives a selection of [wanted] characters, when [lastWord] has the right length: [lastWord] is the page's last line, a word. */
    private fun page(lastWord: Int): ByteArray {
        val full = (0 until 49).map { (1..10).joinToString(" ") { "xxxxxxxxx" } }
        val content = "BT /F1 6 Tf 8 TL 20 820 Td " + (full + "y".repeat(lastWord)).joinToString(" T* ") { "($it) Tj" } + " ET"
        return SearchSelectSupport.small(1, width = 595, height = 842, raw = { content }) { "" }
    }

    @Test fun fiveThousandCharactersCanBeLookedUpAndFiveThousandAndOneCannot() {
        app().lookUpAppsOverride = FakeApps(listOf(fakeApp("Cuprija Dictionary")))
        fun selectedOnThePage(lastWord: Int, block: (SelectionController) -> Unit) {
            compose.withOpenDocument(context, page(lastWord)) { session ->
                val selection = selectionOf(session)
                longPressOn(session, "yyyy")
                compose.waitFor("the selection") { selection.selection != null }
                compose.waitFor("the card") { compose.present(SelectionTags.action(SelectionActionId.SelectAllOnPage)) }
                tap(SelectionTags.action(SelectionActionId.SelectAllOnPage))
                compose.waitFor("the whole page") { selection.selection?.text?.contains("xxxxxxxxx") == true }
                compose.waitFor("the card again") { compose.present(SelectionTags.action(SelectionActionId.LookUp)) }
                block(selection)
            }
            resetApp(compose)
            app().lookUpAppsOverride = FakeApps(listOf(fakeApp("Cuprija Dictionary")))
        }
        // how many characters the rest of the page makes: the length of a selection of a page with a last word of 10 letters, less 10
        var base = 0
        selectedOnThePage(10) { base = it.selection!!.text.length - 10 }
        val row = SelectionTags.action(SelectionActionId.LookUp)
        selectedOnThePage(5_000 - base) {
            assertEquals(5_000, it.selection!!.text.length)
            assertFalse("5,000 characters can be looked up", disabled(row))
        }
        selectedOnThePage(5_001 - base) {
            assertEquals(5_001, it.selection!!.text.length)
            assertTrue("5,001 cannot", disabled(row))
            assertEquals("Select less text to look it up: at most 5,000 characters.", reasonOf(row))
        }
    }

    // ---------------------------------------------------------------- the keys, and a large text size

    @Test fun byKeyboardTabAndTheArrowsReachTheRowsAndEnterPicks() {
        val first = fakeApp("First Dictionary")
        val second = fakeApp("Second Dictionary")
        val fake = FakeApps(listOf(first, second))
        app().lookUpAppsOverride = fake
        compose.withOpenDocument(context, placeNames()) { session ->
            val selection = selectWord(session, "abac", word)
            tap(SelectionTags.action(SelectionActionId.LookUp))
            compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) }
            waitMillis(800)
            // Tab reaches a row; the arrow moves to the next. The focus is read, not counted in key presses: the first key of a window may only put the focus in it
            fun focused(index: Int) = compose.onNodeWithTag(LookUpTags.row(index)).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
            var tabs = 0
            while (!focused(0) && tabs++ < 3) { key("KEYCODE_TAB"); waitMillis(300) }
            assertTrue("Tab reaches the first row", focused(0))
            var downs = 0
            while (!focused(1) && downs++ < 3) { key("KEYCODE_DPAD_DOWN"); waitMillis(300) }
            assertTrue("the arrow reaches the second row", focused(1))
            key("KEYCODE_ENTER")
            compose.waitFor("the second app to get the words") { fake.sent.isNotEmpty() }
            assertEquals(second to word, fake.sent.single())
            compose.waitFor("the selection to go") { selection.selection == null }
        }
    }

    @Test fun atTwoHundredPercentTextTheRowsWrapTheSheetScrollsAndTheLastRowIsReachedWithRealTouches() {
        DeviceKind.assumeEmulator("sets the phone's font size to 200 % (put back in a finally)")
        val before = RealTouch.shell("settings get system font_scale").trim()
        val apps = (1..7).map { fakeApp("Cuprija Dictionary and Translator of Place Names $it", action = "Translate this text into another language $it") }
        val fake = FakeApps(apps)
        try {
            RealTouch.shell("settings put system font_scale 2.0")
            Thread.sleep(1_500) // the Activity is made after the size has reached the phone
            app().lookUpAppsOverride = fake
            compose.withOpenDocument(context, placeNames()) { session ->
                val selection = selectWord(session, "abac", word)
                tap(SelectionTags.action(SelectionActionId.LookUp))
                compose.waitFor("SH-13") { compose.present(LookUpTags.SHEET) && compose.present(LookUpTags.row(0)) }
                waitMillis(800)
                // The bottom of the screen is where the sheet's window ends: on Android 10 `displayMetrics.heightPixels` leaves the navigation bar out (2104 of 2280 px on the team's emulator) while the sheet
                // is drawn under it and keeps its last row clear of it with its own padding, so measured against heightPixels the last row looked cut off by 88 px (tk-e098f4da6c40).
                val sheetWindow = compose.onNodeWithTag(LookUpTags.SHEET).fetchSemanticsNode()
                val screenHeight = (sheetWindow.positionOnScreen.y + sheetWindow.size.height).toInt()
                var barHeight = 0
                (sheetWindow.root as? android.view.View)?.let { view ->
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        barHeight = androidx.core.view.ViewCompat.getRootWindowInsets(view)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                    }
                }
                val last = LookUpTags.row(apps.lastIndex)
                // a row is taller than one line: its two names wrap
                val firstRow = compose.onNodeWithTag(LookUpTags.row(0)).fetchSemanticsNode()
                assertTrue("a row holds its two names, wrapped (height ${firstRow.size.height})", firstRow.size.height > 56 * context.resources.displayMetrics.density)
                // the rows do not all fit: the sheet scrolls, with a real drag up in the sheet, until the last row is whole on the screen
                var drags = 0
                while (drags++ < 12 && compose.onNodeWithTag(last).fetchSemanticsNode().let { it.positionOnScreen.y + it.size.height > screenHeight - barHeight }) {
                    val sheet = compose.onNodeWithTag(LookUpTags.SHEET).fetchSemanticsNode()
                    val x = (sheet.positionOnScreen.x + sheet.size.width - 60).toInt()
                    val from = (screenHeight * 0.8f).toInt()
                    val fingerUp = System.currentTimeMillis() + 900
                    automation.executeShellCommand("input swipe $x $from $x ${from - 500} 500").close()
                    compose.waitFor("the finger to be up again") { System.currentTimeMillis() >= fingerUp }
                }
                val node = compose.onNodeWithTag(last).fetchSemanticsNode()
                assertTrue("the last row is whole on the screen and clear of the navigation bar (${node.positionOnScreen.y} + ${node.size.height} of $screenHeight, bar $barHeight)", node.positionOnScreen.y + node.size.height <= screenHeight - barHeight)
                tap(last)
                compose.waitFor("the last app to get the words") { fake.sent.isNotEmpty() }
                assertEquals(apps.last() to word, fake.sent.single())
                compose.waitFor("the selection to go") { selection.selection == null }
            }
        } finally {
            RealTouch.shell(if (before == "null" || before.isEmpty()) "settings delete system font_scale" else "settings put system font_scale $before")
        }
    }
}
