// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.HeldKeyboard
import com.tworabbitssoftware.foldmark.ui.design.rememberFieldValue
import com.tworabbitssoftware.foldmark.ui.design.rememberKeyboardAcrossTurns

/** Test tags of the Save a copy sheet (F-71, cycle keep-a-copy). */
object SaveCopyTags {
    const val SHEET = "save-copy-sheet"
    const val NAME = "save-copy-name"
    const val SAVES_TO = "save-copy-saves-to"
    const val CHANGE = "save-copy-change"
    const val SAVE = "save-copy-save"
    const val CANCEL = "save-copy-cancel"
    const val SAVING = "save-copy-saving"
    const val PROBLEM = "save-copy-problem"
    const val PROBLEM_SAFE = "save-copy-problem-safe"
}

/**
 * The Save a copy sheet (F-71; cycle keep-a-copy): the file's name, **"Saves to Downloads"** with **Change** (the system save picker), and **Save** and **Cancel**. While the copy is written it says so and its buttons rest. When the copy
 * could not be made the sheet stays, says why ("Not enough space to save", with "Your changes are safe on this phone." for a PDF with changes; or "This place can't be written to"), and nothing has changed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveCopySheet(
    sheet: CopySheet,
    onNameChange: (String) -> Unit,
    onChange: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    if (sheet !is CopySheet.Open) return
    val colors = FoldmarkTheme.colors
    val title = stringResource(R.string.save_copy_title)
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { if (!sheet.saving) onCancel() },
        sheetState = state,
        containerColor = colors.bar,
        contentColor = colors.text,
        // the drag handle is 48 dp wide (Material's own is 32 dp, a touch target the Accessibility Test Framework refuses), as Go to page has it
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(width = 48.dp) },
        // only the status bar is kept clear of at the top: the sheet reaches the window's bottom edge and its content keeps clear of the navigation bar and of the keyboard (below), as Go to page does (the same
        // sheet with a text field: with another setting the keyboard walk left a strip of the dimmed page, 42 dp high, above the sheet, a touch target that is too small, found on pdf-phone)
        contentWindowInsets = { WindowInsets.statusBars },
        modifier = Modifier.testTag(SaveCopyTags.SHEET).semantics { paneTitle = title },
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = colors.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            val nameLabel = stringResource(R.string.save_copy_name_label)
            val across = rememberKeyboardAcrossTurns() // here, in the sheet's own window (K10)
            val (name, onName) = rememberFieldValue(sheet.name)
            HeldKeyboard(across) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        onName(it)
                        if (it.text != sheet.name) onNameChange(it.text)
                    },
                    enabled = !sheet.saving,
                    singleLine = true,
                    label = { Text(nameLabel) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (!sheet.saving) onSave() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.field, unfocusedContainerColor = colors.field, disabledContainerColor = colors.field,
                        focusedBorderColor = colors.accent, unfocusedBorderColor = colors.outline,
                        focusedTextColor = colors.text, unfocusedTextColor = colors.text, disabledTextColor = colors.muted,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().then(across.modifier).testTag(SaveCopyTags.NAME).semantics { contentDescription = nameLabel },
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.save_copy_saves_to), color = colors.text, fontSize = 16.sp, modifier = Modifier.weight(1f).testTag(SaveCopyTags.SAVES_TO))
                TextButton(onClick = onChange, enabled = !sheet.saving, modifier = Modifier.heightIn(min = 48.dp).testTag(SaveCopyTags.CHANGE)) {
                    Text(stringResource(R.string.save_copy_change), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            sheet.problem?.let { problem ->
                val words = stringResource(
                    when (problem) {
                        CopyProblem.NoSpace -> R.string.reason_long_no_space
                        CopyProblem.CantWrite -> R.string.reason_long_read_only_place
                        CopyProblem.InUse -> R.string.save_copy_in_use
                        CopyProblem.OwnFile -> R.string.save_copy_own_file
                    },
                )
                Column(Modifier.fillMaxWidth().testTag(SaveCopyTags.PROBLEM).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
                    Text(words, color = colors.danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    // a PDF with changes keeps them: they are on this phone whatever happened to the copy
                    if (problem == CopyProblem.NoSpace && sheet.plan.withChanges) {
                        Text(stringResource(R.string.save_copy_changes_safe), color = colors.text, fontSize = 15.sp, modifier = Modifier.testTag(SaveCopyTags.PROBLEM_SAFE))
                    }
                }
            }
            if (sheet.saving) {
                Row(Modifier.fillMaxWidth().testTag(SaveCopyTags.SAVING).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = colors.text, strokeWidth = 3.dp)
                    Text(stringResource(R.string.save_copy_saving), color = colors.text, fontSize = 16.sp, modifier = Modifier.padding(start = 12.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, enabled = !sheet.saving, modifier = Modifier.heightIn(min = 48.dp).testTag(SaveCopyTags.CANCEL)) {
                    Text(stringResource(R.string.save_copy_cancel), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onSave, enabled = !sheet.saving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(SaveCopyTags.SAVE),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                ) { Text(stringResource(R.string.save_copy_save), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}
