// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

/** What "Find file" did (D-17, SH-11; F-03, "One document per file"). */
enum class RelocateOutcome {
    /** The document now has the file at the new place. */
    Moved,

    /** Nothing changed: not a `content://` address, no document to move, or the new place cannot be read. */
    NotMoved,

    /**
     * The new place already has a document of its own with unsaved changes, a pending save or a save note that cannot be read: **refused**, nothing was written,
     * and both documents stay as they were. The reason shown is cycle 38's: "This file already has unsaved changes or an unfinished save in Foldmark. Open it
     * from Home to finish them first."
     */
    Refused,
}

/** What Home's "Find file" did: it went through, or it was refused for the reason of [RelocateOutcome.Refused] (and nothing was taken, opened or written). */
enum class FindFileResult { Done, Refused }
