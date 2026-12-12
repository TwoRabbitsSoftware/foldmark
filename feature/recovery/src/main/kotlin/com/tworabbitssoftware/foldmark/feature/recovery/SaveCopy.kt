// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

/**
 * What the Save a copy sheet needs to know about the open document (F-71, F-98; cycle keep-a-copy), read when the sheet opens.
 *
 * @property fileName the name offered: the file's own name when nothing was changed; F-71's default name ("name (copy).pdf") when the copy carries changes.
 * @property mimeType the exact type the copy is made as: `application/pdf`, or the type the file was recognised as (the type Share uses).
 * @property withChanges a PDF whose copy carries unsaved changes: a failure then says "Your changes are safe on this phone."
 * @property becomesOpenDocument false while a save is pending (INV-1): then the copy is written and nothing else changes, the original stays open and marked unfinished.
 */
data class CopyPlan(val fileName: String, val mimeType: String, val withChanges: Boolean, val becomesOpenDocument: Boolean)

/**
 * A copy that was written and read back.
 *
 * @property address where it is (`content://`).
 * @property displayName its name as the place gave it (Downloads gives a free name when the one asked for was taken).
 * @property inDownloads it was written to Downloads ("Saved to Downloads as *name*"); false after Change ("Saved as *name*": the picker does not say where).
 * @property becomesOpenDocument the app opens the copy as the document and puts it in the original's place in Recent files.
 */
data class SavedCopy(val address: String, val displayName: String, val inDownloads: Boolean, val becomesOpenDocument: Boolean)

/** Why a copy was not made. The open document did not change. */
enum class CopyProblem {
    /** "Not enough space to save". */
    NoSpace,

    /** "This place can't be written to". */
    CantWrite,

    /** Change picked a file that another document with unfinished work uses: nothing was written there. */
    InUse,

    /** The picker gave the document's own file (or the one its pending save writes into): nothing was written there. */
    OwnFile,
}

/** Where the Save a copy sheet is. */
sealed interface CopySheet {
    data object Hidden : CopySheet

    /** The sheet is open: [name] is what is in the name field, [saving] while the copy is being written and read back, [problem] after a failure (the sheet stays, nothing changed). */
    data class Open(val plan: CopyPlan, val name: String, val saving: Boolean = false, val problem: CopyProblem? = null) : CopySheet
}
