// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The second line of annotate mode's top bar (spec 04 S-03, cycle 71; the lead's decisions): on Compact the save status alone; with the rail the tool and its colour, then the status, joined by " · "; a read-only
 * file with no changes says "Read-only · Save becomes Save a copy" in place of the status, and once there are changes the status. Sample text uses place names.
 */
class AnnotateBarTextTest {
    private val readOnlyWords = "Read-only · Save becomes Save a copy"

    @Test fun `on Compact the line is the save status alone`() {
        val bar = AnnotateBarLine(tool = null, readOnlyWords = null)
        assertEquals("1 change, not saved yet", annotateBarText("1 change, not saved yet", noChanges = false, bar = bar))
        assertEquals("No changes", annotateBarText("No changes", noChanges = true, bar = bar))
    }

    @Test fun `with the rail the tool and its colour come first, joined to the status by a middle dot`() {
        val bar = AnnotateBarLine(tool = "Highlight · Yellow", readOnlyWords = null)
        assertEquals("Highlight · Yellow · 1 change, not saved yet", annotateBarText("1 change, not saved yet", noChanges = false, bar = bar))
        assertEquals("Highlight · Yellow · No changes", annotateBarText("No changes", noChanges = true, bar = bar))
        assertEquals("a tool with no colour is named alone", "Select · 3 changes, not saved yet", annotateBarText("3 changes, not saved yet", noChanges = false, bar = AnnotateBarLine("Select", null)))
    }

    @Test fun `a read-only file with no changes says its words in place of the status, with the rail too`() {
        assertEquals(readOnlyWords, annotateBarText("No changes", noChanges = true, bar = AnnotateBarLine(null, readOnlyWords)))
        assertEquals("Pen · Red · $readOnlyWords", annotateBarText("No changes", noChanges = true, bar = AnnotateBarLine("Pen · Red", readOnlyWords)))
    }

    @Test fun `a read-only file with changes says the status, not the words`() {
        assertEquals("2 changes, not saved yet", annotateBarText("2 changes, not saved yet", noChanges = false, bar = AnnotateBarLine(null, readOnlyWords)))
        assertEquals("Underline · Blue · 2 changes, not saved yet", annotateBarText("2 changes, not saved yet", noChanges = false, bar = AnnotateBarLine("Underline · Blue", readOnlyWords)))
    }
}
