// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * The hint over a document that has a form (S-02): "This document has a form · 2 of 6 filled", **Fill in** (the first field not yet filled; a way in without a finger on the page) and a switch that shows or hides the frames of the fields ("Show fields"). [filled] and [total] count the
 * fields a person can fill ([FormNavigation.filledCount] and [FormNavigation.order]).
 */
@Composable
fun FormHint(filled: Int, total: Int, fieldsShown: Boolean, onToggle: () -> Unit, onFillIn: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.soft)
            .border(BorderStroke(1.dp, colors.border), RoundedCornerShape(0.dp))
            .padding(start = 16.dp, end = 4.dp)
            .testTag(FormTags.HINT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(pluralStringResource(R.plurals.form_hint, total, filled, total), color = colors.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        // Fill in opens the first field not yet filled, so TalkBack, Switch Access and a keyboard reach every field through the form bar (08 Level 1, F-50 cycle 70)
        TextButton48(stringResource(R.string.form_fill_in), FormTags.HINT_FILL_IN, colors.accent, onFillIn)
        TextButton48(
            stringResource(if (fieldsShown) R.string.form_hide_fields else R.string.form_show_fields),
            FormTags.HINT_TOGGLE,
            colors.accent,
            onToggle,
        )
    }
}
