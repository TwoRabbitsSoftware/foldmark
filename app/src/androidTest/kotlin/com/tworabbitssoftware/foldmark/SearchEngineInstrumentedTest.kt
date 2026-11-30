// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.core.model.SearchHit
import com.tworabbitssoftware.foldmark.core.model.SearchOptions
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.core.session.SearchUpdate
import com.tworabbitssoftware.foldmark.core.session.SessionState
import com.tworabbitssoftware.foldmark.engine.api.TextPoint
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.DensePdf
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import com.tworabbitssoftware.foldmark.testing.fixtures.Fixtures
import kotlinx.coroutines.flow.toList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * WO-15 (m3a-search-engine): the engine's search and text calls on the real MuPDF, through the session. 41 matches in a test file give 41 hits on the right pages; case, accents, match
 * case and whole words; a page with no text; the first page's hits arrive before a 1,000-page search ends; the author's copy restriction (searching stays allowed); and the text between
 * two points over several pages.
 */
@RunWith(AndroidJUnit4::class)
class SearchEngineInstrumentedTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    @get:Rule val offMainWrites = OffMainWriteDetector()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() = resetApp(compose)

    @After fun tearDown() = resetApp(compose)

    private fun waitFor(what: String, timeoutMillis: Long = 60_000, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis, condition)
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for $what", e)
        }
    }

    private fun withDocument(bytes: ByteArray, block: (session: DocumentSession) -> Unit) {
        val provider = DeviceProvider(context, "normal", bytes)
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_DEBUG_OPEN_URI, provider.address)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("the first page") { compose.onAllNodesWithTag(ViewerTags.page(0)).fetchSemanticsNodes().isNotEmpty() }
            val session = app().sessions.peek(MAIN_WINDOW)!!
            waitFor("the document to be open") { session.state.value is SessionState.Open }
            block(session)
        }
    }

    private fun fixture(name: String): ByteArray {
        val copy = Fixtures.copyTo(context, name, File(context.cacheDir, "search-test"))
        return try {
            copy.readBytes()
        } finally {
            copy.delete()
        }
    }

    private fun DocumentSession.hitsOf(query: String, options: SearchOptions = SearchOptions()): List<SearchHit> =
        compose.blockingWithClock { search(query, options).toList() }.flatMap { it.hits }

    // ---------------------------------------------------------------- the hits

    @Test fun fortyOneMatchesGiveFortyOneHitsOnTheRightPages() {
        withDocument(TestPdf.build(pages = 41)) { session ->
            val hits = session.hitsOf("cacak")
            assertEquals(41, hits.size)
            assertEquals("one on each page, in page order", (0 until 41).toList(), hits.map { it.page })
            assertTrue("each hit is the word as the page spells it", hits.all { it.match.equals("cacak", ignoreCase = true) })
            for (hit in hits) {
                assertEquals(0, hit.indexOnPage)
                assertEquals("one shape, the word is on one line", 1, hit.quads.size)
                val size = session.knownPageSize(hit.page) ?: compose.blockingWithClock { session.pageSize(hit.page) }
                val q = hit.quads.single()
                assertTrue("the shape lies on the page: $q on $size", q.ulX >= 0f && q.urX <= size.widthPt && q.ulY >= 0f && q.llY <= size.heightPt)
                assertTrue("a shape with a width and a height", q.urX > q.ulX && q.llY > q.ulY)
            }
        }
    }

    @Test fun theSearchFoldsCaseAndAccentsByDefault() {
        withDocument(TestPdf.build(pages = 3)) { session ->
            assertEquals("the accents of the query do not matter", 3, session.hitsOf("Čačak").size)
            assertEquals("nor does the case", 3, session.hitsOf("ČAČAK").size)
            assertEquals("a phrase over several words", 3, session.hitsOf("šabac  žabalj").size)
        }
    }

    @Test fun matchCaseAndWholeWordsAreOptions() {
        withDocument(TestPdf.build(pages = 3)) { session ->
            assertEquals("match case: the page says Cacak, not CACAK", 0, session.hitsOf("CACAK", SearchOptions(matchCase = true)).size)
            assertEquals(3, session.hitsOf("Cacak", SearchOptions(matchCase = true)).size)
            assertEquals("a part of a word is found by default", 3, session.hitsOf("cac").size)
            assertEquals("and not with whole words", 0, session.hitsOf("cac", SearchOptions(wholeWords = true)).size)
            assertEquals(3, session.hitsOf("cacak", SearchOptions(wholeWords = true)).size)
        }
    }

    @Test fun aPageWithNoTextGivesNoHitsAndAScanSaysTheDocumentHasNoSearchableText() {
        withDocument(fixture(Fixtures.SCANNED_IMAGE)) { session ->
            val updates: List<SearchUpdate> = compose.blockingWithClock { session.search("the").toList() }
            assertTrue(updates.last().finished)
            assertFalse("no page had text", updates.last().anyText)
            assertTrue(updates.all { it.hits.isEmpty() })
        }
        withDocument(fixture(Fixtures.PLAIN_TEXT)) { session ->
            val updates: List<SearchUpdate> = compose.blockingWithClock { session.search("zzzzqqqq").toList() }
            assertTrue("a document with text and no match is searchable: the screen says No results", updates.last().anyText)
            assertTrue(updates.all { it.hits.isEmpty() })
        }
    }

    @Test fun theFirstPagesHitsArriveBeforeTheSearchOfAThousandPagesEnds() {
        withDocument(TestPdf.build(pages = 1000)) { session ->
            val started = System.nanoTime()
            val arrivals = ArrayList<Pair<Long, SearchUpdate>>()
            compose.blockingWithClock(timeoutMillis = 240_000) {
                session.search("cacak").collect { arrivals += (System.nanoTime() - started) to it }
            }
            assertEquals(1000, arrivals.size)
            val (firstAt, first) = arrivals.first()
            val (lastAt, last) = arrivals.last()
            assertEquals(1, first.hits.size)
            assertEquals(0, first.hits.single().page)
            assertFalse("the first update is not the end", first.finished)
            assertEquals(1, first.pagesSearched)
            assertTrue(last.finished)
            assertEquals(1000, arrivals.sumOf { it.second.hits.size })
            assertTrue("the first hits arrived at ${firstAt / 1_000_000} ms, the search ended at ${lastAt / 1_000_000} ms", firstAt < lastAt / 2)
        }
    }

    // ---------------------------------------------------------------- a page too heavy to read in full

    private fun enginePid(): Int =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).runningAppProcesses.firstOrNull { it.processName.endsWith(":engine") }?.pid ?: -1

    /**
     * WO-15 round 2 (rq-3ff9c59d41a2 MIN-3): a too-slow read is never an engine death. A page of 40,000 words of 8 letters (over 300,000 letters, the cap of the search's read) is searched: the
     * letters are read one at a time with a time budget and the read stops at the cap or the budget, so the call answers inside its deadline, the engine process is the same before and
     * after (no restart), the hits are capped and the search says it was cut short.
     */
    @Test fun aPageTooHeavyToReadInFullIsSearchedInsideTheDeadlineWithoutAnEngineRestart() {
        withDocument(DensePdf.build(words = 40_000, letters = 8, perLine = 100)) { session ->
            val before = enginePid()
            val started = System.nanoTime()
            val updates: List<SearchUpdate> = compose.blockingWithClock(timeoutMillis = 120_000) { session.search("aaaaaaaa").toList() }
            val seconds = (System.nanoTime() - started) / 1e9
            assertEquals("the engine process was not restarted", before, enginePid())
            assertEquals(0, session.reloads.value)
            assertTrue("the search answered in $seconds s", seconds < 10.0)
            val hits = updates.flatMap { it.hits }
            assertTrue("the hits of the page are capped: ${hits.size}", hits.isNotEmpty() && hits.size <= 300)
            assertTrue("and the search says it was cut short", updates.last().cutShort)
        }
    }

    // ---------------------------------------------------------------- the author's restriction

    @Test fun anOwnerRestrictedFileCannotBeCopiedButCanBeSearched() {
        withDocument(fixture(Fixtures.OWNER_RESTRICTED)) { session ->
            assertFalse("the author forbade copying", compose.blockingWithClock { session.copyAllowed() })
            assertEquals("searching stays allowed (F-31)", 1, session.hitsOf("restrictedpage1").size)
        }
        withDocument(fixture(Fixtures.PLAIN_TEXT)) { session ->
            assertTrue("a file with no restriction", compose.blockingWithClock { session.copyAllowed() })
        }
    }

    // ---------------------------------------------------------------- the text between two points

    @Test fun theTextBetweenTwoPointsRunsOverPagesAndComesInEitherOrder() {
        withDocument(TestPdf.build(pages = 3)) { session ->
            val hits = session.hitsOf("cacak")
            val first = hits.first { it.page == 0 }.quads.single()
            val last = hits.first { it.page == 2 }.quads.single()
            val from = TextPoint(0, first.ulX + 1f, (first.ulY + first.llY) / 2f)
            val to = TextPoint(2, last.urX - 1f, (last.ulY + last.llY) / 2f)
            val selection = compose.blockingWithClock { session.textBetween(from, to) }
            val lines = selection.text.lines()
            assertEquals("a line per page: $lines", 3, lines.size)
            assertEquals("page 1 from the first word to its end", "Cacak Cuprija Durdevdan Sabac Zabalj page 1", lines[0])
            assertEquals("page 2 whole", "Cacak Cuprija Durdevdan Sabac Zabalj page 2", lines[1])
            assertEquals("page 3 to the end of its first word", "Cacak", lines[2])
            assertEquals(listOf(0, 1, 2), selection.parts.map { it.page })
            assertTrue("one shape per line", selection.parts.all { it.quads.size == 1 })
            assertFalse(selection.truncated)
            val reversed = compose.blockingWithClock { session.textBetween(to, from) }
            assertEquals("either order gives the same text", selection.text, reversed.text)
        }
    }

    @Test fun theTextBetweenTwoPointsOnOnePageIsTheLettersBetweenThem() {
        withDocument(fixture(Fixtures.PLAIN_TEXT)) { session ->
            val hit = session.hitsOf("needle1").first { it.page == 0 }
            val q = hit.quads.single()
            val y = (q.ulY + q.llY) / 2f
            val selection = compose.blockingWithClock { session.textBetween(TextPoint(0, q.ulX + 1f, y), TextPoint(0, q.urX - 1f, y)) }
            assertEquals("needle1", selection.text)
            assertEquals(1, selection.parts.single().quads.size)
        }
    }

    @Test fun aPointOnNoLetterGoesToTheNearestOneAndTwoPointsOnEmptySpaceOfAPageWithNoTextGiveNothing() {
        withDocument(TestPdf.build(pages = 1)) { session ->
            val whole = compose.blockingWithClock { session.textBetween(TextPoint(0, 0f, 0f), TextPoint(0, 10_000f, 10_000f)) }
            assertTrue("from the corner to beyond the page is the whole text: ${whole.text}", whole.text.startsWith("Cacak"))
        }
        withDocument(fixture(Fixtures.SCANNED_IMAGE)) { session ->
            assertTrue(compose.blockingWithClock { session.textBetween(TextPoint(0, 10f, 10f), TextPoint(0, 100f, 100f)) }.isEmpty)
        }
    }
}
