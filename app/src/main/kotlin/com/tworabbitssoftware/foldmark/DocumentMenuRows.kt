// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark

import com.tworabbitssoftware.foldmark.core.model.DocumentMenuRow
import com.tworabbitssoftware.foldmark.feature.recovery.saveCopyMenuRow
import com.tworabbitssoftware.foldmark.feature.recovery.shareMenuRow
import com.tworabbitssoftware.foldmark.feature.settings.helpMenuRow
import com.tworabbitssoftware.foldmark.feature.settings.settingsMenuRow

/**
 * The rows of SH-04, the Document menu, assembled in one place (technical plan WO-4). Each module that owns a row **contributes** it as a
 * [DocumentMenuRow] and this function adds it to the list: Save a copy and Discard changes (WO-2, `feature/recovery`), Share (WO-12, `feature/recovery`),
 * Settings (WO-13), Help (WO-14). `feature/viewer` draws the list in the fixed order of 04, hides a row nobody contributed, and draws the Zoom row itself
 * (nobody contributes it).
 *
 * [windowKey] names the window the menu belongs to, for the rows that act on its document.
 */
fun documentMenuRows(app: FoldmarkApp, windowKey: String): List<DocumentMenuRow> = listOfNotNull(
    // F-71, cycle keep-a-copy: Save a copy is a row for every document, except one whose earlier changes are held back (there it isn't shown, as Save isn't; 04 "Earlier changes held back")
    app.recoveryOf(windowKey)?.takeIf { app.sessions.peek(windowKey)?.readOnlyReason?.value != com.tworabbitssoftware.foldmark.core.session.ReadOnlyReason.HeldBack }?.let { saveCopyMenuRow(app, it) },
    app.share.controllerOf(windowKey)?.let { shareMenuRow(app, it) }, // WO-12: Share opens SH-05 (RecoveryHost draws it)
    settingsMenuRow(app, app.settings::open), // WO-13: Settings opens S-06 in place of the document, which stays open under it
    helpMenuRow(app) { app.help.open() }, // WO-14: Help and about opens S-09 (the topics) in place of the document, which stays open under it
)
