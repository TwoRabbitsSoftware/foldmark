// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WO-25 (M7b), spec 08 "Checks (for F-86)": **the flows can be done with TalkBack alone.** A real TalkBack is not on the team's phones, so these tests do what TalkBack does and nothing more:
 * every control is found **by the name TalkBack would speak** (its content description, or its text; never by a test tag, never by a place on the screen) and is activated by its
 * **accessibility action** (`performSemanticsAction`, not a touch); text goes in through the text field's own action. A control with no spoken name, or with no click action, cannot be
 * used here, and so cannot be used with TalkBack.
 *
 * The flows: 3 (search: open it, type, hear the count, step through the matches, open the list, take a result, close), 9 (a change, "N changes, not saved yet", Save, "Saved just now") and
 * 10 (Share with changes and Share original, from the Document menu). Flow 7's signing part (the typed signature) is the same style in [SigningInstrumentedTest]. **Not here:** the start of
 * Flow 4 (a selection is started by a long press on the page; see the report), and Flow 1's system picker (it is another app's screen).
 */
@RunWith(AndroidJUnit4::class)
class TalkBackFlowsM7bTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val plain: ByteArray by lazy { context.assets.open("fixtures/${Fixtures.PLAIN_TEXT}").use { it.readBytes() } }

    private val shared = CopyOnWriteArrayList<ByteArray>()
    private lateinit var defaultLauncher: (File, String, String) -> Unit

    @Before fun setUp() {
        resetApp(compose)
        defaultLauncher = app().share.launcher
        app().share.launcher = { file, _, _ -> shared += file.readBytes() }
    }

    @After fun tearDown() {
        app().share.launcher = defaultLauncher
        resetApp(compose)
    }

    // ---------------------------------------------------------------- what TalkBack does

    /** The control TalkBack would find by [name]: its spoken name is its content description, or (when it has none) its text. */
    private fun spoken(name: String, exact: Boolean = true): SemanticsNodeInteraction =
        compose.onNode(spokenMatcher(name, exact))

    private fun heard(text: String): Boolean = compose.onAllNodes(hasText(text, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty() ||
        compose.onAllNodes(hasContentDescription(text, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()

    /** The search's count as TalkBack reads it ("3 of 12"), not the page pill ("Page 3 of 12"): the text starts with the number. */
    private fun count(current: Int): Boolean = compose.onAllNodes(SemanticsMatcher("the search count is $current of N") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.let { Regex("^$current of [0-9]+").containsMatchIn(it) } == true
    }).fetchSemanticsNodes().isNotEmpty()

    /** A double tap on the control TalkBack has focused: the control's click action. */
    private fun activate(name: String, exact: Boolean = true) {
        compose.waitFor("a control called \"$name\" that can be activated") { compose.onAllNodes(spokenMatcher(name, exact)).fetchSemanticsNodes().isNotEmpty() }
        spoken(name, exact).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun spokenMatcher(name: String, exact: Boolean) =
        (hasContentDescription(name, substring = !exact, ignoreCase = true) or hasText(name, substring = !exact, ignoreCase = true)) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    // ---------------------------------------------------------------- Flow 3: search

    @Test fun flow3SearchWithTalkBackAlone() {
        compose.withOpenDocument(context, TestPdf.build(pages = 6)) { session ->
            searchOf(session)
            activate("Search in document")
            compose.waitFor("the box that says what it is") { compose.onAllNodes(hasContentDescription("Find in this file")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasContentDescription("Find in this file")).performSemanticsAction(SemanticsActions.RequestFocus)
            compose.onNode(hasContentDescription("Find in this file")).performSemanticsAction(SemanticsActions.SetText) { it(androidx.compose.ui.text.AnnotatedString("cacak")) }
            compose.waitFor("the count is spoken") { count(1) }
            activate("Next match")
            compose.waitFor("the second match is spoken") { count(2) }
            activate("Previous match")
            compose.waitFor("the first match again") { count(1) }
            // on a wide window the list of results already stands beside the page and there is no "All results" button (04, S-04)
            if (compose.onAllNodes(spokenMatcher("All results", true)).fetchSemanticsNodes().isNotEmpty()) activate("All results")
            compose.waitFor("the list of results has its name") { heard("results") && compose.onAllNodes(hasContentDescription("Page 3.", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            activate("Page 3.", exact = false) // a result is a button whose spoken text is "Page 3. <the words around the match>"
            compose.waitFor("the third match is the current one") { count(3) }
            activate("Stop searching")
            compose.waitFor("search is closed") { compose.onAllNodes(hasContentDescription("Find in this file")).fetchSemanticsNodes().isEmpty() }
        }
    }

    // ---------------------------------------------------------------- Flows 9 and 10: save and share

    /** The unsaved change of the tests: a highlight on the first "needle1" (this is the set-up, not the flow: highlighting is not a TalkBack flow of this audit). */
    private fun makeOneUnsavedChange(session: DocumentSession) {
        com.artifex.mupdf.fitz.Context.init()
        val copy = Fixtures.copyTo(app(), Fixtures.PLAIN_TEXT, File(app().cacheDir, "talkback-test"))
        val document = com.artifex.mupdf.fitz.Document.openDocument(copy.path)
        val x: Float
        val y: Float
        try {
            val hit = document.loadPage(0).search("needle1").first().first()
            x = (hit.ul_x + hit.lr_x) / 2f
            y = (hit.ul_y + hit.lr_y) / 2f
        } finally {
            document.destroy()
            copy.delete()
        }
        val range = compose.blockingWithClock { session.wordAt(0, x, y) }!!
        compose.blockingWithClock { com.tworabbitssoftware.foldmark.feature.annotate.HighlightTool(app().engine).highlight(session, range) }
        compose.waitFor("the change counts") { session.edits.unsavedCount.value == 1 }
    }

    // ---------------------------------------------------------------- F-43, cycle marks-in-reading: a mark changed or removed with TalkBack alone

    /**
     * **"Marks on this page" with TalkBack alone** (F-43): the page's action "Marks on this page" lists its marks; the highlight is picked from the list and SH-06 shows (the mark is selected, in reading mode);
     * its Delete removes it and "Mark deleted" says so with Undo, which brings it back. Nothing is touched by position.
     */
    @Test fun flowMarksOnThisPageWithTalkBackAlone() {
        compose.withOpenDocument(context, plain) { session ->
            makeOneUnsavedChange(session)
            // page 1 (the one with the mark), as TalkBack finds it by its name "Page 1 of 3", with its action "Marks on this page"
            val page = compose.onAllNodes(SemanticsMatcher("a page with the action Marks on this page") { node ->
                node.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Marks on this page" } == true
            }).fetchSemanticsNodes().first { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Page 1 of") } }
            val action = page.config[SemanticsActions.CustomActions].first { it.label == "Marks on this page" }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { action.action() }
            compose.waitFor("the list names the mark") { heard("Highlight, yellow") }
            activate("Highlight, yellow", exact = false)
            compose.waitFor("SH-06 says what is selected") { heard("Highlight · Yellow") }
            activate("Delete")
            compose.waitFor("Mark deleted is spoken") { heard("Mark deleted") }
            activate("Undo")
            compose.waitFor("the mark is back") { compose.blockingWithClock { session.annotationsOn(0) }.isNotEmpty() }
        }
    }

    // ---------------------------------------------------------------- F-71, cycle keep-a-copy: keeping a file from another app with TalkBack alone

    /**
     * **The keep line and Save a copy with TalkBack alone** (F-71): a file that came through Open with has the line "From *source*" with its button "Save a copy to this phone"; the sheet is named "Save a copy", its field "File name",
     * it says "Saves to Downloads" and offers Change, Save and Cancel; Save says "Saved to Downloads as *name*" and the line goes. Nothing is touched by position.
     */
    @Test fun flowKeepACopyWithTalkBackAlone() {
        val name = "Keep-a-copy Cacak Sabac talkback ${System.nanoTime()}.pdf"
        val provider = DeviceProvider(context, "normal", plain, displayName = name)
        app().typeLookup = { "application/pdf" }
        app().nameLookup = { name }
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setClass(context, MainActivity::class.java).setDataAndType(android.net.Uri.parse(provider.address), "application/pdf")
        androidx.test.core.app.ActivityScenario.launch<MainActivity>(view).use {
            try {
                compose.waitFor("the first page") { compose.present(com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags.page(0)) }
                compose.waitFor("the line is read \"From\"") { heard("From ") }
                activate("Save a copy to this phone")
                compose.waitFor("the sheet has its name and says where it saves") { heard("File name") && heard("Saves to Downloads") }
                assertTrue("Change is a control", compose.onAllNodes(spokenMatcher("Change", true)).fetchSemanticsNodes().isNotEmpty())
                assertTrue("Cancel is a control", compose.onAllNodes(spokenMatcher("Cancel", true)).fetchSemanticsNodes().isNotEmpty())
                activate("Save")
                compose.waitFor("the message is spoken", 90_000) { heard("Saved to Downloads as $name") }
                compose.waitFor("the line is gone") { compose.onAllNodes(hasContentDescription("Save a copy to this phone")).fetchSemanticsNodes().isEmpty() }
            } finally {
                context.contentResolver.query(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.MediaColumns._ID),
                    "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("Keep-a-copy Cacak Sabac talkback%"), null,
                )?.use { c ->
                    while (c.moveToNext()) runCatching { context.contentResolver.delete(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)), null, null) }
                }
            }
        }
    }

    @Test fun flow9SaveWithTalkBackAlone() {
        compose.withOpenDocument(context, plain) { session ->
            makeOneUnsavedChange(session)
            compose.waitFor("the status line says there is a change not saved yet") { heard("1 change, not saved yet") }
            activate("Save")
            compose.waitFor("the status line says it is saved") { heard("Saved just now") }
            assertEquals("nothing is left unsaved", 0, session.edits.unsavedCount.value)
        }
    }

    @Test fun flow10ShareWithTalkBackAlone() {
        compose.withOpenDocument(context, plain) { session ->
            makeOneUnsavedChange(session)
            activate("Document menu")
            activate("Share this file")
            compose.waitFor("the sheet offers both") { heard("Share with changes") && heard("Share original") }
            activate("Share with changes")
            compose.waitFor("the copy with the change is handed to Android's share sheet") { shared.isNotEmpty() }
            assertTrue("the copy has the highlight", String(shared.single(), Charsets.ISO_8859_1).contains("Highlight"))
            shared.clear()
            activate("Document menu")
            activate("Share this file")
            compose.waitFor("the sheet again") { heard("Share original") }
            activate("Share original")
            compose.waitFor("the original is handed over") { shared.isNotEmpty() }
            assertTrue("the original has no highlight", !String(shared.single(), Charsets.ISO_8859_1).contains("Highlight"))
        }
    }

}
