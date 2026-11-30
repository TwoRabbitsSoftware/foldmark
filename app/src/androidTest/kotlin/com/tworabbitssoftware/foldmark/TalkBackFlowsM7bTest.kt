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
