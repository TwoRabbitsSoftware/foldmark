// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/** What the screens show about saving (the save status line, D-17). */
enum class SaveState { Clean, Unsaved, Interrupted, AfterS1, AfterLater, AfterRestoreFailed, NotAvailable }

/**
 * The part of [SaveState] that the **save journal** can hold. A journal exists only while a save is pending, so it can never hold
 * [SaveState.Clean] or [SaveState.Unsaved]. [SaveState.NotAvailable] is not stored either: it is worked out from the file being out of reach,
 * so it is not here. "Later" is not a state of its own: it is recorded as [AfterLater].
 */
enum class PendingState { Interrupted, AfterS1, AfterLater, AfterRestoreFailed }

/**
 * One **save journal**: a record of a save that is under way, written with a rename (technical-approach section 5, step 3.4).
 * Owned by `data/save`. It is not the edit journal ([EditJournalEntry]).
 *
 * "Target" means the user's file; the pending, earlier pending and backup files are in the app's private storage.
 *
 * @property targetUri the address of the user's file.
 * @property pendingFile the complete new version, private.
 * @property earlierPendingFiles pending files of earlier tries that are kept until the save is confirmed.
 * @property backupFile the copy of the old version made before the user's file is written over.
 * @property backupCreatedMillis when the backup was made, in milliseconds since 1970.
 * @property oldSha256 the checksum of the target as it was when the save began.
 * @property newSha256 the checksum of the new version.
 * @property preCopySize the size of the target just before it was written over (null until measured).
 * @property preCopyModifiedMillis the target's last-changed time just before it was written over (null until measured).
 * @property preCopySha256 the checksum of the target just before it was written over (null until measured).
 */
data class SaveJournalEntry(
    val documentId: DocumentId,
    val targetUri: String,
    val state: PendingState,
    val pendingFile: String,
    val earlierPendingFiles: List<String>,
    val backupFile: String,
    val backupCreatedMillis: Long,
    val oldSha256: String,
    val oldSize: Long,
    val newSha256: String,
    val newSize: Long,
    val preCopySize: Long?,
    val preCopyModifiedMillis: Long?,
    val preCopySha256: String?,
)
