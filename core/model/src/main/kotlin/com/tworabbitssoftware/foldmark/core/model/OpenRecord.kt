// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

/**
 * What the app knew about the user's file when it was opened (or when the last save was confirmed): its size, its last-changed time and its
 * checksum. Any of the three can be unknown (null): a provider may give no size, no time, or the checksum was not taken yet.
 *
 * The save compares it with the file as it is before writing (the "changed elsewhere" check, D-07). At the end of a save, `data/save` hands the
 * record of the file it just verified to the edit ledger (`EditLedger.markSavedNotSwapped`), which stores it in the same step as the
 * "saved up to" mark, so the next save compares against the file as this save left it.
 */
data class OpenRecord(val sizeBytes: Long?, val modifiedMillis: Long?, val sha256: String?)
