// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/**
 * What stands above the pages for a document with a form (F-50, S-02): **one notice at a time** (the Adobe notice for a hybrid form, "can't be filled" for a pure XFA form, then the one that says scripts are not
 * run), each closed with OK and never shown again for this document in this window, and under it **the hint** ("This document has a form · 2 of 6 filled" with "Show fields"). [held] is true while the viewer shows a
 * notice of its own (the read-only note, the repaired hint): this one waits, so there is never more than one notice. The pages start below this strip, as under every notice (04, "Notices").
 */
@Composable
fun FormsStrip(controller: FormsController, held: Boolean, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val notice = controller.noticeNow(held)
    if (notice == null && !controller.hintShown) return
    Column(modifier) {
        if (notice != null) {
            FormNoticeCard(
                text = stringResource(
                    when (notice) {
                        FormNotice.XfaPure -> R.string.notice_xfa_pure
                        FormNotice.XfaHybrid -> R.string.notice_xfa_hybrid
                        FormNotice.ScriptsNotRun -> R.string.notice_scripts_not_run
                    },
                ),
                tag = FormTags.notice(notice),
                onOk = { scope.launch { controller.closeNotice(notice) } },
            )
        }
        // The hint (the fill count, Fill in, Show fields) is not drawn while a field is the active one (WO-24 phase B round 3): at 200% text on a phone it is 700 px tall and, with the bar, left the page about 80 px.
        // The form bar says "Field N of M" and what the person is on; the hint is back as soon as they leave the field (Done), with its count and Show fields as before.
        if (controller.hintShown && controller.active == null) FormHint(
            controller.filled, controller.total, controller.fieldsShown,
            onToggle = { controller.fieldsShown = !controller.fieldsShown },
            onFillIn = { scope.launch { controller.fillIn() } },
        )
    }
}

/** A notice as the viewer's others look: a card with its words and OK. */
@Composable
internal fun FormNoticeCard(text: String, tag: String, onOk: () -> Unit, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(colors.bar, RoundedCornerShape(16.dp))
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .padding(16.dp)
            .testTag(tag)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text, color = colors.text)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton48(stringResource(R.string.notice_ok), FormTags.NOTICE_OK, colors.accent, onOk)
        }
    }
}
