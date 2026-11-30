// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.data.store

import com.tworabbitssoftware.foldmark.core.model.DocumentId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The 30-day draft rule (F-72, INV-1 audit row "The 30-day draft removal"): a warning at 30 days, removal at least 3 days after the warning was FIRST shown, never before it
 * was shown, and never for a pending save.
 */
class DraftRulesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_000 * day

    @Test fun aYoungDraftIsKept() {
        assertEquals(DraftDecision.Keep, DraftRules.decide(WorkState.Unsaved, now - 29 * day, null, now))
    }

    @Test fun aThirtyDayOldDraftIsWarnedAboutAndNotRemovedBecauseItsWarningWasNeverShown() {
        assertEquals(DraftDecision.Warn(30), DraftRules.decide(WorkState.Unsaved, now - 30 * day, null, now))
        assertEquals("however old it is", DraftDecision.Warn(400), DraftRules.decide(WorkState.Unsaved, now - 400 * day, null, now))
    }

    @Test fun aDraftIsRemovedNoSoonerThanThreeDaysAfterItsWarningWasFirstShown() {
        val shown = now - 3 * day + 1
        assertEquals("a millisecond short of three days", DraftDecision.Warn(31), DraftRules.decide(WorkState.Unsaved, now - 31 * day, shown, now))
        assertEquals("three days", DraftDecision.Remove, DraftRules.decide(WorkState.Unsaved, now - 31 * day, now - 3 * day, now))
    }

    /** The architect's MAJ-1: a showing is for ONE draft. A record older than the draft's last change belongs to an earlier draft and removes nothing. */
    @Test fun aShowingOlderThanTheDraftsLastChangeIsNoShowingOfThisDraft() {
        val changed = now - 31 * day
        assertEquals("shown a day before the last change, four days ago: it was for an earlier draft", DraftDecision.Warn(31), DraftRules.decide(WorkState.Unsaved, changed, changed - day, now))
        assertEquals("shown at the very moment of the last change: it counts", DraftDecision.Remove, DraftRules.decide(WorkState.Unsaved, changed, changed, now))
        assertEquals("shown after the last change: it counts", DraftDecision.Remove, DraftRules.decide(WorkState.Unsaved, changed, changed + day, now))
    }

    @Test fun aShowingFromAnEarlierDraftIsReplacedNotKept() {
        val warnings = DraftWarnings(File(tmp.root, "draft-warnings.kv"))
        val id = DocumentId("doc-1")
        warnings.markShown(id, 100L)
        warnings.markShown(id, 900L, changedAtMillis = 500L) // the draft changed at 500, after the record at 100: a new draft, a new first showing
        assertEquals(900L, warnings.shownAt(id))
        warnings.markShown(id, 1_500L, changedAtMillis = 500L) // shown again for the same draft: the first showing stays
        assertEquals(900L, warnings.shownAt(id))
    }

    @Test fun aPendingSaveIsNeverRemovedByAgeOrWarnedAbout() {
        assertEquals(DraftDecision.Keep, DraftRules.decide(WorkState.Pending, now - 400 * day, now - 100 * day, now))
    }

    @Test fun aCleanFileHasNothingToRemove() {
        assertEquals(DraftDecision.Keep, DraftRules.decide(WorkState.Clean, now - 400 * day, now - 100 * day, now))
    }

    @Test fun aDraftWithAnUnknownAgeIsKept() {
        assertEquals(DraftDecision.Keep, DraftRules.decide(WorkState.Unsaved, 0L, now - 100 * day, now))
    }

    @Test fun theRecordKeepsTheFirstTimeAndForgetsWhenTheDraftIsGone() {
        val warnings = DraftWarnings(File(tmp.root, "draft-warnings.kv"))
        val id = DocumentId("doc-1")
        assertNull(warnings.shownAt(id))
        warnings.markShown(id, 100L)
        warnings.markShown(id, 900L) // shown again: the clock still counts from the first time
        assertEquals(100L, warnings.shownAt(id))
        assertEquals("a new reader of the file sees it", 100L, DraftWarnings(File(tmp.root, "draft-warnings.kv")).shownAt(id))
        warnings.forget(id)
        assertNull(warnings.shownAt(id))
    }

    @Test fun aDamagedRecordReadsAsNeverShownWhichOnlyDelaysARemoval() {
        val file = File(tmp.root, "draft-warnings.kv")
        file.writeText("not a record\n")
        assertNull(DraftWarnings(file).shownAt(DocumentId("doc-1")))
    }
}
