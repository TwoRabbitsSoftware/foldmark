// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.Quad
import com.tworabbitssoftware.foldmark.core.model.SelectionActionId
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.feature.search.SelectionTags
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The operator's report on APK 27 (2026-11-21, a PDF manual): a selected line that starts with a bullet was drawn as a **slanted band** (the bullet is a smaller glyph that sits lower, and the shape was made
 * of the first letter's left corners and the last letter's right corners). Here the engine is the real one (MuPDF), on a page whose list line starts with a small bullet. **The shape of a line of a selection
 * is a rectangle as tall as the tallest letter**, and so is the shape a **Highlight** made from it stores in the file.
 */
@RunWith(AndroidJUnit4::class)
class SelectionBandInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    /** A page like the operator's: a list line whose bullet is a smaller glyph (10 points) before text of 18 points, and a plain line of 18 points below it. */
    private fun manual() = SearchSelectSupport.small(1, width = 595, height = 842, raw = {
        "BT /F1 10 Tf 40 700 Td (\\225) Tj /F1 18 Tf 14 0 Td ( Brightness adjusting: 11 levels of) Tj ET\n" +
            "BT /F1 18 Tf 40 660 Td (Second plain line of text) Tj ET"
    }) { "" }

    private fun assertRectangle(what: String, q: Quad) {
        assertEquals("$what: the top is level", q.ulY, q.urY, 0.05f)
        assertEquals("$what: the bottom is level", q.llY, q.lrY, 0.05f)
        assertEquals("$what: the left side is upright", q.ulX, q.llX, 0.05f)
        assertEquals("$what: the right side is upright", q.urX, q.lrX, 0.05f)
    }

    @Test fun theShapeOfASelectedLineThatStartsWithASmallBulletIsARectangleAsTallAsTheTallestLetter() {
        compose.withOpenDocument(context, manual()) { session ->
            val word = compose.wordRect(session, "Brightness")
            val last = compose.wordRect(session, "levels")
            val plain = compose.wordRect(session, "Second")
            val y = (word.top + word.bottom) / 2f
            val bullet = compose.blockingWithClock { session.textBetween(TextPoint(0, 41f, y), TextPoint(0, last.right - 1f, y)) }
            assertTrue("the line was selected: ${bullet.text}", bullet.text.startsWith("•") && bullet.text.endsWith("levels"))
            val q = bullet.parts.single().quads.single()
            assertRectangle("a line that starts with a bullet", q)
            val plainQuad = compose.blockingWithClock { session.textBetween(TextPoint(0, plain.left + 1f, (plain.top + plain.bottom) / 2f), TextPoint(0, plain.right - 1f, (plain.top + plain.bottom) / 2f)) }.parts.single().quads.single()
            assertTrue("as tall as the letters of the line: ${q.llY - q.ulY} against ${plainQuad.llY - plainQuad.ulY}", q.llY - q.ulY >= plainQuad.llY - plainQuad.ulY - 0.5f)
            // and the search hit of the text that follows the bullet is the same kind of rectangle
            val hit = compose.blockingWithClock { session.search("levels of").let { flow -> val all = ArrayList<com.tworabbitssoftware.foldmark.core.model.SearchHit>(); flow.collect { all += it.hits }; all } }.single()
            hit.quads.forEach { assertRectangle("a search hit", it) }
        }
    }

    @Test fun aHighlightMadeFromThatSelectionIsStoredAsARectangle() {
        compose.withOpenDocument(context, manual()) { session ->
            val selection = selectionOf(session)
            val word = compose.wordRect(session, "Brightness")
            val last = compose.wordRect(session, "levels")
            val y = (word.top + word.bottom) / 2f
            // the selection the handles make: from the bullet to the end of the line
            InstrumentationRegistry.getInstrumentation().runOnMainSync { selection.dragTo(TextPoint(0, 41f, y), 0, last.right - 1f, y) }
            compose.waitFor("the selection and its menu") { selection.selection != null && compose.present(SelectionTags.MENU) }
            assertRectangle("the shape drawn", selection.selection!!.parts.single().quads.single())
            val ledger = app().editLedgers.forDocument(session.id)
            val before = ledger.unsavedCount.value
            compose.onNodeWithTag(SelectionTags.action(SelectionActionId.Highlight)).performClick()
            compose.waitFor("the highlight in the journal") { ledger.unsavedCount.value == before + 1 }
            val at = compose.blockingWithClock { session.annotationsAt(0, word.centre.x, y) }
            val highlight = at.firstOrNull { it.quads.isNotEmpty() } ?: throw AssertionError("no highlight with a shape at the bullet line: $at")
            assertEquals(1, highlight.quads.size)
            assertRectangle("the highlight kept in the file", highlight.quads.single())
            assertTrue("and it covers the line from the bullet: ${highlight.quads.single().ulX}", abs(highlight.quads.single().ulX - 40f) < 3f)
        }
    }
}
