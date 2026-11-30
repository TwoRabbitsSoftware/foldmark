// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.sign

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tworabbitssoftware.foldmark.core.model.SavedSignature
import com.tworabbitssoftware.foldmark.core.model.SignatureKind
import com.tworabbitssoftware.foldmark.core.model.SignatureStore
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme

/** Test tags of the page that manages the saved signatures (S-06). */
object ManageTags {
    const val PAGE = "manage-signatures-page"
    const val BACK = "manage-signatures-back"
    const val TITLE = "manage-signatures-title"
    const val EMPTY = "manage-signatures-empty"
    const val SUMMARY = "manage-signatures-summary"
    const val ADD_SIGNATURE = "manage-signatures-add"
    const val ADD_INITIALS = "manage-initials-add"
    const val DIALOG = "manage-signatures-delete-dialog"
    const val CONFIRM = "manage-signatures-delete-confirm"
    const val CANCEL = "manage-signatures-delete-cancel"

    fun row(id: String) = "manage-signature-$id"

    fun delete(id: String) = "manage-signature-delete-$id"
}

/**
 * S-06's page for the saved signatures and initials (F-51: "deletable in S-06"; 10-settings: "a list with Delete and Add"): each with its picture, what it is and when it was added, a Delete that asks
 * first, and Add a signature / Add initials (they open S-07 from Settings, where Done keeps them and places nothing). **Only five are kept**, so Add is unavailable at five, with the reason.
 */
@Composable
fun ManageSignaturesPage(controller: SigningController, onBack: () -> Unit, topInset: Dp, modifier: Modifier = Modifier) {
    val colors = FoldmarkTheme.colors
    var asking by remember { mutableStateOf<SavedSignature?>(null) }
    LaunchedEffect(Unit) { controller.refresh() }
    val saved = controller.saved
    Column(modifier.fillMaxSize().background(colors.bg).testTag(ManageTags.PAGE)) {
        Row(Modifier.fillMaxWidth().background(colors.bar).padding(top = topInset).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = stringResource(R.string.manage_back)
            Box(
                Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onBack).semantics { contentDescription = back }.testTag(ManageTags.BACK),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(24.dp)) { backArrow(colors.text) } }
            Text(stringResource(R.string.manage_title), color = colors.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp).semantics { heading() }.testTag(ManageTags.TITLE))
        }
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (saved.isEmpty()) {
                Text(stringResource(R.string.manage_empty), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.testTag(ManageTags.EMPTY))
            } else {
                Text(pluralStringResource(R.plurals.manage_summary, saved.size, saved.size, SignatureStore.MAX_SAVED), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.testTag(ManageTags.SUMMARY))
                for (one in saved) ManageRow(one) { asking = one }
            }
            val full = saved.size >= SignatureStore.MAX_SAVED
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ManageButton(stringResource(R.string.manage_add_signature), !full, ManageTags.ADD_SIGNATURE, Modifier.weight(1f)) { controller.createForSettings(SignatureKind.Signature) }
                ManageButton(stringResource(R.string.manage_add_initials), !full, ManageTags.ADD_INITIALS, Modifier.weight(1f)) { controller.createForSettings(SignatureKind.Initials) }
            }
            if (full) Text(stringResource(R.string.manage_full), color = colors.muted, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
    asking?.let { one ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.manage_confirm_title), color = colors.text, fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.manage_confirm_body), color = colors.muted, fontSize = 16.sp, lineHeight = 24.sp) },
            dismissButton = { TextButton(onClick = { asking = null }, modifier = Modifier.heightIn(min = 48.dp).testTag(ManageTags.CANCEL)) { Text(stringResource(R.string.manage_confirm_cancel)) } },
            confirmButton = {
                TextButton(onClick = { controller.delete(one.id); asking = null }, modifier = Modifier.heightIn(min = 48.dp).testTag(ManageTags.CONFIRM)) {
                    Text(stringResource(R.string.manage_confirm_delete), color = colors.danger, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = colors.bar,
            modifier = Modifier.testTag(ManageTags.DIALOG),
        )
    }
}

@Composable
private fun ManageRow(one: SavedSignature, onDelete: () -> Unit) {
    val colors = FoldmarkTheme.colors
    val title = savedTitle(one)
    val added = stringResource(R.string.picker_added, remember(one.addedMillis) { DateUtils.formatDateTime(null, one.addedMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR) })
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, colors.outline, RoundedCornerShape(16.dp)).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp).testTag(ManageTags.row(one.id)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SignatureThumb(one.art, colors.text, Modifier.size(width = 110.dp, height = 48.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(added, color = colors.muted, fontSize = 14.sp)
        }
        val spoken = stringResource(R.string.manage_delete_spoken, "$title, $added")
        Box(
            Modifier.heightIn(min = 48.dp).minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onDelete).semantics { contentDescription = spoken }.testTag(ManageTags.delete(one.id)),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.manage_delete), color = colors.danger, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp)) }
    }
}

@Composable
private fun ManageButton(text: String, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Box(
        modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .border(1.dp, colors.outline, RoundedCornerShape(26.dp))
            .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics { disabled() })
            .alpha(if (enabled) 1f else 0.4f)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = colors.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.backArrow(color: Color) {
    val stroke = size.minDimension / 10f
    drawLine(color, Offset(size.width * 0.85f, size.height / 2f), Offset(size.width * 0.15f, size.height / 2f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.15f, size.height / 2f), Offset(size.width * 0.45f, size.height * 0.2f), strokeWidth = stroke, cap = StrokeCap.Round)
    drawLine(color, Offset(size.width * 0.15f, size.height / 2f), Offset(size.width * 0.45f, size.height * 0.8f), strokeWidth = stroke, cap = StrokeCap.Round)
}
