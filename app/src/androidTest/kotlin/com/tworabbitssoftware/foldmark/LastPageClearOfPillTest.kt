// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tworabbitssoftware.foldmark.feature.viewer.NavigationTags
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerTags
import com.tworabbitssoftware.foldmark.testing.fakeprovider.TestPdf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **The last page can come out from under the page pill** (viewer polish, the reviewer's NIT-1 of rq-decb7d907422): the floating page pill stands at the bottom centre, and at the end of a document it used to lie on
 * the bottom strip of the LAST page for good, so a "Try again" or a mark there could not be reached. The page list's end padding now holds the pill's room too.
 *
 * Checks, on the real activity and a real document: at the start the pill says "Page 1 of 3" (the page count and the first page are as before); scrolled to the end, the last page's bottom edge is above the pill's
 * top edge, and the pill says "Page 3 of 3". It runs on the phone and on the open fold (the fold's pages are taller than the window, the case of the Try again failure of tk-799220fe74ab).
 */
@RunWith(AndroidJUnit4::class)
class LastPageClearOfPillTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val hangGuard: org.junit.rules.Timeout = org.junit.rules.Timeout.seconds(300)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun tearDown() = resetApp(compose)

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun pillSays(): String =
        compose.onNodeWithTag(NavigationTags.PILL).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")

    @Test fun theLastPageScrollsClearOfThePagePill() {
        compose.withOpenDocument(context, TestPdf.build(pages = 3)) { _ ->
            compose.waitFor("the pill") { compose.present(NavigationTags.PILL) }
            assertTrue("at the start the pill names page 1 of 3: '${pillSays()}'", pillSays().contains("Page 1 of 3"))
            val firstTop = bounds(ViewerTags.page(0)).top

            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(2)
            compose.waitFor("the last page") { compose.present(ViewerTags.page(2)) }
            // scrolling to the last item puts its START at the top: a page taller than the window (the open fold) goes on, so scroll as far as the list goes, to its very end
            compose.onNodeWithTag(ViewerTags.LIST).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
            compose.waitForIdle()
            Thread.sleep(800)
            val page = bounds(ViewerTags.page(2))
            val pill = bounds(NavigationTags.PILL)
            saveScreenshot("last-page-clear-of-pill")
            assertTrue("the last page's bottom edge (${page.bottom}) is above the pill's top edge (${pill.top}): the pill no longer lies on the page's bottom strip", page.bottom <= pill.top)
            assertTrue("at the end the pill names page 3 of 3: '${pillSays()}'", pillSays().contains("Page 3 of 3"))

            // and back at the top the first page is where it was
            compose.onNodeWithTag(ViewerTags.LIST).performScrollToIndex(0)
            compose.waitFor("the first page") { compose.present(ViewerTags.page(0)) }
            compose.waitForIdle()
            Thread.sleep(500)
            assertEquals("the first page is where it was at the start", firstTop, bounds(ViewerTags.page(0)).top, 1f)
        }
    }
}
