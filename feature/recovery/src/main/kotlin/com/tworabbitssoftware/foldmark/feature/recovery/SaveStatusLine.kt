// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.data.save.FailReason
import com.tworabbitssoftware.foldmark.data.save.SaveStatus
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** Test tags of the recovery screens. */
object RecoveryTags {
    const val STATUS = "save-status"

    /** The whole line (its box, padding and Save button included), as the page area sees it: the height the pages move by when the line comes in. */
    const val STATUS_LINE = "save-status-line"
    const val SAVE_BUTTON = "save-button"
    const val RESOLVE = "resolve"
    const val WAIT = "wait-for-save"
    const val PROGRESS = "save-progress"
    fun button(id: String) = "recovery-button-$id"

    /** The reason a dialog button is unavailable, shown under it. */
    fun reason(id: String) = "recovery-button-$id-reason"
    const val DIALOG_BODY = "recovery-dialog-body"
}

/** The words for [reason] after "Not saved: " (the status line). */
@Composable
fun shortReason(reason: FailReason): String = stringResource(
    when (reason) {
        FailReason.NoSpace -> R.string.reason_short_no_space
        FailReason.ReadOnlyPlace -> R.string.reason_short_read_only_place
        FailReason.InputOutput -> R.string.reason_short_io
        FailReason.EngineRestarted -> R.string.reason_short_engine
        FailReason.NotAvailable -> R.string.reason_short_not_available
        FailReason.NotOpen -> R.string.reason_short_not_open
        FailReason.BackupMissing -> R.string.reason_short_backup_missing
        FailReason.UnfinishedSaveUnreadable -> R.string.reason_short_unfinished_unreadable
        FailReason.ChangedElsewhere -> R.string.reason_short_changed_elsewhere
        FailReason.Unknown -> R.string.reason_short_unknown
    },
)

/** The sentence for [reason] in Save failed. [restoreOffered]: Restore the old version is offered, so the backup-missing sentence says so too. */
@Composable
fun longReason(reason: FailReason, restoreOffered: Boolean = false): String = stringResource(
    when (reason) {
        FailReason.NoSpace -> R.string.reason_long_no_space
        FailReason.ReadOnlyPlace -> R.string.reason_long_read_only_place
        FailReason.InputOutput -> R.string.reason_long_io
        FailReason.EngineRestarted -> R.string.reason_long_engine
        FailReason.NotAvailable -> R.string.reason_long_not_available
        FailReason.NotOpen -> R.string.reason_long_not_open
        FailReason.BackupMissing -> if (restoreOffered) R.string.reason_long_backup_missing_restore else R.string.reason_long_backup_missing
        FailReason.UnfinishedSaveUnreadable -> R.string.reason_long_unfinished_unreadable
        FailReason.ChangedElsewhere -> R.string.reason_long_changed_elsewhere
        FailReason.Unknown -> R.string.reason_long_unknown
    },
)

/**
 * The one line under the file name that says where the user's work is (04-screens, "The save status line"), with the tonal Save button next to it. It is a
 * live region for TalkBack, announced politely. While a save runs, the Save button is gone and "Wait for the save to finish" says why the edit tools wait.
 *
 * @param onResolve opens D-17; null hides the Resolve action.
 * @param readOnly the document is read-only: a short lasting **Read-only** sign stands at the end of the line (spec 04, "Notices": it stays once the read-only
 * note is dismissed, so the reader always knows why Save and Highlight are not there; the real top bar takes it over later, WO-5).
 */
