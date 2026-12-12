// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.data.save.OriginalShare
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** Test tags of SH-05. */
object ShareTags {
    const val SHEET = "share-sheet"
    const val WITH_CHANGES = "share-with-changes"
    const val WITH_CHANGES_UNAVAILABLE = "share-with-changes-unavailable"
    const val ORIGINAL = "share-original"
    const val ORIGINAL_UNAVAILABLE = "share-original-unavailable"
    const val CLOSE = "share-close"
    const val PREPARING = "share-preparing"
    const val FAILED = "share-failed"
    const val DETAIL = "share-detail"
}

/** SH-05 as a sheet over the page, in its three forms (design: unsaved changes, pending save with the old version, pending save with the old version unavailable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    state: ShareState,
    onShareWithChanges: () -> Unit,
    onShareOriginal: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (state is ShareState.Hidden) return
    val colors = FoldmarkTheme.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = colors.bar,
        // the grabber is a picture drawn below (the default handle is a 32 dp control: a touch target that is too small, found by the M7b audit)
        dragHandle = null,
        modifier = Modifier.testTag(ShareTags.SHEET),
        // The sheet reaches down to the bottom edge, under the navigation bar, and its CONTENT keeps clear of the bar (the padding below, which scrolls with it). With the default insets the sheet
        // stopped above the bar, and the strip of the dimmed page left uncovered there was the sheet's "Close sheet" target, 24 dp high (tk-35fd466e3ad3, found on a 360 dp phone by the M7b audit).
        contentWindowInsets = { androidx.compose.foundation.layout.WindowInsets.safeDrawing.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal) },
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 120.dp).verticalScroll(rememberScrollState())
                .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars.only(androidx.compose.foundation.layout.WindowInsetsSides.Bottom))
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            Box(Modifier.padding(top = 12.dp, bottom = 8.dp).align(Alignment.CenterHorizontally).size(width = 32.dp, height = 4.dp).background(colors.muted, RoundedCornerShape(2.dp)))
            when (state) {
                ShareState.Hidden -> Unit
                ShareState.Preparing -> Row(Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag(ShareTags.PREPARING), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = colors.text, strokeWidth = 3.dp)
                    Spacer(Modifier.size(16.dp))
                    Text(stringResource(R.string.share_preparing), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                }
                is ShareState.Failed -> Column(Modifier.testTag(ShareTags.FAILED), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.share_failed_title), color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    val body = when {
                        state.oldVersionUnavailable -> stringResource(R.string.share_failed_old_unavailable)
                        state.reason == null -> stringResource(R.string.share_failed_changes_unavailable)
                        else -> stringResource(R.string.share_failed_info, shortReason(state.reason))
                    }
                    Text(body, color = colors.text, modifier = Modifier.testTag(ShareTags.DETAIL))
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ok)) }
                }
                is ShareState.Choosing -> Choices(state, onShareWithChanges, onShareOriginal, onDismiss)
            }
        }
    }
}

@Composable
private fun Choices(state: ShareState.Choosing, onShareWithChanges: () -> Unit, onShareOriginal: () -> Unit, onDismiss: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val close = stringResource(R.string.share_close)
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.share_title, state.fileName), color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(if (state.pending) R.string.share_subtitle_pending else R.string.share_subtitle),
                color = colors.muted,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag(ShareTags.CLOSE).semantics { contentDescription = close }) { Text("✕", color = colors.text, fontSize = 20.sp) }
    }
    Spacer(Modifier.height(16.dp))
    if (!state.canShareChanges) {
        // read-only (04, SH-05; cycle 37): the earlier unsaved changes cannot be shown on this file, so they cannot be shared yet; shown unavailable, with the reason
        Choice(stringResource(R.string.share_with_changes), stringResource(R.string.share_with_changes_read_only), enabled = false, tag = ShareTags.WITH_CHANGES_UNAVAILABLE, onClick = {})
        Spacer(Modifier.height(12.dp))
    } else {
        val detail = when {
            state.pending && state.changes > 0 -> pluralStringResource(R.plurals.share_with_changes_detail_pending, state.changes, state.changes)
            state.pending -> stringResource(R.string.share_with_changes_detail_pending_no_count)
            else -> pluralStringResource(R.plurals.share_with_changes_detail, state.changes, state.changes)
        }
        Choice(stringResource(R.string.share_with_changes), detail, enabled = true, tag = ShareTags.WITH_CHANGES, onClick = onShareWithChanges)
        Spacer(Modifier.height(12.dp))
    }
    when (state.original) {
        OriginalShare.LastSaved -> Choice(stringResource(R.string.share_original), stringResource(R.string.share_original_detail), true, ShareTags.ORIGINAL, onShareOriginal)
        OriginalShare.OldVersion -> Choice(stringResource(R.string.share_old_version), stringResource(R.string.share_old_version_detail), true, ShareTags.ORIGINAL, onShareOriginal)
        // unavailable, with the reason under it (04: "Unavailable items show why")
        OriginalShare.Unavailable -> Choice(stringResource(R.string.share_old_version), stringResource(R.string.share_old_version_unavailable), false, ShareTags.ORIGINAL_UNAVAILABLE, {})
    }
}

/** One choice of SH-05: a bordered card with its title and its words. An unavailable one is drawn muted, says why under its title and does nothing. */
@Composable
private fun Choice(title: String, detail: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = colors.bar,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .testTag(tag)
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { disabled() }),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(title, color = if (enabled) colors.text else colors.muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = colors.muted, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 2.dp).testTag(ShareTags.DETAIL + "-" + tag))
        }
    }
}
