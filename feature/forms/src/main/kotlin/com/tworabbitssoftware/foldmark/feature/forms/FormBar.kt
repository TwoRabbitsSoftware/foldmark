// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** Test tags of the form bar, the hint and the choice list (a test finds a control by what it is for, not by where it is drawn). */
object FormTags {
    const val BAR = "form-bar"
    const val PREVIOUS = "form-previous"
    const val NEXT = "form-next"
    const val DONE = "form-done"
    const val POSITION = "form-position"
    const val HINT = "form-hint"
    const val HINT_TOGGLE = "form-hint-toggle"
    const val HINT_FILL_IN = "form-hint-fill-in"
    const val RESTRICTED_DIALOG = "form-restricted-dialog"
    const val RESTRICTED_OK = "form-restricted-ok"
    const val SHEET = "choice-sheet"
    const val SHEET_CLOSE = "choice-close"
    const val SHEET_DONE = "choice-done"
    const val SHEET_OWN = "choice-own"
    const val SHEET_OWN_INPUT = "choice-own-input"
    const val EDITOR = "form-editor"
    const val EDITOR_INPUT = "form-editor-input"
    const val CHECK = "form-check"
    const val MESSAGE = "form-message"
    const val NOTICE_OK = "form-notice-ok"
    fun notice(n: FormNotice) = "form-notice-${n.name}"
    fun row(value: String) = "choice-row-$value"
}

/** What the form bar shows: which field the person is on, as the order the bar steps through numbers it. */
data class FormBarState(
    /** The label of the field (its tooltip, else its name). */
    val label: String,
    /** The field's place in the bar's order, from 1. */
    val position: Int,
    /** How many fields the bar steps through. */
    val count: Int,
) {
    init {
        require(count >= 1 && position in 1..count) { "position $position of $count" }
    }

    val canPrevious: Boolean get() = position > 1
    val canNext: Boolean get() = position < count
}

/**
 * The form bar (F-50, design frame FormBar): **Previous field**, the field's label over "Field 2 of 6", **Next field** and **Done**. It sits above the keyboard (the viewer places it); every button is
 * at least 48 dp. A button that has nowhere to go is shown dimmed and does nothing (it stays in the tab order, so a screen reader says it is unavailable).
 *
 * @param fieldFocus asks the field's name and place in the bar to take the focus (a keyboard comes back to it when the pick list closes).
 */
@Composable
fun FormBar(
    state: FormBarState,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    fieldFocus: FocusRequester = remember { FocusRequester() },
) {
    val colors = FoldmarkTheme.colors
    val formLabel = stringResource(R.string.form_bar_label)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.bar)
            .border(BorderStroke(1.dp, colors.border))
            .padding(horizontal = 4.dp)
            .testTag(FormTags.BAR)
            .semantics { contentDescription = formLabel },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(stringResource(R.string.form_previous), "‹", state.canPrevious, FormTags.PREVIOUS, onPrevious)
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .padding(horizontal = 8.dp)
                .testTag(FormTags.POSITION)
                .focusRequester(fieldFocus)
                .focusable(),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(state.label, color = colors.text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.form_position, state.position, state.count), color = colors.muted, maxLines = 1)
        }
        BarButton(stringResource(R.string.form_next), "›", state.canNext, FormTags.NEXT, onNext)
        Spacer(Modifier.width(4.dp))
        Box48(stringResource(R.string.form_done), FormTags.DONE, onDone)
    }
}

@Composable
private fun BarButton(description: String, glyph: String, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
            .testTag(tag)
            .semantics {
                contentDescription = description
                if (!enabled) disabled()
            },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(glyph, color = colors.text, fontWeight = FontWeight.Medium)
    }
}

/** The text button of the bar (Done): the target is 48 dp high and as wide as its text needs. */
@Composable
private fun Box48(text: String, tag: String, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = colors.accent, fontWeight = FontWeight.Medium)
    }
}
