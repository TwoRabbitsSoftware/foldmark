// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.feature.forms

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tworabbitssoftware.foldmark.core.model.FormField
import com.tworabbitssoftware.foldmark.core.model.FormFieldKind
import com.tworabbitssoftware.foldmark.core.model.FormFields
import com.tworabbitssoftware.foldmark.core.session.DocumentSession
import com.tworabbitssoftware.foldmark.feature.viewer.ViewerState
import com.tworabbitssoftware.foldmark.ui.design.FoldmarkTheme
import com.tworabbitssoftware.foldmark.ui.design.clearOfSystemBars
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * What the forms put over the page area (F-50, WO-21): the text editor over the field being filled in, the form bar above the keyboard, SH-10, and the short message. It stands in the same box as the
 * viewer ([BoxScope]), so the editor can be placed over the field from where the viewer says the field is, and the bar sits at the bottom of the page area, which the app makes smaller by the keyboard while
 * [FormsController.editing] (so the bar is above the keyboard and the field is brought into the part that is left).
 */
@Composable
fun BoxScope.FormsLayer(controller: FormsController, session: DocumentSession, viewer: ViewerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var origin by remember { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val field = controller.activeField
    // the viewer brings a field into the middle of the page area, which the keyboard has made smaller
    LaunchedEffect(controller, session, viewer) {
        controller.reveal = { page, rect -> viewer.revealRect(session, page, rect.left, rect.top, rect.right, rect.bottom) }
    }
    LaunchedEffect(controller.editing, field?.id, area.height) {
        val f = controller.activeField
        if (controller.editing && f != null) {
            delay(150) // the keyboard comes in a slide: the last size is the one that counts
            controller.reveal(f.page, f.rect)
        }
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot(); area = it.size }) {
        if (controller.restricted) FormRestrictedDialog(onOk = controller::dismissRestricted)
        if (controller.editing && field != null) FieldEditor(controller, field, viewer, origin, area, scope)
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().clearOfSystemBars(WindowInsetsSides.Horizontal),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            controller.message?.let { FormMessageLine(it, onGone = controller::clearMessage) }
            val bar = controller.barState()
            if (controller.sheetOpen) {
                val sheetField = controller.sheetField()
                if (sheetField != null && bar != null) {
                    ChoiceSheet(
                        field = sheetField, position = bar.position, count = bar.count,
                        onChosen = { value -> scope.launch { controller.choose(value) } },
                        onTyped = { text -> scope.launch { controller.typedOwn(text) } },
                        onClose = controller::closeSheet,
                        onDone = { scope.launch { controller.done() } },
                    )
                }
            } else if (bar != null) {
                if (field?.kind == FormFieldKind.CheckBox) CheckBoxAction(on = field.value != FormFields.OFF, onClick = { scope.launch { controller.toggleActiveCheckBox() } })
                FormBar(
                    state = bar,
                    onPrevious = { scope.launch { controller.previous() } },
                    onNext = { scope.launch { controller.next() } },
                    onDone = { scope.launch { controller.done() } },
                )
            }
        }
    }
}

/** The text editor, over the field: as wide as the field (not narrower than a thumb) and as high (not lower than a line), kept inside the page area. */
@Composable
private fun FieldEditor(controller: FormsController, field: FormField, viewer: ViewerState, origin: Offset, area: IntSize, scope: kotlinx.coroutines.CoroutineScope) {
    val colors = FoldmarkTheme.colors
    val density = LocalDensity.current
    val topLeft = viewer.pointInRoot(field.page, field.rect.left, field.rect.top)?.minus(origin) ?: return
    val bottomRight = viewer.pointInRoot(field.page, field.rect.right, field.rect.bottom)?.minus(origin) ?: return
    val minW = with(density) { 160.dp.toPx() }
    val minH = with(density) { (if (field.multiline) 96.dp else 44.dp).toPx() }
    val w = maxOf(bottomRight.x - topLeft.x, minW)
    val h = maxOf(bottomRight.y - topLeft.y, minH)
    val x = topLeft.x.coerceIn(0f, maxOf(0f, area.width - w))
    val y = topLeft.y.coerceIn(0f, maxOf(0f, area.height - h))
    val focus = remember(field.id) { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(field.id) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    val label = field.label
    Box(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
            .background(colors.page, RoundedCornerShape(4.dp))
            .border(BorderStroke(2.dp, colors.accent), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(FormTags.EDITOR),
        contentAlignment = if (field.multiline) Alignment.TopStart else Alignment.CenterStart,
    ) {
        BasicTextField(
            value = controller.draft,
            onValueChange = controller::typed,
            singleLine = !field.multiline,
            textStyle = androidx.compose.material3.MaterialTheme.typography.bodyLarge.copy(color = androidx.compose.ui.graphics.Color(0xFF15171C)),
            cursorBrush = SolidColor(colors.accent),
            visualTransformation = if (field.password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (field.password) KeyboardType.Password else KeyboardType.Text,
                imeAction = if (field.multiline) ImeAction.Default else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { scope.launch { controller.done() } }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(FormTags.EDITOR_INPUT).semantics { contentDescription = label },
        )
    }
}

/** A check box that is the active field, for the bar to switch (a screen reader has no frame to touch). */
@Composable
private fun CheckBoxAction(on: Boolean, onClick: () -> Unit) {
    val colors = FoldmarkTheme.colors
    Row(Modifier.fillMaxWidth().background(colors.bar).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
        TextButton48(stringResource(if (on) R.string.form_uncheck else R.string.form_check), FormTags.CHECK, colors.accent, onClick)
    }
}

/** The short message ("This field is full: it holds up to 5 characters."): read out when it appears, gone after a few seconds. */
@Composable
private fun FormMessageLine(message: FormMessage, onGone: () -> Unit) {
    val colors = FoldmarkTheme.colors
    LaunchedEffect(message) {
        delay(4_000)
        onGone()
    }
    val text = when (message) {
        is FormMessage.Full -> pluralStringResource(R.plurals.form_field_full, message.maxLength, message.maxLength)
        FormMessage.ReadOnly -> stringResource(R.string.form_read_only)
        FormMessage.NotSaved -> stringResource(R.string.form_not_saved)
        FormMessage.HeldBack -> stringResource(R.string.form_held_back)
    }
    Box(
        Modifier.padding(8.dp).background(colors.chip, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp).testTag(FormTags.MESSAGE)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, color = colors.onChip, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** D-12 for a form: the author of the document does not allow filling it in (F-04, F-50 cycle 70). Which action, and that the author set the restriction; OK. Public for the accessibility audit (the reviewer's NIT-2 in rq-bf7e0427c004). */
@Composable
fun FormRestrictedDialog(onOk: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onOk,
        title = { Text(stringResource(R.string.form_restricted_title)) },
        text = { Text(stringResource(R.string.form_restricted_body)) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onOk, modifier = Modifier.testTag(FormTags.RESTRICTED_OK)) { Text(stringResource(R.string.form_restricted_ok)) } },
        modifier = Modifier.testTag(FormTags.RESTRICTED_DIALOG),
    )
}