@Composable
fun SaveStatusLine(
    status: SaveStatus,
    onSave: () -> Unit,
    onResolve: (() -> Unit)?,
    modifier: Modifier = Modifier,
    canSave: Boolean = true,
    /** The text is shown on one line, cut with an ellipsis if it is longer: the line is pinned to a height while a stroke is drawn (see [RecoveryHost]'s `holdLayout`). */
    oneLine: Boolean = false,
    /** Set in annotate mode: the line is the second line of its top bar and says the tool (with the rail) or the read-only words ([annotateBarText]). */
    bar: AnnotateBarLine? = null,
) {
    val colors = FoldmarkTheme.colors
    val saving = status is SaveStatus.Saving || status is SaveStatus.Checking
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        // as the second line of annotate mode's top bar ([bar]) the line is the text ALONE: no Save button (every S-03 frame has only Undo, Redo and Done in the bar; the person saves after Done), no progress bar, no
        // waiting line, no hint with Resolve (they are the viewer's top bar's, after Done). So its height is the text's, whatever the status says, and the pages do not move when the status changes.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = statusText(status).let { text -> if (bar == null) text else annotateBarText(text, status is SaveStatus.NoChanges, bar) },
                color = colors.text,
                // the second line of a top bar is ONE line, cut with an ellipsis (so its height never depends on the words), as is the line while a stroke is drawn
                maxLines = if (oneLine || bar != null) 1 else Int.MAX_VALUE,
                overflow = if (oneLine || bar != null) androidx.compose.ui.text.style.TextOverflow.Ellipsis else androidx.compose.ui.text.style.TextOverflow.Clip,
                modifier = Modifier
                    .weight(1f)
                    .testTag(RecoveryTags.STATUS)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (bar == null && !saving && canSave && status !is SaveStatus.NoChanges && status !is SaveStatus.SavedJustNow && status !is SaveStatus.SaveACopyOnly) {
                FilledTonalButton(onClick = onSave, modifier = Modifier.testTag(RecoveryTags.SAVE_BUTTON)) { Text(stringResource(R.string.action_save)) }
            }
        }
        if (bar != null) return@Column
        when (status) {
            is SaveStatus.Saving -> LinearProgressIndicator(progress = { status.percent / 100f }, modifier = Modifier.fillMaxWidth().testTag(RecoveryTags.PROGRESS))
            SaveStatus.Checking -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag(RecoveryTags.PROGRESS))
            else -> Unit
        }
        if (saving) {
            Text(stringResource(R.string.wait_for_save), color = colors.muted, modifier = Modifier.testTag(RecoveryTags.WAIT))
        }
        val unfinished = status is SaveStatus.MayBeIncomplete || status is SaveStatus.HoldsNewVersion || status is SaveStatus.CantTell || (status is SaveStatus.Unsaved && status.lastSaveDidNotFinish)
        if (unfinished) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.status_hint_unfinished), color = colors.muted, modifier = Modifier.weight(1f))
                if (onResolve != null) {
                    TextButton(onClick = onResolve, modifier = Modifier.testTag(RecoveryTags.RESOLVE)) { Text(stringResource(R.string.status_resolve)) }
                }
            }
        }
    }
}

/**
 * **What annotate mode's top bar says in its second line** (spec 04 S-03, cycle 71; the architect's read of the round-5 frames and the lead's decisions): the title is "Annotate", and the second line is **the save status line**
 * itself. [tool] is "Highlight · Yellow" (the tool and its colour only, no thickness or opacity) in a window with the rail, null on Compact (there the tool stays on the active-tool line above the tools).
 * [readOnlyWords] is "Read-only · Save becomes Save a copy" for a read-only file, null for any other: **a read-only file with no changes says them in place of the status**; once there are changes it says the status.
 */
class AnnotateBarLine(val tool: String?, val readOnlyWords: String?)

/** The line of annotate mode's top bar for a window with or without the rail ([tool] null on Compact) and a file that is read-only or not. */
@Composable
fun annotateBarLine(tool: String?, readOnly: Boolean): AnnotateBarLine = AnnotateBarLine(tool, if (readOnly) stringResource(R.string.annotate_bar_read_only) else null)

/** The text of the second line of annotate mode's top bar: [status] (the save status text) or, for a read-only file with no changes, its words, after [AnnotateBarLine.tool] and " · " when there is one. */
fun annotateBarText(status: String, noChanges: Boolean, bar: AnnotateBarLine): String {
    val core = if (noChanges && bar.readOnlyWords != null) bar.readOnlyWords else status
    return if (bar.tool != null) "${bar.tool} · $core" else core
}

/** The text of the status line for [status]. */
@Composable
fun statusText(status: SaveStatus): String = when (status) {
    SaveStatus.NoChanges -> stringResource(R.string.status_no_changes)
    is SaveStatus.Unsaved -> pluralStringResource(R.plurals.status_unsaved, status.changes, status.changes)
    is SaveStatus.Saving -> stringResource(R.string.status_saving, status.percent)
    SaveStatus.Checking -> stringResource(R.string.status_checking)
    is SaveStatus.SavedJustNow -> stringResource(R.string.status_saved)
    is SaveStatus.NotSaved -> stringResource(R.string.status_not_saved, shortReason(status.reason))
    is SaveStatus.MayBeIncomplete -> stringResource(R.string.status_incomplete)
    is SaveStatus.LowStorage -> stringResource(R.string.status_low_storage)
    is SaveStatus.SaveACopyOnly -> stringResource(R.string.status_save_a_copy_only)
    SaveStatus.CantTell -> stringResource(R.string.status_cant_tell)
    SaveStatus.HoldsNewVersion -> stringResource(R.string.status_holds_new)
}
