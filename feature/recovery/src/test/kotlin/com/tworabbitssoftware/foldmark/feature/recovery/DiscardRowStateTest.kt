// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * K30 and K31, spec 04 SH-04 (the MVP): the Discard changes row of the Document menu. Hidden only for a file that can never hold changes (another file type); otherwise it follows what a Discard would drop:
 * available when that is something, unavailable with its reason when it is nothing (the reason says "unfinished save" when a save is pending and the changes are inside it).
 */
class DiscardRowStateTest {
    @Test fun `with nothing to drop and no save pending the row is there but unavailable`() {
        assertEquals(DiscardRowState.NothingToDiscard, discardRowState(ReadOnlyReason.None, 0, savePending = false))
    }

    @Test fun `with something to drop the row is available, with a save pending or not`() {
        assertEquals(DiscardRowState.Available, discardRowState(ReadOnlyReason.None, 1, savePending = false))
        assertEquals(DiscardRowState.Available, discardRowState(ReadOnlyReason.None, 12, savePending = false))
        assertEquals("a change made after Later can go", DiscardRowState.Available, discardRowState(ReadOnlyReason.None, 1, savePending = true))
    }

    @Test fun `with nothing to drop and a save pending the row says the changes stay until the save is finished`() {
        assertEquals(DiscardRowState.HeldBySave, discardRowState(ReadOnlyReason.None, 0, savePending = true))
    }

    @Test fun `a file of another type has no row, whatever the count`() {
        assertEquals(DiscardRowState.Hidden, discardRowState(ReadOnlyReason.Format, 0, savePending = false))
        assertEquals(DiscardRowState.Hidden, discardRowState(ReadOnlyReason.Format, 3, savePending = false))
        assertEquals(DiscardRowState.Hidden, discardRowState(ReadOnlyReason.Format, 0, savePending = true))
    }

    @Test fun `while earlier changes are held back the row follows the count like any document`() {
        assertEquals("after a failed replay D-03 is never shown, so this is the way out", DiscardRowState.Available, discardRowState(ReadOnlyReason.HeldBack, 4, savePending = false))
        assertEquals(DiscardRowState.NothingToDiscard, discardRowState(ReadOnlyReason.HeldBack, 0, savePending = false))
        assertEquals(DiscardRowState.HeldBySave, discardRowState(ReadOnlyReason.HeldBack, 0, savePending = true))
    }
}
