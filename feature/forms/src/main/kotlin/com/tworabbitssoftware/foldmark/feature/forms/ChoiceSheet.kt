// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * The choice list (SH-10, design frame FormChoice) for a drop-down or a list: the field's label, "Field 3 of 6 · choose one" (or "choose any"), **Close**, one row of at least 52 dp for each option with a
 * radio mark (one choice) or a check mark (several), for an editable drop-down the row "Or type your own", and **Done**.
 *
 * It is the panel only: the viewer puts it at the bottom of the window (or beside the page in a wide one) and shows it for as long as the field is the one being filled.
 *
 * @param onChosen a row was tapped: the value the field should get now ([ChoiceModel.afterTap]); the caller makes the entry and passes the field again with the new value.
 * @param onTyped the text the person typed in "Or type your own" (an editable drop-down), when they finish it with the keyboard's Done.
 * @param onClose Close: put the sheet away and stay on the field.
 * @param onDone Done: the person is finished with the form for now. A choice of one also calls it after a tap ([ChoiceModel.closesOnTap]), so the caller can step on.
 */
@Composable
fun ChoiceSheet(
    field: FormField,
    position: Int,
    count: Int,
    onChosen: (String) -> Unit,
    onTyped: (String) -> Unit,
    onClose: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FoldmarkTheme.colors
    var typing by rememberSaveable(field.id.value) { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(colors.bar)
            .border(BorderStroke(1.dp, colors.border), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .testTag(FormTags.SHEET),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(field.label, color = colors.text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val hint = when (ChoiceModel.hintKind(field)) {
                    ChoiceHint.One -> stringResource(R.string.choice_position_one, position, count)
                    ChoiceHint.Any -> stringResource(R.string.choice_position_any, position, count)
                }
                Text(hint, color = colors.muted)
            }
            TextButton48(stringResource(R.string.choice_close), FormTags.SHEET_CLOSE, colors.text, onClose)
        }
        LazyColumn(modifier = Modifier.weight(1f, fill = false).heightIn(max = 360.dp)) {
            items(field.options, key = { it.value }) { option ->
                OptionRow(
                    label = option.label,
                    selected = ChoiceModel.isSelected(field, option.value),
                    several = ChoiceModel.takesSeveral(field),
                    tag = FormTags.row(option.value),
                    onClick = {
                        onChosen(ChoiceModel.afterTap(field, option.value))
                        if (ChoiceModel.closesOnTap(field)) onDone()
                    },
                )
            }
            if (ChoiceModel.canTypeOwn(field)) {
                item(key = "own") {
                    if (typing) {
                        OwnAnswer(field, onTyped = { onTyped(it) })
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(role = Role.Button) { typing = true }
                                .padding(horizontal = 20.dp)
                                .testTag(FormTags.SHEET_OWN),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.choice_type_own), color = colors.accent, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
            TextButton48(stringResource(R.string.choice_done), FormTags.SHEET_DONE, colors.accent, onDone)
        }
    }
}

@Composable
private fun OptionRow(label: String, selected: Boolean, several: Boolean, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val spoken = stringResource(if (selected) R.string.choice_row_selected else R.string.choice_row_not_selected, label)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = if (several) Role.Checkbox else Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp)
            .testTag(tag)
            .semantics(mergeDescendants = true) {
                contentDescription = spoken
                this.selected = selected
                role = if (several) Role.Checkbox else Role.RadioButton
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(selected, several)
        Text(label, color = colors.text, modifier = Modifier.padding(start = 16.dp).weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The radio or check mark: a ring (a rounded square for several) that is filled with the accent when selected. */
@Composable
private fun Mark(selected: Boolean, several: Boolean) {
    val colors = FoldmarkTheme.colors
    val shape = if (several) RoundedCornerShape(4.dp) else CircleShape
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(shape)
            .background(if (selected) colors.accent else colors.bar)
            .border(BorderStroke(2.dp, if (selected) colors.accent else colors.outline), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Text(if (several) "✓" else "●", color = colors.onAccent)
    }
}

@Composable
private fun OwnAnswer(field: FormField, onTyped: (String) -> Unit) {
    val colors = FoldmarkTheme.colors
    var text by remember(field.id.value) { mutableStateOf(if (ChoiceModel.isSelected(field, field.value) || field.options.any { it.value == field.value }) "" else field.value) }
    val hint = stringResource(R.string.choice_type_own_hint)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .border(BorderStroke(1.dp, colors.outline), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(color = colors.text),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotEmpty()) onTyped(text) }),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(FormTags.SHEET_OWN_INPUT).semantics { contentDescription = hint },
        )
    }
}

/** A text button of at least 48 dp. */
@Composable
internal fun TextButton48(text: String, tag: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit, state: String? = null) {
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp)
            .semantics { if (state != null) stateDescription = state }
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, fontWeight = FontWeight.Medium)
    }
}
